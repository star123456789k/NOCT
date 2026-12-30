package com.prism.music.data.podcast

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.prism.music.BuildConfig
import com.prism.music.R
import com.prism.music.connect.Lan
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Episode
import com.prism.music.data.model.Song
import com.prism.music.playback.unavailableHere
import com.prism.music.tr
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * #536: a show's page finds its own episodes by their title and description. Every word typed has to be there, in
 * any order, with case and accents ignored ("interview" finds "Interview with…", "cafe" finds "Café").
 */
object EpisodeSearch {
    /** Matches found before the page stops loading more by itself; "More episodes" asks for this many more. */
    const val AT_ONCE = 20

    private val marks = Regex("\\p{M}+")

    private fun fold(s: String) = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

    private fun words(query: String) = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun matches(e: Episode, query: String): Boolean {
        val words = words(query)
        if (words.isEmpty()) return true
        val text = fold(e.song.title + "\n" + e.description.orEmpty())
        return words.all { it in text }
    }

    fun filter(episodes: List<Episode>, query: String): List<Episode> =
        if (words(query).isEmpty()) episodes else episodes.filter { matches(it, query) }

    /**
     * Loads the show's next pages (from [next], through [page]) until [want] episodes match [query] or there are none
     * left; each page goes to [onPage] as it comes, with the token after it (null at the end). [have]: those loaded.
     */
    suspend fun loadUntilFound(
        have: List<Episode>,
        next: String?,
        query: String,
        want: Int,
        page: suspend (String) -> Pair<List<Episode>, String?>,
        onPage: (List<Episode>, String?) -> Unit,
    ) {
        if (words(query).isEmpty()) return
        var found = have.count { matches(it, query) }
        var token = next
        while (token != null && found < want) {
            val (eps, after) = page(token)
            // A page with nothing on it is the end, whatever token it gave.
            token = after?.takeIf { eps.isNotEmpty() }
            found += eps.count { matches(it, query) }
            onPage(eps, token)
        }
    }
}

// ============================================================================ RssAudio.kt

/**
 * An episode from a feed reads through [rss], everything else through [songs], so a feed's audio never goes near the
 * clients and resolvers that talk to YouTube, and no song near [RssGuard]'s. Picked per `open`, by the song id in
 * `prism://audio/<id>`: Cast's decoder and the tail player get it the same way as the main player.
 */
@OptIn(UnstableApi::class)
class RssOrSongSource(private val rss: DataSource, private val songs: DataSource) : DataSource {
    private var opened: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        rss.addTransferListener(transferListener)
        songs.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (isRss(dataSpec.uri)) rss else songs
        opened = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = opened?.read(buffer, offset, length) ?: error("not open")
    override fun getUri(): Uri? = opened?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = opened?.responseHeaders ?: emptyMap()

    override fun close() {
        val source = opened
        opened = null
        source?.close()
    }

    companion object {
        fun isRss(uri: Uri): Boolean = uri.scheme == "prism" && uri.lastPathSegment?.startsWith(Song.RSS_PREFIX) == true
    }
}

// ============================================================================ RssGuard.kt

/** Why a feed couldn't be used, in words a listener can act on ([RssException.message]). */
enum class RssProblem { BAD_ADDRESS, OWN_NETWORK, NOT_A_FEED, NO_EPISODES, TOO_MANY_SHOWS, SERVER_ERROR, NO_SECURE_SERVER, CANT_REACH, TIMED_OUT, LINK_REFUSED, EPISODE_GONE }

class RssException(val problem: RssProblem, private val code: Int = 0, cause: Throwable? = null) : IOException(problem.name, cause) {
    override val message: String
        get() = when (problem) {
            RssProblem.BAD_ADDRESS -> tr(R.string.rss_bad_address)
            RssProblem.OWN_NETWORK -> tr(R.string.rss_own_network)
            RssProblem.NOT_A_FEED -> tr(R.string.rss_not_a_feed)
            RssProblem.NO_EPISODES -> tr(R.string.rss_no_episodes)
            RssProblem.TOO_MANY_SHOWS -> tr(R.string.rss_too_many_shows)
            RssProblem.SERVER_ERROR -> tr(R.string.rss_server_error, code)
            RssProblem.NO_SECURE_SERVER -> tr(R.string.rss_no_secure_server)
            RssProblem.CANT_REACH -> tr(R.string.rss_cant_reach)
            RssProblem.TIMED_OUT -> tr(R.string.rss_timed_out)
            RssProblem.LINK_REFUSED -> tr(R.string.rss_link_refused)
            RssProblem.EPISODE_GONE -> tr(R.string.rss_episode_gone)
        }
}

