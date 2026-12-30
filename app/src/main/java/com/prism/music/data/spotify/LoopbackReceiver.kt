package com.prism.music.data.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.room.Dao
import androidx.room.Query
import com.prism.music.data.db.PrismDatabase
import com.prism.music.data.imports.HistoryImporter
import com.prism.music.data.imports.ImportKeys
import com.prism.music.data.imports.MatchResult
import com.prism.music.data.imports.MatchStatus
import com.prism.music.data.imports.TrackMatcher
import com.prism.music.data.imports.TrackToMatch
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Where Spotify's authorize page sends the browser back (RFC 8252's loopback redirect): a one-request web server on the
 * phone's own 127.0.0.1, on [port] (0 = one Android picks), open only while a sign-in waits. Nothing outside the phone
 * can reach it. Its answer sends the browser on to [backTo] (prism://spotify, Prism's own intent filter), with a page and
 * a link for browsers that don't follow.
 */
class LoopbackReceiver(
    private val backTo: String,
    private val message: String = "Spotify answered. You can go back to Prism.",
    private val link: String = "Back to Prism",
    port: Int = 0,
) : Closeable {
    private val server = ServerSocket().apply {
        reuseAddress = true // a sign-in started again soon after the last one gets the same port back
        bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 4)
    }
    val port: Int get() = server.localPort

    /**
     * Waits up to [timeoutMs] for the browser's request to /callback and returns its query string (null on time out
     * or when closed). Other requests (a favicon) get a 404 and the wait goes on.
     */
    fun await(timeoutMs: Long): String? {
        val end = System.currentTimeMillis() + timeoutMs
        while (!server.isClosed) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return null
            server.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val socket = try { server.accept() } catch (_: SocketTimeoutException) { return null } catch (_: Exception) { return null }
            val query = runCatching { serve(socket) }.getOrNull()
            if (query != null) return query
        }
        return null
    }

    /** One request: the callback's query, or null for anything else. */
    private fun serve(socket: Socket): String? = socket.use { s ->
        s.soTimeout = 5_000
        val line = s.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine() ?: return null
        val target = requestTarget(line)
        val out = s.getOutputStream()
        if (target == null || !target.path.endsWith("/callback")) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            return null
        }
        val page = """<!doctype html><meta name="viewport" content="width=device-width"><title>Prism</title>
            |<body style="font-family:sans-serif;background:#111;color:#eee;text-align:center;padding:48px 16px">
            |<p>${html(message)}</p><p><a style="color:#9cf" href="$backTo">${html(link)}</a></p></body>""".trimMargin()
        val bytes = page.toByteArray(Charsets.UTF_8)
        out.write(
            ("HTTP/1.1 302 Found\r\nLocation: $backTo\r\nContent-Type: text/html; charset=utf-8\r\n" +
                "Cache-Control: no-store\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray(),
        )
        out.write(bytes)
        out.flush()
        target.query
    }

    override fun close() { runCatching { server.close() } }

    internal data class Target(val path: String, val query: String)

    companion object {
        private fun html(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        /** "GET /callback?code=…&state=… HTTP/1.1" → its path and query (GET only). */
        internal fun requestTarget(line: String): Target? {
            val parts = line.split(" ")
            if (parts.size < 2 || parts[0] != "GET") return null
            val t = parts[1]
            val i = t.indexOf('?')
            return if (i < 0) Target(t, "") else Target(t.substring(0, i), t.substring(i + 1))
        }
    }
}

// ============================================================================ SessionWeb.kt

/**
 * Gets the session's token the way Spotify's web player does, without copying any of Spotify's code: a WebView that is
 * never shown loads `open.spotify.com`; when the page asks for its own token, Prism sends that one request on
 * unchanged (its address, its headers, the session's cookies) with OkHttp, keeps the token from the answer, and gives
 * the page an empty answer. No script is put into Spotify's page and nothing is read out of it. Because the page gets
 * no token it never becomes a player. Every request to a host that isn't Spotify's own is answered empty.
 *
 * Tried on the Galaxy A16, 2026-11-15 (`.claude/release-check/1.8.7.5/spotify-trial.md`): the page asks about 2 s
 * after loading; ten fetches of ten arrived, about 1.4 s each.
 */
