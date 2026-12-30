package com.prism.music.data.stream

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.javascriptengine.EvaluationFailedException
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.prism.music.data.prefs.AudioQuality
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Which of a song's audio streams to play, the way YouTube Music picks: Opus first at the same quality tier.
 * YouTube's nominal bitrates for Opus (251) and AAC (140) are both about 128–140 kbps, and for some songs AAC's is a
 * little higher. Taking the bigger number made those play as AAC where YouTube Music plays Opus, the better codec at
 * that bitrate (128 kbps Opus is about as good as 160–170 kbps AAC). So Opus counts for [OPUS_WORTH] times its bitrate.
 * High: the best by that measure (Opus 774 > AAC 141 > Opus 251 > AAC 140). Normal: the tier nearest 128 kbps, Opus
 * in it first. Low: the smallest, Opus if it's about as small.
 */
object AudioPick {
    data class Choice(
        val mime: String,
        val codec: String?,
        val kbps: Int,
        val original: Boolean = true,
        val drc: Boolean = false,
    ) {
        val opus: Boolean get() = codec?.contains("opus", true) == true || (codec == null && mime.contains("webm"))
        /** YouTube's nominal figure (0 when it gave none: taken as 128). */
        val nominal: Int get() = kbps.takeIf { it > 0 } ?: 128
        val worth: Double get() = nominal * if (opus) OPUS_WORTH else 1.0
    }

    private val DRC_XTAG_REGEX = Regex("(^|[:&;?])drc=1($|[:&;])", RegexOption.IGNORE_CASE)
    private val DRC_TRACK_ID_REGEX = Regex("(^|[._:-])drc([._:-]|$)", RegexOption.IGNORE_CASE)

    /** Detects whether a YouTube audio stream carries the `drc=1` (Dynamic Range Compression) tag. */
    fun isDrcTrack(
        isDrcField: Boolean = false,
        xtags: String? = null,
        audioTrackId: String? = null,
        urlOrCipher: String? = null,
    ): Boolean {
        if (isDrcField) return true
        if (!xtags.isNullOrBlank()) {
            val lower = xtags.lowercase()
            if (DRC_XTAG_REGEX.containsMatchIn(lower) || lower.contains("drc%3d1")) return true
        }
        if (!audioTrackId.isNullOrBlank() && DRC_TRACK_ID_REGEX.containsMatchIn(audioTrackId)) return true
        if (!urlOrCipher.isNullOrBlank()) {
            val lower = urlOrCipher.lowercase()
            if (lower.contains("drc=1") || lower.contains("drc%3d1") || lower.contains("drc%253d1")) return true
        }
        return false
    }

    /**
     * The index in [streams] to play, or null when there's none.
     * A dubbed track is only used when there's nothing else.
     * When [preferNonDrc] is true, `drc=1` tracks are deprioritized and only used if no standard track exists.
     */
    fun pick(streams: List<Choice>, quality: AudioQuality, preferNonDrc: Boolean = false): Int? {
        val originalPool = streams.indices.filter { streams[it].original }.ifEmpty { streams.indices.toList() }
        if (originalPool.isEmpty()) return null
        val usable = if (preferNonDrc) {
            originalPool.filter { !streams[it].drc }.ifEmpty { originalPool }
        } else {
            originalPool
        }
        fun c(i: Int) = streams[i]
        return when (quality) {
            AudioQuality.HIGH -> usable.maxWith(compareBy<Int> { c(it).worth }.thenBy { if (c(it).opus) 1 else 0 })
            AudioQuality.NORMAL -> {
                val nearest = usable.minOf { abs(c(it).nominal - 128) }
                usable.filter { abs(c(it).nominal - 128) <= nearest + TIER_KBPS }
                    .minWith(compareBy<Int> { if (c(it).opus) 0 else 1 }.thenBy { abs(c(it).nominal - 128) })
            }
            AudioQuality.LOW -> {
                val smallest = usable.minOf { c(it).nominal }
                usable.filter { c(it).nominal <= smallest + TIER_KBPS / 2 }
                    .minWith(compareBy<Int> { if (c(it).opus) 0 else 1 }.thenBy { c(it).nominal })
            }
        }
    }

    /** The quality a song is picked at, and the mobile data quality when it held Premium's best back ([heldBack]). */
    data class Quality(val quality: AudioQuality, val heldBack: AudioQuality? = null)