/**
 * Everything between Prism and a podcast's server, which isn't a server Prism knows:
 *
 * - **Its own client.** Never InnerTube's or anything YouTube's: no cookies, no account headers, no cache, nothing but a
 *   plain GET.
 * - **Secure connections only.** Prism has no network security config, so Android forbids unencrypted traffic to its
 *   HTTP client (targetSdk 28+), and that stays as it is: an `http://` address or redirect is asked for as `https://`,
 *   which nearly every podcast host answers (a tracking prefix's redirect often says http). A server that can't is told
 *   to the listener ([RssProblem.NO_SECURE_SERVER]).
 * - **Not the listener's own network.** A feed from anywhere could otherwise point a phone at its router (a link, a
 *   redirect, or a name that resolves to a private address). Prism reads feeds from the public internet only.
 */
object RssGuard {
    private const val MAX_LINK = 2_048
    private const val MAX_HOPS = 8
    private val USER_AGENT = "Prism/${BuildConfig.VERSION_NAME} (Android; podcast player)"

    /** Names that only ever mean something on a private network. */
    private val PRIVATE_SUFFIXES = listOf(".localhost", ".local", ".localdomain", ".internal", ".intranet", ".lan", ".home", ".home.arpa", ".corp")

    /** The address the listener pasted, as Prism will ask for it. Throws [RssException] when it can't be one. */
    fun feedAddress(text: String): HttpUrl {
        val typed = text.trim()
        if (typed.isEmpty() || typed.length > MAX_LINK || typed.any { it.isWhitespace() || it.code < 0x20 }) throw RssException(RssProblem.BAD_ADDRESS)
        val scheme = SCHEME.find(typed)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val web = when (scheme) {
            null -> "https://$typed"
            "http", "https" -> typed
            // What podcast sites link their "subscribe" buttons with: the same address with another name for its scheme.
            "feed", "itpc", "pcast", "podcast" -> typed.substringAfter(':').removePrefix("//").let { rest ->
                if (rest.startsWith("http://", true) || rest.startsWith("https://", true)) rest else "https://$rest"
            }
            else -> throw RssException(RssProblem.BAD_ADDRESS)
        }
        val url = web.toHttpUrlOrNull() ?: throw RssException(RssProblem.BAD_ADDRESS)
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw RssException(RssProblem.BAD_ADDRESS)
        if (isPrivateHost(url.host)) throw RssException(RssProblem.OWN_NETWORK)
        return secure(url)
    }

    /** "name:" at the start, unless that's a host and port ("example.com:8080/feed"). */
    private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(?!\\d)")