class SessionWeb(
    private val context: Context,
    private val http: OkHttpClient,
    private val now: () -> Long = System::currentTimeMillis,
) : SessionFetcher {

    override suspend fun fresh(): SessionFetch = withContext(Dispatchers.Main) {
        val out = CompletableDeferred<SessionFetch>()
        val web = runCatching { make(out) }.getOrElse { return@withContext SessionFetch.Failed("no WebView: ${it.javaClass.simpleName}") }
        try {
            web.loadUrl(PLAYER)
            withTimeoutOrNull(LIMIT_MS) { out.await() } ?: SessionFetch.Failed("the page asked for no token in ${LIMIT_MS / 1000} s")
        } finally {
            web.stopLoading()
            web.destroy()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun make(out: CompletableDeferred<SessionFetch>): WebView {
        val web = WebView(context.applicationContext)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = true
        web.settings.userAgentString = userAgent(web.settings.userAgentString)
        CookieManager.getInstance().setAcceptCookie(true)
        web.webViewClient = object : WebViewClient() {
            // Called on the WebView's own network thread, so the carried request may block here.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (!SessionRules.isSpotify(request.url.host)) return empty()
                if (!SessionRules.isTokenRequest(url)) return null
                if (!out.isCompleted) out.complete(carry(url, request.requestHeaders.orEmpty()))
                return empty()
            }
        }
        return web
    }

    private fun carry(url: String, pageHeaders: Map<String, String>): SessionFetch = runCatching {
        val headers = SessionRules.carried(pageHeaders, CookieManager.getInstance().getCookie(url))
        val req = Request.Builder().url(url).get().apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        http.newCall(req).execute().use { r -> SessionRules.answer(r.code, r.body.string(), now()) }
    }.getOrElse { SessionFetch.Failed(it.javaClass.simpleName) }

    private fun empty() = WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val PLAYER = "https://open.spotify.com/"
        const val SIGN_IN = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
        const val LIMIT_MS = 30_000L

        /** A WebView's user agent without its "; wv" and "Version/x" marks (as the Google and Discord sign-ins do). */
        fun userAgent(webViewAgent: String): String =
            webViewAgent.replace(Regex(";\\s*wv\\)"), ")").replace(Regex("\\s*Version/\\d+(\\.\\d+)*"), "")

        fun userAgent(context: Context): String = userAgent(WebSettings.getDefaultUserAgent(context))

        /**
         * For the sign-in screen's own (visible) WebView, from its `shouldInterceptRequest`: once signed in, Spotify's
         * page asks for a token to become a player. It gets an empty answer there too, so the page on screen can never
         * show up among the listener's Spotify devices or play anything. Null for every other request (let it through:
         * the sign-in page needs its captcha's hosts).
         */
        fun signInPageAnswer(request: WebResourceRequest): WebResourceResponse? =
            if (SessionRules.isTokenRequest(request.url.toString())) {
                WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            } else null

        private val COOKIE_HOSTS = listOf(
            "https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com", "https://spotify.com",
            "https://challenge.spotify.com", "https://api-partner.spotify.com",
        )

        /** True while the WebView's store holds Spotify's session cookie (the sign-in page has finished). */
        fun signedIn(): Boolean = runCatching {
            CookieManager.getInstance().getCookie(PLAYER).orEmpty().split(';').any { it.trim().startsWith("sp_dc=") && it.trim().length > 6 }
        }.getOrDefault(false)

        /**
         * Signs out on this phone: Spotify's cookies (each by name, for its host and for the whole site: the store has
         * no "this site only" clear, and the Google sign-in's cookies live in the same store) and the pages' storage.
         */
        fun signOut() {
            runCatching {
                val cm = CookieManager.getInstance()
                for (host in COOKIE_HOSTS) {
                    val names = cm.getCookie(host).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.distinct()
                    for (name in names) {
                        cm.setCookie(host, "$name=; Max-Age=0; Path=/")
                        cm.setCookie(host, "$name=; Max-Age=0; Path=/; Domain=.spotify.com")
                    }
                }
                cm.flush()
                COOKIE_HOSTS.forEach { android.webkit.WebStorage.getInstance().deleteOrigin(it) }
            }
        }
    }
}

// ============================================================================ SpotifyAuth.kt

/**
 * PKCE (RFC 7636): the phone keeps a random verifier and sends only its SHA-256 (the challenge) to Spotify's authorize
 * page; the code that comes back is worth nothing without the verifier. No client secret is ever on the phone.
 */
object Pkce {
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private val random = SecureRandom()

    /** A verifier of [length] characters (43 to 128, of the unreserved ones RFC 7636 allows). */
    fun verifier(length: Int = 64): String {
        require(length in 43..128)
        return buildString(length) { repeat(length) { append(CHARS[random.nextInt(CHARS.length)]) } }
    }

    /** S256: base64url (no padding) of the verifier's SHA-256. */
    fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    /** A random state for one sign-in (checked when Spotify comes back, so another page can't hand Prism a code). */
    fun state(): String = ByteArray(16).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
}

/** Tokens from Spotify's token endpoint. [expiresAt] is the phone's clock when the access token runs out. */
data class SpotifyTokens(val access: String, val refresh: String?, val expiresAt: Long, val scope: String = "")

/**
 * Spotify's official authorization (Authorization Code with PKCE), for the listener's own developer app ("bring your
 * own key"). The redirect is a loopback address on the phone ([LoopbackReceiver]) on a fixed port: Spotify's rules allow
 * `http://127.0.0.1` without a port, but its dashboard refused that as "not secure" (owner, 2026-11-02) while it takes
 * one with a port, like its own `http://127.0.0.1:8000/callback` example. Custom schemes are refused for new apps.
 */
object SpotifyOAuth {
    const val AUTHORIZE = "https://accounts.spotify.com/authorize"
    const val TOKEN = "https://accounts.spotify.com/api/token"
    const val API = "https://api.spotify.com/v1"

    /** The phone's port the sign-in comes back to (high, unassigned, so another app is very unlikely to hold it). */
    const val PORT = 43827

    /** What the listener registers in the dashboard, exactly. */
    const val REDIRECT_TO_REGISTER = "http://127.0.0.1:$PORT/callback"

    /** The redirect for one sign-in, on the port the phone opened. */
    fun redirectUri(port: Int) = "http://127.0.0.1:$port/callback"

    /**
     * What Prism asks for: recently played (history), top items (taste), your playlists (read), Liked Songs (read, and
     * saving when "Liked Songs both ways" is on). Nothing that controls playback or changes playlists.
     */
    val SCOPES = listOf(
        "user-read-recently-played", "user-top-read", "playlist-read-private", "playlist-read-collaborative",
        "user-library-read", "user-library-modify",
    )

    /** A Client ID as the dashboard shows it: 32 hexadecimal characters. */
    fun validClientId(id: String): Boolean = Regex("[0-9a-fA-F]{32}").matches(id.trim())

    fun authorizeUrl(clientId: String, redirect: String, state: String, challenge: String, scopes: List<String> = SCOPES): String =
        AUTHORIZE + "?" + query(
            "client_id" to clientId.trim(), "response_type" to "code", "redirect_uri" to redirect,
            "code_challenge_method" to "S256", "code_challenge" to challenge, "state" to state,
            "scope" to scopes.joinToString(" "),
        )

    /** The token request's form fields for the code Spotify sent back. */
    fun codeForm(clientId: String, code: String, redirect: String, verifier: String): Map<String, String> = linkedMapOf(
        "grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect, "client_id" to clientId.trim(), "code_verifier" to verifier,
    )

    /** The refresh request's form fields (PKCE: the Client ID, no secret). */
    fun refreshForm(clientId: String, refresh: String): Map<String, String> = linkedMapOf(
        "grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to clientId.trim(),
    )

    /** What came back to the redirect. */
    sealed interface Callback {
        data class Code(val code: String) : Callback
        /** The listener said no, or Spotify refused ([error] as Spotify names it: "access_denied", "invalid_client"…). */
        data class Refused(val error: String) : Callback
        /** Not this sign-in's answer (another state, or none): ignored. */
        data object WrongState : Callback
        data object Invalid : Callback
    }