    /**
     * Which quality to pick at. Data saver on mobile data (#40) wins over lossless: the mobile data quality, at most
     * Normal. Lossless always takes the best. On mobile data the mobile data quality. With Premium quality on and its
     * formats in hand ([premiumInHand]), Wi-Fi takes the best of them, whatever the quality setting (1.8.7, #373 #179
     * #148: Normal picked 128-160 kbps out of them and nothing said so); otherwise the quality setting.
     */
    fun quality(
        wifiQuality: AudioQuality, cellularQuality: AudioQuality, lossless: Boolean, dataSaver: Boolean,
        metered: Boolean, premiumInHand: Boolean,
    ): Quality {
        val q = when {
            dataSaver && metered -> cellularQuality.takeIf { it != AudioQuality.HIGH } ?: AudioQuality.NORMAL
            lossless -> AudioQuality.HIGH
            metered -> cellularQuality
            premiumInHand -> AudioQuality.HIGH
            else -> wifiQuality
        }
        return Quality(q, q.takeIf { premiumInHand && metered && it != AudioQuality.HIGH })
    }

    const val OPUS_WORTH = 1.3
    /** Streams this close in bitrate are the same tier. */
    private const val TIER_KBPS = 24
}

// ============================================================================ CachedFormat.kt

/**
 * Which file a song's saved bytes (the song cache, a download) came from (1.8.7, plan 4.2): its format (itag), its
 * length, and when YouTube last made it (the link's `lmt`) when the link says. The itag alone wasn't enough: the same
 * itag comes as other files too (another length, or the volume-levelled variant), and bytes of one were joined onto
 * the other's, a malformed WebM that stopped seconds in.
 */
data class CachedFormat(val itag: Int, val length: Long, val lmt: String? = null) {
    /** As recorded: "itag|length|lmt". */
    fun encode(): String = "$itag|$length|${lmt.orEmpty()}"

    /**
     * The same file as [other]: the same itag and length, and the same `lmt` when both say one. A length nobody knows
     * (before 1.8.7 only the itag was recorded) can't vouch for it, unless both links name the same `lmt`.
     */
    fun sameFile(other: CachedFormat): Boolean {
        if (itag != other.itag) return false
        val lmts = lmt != null && other.lmt != null
        if (lmts && lmt != other.lmt) return false
        if (length > 0 && other.length > 0) return length == other.length
        return length <= 0 && other.length <= 0 && lmts
    }

    companion object {
        private val LMT = Regex("[?&]lmt=([^&#]+)")

        /** The file a link with [itag] and [length] serves ([url]'s `lmt`, when it has one). */
        fun of(itag: Int, length: Long, url: String?): CachedFormat =
            CachedFormat(itag, if (length > 0) length else -1, url?.let { LMT.find(it)?.groupValues?.get(1) }?.takeIf { it.isNotBlank() })

        fun of(s: ResolvedStream): CachedFormat = of(s.itag, s.contentLength, s.audioUrl)

        /** What was recorded: today's [encode], or before 1.8.7 the itag alone (its length not known); null for none. */
        fun decode(v: Any?): CachedFormat? = when (v) {
            is Int -> v.takeIf { it != 0 }?.let { CachedFormat(it, -1) }
            is String -> v.split('|').let { p ->
                val itag = p.getOrNull(0)?.toIntOrNull()?.takeIf { it != 0 } ?: return null
                CachedFormat(itag, p.getOrNull(1)?.toLongOrNull() ?: -1, p.getOrNull(2)?.takeIf { it.isNotBlank() })
            }
            else -> null
        }

        /**
         * Bytes of [now] may join what's saved of a song: nothing is ([saved] false), or it's the same file ([before];
         * null when nothing was recorded, which isn't taken on trust). Otherwise what's saved goes first.
         */
        fun mayAdd(before: CachedFormat?, now: CachedFormat, saved: Boolean): Boolean = !saved || before?.sameFile(now) == true

        /** The codec an audio itag is, as Stats for nerds names it; null for one Prism doesn't know. */
        fun codecOf(itag: Int): String? = when (itag) {
            249, 250, 251, 774 -> "Opus"
            139, 140, 141 -> "AAC"
            else -> null
        }
    }
}

// ============================================================================ ForgetOnForbidden.kt