    /**
     * A link in a feed, made whole against [base], if Prism may open it; else null. `javascript:`, `file:`, `data:` and
     * every other scheme are out (only http and https parse), so are logins in a link and anything on a private network.
     */
    fun link(raw: String?, base: HttpUrl): String? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_LINK } ?: return null
        val url = base.resolve(s) ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || isPrivateHost(url.host)) return null
        return secure(url).toString().takeIf { it.length <= MAX_LINK }
    }

    private fun secure(url: HttpUrl): HttpUrl = if (url.isHttps) url else url.newBuilder().scheme("https").build()

    /**
     * Whether [host] names the listener's own network by what it looks like, without asking anyone: "localhost", a bare
     * word, a private suffix, a private address, or an address in one of the forms only tricks use ("2130706433",
     * "0x7f.1"). Names that resolve to such an address are caught by [GuardedDns].
     */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (h.isEmpty() || h == "localhost") return true
        if (':' in h) return runCatching { isPrivateAddress(InetAddress.getByName(h)) }.getOrDefault(true)
        val labels = h.split('.')
        if (labels.size < 2 || PRIVATE_SUFFIXES.any { h.endsWith(it) }) return true
        // A last label that's a number makes it an address, however it's written.
        val last = labels.last()
        if (last.all { it.isDigit() } || last.startsWith("0x")) {
            val dotted = labels.size == 4 && labels.all { l -> l.length in 1..3 && l.all { it.isDigit() } && l.toInt() <= 255 }
            return !dotted || runCatching { isPrivateAddress(InetAddress.getByName(h)) }.getOrDefault(true)
        }
        return false
    }

    /** Local, unroutable or carrier-internal: nothing a public podcast host is on. */
    fun isPrivateAddress(a: InetAddress): Boolean {
        if (Lan.isLocal(a) || a.isAnyLocalAddress || a.isMulticastAddress) return true
        val b = a.address
        if (b.size == 4) {
            val first = b[0].toInt() and 0xFF
            val second = b[1].toInt() and 0xFF
            return first == 0 || (first == 100 && second in 64..127) // 0.0.0.0/8, carrier NAT 100.64.0.0/10
        }
        return false
    }

    /** Answers only with public addresses: a feed's name can't be pointed at the listener's router. */
    private object GuardedDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            return all.filterNot(::isPrivateAddress).ifEmpty { throw RssException(RssProblem.OWN_NETWORK) }
        }
    }

    /**
     * Follows redirects itself (OkHttp's own following is off in these clients), so every hop goes through the same
     * checks: secure, and not on a private network. The request's headers (a range, for audio) stay; there are no others.
     */
    class Hops : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            var request = checked(chain.request())
            repeat(MAX_HOPS) {
                val response = chain.proceed(request)
                if (!response.isRedirect) return response
                val next = response.header("Location")?.let { response.request.url.resolve(it.trim()) } ?: return response
                response.close()
                request = checked(request.newBuilder().url(next).build())
            }
            throw RssException(RssProblem.LINK_REFUSED)
        }

        private fun checked(request: Request): Request {
            val url = request.url
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw RssException(RssProblem.LINK_REFUSED)
            if (isPrivateHost(url.host)) throw RssException(RssProblem.OWN_NETWORK)
            return if (url.isHttps) request else request.newBuilder().url(secure(url)).build()
        }
    }

    private fun base(hook: Interceptor?) = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .dns(GuardedDns)
        .addInterceptor(Hops())
        .apply { hook?.let(::addInterceptor) }

    /** For feeds: the whole answer within a minute, however slowly a server sends it. */
    fun feedClient(hook: Interceptor? = null): OkHttpClient = base(hook).callTimeout(60, TimeUnit.SECONDS).build()

    /** For episodes' audio: an episode takes as long as it takes. */
    fun audioClient(hook: Interceptor? = null): OkHttpClient = base(hook).build()

    /** A feed's GET. Conditional when Prism has the feed's marks from last time. */
    fun feedRequest(url: HttpUrl, etag: String? = null, lastModified: String? = null): Request = Request.Builder().url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.9, */*;q=0.5")
        .apply {
            // What a server sent is sent back only if it can go in a header at all.
            etag?.takeIf(::fitsHeader)?.let { header("If-None-Match", it) }
            lastModified?.takeIf(::fitsHeader)?.let { header("If-Modified-Since", it) }
        }
        .build()

    private fun fitsHeader(s: String) = s.length <= 256 && s.all { it == '\t' || it in ' '..'~' }

    val userAgent: String get() = USER_AGENT
}

// ============================================================================ RssPodcasts.kt

/** One episode of a show added by its feed. [audioUrl] went through [RssGuard.link]. */
@Serializable
data class RssEpisode(
    val id: String,
    val title: String,
    val audioUrl: String,
    val description: String? = null,
    val publishedAt: Long? = null,
    val durationSec: Int = 0,
    val image: String? = null,
)

/** A show added by its feed: what the feed said last, and the marks that tell whether it has changed since. */
@Serializable
data class RssShow(
    val id: String,
    val feedUrl: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val image: String? = null,
    /** Newest first. */
    val episodes: List<RssEpisode> = emptyList(),
    val addedAt: Long = 0,
    val refreshedAt: Long = 0,
    val etag: String? = null,
    val lastModified: String? = null,
)

/** The episode as the player and the lists know it: an episode ([Song.isEpisode]) with an id of the feed's ([Song.isRss]). */
fun RssEpisode.song(show: RssShow) = Song(
    id = id,
    title = title.ifBlank { tr(R.string.episode) },
    artists = listOf(ArtistRef(show.title)),
    durationSec = durationSec,
    thumbnail = image ?: show.image,
    isEpisode = true,
    podcastId = show.id,
)