    /** Reads the redirect's query string ("code=…&state=…"), held to [expectedState]. */
    fun parseCallback(query: String?, expectedState: String): Callback {
        val q = parseQuery(query.orEmpty())
        val state = q["state"]
        // The state is checked first: an error from another page isn't this sign-in's either.
        if (state == null || !constantTimeEquals(state, expectedState)) return Callback.WrongState
        q["error"]?.let { return Callback.Refused(it) }
        val code = q["code"]?.takeIf { it.isNotBlank() } ?: return Callback.Invalid
        return Callback.Code(code)
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The token endpoint's answer. A refresh may come without a new refresh token: then [keepRefresh] stays (Spotify:
     * "keep using the existing one").
     */
    fun parseTokens(body: String, now: Long, keepRefresh: String? = null): SpotifyTokens {
        val o = json.parseToJsonElement(body).jsonObject
        val access = o["access_token"]?.jsonPrimitive?.contentOrNull ?: throw IllegalArgumentException("no access token")
        val expires = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        val refresh = o["refresh_token"]?.jsonPrimitive?.contentOrNull ?: keepRefresh
        // A minute early, so a request never goes out with a token about to run out.
        return SpotifyTokens(access, refresh, now + (expires - 60).coerceAtLeast(30) * 1000, o["scope"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    /** The token endpoint's error ("invalid_grant": the refresh token was taken back or ran out). */
    fun tokenError(body: String): String? = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull()

    fun query(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun parseQuery(q: String): Map<String, String> = q.split("&").filter { it.isNotEmpty() }.associate { part ->
        val i = part.indexOf('=')
        val k = if (i < 0) part else part.substring(0, i)
        val v = if (i < 0) "" else part.substring(i + 1)
        URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
    }

    private fun constantTimeEquals(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}

// ============================================================================ SpotifyCanvas.kt

/*
 * "Spotify's canvas first" (1.8.7.6, plan-spotify-canvas.md): a song's canvas asked of Spotify, with the web-player
 * session's own reads ([SpotifyWeb]: `searchDesktop`, then `canvas`). Read only, Spotify's own addresses only, no client
 * token. This file has no Android in it: what to ask, and what an answer means. Remembering answers and when to ask at
 * all is [com.prism.music.data.canvas.SpotifyCanvasSource].
 */

/** What Spotify says about one song's canvas. */
sealed class SpotifyCanvasAnswer {
    /** A looping video on Spotify's own file host. */
    data class Loop(val url: String) : SpotifyCanvasAnswer()
    /** The song was found surely, and Spotify has no video for it (none, a still picture, or a link off its hosts). */
    object None : SpotifyCanvasAnswer()
    /** The search found nothing Prism's matcher is sure is this song: no canvas is taken from it. */
    object NoSureMatch : SpotifyCanvasAnswer()
}

/**
 * One song → its Spotify track (only a match [TrackMatcher.judge] calls sure) → that track's canvas. [read] is
 * [SpotifyWeb.read]; its errors (refused, 429, no network, signed out) go to the caller as they are.
 */
class SpotifyCanvas(private val read: suspend (op: String, variables: JsonObject) -> JsonObject) {
    suspend fun find(song: Song): SpotifyCanvasAnswer {
        val artist = song.artists.joinToString(", ") { it.name }.ifBlank { song.primaryArtist }
        val hits = SpotifyCanvasParse.hits(read(SEARCH, SpotifyCanvasParse.searchVars("${song.title} ${song.primaryArtist}")))
        val pick = SpotifyCanvasParse.sure(TrackToMatch(song.title, artist, durationMs = song.durationSec * 1000L), hits)
            ?: return SpotifyCanvasAnswer.NoSureMatch
        val c = SpotifyCanvasParse.canvas(read(CANVAS, SpotifyCanvasParse.canvasVars(pick.uri)))
        return if (c != null) SpotifyCanvasAnswer.Loop(c) else SpotifyCanvasAnswer.None
    }

    companion object {
        const val SEARCH = "searchDesktop"
        const val CANVAS = "canvas"
    }
}

object SpotifyCanvasParse {
    /** A track in a search answer. The URI stays in memory; nothing about it is written anywhere. */
    class Hit(val uri: String, val title: String, val artists: List<String>, val durationMs: Long)

    /** `searchDesktop`'s variables as the trial sent them (the web player's own, read 2026-11-16). */
    fun searchVars(term: String, limit: Int = 10): JsonObject = JsonObject(mapOf(
        "searchTerm" to JsonPrimitive(term), "offset" to JsonPrimitive(0), "limit" to JsonPrimitive(limit),
        "numberOfTopResults" to JsonPrimitive(5), "includeAudiobooks" to JsonPrimitive(false),
        "includeArtistHasConcertsField" to JsonPrimitive(false), "includePreReleases" to JsonPrimitive(false),
        "includeLocalConcertsField" to JsonPrimitive(false), "includeAuthors" to JsonPrimitive(false),
    ))

    fun canvasVars(trackUri: String): JsonObject = JsonObject(mapOf("trackUri" to JsonPrimitive(trackUri)))

    private fun JsonElement?.o(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
    private fun JsonElement?.s(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The tracks of a search answer's `data`, best first: `searchV2.tracksV2.items[].item.data`. */
    fun hits(data: JsonObject): List<Hit> {
        val items = data.o("searchV2").o("tracksV2")?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { (it as? JsonObject).o("item").o("data")?.let(::hit) }.distinctBy { it.uri }
    }

    private fun hit(o: JsonObject): Hit? {
        val uri = o.s("uri")?.takeIf { it.startsWith("spotify:track:") } ?: return null
        val name = o.s("name") ?: return null
        val artists = ((o["artists"] as? JsonObject)?.get("items") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject).o("profile").s("name") }
        val ms = ((o.o("duration") ?: o.o("trackDuration"))?.get("totalMilliseconds") as? JsonPrimitive)?.longOrNull ?: 0L
        return Hit(uri, name, artists, ms)
    }

    /** The hit Prism's matcher is sure is [want] (the import direction's rules: title, artist, length), else null. */
    fun sure(want: TrackToMatch, hits: List<Hit>): Hit? {
        if (hits.isEmpty()) return null
        val songs = hits.map { Song(it.uri, it.title, it.artists.map { a -> ArtistRef(a) }, durationSec = (it.durationMs / 1000).toInt()) }
        val r = TrackMatcher.judge(want, songs)
        if (r.status != MatchStatus.SURE) return null
        return r.song?.let { s -> hits.firstOrNull { it.uri == s.id } }
    }

    /**
     * The loop's address in a `canvas` answer's `data` (`trackUnion.canvas` {url, type}), or null: only a video (plan D4:
     * a still picture or anything else is none) on Spotify's own file hosts over https ([isSpotifyFile]).
     */
    fun canvas(data: JsonObject): String? {
        val c = data.o("trackUnion").o("canvas") ?: return null
        val type = c.s("type").orEmpty()
        if (!type.startsWith("VIDEO")) return null
        return c.s("url")?.takeIf(::isSpotifyFile)
    }

    /** https, on a host ending `.scdn.co` or `.spotifycdn.com` (the trial's files were all on `canvaz.scdn.co`). */
    fun isSpotifyFile(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (!u.isHttps || u.username.isNotEmpty() || u.password.isNotEmpty() || u.port != 443) return false
        val h = u.host.lowercase()
        return h.endsWith(".scdn.co") || h.endsWith(".spotifycdn.com")
    }
}

// ============================================================================ SpotifyDao.kt

/**
 * What the Spotify connection asks of the imported plays (1.8.1): no table of its own (live plays are imported plays
 * from "spotify_live"), only the questions that keep a play from being counted twice.
 */
@Dao
interface SpotifyDao {
    /**
     * When a song was played in a data download's history ("spotify"), between two times: by its name, or by its Spotify
     * URI (the extended history names a feature or a compilation's song by the album's artist, so its name can differ).
     */
    @Query("SELECT timestamp FROM imported_plays WHERE origin = 'spotify' AND (songKey = :key OR sourceId = :uri) AND timestamp BETWEEN :from AND :to")
    suspend fun downloadTimes(key: String, uri: String, from: Long, to: Long): List<Long>

    /**
     * Takes away live plays a data download brought later: the same song (by name or Spotify URI) within [slackMs] of the
     * play's time, or of its end (whichever Spotify's two clocks name).
     */
    @Query(
        """DELETE FROM imported_plays WHERE origin = 'spotify_live' AND EXISTS (
               SELECT 1 FROM imported_plays d WHERE d.origin = 'spotify'
               AND (d.songKey = imported_plays.songKey OR d.sourceId = imported_plays.sourceId)
               AND d.timestamp BETWEEN imported_plays.timestamp - :slackMs AND imported_plays.timestamp + imported_plays.playedMs + :slackMs)"""
    )
    suspend fun dropLiveTwins(slackMs: Long): Int

    @Query("SELECT COUNT(*) FROM imported_plays WHERE origin = 'spotify_live'")
    suspend fun livePlays(): Int
}

// ============================================================================ SpotifyLibrary.kt

/**
 * Where "Your playlists" and "Liked Songs" read the listener's library from: Spotify's Web API with their own
 * developer app ([ApiLibrary]), or the sign-in on Spotify's page ([WebLibrary], 1.8.7.5), which can only read.
 * Everything after the reading (matching, the mirror, the likes' plan) is the same for both.
 */
interface SpotifyLibrary {
    /** False for the sign-in: nothing is ever written to Spotify with it. */
    val canWrite: Boolean

    /** True when the songs of a playlist the listener only follows can be read (the sign-in; a developer app gets 403). */
    val readsFollowed: Boolean

    /** True when a snapshot changes whenever the songs do (the Web API); false when it only counts them (the sign-in). */
    val snapshotsTell: Boolean

    /** Every playlist in the library (own, collaborative and followed), up to [maxPages] pages of 50. */
    suspend fun playlists(maxPages: Int): List<SpotifyPlaylist>

    /** One playlist's songs in order; [SpotifyError.Forbidden] when Spotify keeps them to itself. */
    suspend fun playlistItems(id: String, maxPages: Int): List<SpotifyTrack>

    /** What tells that a playlist changed, and its name now; null when it can't be asked. */
    suspend fun playlistSnapshot(id: String): Pair<String, String?>?

    suspend fun savedTracks(max: Int): List<SavedTrack>
}

class ApiLibrary(private val api: SpotifyApi) : SpotifyLibrary {
    override val canWrite = true
    override val readsFollowed = false
    override val snapshotsTell = true

    override suspend fun playlists(maxPages: Int): List<SpotifyPlaylist> {
        val all = ArrayList<SpotifyPlaylist>()
        var page = SpotifyParse.playlists(api.get("/me/playlists", mapOf("limit" to "50")))
        all += page.items
        var pages = 1
        while (pages < maxPages) { val next = page.next ?: break; page = SpotifyParse.playlists(api.next(next)); all += page.items; pages++ }
        return all
    }

    override suspend fun playlistItems(id: String, maxPages: Int): List<SpotifyTrack> {
        val out = ArrayList<SpotifyTrack>()
        var page = SpotifyParse.playlistItems(api.get("/playlists/$id/items", mapOf("limit" to "50", "additional_types" to "track", "fields" to SpotifyPlaylists.ITEM_FIELDS)))
        out += page.items.filterNotNull()
        var pages = 1
        while (pages < maxPages) { val next = page.next ?: break; page = SpotifyParse.playlistItems(api.next(next)); out += page.items.filterNotNull(); pages++ }
        return out
    }

    override suspend fun playlistSnapshot(id: String): Pair<String, String?>? =
        runCatching { SpotifyParse.playlistSnapshot(api.get("/playlists/$id", mapOf("fields" to "snapshot_id,name,description"))) }.getOrNull()

    override suspend fun savedTracks(max: Int): List<SavedTrack> {
        val out = ArrayList<SavedTrack>()
        var page = SpotifyParse.savedTracks(api.get("/me/tracks", mapOf("limit" to "50")))
        out += page.items
        while (out.size < max) { val next = page.next ?: break; page = SpotifyParse.savedTracks(api.next(next)); out += page.items }
        return out
    }
}

/**
 * The library through the sign-in ([SpotifyWeb]: reads only). The web player's answers name no snapshot, so a
 * playlist's snapshot is its number of songs ([snapshotOf]); [SpotifyPlaylists] compares the songs of the ones whose
 * count stayed ([snapshotsTell]).
 */
class WebLibrary(
    private val web: SpotifyWeb,
    /** The playlists that are mirrored (the listener's own, and followed ones they brought in): each gets a look. */
    private val mirrored: (SpotifyPlaylist) -> Boolean,
) : SpotifyLibrary {
    override val canWrite = false
    override val readsFollowed = true
    override val snapshotsTell = false

    /**
     * The library's list names no song count for a playlist (seen on the A16, 2026-11-15), so each of the listener's
     * mirrored playlists is asked for its count with one small read; the others are only named and keep 0.
     */
    override suspend fun playlists(maxPages: Int): List<SpotifyPlaylist> {
        val all = ArrayList<SpotifyPlaylist>()
        var offset = 0
        for (i in 0 until maxPages) {
            val page = SpotifyWebParse.playlists(web.read("libraryV3", libraryVars(PAGE, offset)))
            all += page.items
            offset += PAGE
            if (page.items.isEmpty() || offset >= page.total) break
        }
        // A list that moved between two pages can name a playlist twice: once is enough.
        return all.distinctBy { it.id }.map { p ->
            if (p.total > 0) p.copy(snapshot = snapshotOf(p.total))
            else if (mirrored(p)) {
                val total = SpotifyWebParse.playlistItems(web.read("fetchPlaylist", playlistVars(p.id, 1, 0))).total
                p.copy(total = total, snapshot = snapshotOf(total))
            } else p
        }
    }

    override suspend fun playlistItems(id: String, maxPages: Int): List<SpotifyTrack> {
        val out = ArrayList<SpotifyTrack>()
        var offset = 0
        repeat(maxPages) {
            val page = SpotifyWebParse.playlistItems(web.read("fetchPlaylist", playlistVars(id, PAGE, offset)))
            out += page.items.filterNotNull()
            offset += PAGE
            if (page.items.isEmpty() || offset >= page.total) return out
        }
        return out
    }

    override suspend fun playlistSnapshot(id: String): Pair<String, String?>? = runCatching {
        val data = web.read("fetchPlaylist", playlistVars(id, 1, 0))
        snapshotOf(SpotifyWebParse.playlistItems(data).total) to SpotifyWebParse.playlistName(data).first
    }.getOrElse { if (it is SpotifyError.RateLimited || it is SpotifyError.Revoked) throw it else null }

    override suspend fun savedTracks(max: Int): List<SavedTrack> {
        val out = ArrayList<SavedTrack>()
        var offset = 0
        while (out.size < max) {
            val page = SpotifyWebParse.liked(web.read("fetchLibraryTracks", pageVars(PAGE, offset)))
            out += page.items
            offset += PAGE
            if (page.items.isEmpty() || offset >= page.total) break
        }
        return out
    }

    companion object {
        const val PAGE = 50

        fun snapshotOf(total: Int) = "songs:$total"

        fun pageVars(limit: Int, offset: Int) = JsonObject(mapOf("offset" to JsonPrimitive(offset), "limit" to JsonPrimitive(limit)))

        fun libraryVars(limit: Int, offset: Int) = JsonObject(mapOf(
            "filters" to JsonArray(listOf(JsonPrimitive("Playlists"))),
            "order" to JsonNull,
            "textFilter" to JsonPrimitive(""),
            "features" to JsonArray(listOf("LIKED_SONGS", "YOUR_EPISODES_V2", "PRERELEASES", "EVENTS").map { JsonPrimitive(it) }),
            "limit" to JsonPrimitive(limit), "offset" to JsonPrimitive(offset),
            // Playlists inside folders too, each as itself.
            "flatten" to JsonPrimitive(true),
            "expandedFolders" to JsonArray(emptyList()),
            "folderUri" to JsonNull,
            "includeFoldersWhenFlattening" to JsonPrimitive(false),
        ))

        fun playlistVars(id: String, limit: Int, offset: Int) = JsonObject(mapOf(
            "uri" to JsonPrimitive("spotify:playlist:$id"), "offset" to JsonPrimitive(offset), "limit" to JsonPrimitive(limit),
            "enableWatchFeedEntrypoint" to JsonPrimitive(true),
        ))
    }
}

// ============================================================================ SpotifyLikes.kt

/** A song liked in Prism, as the likes' sync sees it. */
data class PrismLike(val id: String, val title: String, val artist: String, val durationSec: Int, val likedAt: Long) {
    val key: String get() = ImportKeys.songKey(title, artist)
}

/**
 * What the likes' sync has seen of both sides, so each like is carried over once and never back: a like is new on its
 * side when it wasn't seen before (or was liked again since). Likes Prism made itself are marked [LikesPlan.OURS] until
 * they're seen, so they never count as the listener's new ones.
 */
@Serializable
data class LikesState(
    /** Spotify's Liked Songs by URI → when they were liked, as last seen. */
    val seenSpotify: Map<String, Long> = emptyMap(),
    /** Prism's liked songs by id → when they were liked, as last seen. */
    val seenPrism: Map<String, Long> = emptyMap(),
    /** Spotify likes waiting for their YouTube Music match (URI → song key) before they're liked here. */
    val waitingHere: Map<String, String> = emptyMap(),
    /** Prism song id → the Spotify track it is. */
    val links: Map<String, String> = emptyMap(),
    /** Prism likes Spotify's search found nothing sure for. */
    val notOnSpotify: Set<String> = emptySet(),
    val lastRun: Long = 0,
    val likedHere: Int = 0,
    val likedOnSpotify: Int = 0,
)

/**
 * The likes' plan, worked out without Spotify or the database (so it can be tried on its own). It never takes a like
 * away on either side: unliking isn't carried over, and a like the listener took away isn't put back, because it was
 * already seen.
 */
object LikesPlan {
    const val OURS = -1L

    data class Counts(val toLikeHere: Int, val toLikeOnSpotify: Int)

    fun isNew(seen: Long?, at: Long): Boolean = seen == null || (seen != OURS && at > seen)

    /**
     * Before the switch is on: how many songs each side would get, by song (the same song liked on both counts
     * nowhere). Likes kept in Prism from an import ([kept]) aren't sent to Spotify: they came from there.
     */
    fun dryRun(spotify: List<SavedTrack>, prism: List<PrismLike>, kept: Set<String>): Counts {
        val prismKeys = prism.map { it.key }.toSet()
        val spotifyKeys = spotify.map { SpotifyQueue.key(it.track) }.toSet()
        return Counts(
            spotifyKeys.count { it !in prismKeys },
            prism.filter { it.id !in kept }.map { it.key }.distinct().count { it !in spotifyKeys },
        )
    }

    data class Plan(val toLikeHere: List<SpotifyTrack>, val toLikeOnSpotify: List<PrismLike>)

    fun plan(spotify: List<SavedTrack>, prism: List<PrismLike>, state: LikesState, kept: Set<String>): Plan {
        val prismKeys = prism.map { it.key }.toSet()
        val spotifyKeys = spotify.map { SpotifyQueue.key(it.track) }.toSet()
        val spotifyUris = spotify.map { it.track.uri }.toSet()
        val here = spotify.filter { s ->
            isNew(state.seenSpotify[s.track.uri], s.addedAt) && SpotifyQueue.key(s.track) !in prismKeys && s.track.uri !in state.waitingHere
        }.map { it.track }.distinctBy { SpotifyQueue.key(it) }
        val there = prism.filter { p ->
            p.id !in kept && isNew(state.seenPrism[p.id], p.likedAt) && p.key !in spotifyKeys && state.links[p.id] !in spotifyUris
        }.distinctBy { it.key }
        return Plan(here, there)
    }

    /**
     * The state after a run: everything seen on both sides as it is now, Prism's own new likes marked, and the Prism
     * likes not looked up yet ([unprocessed]) left unseen so the next run takes them.
     */
    fun after(
        state: LikesState, spotify: List<SavedTrack>, prism: List<PrismLike>, likedHere: Collection<String>, likedOnSpotify: Collection<String>,
        unprocessed: Set<String>, now: Long,
    ): LikesState {
        val seenS = spotify.associate { it.track.uri to it.addedAt }.toMutableMap()
        likedOnSpotify.forEach { if (it !in seenS) seenS[it] = OURS }
        val seenP = prism.filter { it.id !in unprocessed }.associate { it.id to it.likedAt }.toMutableMap()
        likedHere.forEach { seenP[it] = OURS }
        return state.copy(seenSpotify = seenS, seenPrism = seenP, lastRun = now)
    }

    /** Spotify's search results as songs, for [TrackMatcher.judge] (the URI as the id). */
    fun asSongs(tracks: List<SpotifyTrack>): List<Song> = tracks.map {
        Song(it.uri, it.title, it.artists.map { a -> ArtistRef(a) }, durationSec = (it.durationMs / 1000).toInt(), explicit = it.explicit)
    }
}

/**
 * "Liked Songs both ways" (1.8.1, off unless the listener turns it on after seeing its counts): a song liked in Spotify
 * is liked here once it's matched (on the YouTube Music account too only when Bring your history's "like on the account"
 * is on, as imported likes are), and a song liked here is found on Spotify (sure matches only) and saved to its Liked
 * Songs. [LikesPlan] keeps it from going round in circles.
 */
class SpotifyLikes(
    private val api: SpotifyApi,
    private val db: PrismDatabase,
    private val importer: HistoryImporter,
    private val dir: File,
    /** Likes songs here (HistoryImports.likeImported). */
    private val likeHere: suspend (List<Song>) -> Unit,
    /** Imported likes kept in Prism only (HistoryImports.keptLikes). */
    private val kept: () -> Set<String>,
    private val match: suspend (TrackToMatch) -> MatchResult,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** Where Liked Songs are read from now: the Web API, or the sign-in (1.8.7.5: read only, so one way). */
    private val library: () -> SpotifyLibrary = ApiLibrary(api).let { own -> { own } },
) {
    private val file = File(dir, "likes.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    fun state(): LikesState = runCatching { json.decodeFromString(LikesState.serializer(), file.readText()) }.getOrNull() ?: LikesState()

    private fun save(s: LikesState) {
        dir.mkdirs()
        val tmp = File(dir, "likes.json.tmp")
        tmp.writeText(json.encodeToString(LikesState.serializer(), s))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    fun forget() { file.delete() }

    /** Spotify likes waiting for their match (kept when an import is removed, or they'd never be liked here). */
    fun matchKeys(): Set<String> = state().waitingHere.values.toSet()

    /** Spotify's Liked Songs, page by page (up to [MAX_LIKES]). */
    suspend fun spotifyLikes(): List<SavedTrack> = library().savedTracks(MAX_LIKES)

    suspend fun prismLikes(): List<PrismLike> = db.songs().liked().filter { !it.id.startsWith(Song.LOCAL_PREFIX) && !it.isVideo }
        .map { e -> e.toSong().let { s -> PrismLike(s.id, s.title, s.primaryArtist.ifBlank { e.artistName }, s.durationSec, e.likedAt) } }

    /** The counts shown before turning it on. */
    suspend fun dryRun(): LikesPlan.Counts = LikesPlan.dryRun(spotifyLikes(), prismLikes(), kept())

    /** One run both ways. */
    suspend fun sync(now: Long = System.currentTimeMillis()) = lock.withLock {
        val spotify = spotifyLikes()
        val prism = prismLikes()
        var state = state()
        val plan = LikesPlan.plan(spotify, prism, state, kept())

        // Spotify → here: lined up for matching, liked once matched (some matched now).
        SpotifyQueue.remember(db, plan.toLikeHere)
        val waiting = state.waitingHere + plan.toLikeHere.associate { it.uri to SpotifyQueue.key(it) }
        val pending = SpotifyQueue.pending(db, waiting.values)
        for ((uri, key) in waiting.entries.filter { it.value in pending }.take(AT_ONCE)) {
            val row = db.imports().match(key) ?: continue
            val t = spotify.firstOrNull { it.track.uri == uri }?.track ?: plan.toLikeHere.firstOrNull { it.uri == uri } ?: continue
            runCatching { match(TrackToMatch(t.title, t.artist, t.album, t.durationMs, 0, t.isrc)) }.getOrNull()?.let { importer.applyMatch(row, it) }
            pause(GAP_MS)
        }
        val matched = SpotifyQueue.matched(db, waiting.values)
        val prismIds = prism.map { it.id }.toSet()
        val songs = waiting.mapNotNull { (_, key) -> matched[key] }.distinctBy { it.id }.filter { it.id !in prismIds }
        if (songs.isNotEmpty()) likeHere(songs)
        // Waiting no more: liked, or the listener passed over every candidate.
        val statuses = waiting.values.chunked(500).flatMap { db.imports().matches(it) }.associate { it.songKey to MatchStatus.of(it.status) }
        val stillWaiting = waiting.filter { (_, key) -> key !in matched && statuses[key] != MatchStatus.SKIPPED && statuses[key] != null }
        val links = state.links.toMutableMap()
        waiting.forEach { (uri, key) -> matched[key]?.let { links[it.id] = uri } }

        // Here → Spotify: a few searches a run; sure ones saved.
        val found = ArrayList<String>()
        val searched = HashSet<String>()
        val notFound = state.notOnSpotify.toMutableSet()
        // With the sign-in nothing is written to Spotify: no search, no save. These likes stay unseen, so a later
        // connection with the listener's own developer app takes them.
        val there = if (library().canWrite) plan.toLikeOnSpotify.take(SEARCHES_PER_RUN) else emptyList()
        for (p in there) {
            searched += p.id
            val q = "${ImportKeys.core(p.title)} artist:${ImportKeys.mainArtist(p.artist)}"
            val hits = runCatching { SpotifyParse.searchTracks(api.get("/search", mapOf("q" to q, "type" to "track", "limit" to "5"))) }
                .getOrElse { if (it is SpotifyError.RateLimited || it is SpotifyError.Revoked) throw it else emptyList() }
            val r = TrackMatcher.judge(TrackToMatch(p.title, p.artist, durationMs = p.durationSec * 1000L), LikesPlan.asSongs(hits))
            val uri = r.song?.id?.takeIf { r.status == MatchStatus.SURE }
            if (uri == null) notFound += p.id else { found += uri; links[p.id] = uri }
        }
        for (batch in found.distinct().chunked(SAVE_BATCH)) api.put("/me/library", mapOf("uris" to batch.joinToString(",")))
        val unprocessed = plan.toLikeOnSpotify.map { it.id }.toSet() - searched
        state = LikesPlan.after(state, spotify, prism, songs.map { it.id }, found, unprocessed, now).copy(
            waitingHere = stillWaiting, links = links, notOnSpotify = notFound,
            likedHere = state.likedHere + songs.size, likedOnSpotify = state.likedOnSpotify + found.distinct().size,
        )
        save(state)
        state
    }

    /**
     * The Spotify likes matched since the last run are liked here now, without asking Spotify anything (1.8.7.5:
     * called when the background matching has done some, so a thousand likes don't wait for tomorrow's run).
     * Returns how many were liked.
     */
    suspend fun placeMatched(): Int = lock.withLock {
        val state = state()
        val waiting = state.waitingHere
        if (waiting.isEmpty()) return@withLock 0
        val matched = SpotifyQueue.matched(db, waiting.values)
        val prismIds = prismLikes().map { it.id }.toSet()
        val songs = waiting.mapNotNull { (_, key) -> matched[key] }.distinctBy { it.id }.filter { it.id !in prismIds }
        if (songs.isNotEmpty()) likeHere(songs)
        val statuses = waiting.values.chunked(500).flatMap { db.imports().matches(it) }.associate { it.songKey to MatchStatus.of(it.status) }
        val stillWaiting = waiting.filter { (_, key) -> key !in matched && statuses[key] != MatchStatus.SKIPPED && statuses[key] != null }
        if (songs.isEmpty() && stillWaiting.size == waiting.size) return@withLock 0
        val links = state.links.toMutableMap()
        waiting.forEach { (uri, key) -> matched[key]?.let { links[it.id] = uri } }
        // Marked as Prism's own doing, so they are never sent back to Spotify as new likes.
        save(state.copy(
            waitingHere = stillWaiting, links = links, likedHere = state.likedHere + songs.size,
            seenPrism = state.seenPrism + songs.associate { it.id to LikesPlan.OURS },
        ))
        songs.size
    }

    companion object {
        const val MAX_LIKES = 5_000
        const val SEARCHES_PER_RUN = 60
        const val AT_ONCE = 25
        /** Spotify's most per save (PUT /me/library). */
        const val SAVE_BATCH = 40
        const val GAP_MS = 400L
    }
}

// ============================================================================ SpotifyParse.kt

/** A Spotify track as Prism keeps it: what matching needs (the ISRC above all) and what a list shows. */
@Serializable
data class SpotifyTrack(
    val uri: String,
    val title: String,
    /** Its artists in Spotify's order; the first is the main one. */
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long = 0,
    val isrc: String? = null,
    val explicit: Boolean = false,
    val image: String? = null,
) {
    val artist: String get() = artists.firstOrNull().orEmpty()
}

data class SpotifyProfile(val id: String, val name: String)
data class RecentPlay(val track: SpotifyTrack, val playedAt: Long)
data class SavedTrack(val track: SpotifyTrack, val addedAt: Long)
@Serializable
data class TopArtist(val name: String, val image: String? = null)

@Serializable
data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val ownerId: String,
    val collaborative: Boolean = false,
    val snapshot: String = "",
    val image: String? = null,
    val total: Int = 0,
    val description: String = "",
    /** Its owner as Spotify shows them ("Lofi Girl", "Spotify"); the id when they have no name. */
    val ownerName: String = "",
)

/** One page of a Spotify list and where the next one is (null: the last). */
data class SpotifyPage<T>(val items: List<T>, val next: String?, val total: Int = items.size)

/**
 * Reads the Web API's answers (November 2026 shapes, from the reference's examples). Fields Spotify marked deprecated
 * (popularity, available markets, preview links) aren't read; playlists' items come under "item" since February 2026,
 * "track" read as well for older answers. Episodes and local files in a list are left out: there's nothing to match.
 */
object SpotifyParse {
    private val json = Json { ignoreUnknownKeys = true }

    private fun obj(body: String) = json.parseToJsonElement(body).jsonObject
    private fun JsonObject.str(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    private fun JsonObject.o(k: String) = this[k]?.takeIf { it !is JsonNull } as? JsonObject
    private fun JsonObject.arr(k: String) = (this[k]?.takeIf { it !is JsonNull } as? JsonArray).orEmpty()

    private fun time(s: String?): Long = s?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

    /** The biggest picture is listed first; a mid-sized one is enough for a list. */
    private fun image(images: List<JsonElement>): String? =
        images.mapNotNull { it as? JsonObject }.let { list -> (list.getOrNull(1) ?: list.firstOrNull())?.str("url") }

    fun profile(body: String): SpotifyProfile {
        val o = obj(body)
        val id = o.str("id") ?: throw IllegalArgumentException("no user id")
        return SpotifyProfile(id, o.str("display_name")?.takeIf { it.isNotBlank() } ?: id)
    }

    /** A track object; null for an episode, a local file or a track without a name. */
    fun track(e: JsonElement?): SpotifyTrack? {
        val o = e?.takeIf { it !is JsonNull } as? JsonObject ?: return null
        if (o.str("type") != null && o.str("type") != "track") return null
        if ((o["is_local"]?.jsonPrimitive?.booleanOrNull) == true) return null
        val uri = o.str("uri")?.takeIf { it.startsWith("spotify:track:") } ?: return null
        val title = o.str("name")?.takeIf { it.isNotBlank() } ?: return null
        val artists = o.arr("artists").mapNotNull { (it as? JsonObject)?.str("name") }.filter { it.isNotBlank() }
        val album = o.o("album")
        return SpotifyTrack(
            uri = uri, title = title, artists = artists, album = album?.str("name"),
            durationMs = o["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0,
            isrc = o.o("external_ids")?.str("isrc")?.takeIf { it.isNotBlank() }?.uppercase(),
            explicit = o["explicit"]?.jsonPrimitive?.booleanOrNull ?: false,
            image = album?.let { image(it.arr("images")) },
        )
    }

    fun recentlyPlayed(body: String): List<RecentPlay> = obj(body).arr("items").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val t = track(o["track"]) ?: return@mapNotNull null
        val at = time(o.str("played_at")).takeIf { it > 0 } ?: return@mapNotNull null
        RecentPlay(t, at)
    }

    fun topTracks(body: String): List<SpotifyTrack> = obj(body).arr("items").mapNotNull { track(it) }

    fun topArtists(body: String): List<TopArtist> = obj(body).arr("items").mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val name = o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        TopArtist(name, image(o.arr("images")))
    }

    fun playlists(body: String): SpotifyPage<SpotifyPlaylist> {
        val o = obj(body)
        val list = o.arr("items").mapNotNull { e ->
            val p = e as? JsonObject ?: return@mapNotNull null
            val id = p.str("id") ?: return@mapNotNull null
            val owner = p.o("owner")
            SpotifyPlaylist(
                id = id, name = p.str("name").orEmpty().ifBlank { id }, ownerId = owner?.str("id").orEmpty(),
                ownerName = owner?.str("display_name")?.takeIf { it.isNotBlank() } ?: owner?.str("id").orEmpty(),
                collaborative = p["collaborative"]?.jsonPrimitive?.booleanOrNull ?: false, snapshot = p.str("snapshot_id").orEmpty(),
                image = image(p.arr("images")),
                // "items" holds the count since February 2026 ("tracks" before, deprecated).
                total = (p.o("items") ?: p.o("tracks"))?.get("total")?.jsonPrimitive?.intOrNull ?: 0,
                description = p.str("description").orEmpty(),
            )
        }
        return SpotifyPage(list, o.str("next"), o["total"]?.jsonPrimitive?.intOrNull ?: list.size)
    }

    /** One playlist's snapshot id and name (GET /playlists/{id} with fields=snapshot_id,name). */
    fun playlistSnapshot(body: String): Pair<String, String?> {
        val o = obj(body)
        return (o.str("snapshot_id") ?: throw IllegalArgumentException("no snapshot")) to o.str("name")
    }

    /** A page of a playlist's items: tracks only (null where an item isn't one, so positions still count). */
    fun playlistItems(body: String): SpotifyPage<SpotifyTrack?> {
        val o = obj(body)
        val list = o.arr("items").map { e ->
            val it = e as? JsonObject
            if (it?.get("is_local")?.jsonPrimitive?.booleanOrNull == true) null else track(it?.get("item") ?: it?.get("track"))
        }
        return SpotifyPage(list, o.str("next"), o["total"]?.jsonPrimitive?.intOrNull ?: list.size)
    }

    fun savedTracks(body: String): SpotifyPage<SavedTrack> {
        val o = obj(body)
        val list = o.arr("items").mapNotNull { e ->
            val it = e as? JsonObject ?: return@mapNotNull null
            val t = track(it["track"]) ?: return@mapNotNull null
            SavedTrack(t, time(it.str("added_at")))
        }
        return SpotifyPage(list, o.str("next"), o["total"]?.jsonPrimitive?.intOrNull ?: list.size)
    }

    fun searchTracks(body: String): List<SpotifyTrack> =
        obj(body).o("tracks")?.arr("items")?.mapNotNull { track(it) }.orEmpty()

    /** An error answer's message ({"error":{"status":403,"message":"…"}}), for diagnostics. */
    fun errorMessage(body: String): String? = runCatching {
        val e = obj(body)["error"]
        (e as? JsonObject)?.str("message") ?: (e as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    }.getOrNull()

    /** The quota's own 429 (July 2026: "reason": "QUOTA_EXCEEDED"). */
    fun quotaExceeded(body: String): Boolean = runCatching { obj(body).o("error")?.str("reason") == "QUOTA_EXCEEDED" }.getOrDefault(false)
}