/**
 * Tells [onForbidden] the stream's key (and the code) when YouTube refuses its link (403 / 410), then fails as usual: as
 * it opens, or later on (#408: a chunk after the first megabyte, which a download's retries otherwise asked for again
 * with the same refused link).
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class ForgetOnForbidden(private val inner: DataSource, private val onForbidden: (String, Int) -> Unit) : DataSource by inner {
    private var key: String? = null

    override fun open(dataSpec: DataSpec): Long {
        key = dataSpec.key
        return try {
            inner.open(dataSpec)
        } catch (e: IOException) {
            noteRefused(e)
            throw e
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try {
        inner.read(buffer, offset, length)
    } catch (e: IOException) {
        noteRefused(e)
        throw e
    }

    private fun noteRefused(e: IOException) {
        val code = refusedCode(e) ?: return
        key?.let { onForbidden(it, code) }
    }

    companion object {
        /** 403 or 410 when [e] (or what it wraps) is YouTube turning the link away; else null. */
        fun refusedCode(e: Throwable): Int? = generateSequence(e) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            ?.takeIf { it == 403 || it == 410 }
    }
}

// ============================================================================ NetPath.kt

/**
 * GitHub #408 (1.8.7): a link that plays on mobile data and is refused (403) on one Wi-Fi. The guess, still unproven:
 * YouTube ties a link to the address that asked for it, and on that network the media leaves by another one (the API
 * request over IPv6, the stream over IPv4, or another address of a carrier's pool). What's written down to tell is only
 * an address's family, v4 or v6: an address itself is read to classify it and dropped, never logged or kept.
 */
internal object NetFamily {
    const val V4 = "v4"
    const val V6 = "v6"

    /** The response header [Tag] puts the connection's family in, for the stream interceptor to read. */
    const val HEADER = "X-Prism-Family"

    fun of(address: InetAddress?): String? = when (address) {
        is Inet4Address -> V4
        is Inet6Address -> V6
        else -> null
    }

    /**
     * The family of an address written as text (a link's `ip=`), without looking anything up: dotted digits are v4,
     * anything with a colon is v6. Anything else (a host name, nothing) is unknown.
     */
    fun ofLiteral(text: String?): String? = when {
        text.isNullOrBlank() -> null
        text.contains(':') -> V6
        Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(text) -> V4
        else -> null
    }

    /** The family a googlevideo link was made for (its `ip=`), or null when it doesn't say. */
    fun ofLink(url: HttpUrl): String? = ofLiteral(url.queryParameter("ip"))
    fun ofLink(url: String): String? = url.toHttpUrlOrNull()?.let(::ofLink)

    /** The family the last request on this thread went out by ([Tag] sets it); synchronous calls run on their caller's thread. */
    private val last = ThreadLocal<String?>()

    fun clearLast() = last.remove()
    fun last(): String? = last.get()

    /**
     * A network interceptor: notes which family each request's connection uses, for this thread ([last]) and on the
     * response ([HEADER]). Only the family: the address goes no further than this function.
     */
    object Tag : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val family = of(chain.connection()?.route()?.socketAddress?.address)
            if (family != null) last.set(family)
            val resp = chain.proceed(chain.request())
            return if (family == null) resp else resp.newBuilder().header(HEADER, family).build()
        }
    }

    /**
     * One part of a diagnostics line: which family the link was asked for over ([asked], the player request), which one
     * it was made for ([link], its `ip=`), and which one its bytes were fetched over ([fetched]). Unknown ones read "?".
     * "(families differ)" ends it when two known ones don't match, so a reporter's file shows it at a glance.
     */
    /** A link as it's handed out: [line] without the fetch, which hasn't happened yet. */
    fun linkLine(asked: String?, link: String?): String =
        "asked over ${asked ?: "?"}, link for ${link ?: "?"}" + if (asked != null && link != null && asked != link) " (families differ)" else ""

    fun line(asked: String?, link: String?, fetched: String?): String {
        val known = listOfNotNull(asked, link, fetched).toSet()
        return "asked over ${asked ?: "?"}, link for ${link ?: "?"}, fetched over ${fetched ?: "?"}" +
            if (known.size > 1) " (families differ)" else ""
    }
}

/** IPv4 addresses only (all of them when a host has none), so a link and its stream leave by the same family (#408). */
class Ipv4OnlyDns(private val inner: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val all = inner.lookup(hostname)
        return all.filterIsInstance<Inet4Address>().ifEmpty { all }
    }
}