@Serializable
private data class RssFile(val shows: List<RssShow> = emptyList())

/**
 * Podcasts added by their RSS feeds (Podcasts → Add a podcast by RSS). They live on the phone in one JSON file in
 * `files/library/`, which puts them in backups with the rest of the library, written whole on every change through a
 * temporary file. No YouTube and no account: episodes play straight from their own audio links ([audioUrl]).
 *
 * Reading feeds goes through [client], [RssGuard]'s. What's kept of each show is bounded: at most [MAX_EPISODES] episodes,
 * newest first, and [RssFeed]'s limits on their text.
 */
class RssPodcasts(private val dir: File, private val client: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val file = File(dir, FILE)
    private val _shows = MutableStateFlow(read())

    /** Newest added first. */
    val shows: StateFlow<List<RssShow>> = _shows

    /** A removed show's links, so the episode playing as it goes keeps playing and seeking. For this run only. */
    private val goneLinks = ConcurrentHashMap<String, String>()

    fun show(id: String): RssShow? = _shows.value.firstOrNull { it.id == id }

    /** Where episode [id]'s audio is: only ever a link from a feed the listener added. Null for anything else. */
    fun audioUrl(id: String): String? =
        show(id.substringBeforeLast(':'))?.episodes?.firstOrNull { it.id == id }?.audioUrl ?: goneLinks[id]

    /** Reads the feed the listener pasted and keeps the show (one already here is brought up to date). Throws [RssException]. */
    suspend fun add(address: String): RssShow = withContext(Dispatchers.IO) {
        val url = RssGuard.feedAddress(address)
        val id = showId(url)
        show(id)?.let { return@withContext refreshShow(it, keep = { false }, conditional = false) ?: it }
        if (_shows.value.size >= MAX_SHOWS) throw RssException(RssProblem.TOO_MANY_SHOWS)
        val feed = fetch(url, null, null, askedInsecure = address.trim().startsWith("http://", ignoreCase = true)) ?: throw RssException(RssProblem.NOT_A_FEED)
        val now = System.currentTimeMillis()
        val show = RssShow(
            id = id, feedUrl = url.toString(), title = feed.parsed.title ?: url.host,
            author = feed.parsed.author, description = feed.parsed.description, image = feed.parsed.image,
            episodes = episodes(id, feed.parsed), addedAt = now, refreshedAt = now, etag = feed.etag, lastModified = feed.lastModified,
        )
        change { list -> listOf(show) + list.filterNot { it.id == id } }
        show
    }

    /**
     * Asks the feed what's new. Episodes that left the feed go, unless [keep] holds on to one (one under way: its place
     * and its link stay good). A feed that's broken today changes nothing. Throws [RssException].
     */
    suspend fun refresh(id: String, keep: (String) -> Boolean = { false }): RssShow? = withContext(Dispatchers.IO) {
        show(id)?.let { refreshShow(it, keep, conditional = true) }
    }

    private fun refreshShow(show: RssShow, keep: (String) -> Boolean, conditional: Boolean): RssShow? {
        val url = RssGuard.feedAddress(show.feedUrl)
        val feed = fetch(url, show.etag.takeIf { conditional }, show.lastModified.takeIf { conditional }, askedInsecure = false)
        val now = System.currentTimeMillis()
        // Not changed since last time.
        val fresh = if (feed == null) show.copy(refreshedAt = now) else {
            val latest = episodes(show.id, feed.parsed)
            val known = latest.mapTo(HashSet()) { it.id }
            val kept = show.episodes.filter { it.id !in known && keep(it.id) }
            show.copy(
                title = feed.parsed.title ?: show.title, author = feed.parsed.author, description = feed.parsed.description, image = feed.parsed.image ?: show.image,
                episodes = (latest + kept).sortedByDescending { it.publishedAt ?: 0L }, refreshedAt = now, etag = feed.etag, lastModified = feed.lastModified,
            )
        }
        change { list -> list.map { if (it.id == show.id) fresh else it } }
        return fresh
    }

    /** The show goes, with its episodes. Their ids, for what else remembers them. */
    suspend fun remove(id: String): List<String> = withContext(Dispatchers.IO) {
        val gone = show(id)?.episodes.orEmpty()
        gone.forEach { goneLinks[it.id] = it.audioUrl }
        change { list -> list.filterNot { it.id == id } }
        gone.map { it.id }
    }

    private class Fetched(val parsed: ParsedFeed, val etag: String?, val lastModified: String?)

    /** Null when the server says nothing changed. */
    private fun fetch(url: HttpUrl, etag: String?, lastModified: String?, askedInsecure: Boolean): Fetched? {
        try {
            client.newCall(RssGuard.feedRequest(url, etag, lastModified)).execute().use { r ->
                if (r.code == 304) return null
                if (!r.isSuccessful) throw RssException(RssProblem.SERVER_ERROR, r.code)
                // Read as it comes (byteStream is after gzip): nothing past RssFeed's limits is ever held.
                val parsed = r.body.byteStream().use { RssFeed.parse(it, r.request.url) }
                return Fetched(parsed, r.header("ETag")?.take(256), r.header("Last-Modified")?.take(64))
            }
        } catch (e: RssException) {
            throw e
        } catch (e: IOException) {
            throw when {
                askedInsecure && (e is SSLException || e is ConnectException || e is InterruptedIOException) -> RssException(RssProblem.NO_SECURE_SERVER, cause = e)
                e is SSLException -> RssException(RssProblem.NO_SECURE_SERVER, cause = e)
                e is InterruptedIOException -> RssException(RssProblem.TIMED_OUT, cause = e)
                e is UnknownHostException || e is ConnectException -> RssException(RssProblem.CANT_REACH, cause = e)
                else -> RssException(RssProblem.CANT_REACH, cause = e)
            }
        }
    }

    private fun episodes(showId: String, feed: ParsedFeed): List<RssEpisode> = feed.items
        .map { i -> RssEpisode(episodeId(showId, i.key), i.title.orEmpty(), i.audioUrl, i.description, i.publishedAt, i.durationSec, i.image) }
        .distinctBy { it.id }
        // Newest first whatever order the feed lists them in; undated ones keep their order, after those.
        .sortedByDescending { it.publishedAt ?: 0L }
        .take(MAX_EPISODES)

    @Synchronized
    private fun change(f: (List<RssShow>) -> List<RssShow>) {
        _shows.update(f)
        write(_shows.value)
    }

    private fun read(): List<RssShow> = runCatching {
        if (!file.isFile) emptyList() else json.decodeFromString(RssFile.serializer(), file.readText()).shows
    }.getOrDefault(emptyList())

    private fun write(shows: List<RssShow>) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(json.encodeToString(RssFile.serializer(), RssFile(shows)))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    companion object {
        /** Under files/: the library's own folder, so [com.prism.music.data.Backup] counts it as Library. */
        const val DIR = "library"
        const val FILE = "rss-shows.json"
        const val MAX_SHOWS = 200
        const val MAX_EPISODES = 500

        private fun hash(s: String, chars: Int) =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(chars)

        /** The same show whichever way its address was written (http or https). */
        fun showId(url: HttpUrl) = Song.RSS_PREFIX + hash(url.host + url.encodedPath + "?" + url.encodedQuery.orEmpty(), 12)

        /** [key] is the feed's own name for the episode, so an episode keeps its id (and your place) when its link changes. */
        fun episodeId(showId: String, key: String) = "$showId:" + hash(key, 16)
    }
}

/**
 * What to tell the listener when an episode won't play, in place of the player's own words; null when those are as good
 * ([com.prism.music.data.friendlyMessage] says "offline" well enough).
 *
 * An episode that came through YouTube and that YouTube calls unavailable: Reddit's report, a show added to a YouTube
 * Music account by RSS. Why YouTube refuses isn't known yet (no account with such a show has been checked), so this
 * says what's certain and offers the way that works.
 */
fun episodeFailureText(song: Song?, error: Throwable): String? {
    if (song?.isEpisode != true) return null
    val chain = generateSequence(error) { it.cause }.take(12).toList()
    if (!song.isRss) return if (unavailableHere(error)) tr(R.string.episode_unavailable_try_rss) else null
    chain.firstNotNullOfOrNull { it as? RssException }?.let { return it.message }
    if (chain.any { it is UnknownHostException }) return null
    return tr(R.string.rss_episode_wont_play)
}