/**
 * Links asked for over IPv4 only carry a mark ([PARAM]), so the stream interceptor fetches them over IPv4 too
 * ([YouTubeStreamInterceptor]), and takes the mark off before googlevideo sees it.
 */
internal object Ipv4Links {
    const val PARAM = "prism_v4"

    fun mark(url: String): String = url.toHttpUrlOrNull()?.newBuilder()?.setQueryParameter(PARAM, "1")?.build()?.toString() ?: url
    fun isMarked(url: HttpUrl): Boolean = url.queryParameter(PARAM) != null
    fun isMarked(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isMarked) == true
    fun strip(url: HttpUrl): HttpUrl = if (isMarked(url)) url.newBuilder().removeAllQueryParameters(PARAM).build() else url
}

/** Told about each googlevideo response the stream interceptor gets: its link, its code and the family it came over. */
fun interface StreamWatch {
    fun fetched(url: HttpUrl, code: Int, family: String?)
}

/** A way of getting a song's link ([StreamResolver]'s ladder) and whether it was asked over IPv4 only. */
internal data class StreamWay(val name: String, val ipv4: Boolean) {
    override fun toString() = if (ipv4) "$name over IPv4 only" else name

    companion object {
        const val DIRECT = "visionOS"
        const val NEWPIPE = "NewPipe"
        const val ACCOUNT = "account:"
    }
}

/**
 * Which way last worked on each network after the usual one was refused (#408), tried first there next time and
 * forgotten when it's refused. Keyed by the resolver's opaque network id; at most [cap] networks, the least recently
 * used going first. Kept in [prefs] (never in a backup: Backup's PREFS_PARTS maps [PREFS] to null).
 */
internal class WayMemory(private val prefs: SharedPreferences?, private val cap: Int = CAP) {
    private val ways = LinkedHashMap<String, StreamWay>(16, 0.75f, true)

    init {
        // Oldest first, by when each was written: the access order starts as it was.
        prefs?.all?.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }
            ?.mapNotNull { (k, v) -> decode(v)?.let { Triple(k, it.first, it.second) } }
            ?.sortedBy { it.third }
            ?.forEach { (k, way, _) -> ways[k] = way }
        trim()
    }

    @Synchronized fun get(network: String): StreamWay? = ways[network]

    @Synchronized fun worked(network: String, way: StreamWay) {
        ways[network] = way
        prefs?.edit()?.putString(network, encode(way, System.currentTimeMillis()))?.apply()
        trim()
    }

    /** [way] was refused on [network]: forgotten there if it's the one remembered (whether or not over IPv4 only). */
    @Synchronized fun refused(network: String, way: StreamWay): Boolean {
        if (ways[network]?.name != way.name) return false
        ways.remove(network)
        prefs?.edit()?.remove(network)?.apply()
        return true
    }

    @Synchronized fun size() = ways.size

    private fun trim() {
        while (ways.size > cap) {
            val oldest = ways.keys.first()
            ways.remove(oldest)
            prefs?.edit()?.remove(oldest)?.apply()
        }
    }

    companion object {
        const val PREFS = "stream_ways"
        const val CAP = 20

        private fun encode(way: StreamWay, at: Long) = "${way.name}|${if (way.ipv4) 4 else 0}|$at"

        private fun decode(text: String): Pair<StreamWay, Long>? {
            val parts = text.split('|')
            if (parts.size != 3 || parts[0].isBlank()) return null
            return StreamWay(parts[0], parts[1] == "4") to (parts[2].toLongOrNull() ?: 0L)
        }
    }
}

/**
 * The links handed out lately ([StreamResolver.resolve]): which song and way each came from, which family it was asked
 * over, and whether its bytes have been fetched yet. At most [cap] links; the oldest go first.
 */
internal class LinkBook(private val cap: Int = 64) {
    /** [formats]: the lookup the link came from, so a link given up on forgets that lookup only (#514). */
    class Entry(val songId: String, val way: StreamWay, val asked: String?, val remember: Boolean, val formats: Any? = null) {
        @Volatile var fetched = false
    }

    private val links = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > cap
    }

    /** Notes [url]'s link; false when it was noted already (its first note, and whether it's been fetched, stay). */
    @Synchronized fun note(url: String, entry: Entry): Boolean {
        val key = url.toHttpUrlOrNull()?.let(::keyOf) ?: return false
        if (links.containsKey(key)) return false
        links[key] = entry
        return true
    }
    @Synchronized fun find(url: HttpUrl): Entry? = links[keyOf(url)]

    companion object {
        /** A link's identity, whatever range and request number a fetch adds to it: its answer, format and expiry. */
        fun keyOf(url: HttpUrl): String =
            "${url.host}|${url.queryParameter("ei") ?: url.queryParameter("id")}|${url.queryParameter("itag")}|${url.queryParameter("expire")}"
    }
}

// ============================================================================ PlayerJsSolver.kt

/**
 * Solves the challenges in signed-in stream URLs (the "s" signature and the "n" throttling parameter)
 * with YouTube's own player JS. NewPipe's regexes no longer find those functions, so this runs yt-dlp's
 * EJS solver (assets/ejs, Unlicense), which finds them in the player's syntax tree, on WebView's V8
 * through androidx.javascriptengine. Blocking: never call it on the main thread.
 */
class PlayerJsSolver(private val context: Context, private val http: OkHttpClient) {
    /** [variant]: which of [VARIANTS] the code is. */
    private class Player(val id: String, val code: String, val sts: Int, val variant: Int = 0)

    private val lock = Any()
    /** The latest player and the one before it, so songs resolved just before a player change still decipher. */
    private val players = LinkedHashMap<String, Player>()
    private var latestId: String? = null
    private var checkedAt = 0L
    private var sandbox: JavaScriptSandbox? = null
    private var isolate: JavaScriptIsolate? = null
    /** The player whose solvers the isolate holds. */
    private var loadedId: String? = null

    /** The current player's id and signature timestamp; player requests send the timestamp so their ciphers match it. */
    fun currentPlayer(): Pair<String, Int> = synchronized(lock) { latest().let { it.id to it.sts } }

    /** Solves [sig] and [n] (either may be null) with player [playerId]'s functions. */
    fun solve(playerId: String, sig: String?, n: String?): Pair<String?, String?> = synchronized(lock) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "PlayerJsSolver.solve on the main thread" }
        val iso = isolateFor(playerId)
        val args = buildJsonArray { add(sig); add(n) }.toString()
        val out = Json.parseToJsonElement(evaluate(iso, "prismSolve.apply(null, $args)", SOLVE_TIMEOUT_S)) as JsonObject
        out["error"]?.jsonPrimitive?.contentOrNull?.let { throw IOException("Player JS: $it") }
        out["sig"]?.jsonPrimitive?.contentOrNull to out["n"]?.jsonPrimitive?.contentOrNull
    }

    private fun latest(): Player {
        val now = System.currentTimeMillis()
        val known = latestId?.let { players[it] }
        if (known != null && now - checkedAt < RECHECK_MS) return known
        val id = try {
            PLAYER_ID.find(get("https://www.youtube.com/iframe_api"))?.groupValues?.get(1) ?: throw IOException("No player id in iframe_api")
        } catch (e: IOException) {
            return known ?: throw e
        }
        checkedAt = now
        latestId = id
        return player(id)
    }

    private fun player(id: String, from: Int = 0): Player {
        players[id]?.let { if (it.variant >= from) return it }
        var last: IOException? = null
        for (v in from until VARIANTS.size) {
            val p = try {
                val code = get(playerUrl(id, VARIANTS[v]))
                val sts = STS.find(code)?.groupValues?.get(1)?.toInt() ?: throw IOException("No signature timestamp in player $id (${VARIANTS[v]})")
                Player(id, code, sts, v)
            } catch (e: IOException) { last = e; continue }
            players[id] = p
            while (players.size > 2) players.remove(players.keys.first { it != id })
            return p
        }
        throw last ?: IOException("No player $id")
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", DESKTOP_UA).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code} for $url")
            return r.body.string()
        }
    }

    private fun isolateFor(playerId: String): JavaScriptIsolate {
        isolate?.let { if (loadedId == playerId) return it }
        var p = player(playerId)
        while (true) {
            val iso = isolate ?: newIsolate()
            val result = evaluateLarge(iso, "prismLoad(${JsonPrimitive(p.code)})")
            if (result == "ok") {
                loadedId = playerId
                return iso
            }
            // This copy of the player doesn't load in EJS: the next variant, if there is one (yt-dlp #18123).
            if (p.variant + 1 >= VARIANTS.size) throw IOException("Player JS $playerId: $result")
            Log.w("PlayerJsSolver", "Player $playerId (${VARIANTS[p.variant]}) didn't load: ${result.take(120)}; trying ${VARIANTS[p.variant + 1]}")
            p = player(playerId, p.variant + 1)
        }
    }

    private fun newIsolate(): JavaScriptIsolate {
        if (!JavaScriptSandbox.isSupported()) throw StreamException("Update Android System WebView to play this song")
        val sb = sandbox ?: try {
            JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext).get(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw IOException("Couldn't start the JavaScript sandbox", e.cause)
        }.also { sandbox = it }
        // A heap of its own, set outright: left to the sandbox's default, it was killed for running out of memory while
        // EJS parsed YouTube's 2.5 MB player (GitHub #179, a OnePlus on Android 16: "isolate exceeded its heap memory
        // limit", every Premium and account-only song failed). Phones with little memory get less.
        val iso = sb.createIsolate(IsolateStartupParameters().apply {
            if (sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) setMaxHeapSizeBytes(heapBytes())
        })
        isolate = iso
        loadedId = null
        val lib = context.assets.open("ejs/yt.solver.lib.min.js").use { it.readBytes().decodeToString() }
        val core = context.assets.open("ejs/yt.solver.core.min.js").use { it.readBytes().decodeToString() }
        evaluate(iso, "$LOCALE_GUARD\n$lib\nvar meriyah = lib.meriyah, astring = lib.astring;\n$core\n$GLUE", LOAD_TIMEOUT_S)
        return iso
    }

    /** The solver's heap: 512 MB, or 256 MB on a phone with under 4 GB of memory or marked low-RAM. */
    private fun heapBytes(): Long {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val small = am?.isLowRamDevice == true || info.totalMem in 1 until 4L * 1024 * 1024 * 1024
        return (if (small) 256L else 512L) * 1024 * 1024
    }

    /** The player is ~2.5 MB, past the binder limit older sandboxes have, so it goes through a file there. */
    private fun evaluateLarge(iso: JavaScriptIsolate, script: String): String {
        val sb = sandbox!!
        if (sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
            return evaluate(iso, script, LOAD_TIMEOUT_S)
        }
        if (!sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_FROM_FD)) {
            throw StreamException("Update Android System WebView to play this song")
        }
        val file = File(context.cacheDir, "player-solver.js")
        try {
            file.writeText(script)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                await(iso.evaluateJavaScriptAsync(fd), LOAD_TIMEOUT_S)
            }
        } finally {
            file.delete()
        }
    }

    private fun evaluate(iso: JavaScriptIsolate, script: String, timeoutS: Long): String =
        await(iso.evaluateJavaScriptAsync(script), timeoutS)

    /** Waits for an evaluation; anything but a JS exception means the isolate is gone or stuck, so it's dropped. */
    private fun await(future: java.util.concurrent.Future<String>, timeoutS: Long): String = try {
        future.get(timeoutS, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
        if (e.cause !is EvaluationFailedException) reset()
        throw IOException("Player JS failed: ${e.cause?.message}", e.cause)
    } catch (e: Exception) {
        reset()
        throw IOException("Player JS failed: $e", e)
    }

    /** Lets the sandbox go (the self-test's own solver, once it has solved its one signature). */
    fun close() = synchronized(lock) { reset() }

    private fun reset() {
        runCatching { isolate?.close() }
        isolate = null
        loadedId = null
        runCatching { sandbox?.close() }
        sandbox = null
    }

    companion object {
        private val PLAYER_ID = Regex("""player\\?/([0-9a-fA-F]{8})\\?/""")
        private val STS = Regex("""(?:signatureTimestamp|sts)\s*:\s*(\d{5})""")

        /**
         * The copies of a player Prism asks for, in order. Since 23 November 2026 the desktop copy (`player_ias`) of
         * players 05a4ffc0, b485e332, b17b74e6 and 92eef845 stops EJS ("a.addOnDisposeCallback is not a function"), so
         * no signed-in link could be unlocked: Premium's 256 kbps fell back to the usual stream, and songs only the
         * account may play failed. yt-dlp 2026.11.23 asks for the TV copy instead (yt-dlp #18123, #18124); the
         * desktop copy stays as the fallback.
         */
        internal val VARIANTS = listOf("tv-player-ias.vflset/tv-player-ias.js", "player_ias.vflset/en_US/base.js")

        internal fun playerUrl(id: String, variant: String) = "https://www.youtube.com/s/player/$id/$variant"
        private const val RECHECK_MS = 60 * 60_000L
        private const val CONNECT_TIMEOUT_S = 20L
        private const val LOAD_TIMEOUT_S = 60L
        private const val SOLVE_TIMEOUT_S = 15L

        /**
         * The sandbox's V8 can come without locale data, and then every locale call throws "Internal error. Icu
         * error." YouTube's player 6b2fce74 calls `Number.toLocaleString` while it loads, so no ciphered link could
         * be solved: Premium quality and every song only the account may play failed (GitHub #179). Each locale call
         * falls back to its plain form when the real one throws; with locale data present nothing changes.
         */
        internal val LOCALE_GUARD = """
            (function () {
              function guard(proto, name, plain) {
                var real = proto && proto[name];
                if (typeof real !== "function") return;
                proto[name] = function () {
                  try { return real.apply(this, arguments); } catch (e) { return plain.apply(this, arguments); }
                };
              }
              guard(Number.prototype, "toLocaleString", function () { return String(Number(this)); });
              guard(typeof BigInt === "function" ? BigInt.prototype : null, "toLocaleString", function () { return String(this); });
              guard(Array.prototype, "toLocaleString", function () { return this.join(","); });
              guard(String.prototype, "toLocaleUpperCase", function () { return String(this).toUpperCase(); });
              guard(String.prototype, "toLocaleLowerCase", function () { return String(this).toLowerCase(); });
              guard(String.prototype, "localeCompare", function (other) {
                var a = String(this), b = String(other);
                return a < b ? -1 : a > b ? 1 : 0;
              });
              guard(String.prototype, "normalize", function () { return String(this); });
              guard(Date.prototype, "toLocaleString", function () { return this.toISOString(); });
              guard(Date.prototype, "toLocaleDateString", function () { return this.toISOString().slice(0, 10); });
              guard(Date.prototype, "toLocaleTimeString", function () { return this.toISOString().slice(11, 19); });
              if (typeof Intl === "object" && Intl) {
                ["NumberFormat", "DateTimeFormat", "Collator", "PluralRules", "RelativeTimeFormat", "ListFormat", "Segmenter"].forEach(function (k) {
                  var Real = Intl[k];
                  if (typeof Real !== "function") return;
                  try { new Real(); return; } catch (e) {}
                  Intl[k] = function () {
                    return {
                      format: function (v) { return String(v); },
                      formatToParts: function (v) { return [{ type: "literal", value: String(v) }]; },
                      compare: function (a, b) { a = String(a); b = String(b); return a < b ? -1 : a > b ? 1 : 0; },
                      select: function () { return "other"; },
                      segment: function (s) { return [{ segment: String(s), index: 0, input: String(s) }]; },
                      resolvedOptions: function () { return { locale: "en-US" }; },
                    };
                  };
                  Intl[k].supportedLocalesOf = function () { return ["en-US"]; };
                });
              }
            })();
        """.trimIndent()

        /**
         * prismLoad preprocesses a player with EJS and keeps its solvers (what EJS's getFromPrepared does
         * with a preprocessed player), so each solve is just two calls. Results are always strings.
         */
        private val GLUE = """
            var prismSolvers = null;
            function prismLoad(code) {
              try {
                var out = jsc({ type: "player", player: code, requests: [], output_preprocessed: true });
                if (out.type !== "result") return String(out.error).slice(0, 2000);
                var r = { n: null, sig: null };
                Function("_result", out.preprocessed_player)(r);
                if (!r.sig) return "no signature function found";
                prismSolvers = r;
                return "ok";
              } catch (e) {
                return String((e && e.stack) || e).slice(0, 2000);
              }
            }
            function prismSolve(sig, n) {
              try {
                return JSON.stringify({
                  sig: sig == null ? null : prismSolvers.sig(sig),
                  n: n == null || !prismSolvers.n ? n : prismSolvers.n(n),
                });
              } catch (e) {
                return JSON.stringify({ error: String(e).slice(0, 2000) });
              }
            }
            "ready";
        """.trimIndent()
    }
}
