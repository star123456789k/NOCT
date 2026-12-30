package com.prism.music.data.spotify

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.container
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.ImportMatchEntity
import com.prism.music.data.db.PrismDatabase
import com.prism.music.data.db.SongPlays
import com.prism.music.data.imports.ImportKeys
import com.prism.music.data.imports.MatchStatus
import com.prism.music.data.imports.TasteBoost
import com.prism.music.data.model.Song
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Why a Spotify request didn't work. Each feature turns these into "Spotify isn't answering" or "Reconnect". */
sealed class SpotifyError(message: String) : IOException(message) {
    class NotConnected : SpotifyError("not connected")
    /** The refresh token was refused (the listener removed Prism's access, or the developer app was deleted). */
    class Revoked(why: String) : SpotifyError("access taken back: $why")
    /** Too many requests: not before [retryAfterMs] from now ([quota]: the app's quota for the day, July 2026). */
    class RateLimited(val retryAfterMs: Long, val quota: Boolean) : SpotifyError("rate limited for ${retryAfterMs / 1000} s")
    /**
     * 403: in Development Mode, an account that isn't the app's owner or in its User Management, a lapsed Premium on
     * the developer's side, or a playlist that isn't the listener's.
     */
    class Forbidden(why: String) : SpotifyError("refused: $why")
    class Unavailable(val code: Int, why: String) : SpotifyError("HTTP $code: $why")
}

/**
 * Spotify's Web API for the connected account: the access token added to each request and renewed when it runs out
 * (one refresh at a time), requests spaced at least [GAP_MS] apart, a 429's Retry-After honored by everyone, and a
 * refused refresh marked as taken back. Only accounts.spotify.com and api.spotify.com are ever asked.
 */
class SpotifyApi(
    private val http: OkHttpClient,
    private val store: SpotifyStore,
    private val now: () -> Long = System::currentTimeMillis,
    /** Spaces requests (a test passes a no-op). */
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val tokenLock = Mutex()
    private val paceLock = Mutex()
    @Volatile private var lastAt = 0L
    /** No request before this (a 429 said so). */
    @Volatile var quietUntil = 0L
        private set

    /** The code from the redirect, swapped for tokens (and the account they're for). */
    suspend fun exchange(clientId: String, code: String, redirect: String, verifier: String): SpotifyProfile {
        val t = tokenCall(SpotifyOAuth.codeForm(clientId, code, redirect, verifier), keepRefresh = null)
        store.saveTokens(t)
        val p = SpotifyParse.profile(get("/me"))
        store.userId = p.id
        store.userName = p.name
        return p
    }

    /** A token fit to use: the kept one, or a new one when it's about to run out. */
    private suspend fun accessToken(force: Boolean = false): String = tokenLock.withLock {
        if (store.revoked) throw SpotifyError.Revoked("earlier")
        val t = store.tokens() ?: throw SpotifyError.NotConnected()
        if (!force && t.expiresAt > now()) return t.access
        val refresh = t.refresh ?: run { store.revoked = true; throw SpotifyError.Revoked("no refresh token") }
        val fresh = tokenCall(SpotifyOAuth.refreshForm(store.clientId, refresh), keepRefresh = refresh)
        store.saveTokens(fresh)
        fresh.access
    }

    private suspend fun tokenCall(form: Map<String, String>, keepRefresh: String?): SpotifyTokens = withContext(Dispatchers.IO) {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val req = Request.Builder().url(SpotifyOAuth.TOKEN).post(body).build()
        http.newCall(req).execute().use { r ->
            val text = r.body.string()
            if (r.isSuccessful) return@withContext SpotifyOAuth.parseTokens(text, now(), keepRefresh)
            val error = SpotifyOAuth.tokenError(text)
            if (r.code == 429) throw rateLimited(r.header("Retry-After"), text)
            // invalid_grant: the refresh token (or the code) isn't good any more; invalid_client: the app is gone.
            if (error == "invalid_grant" || error == "invalid_client" || error == "unauthorized_client") {
                if (form["grant_type"] == "refresh_token") store.revoked = true
                throw SpotifyError.Revoked(error)
            }
            throw SpotifyError.Unavailable(r.code, error ?: "token request failed")
        }
    }

    suspend fun get(path: String, query: Map<String, String> = emptyMap()): String = send("GET", path, query)

    /** PUT with the query only (Spotify's library takes its uris there). */
    suspend fun put(path: String, query: Map<String, String>): String = send("PUT", path, query)

    /** A "next" link from a page (already a whole address on api.spotify.com). */
    suspend fun next(url: String): String {
        val u = url.toHttpUrl()
        require(u.host == "api.spotify.com") { "not Spotify's API: ${u.host}" }
        return send("GET", u.encodedPath.removePrefix("/v1"), u.queryParameterNames.associateWith { u.queryParameter(it).orEmpty() })
    }

    private suspend fun send(method: String, path: String, query: Map<String, String>, retried: Boolean = false): String {
        pace()
        val token = accessToken()
        val url = (SpotifyOAuth.API + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").apply {
            if (method == "PUT") put(ByteArray(0).toRequestBody(null))
        }.build()
        val (code, text, retryAfter) = withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { r -> Triple(r.code, r.body.string(), r.header("Retry-After")) }
        }
        return when {
            code in 200..299 -> text
            // The token ran out early (or was renewed elsewhere): once more with a new one.
            code == 401 && !retried -> { accessToken(force = true); send(method, path, query, retried = true) }
            code == 401 -> throw SpotifyError.Revoked("401 after a new token")
            code == 429 -> throw rateLimited(retryAfter, text)
            code == 403 -> throw SpotifyError.Forbidden(SpotifyParse.errorMessage(text) ?: "403")
            else -> throw SpotifyError.Unavailable(code, SpotifyParse.errorMessage(text) ?: "")
        }
    }

    private fun rateLimited(header: String?, body: String): SpotifyError.RateLimited {
        // Retry-After is in seconds; without one, a minute.
        val ms = (header?.trim()?.toLongOrNull() ?: 60L).coerceIn(1, 86_400) * 1000
        quietUntil = maxOf(quietUntil, now() + ms)
        return SpotifyError.RateLimited(ms, SpotifyParse.quotaExceeded(body))
    }

    /** At most one request every [GAP_MS], and none while a 429's wait lasts. */
    private suspend fun pace() = paceLock.withLock {
        val wait = quietUntil - now()
        if (wait > 0) throw SpotifyError.RateLimited(wait, false)
        val gap = lastAt + GAP_MS - now()
        if (gap > 0) pause(gap)
        lastAt = now()
    }

    companion object {
        const val GAP_MS = 350L
    }
}

// ============================================================================ SpotifyQueue.kt

/**
 * Spotify's songs in Bring your history's matching (1.8.1): each one gets its line in import_matches (one per song, shared
 * with the data download's, so a song is matched once whichever way it came), with what Spotify knows that a download
 * doesn't: its exact length and its ISRC, which [com.prism.music.data.imports.TrackMatcher] searches first.
 */
object SpotifyQueue {
    fun key(t: SpotifyTrack) = ImportKeys.songKey(t.title, t.artist)

    /** Lines [tracks] up for matching; songs already there get Spotify's length and ISRC if they hadn't them. */
    suspend fun remember(db: PrismDatabase, tracks: List<SpotifyTrack>) {
        val dao = db.imports()
        tracks.filter { it.artist.isNotBlank() }.distinctBy(::key).chunked(500).forEach { chunk ->
            val known = dao.matches(chunk.map(::key)).associateBy { it.songKey }
            val rows = chunk.mapNotNull { t ->
                val k = key(t)
                val old = known[k]
                if (old == null) {
                    ImportMatchEntity(
                        k, t.title.take(MAX), t.artist.take(MAX), t.album?.take(MAX), durationMs = t.durationMs, sourceId = t.uri,
                        isrc = t.isrc, status = MatchStatus.PENDING.name,
                    )
                } else {
                    val gotIsrc = old.isrc == null && t.isrc != null
                    val gotLength = old.durationMs <= 0 && t.durationMs > 0
                    if (!gotIsrc && !gotLength && old.sourceId != null) return@mapNotNull null
                    old.copy(
                        isrc = old.isrc ?: t.isrc, durationMs = if (gotLength) t.durationMs else old.durationMs, sourceId = old.sourceId ?: t.uri,
                        // Nothing was found by name: with an ISRC now, it's worth another look.
                        status = if (gotIsrc && MatchStatus.of(old.status) == MatchStatus.NONE) MatchStatus.PENDING.name else old.status,
                    )
                }
            }
            if (rows.isNotEmpty()) dao.putMatches(rows)
        }
    }

    /** The YouTube Music songs [keys] were matched to (sure or picked by the listener), by key. */
    suspend fun matched(db: PrismDatabase, keys: Collection<String>): Map<String, Song> {
        val ids = keys.distinct().chunked(500).flatMap { db.imports().matches(it) }
            .filter { MatchStatus.of(it.status).matched && it.matchedId != null }.associate { it.songKey to it.matchedId!! }
        val songs = ids.values.distinct().chunked(500).flatMap { db.songs().getAll(it) }.associateBy { it.id }
        return ids.mapNotNull { (k, id) -> songs[id]?.let { k to it.toSong() } }.toMap()
    }

    /** Of [keys], those not looked up yet. */
    suspend fun pending(db: PrismDatabase, keys: Collection<String>): Set<String> =
        keys.distinct().chunked(500).flatMap { db.imports().matches(it) }.filter { MatchStatus.of(it.status) == MatchStatus.PENDING }.map { it.songKey }.toSet()

    private const val MAX = 300
}

// ============================================================================ SpotifyStore.kt

/**
 * 1.8.7.6: whether Prism is signed in to Spotify with the web-player session now ([SpotifyStore.sessionIn]), for what
 * shows only then ("Spotify's canvas first" in Canvas's sheet, its search line). Kept by the app container from the
 * connection's own file ([watch]), so nothing is built or unsealed for it. Holds a yes or no, nothing about the account.
 */
object SpotifySessionNow {
    private val _on = kotlinx.coroutines.flow.MutableStateFlow(false)
    val on: kotlinx.coroutines.flow.StateFlow<Boolean> = _on
    /** Held here: SharedPreferences keeps its listeners weakly. */
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    @Synchronized
    fun watch(auth: SharedPreferences) {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> _on.value = SpotifyStore.sessionIn(p) }
        listener = l
        auth.registerOnSharedPreferenceChangeListener(l)
        _on.value = SpotifyStore.sessionIn(auth)
    }
}

/** Seals text before it's written to the phone and opens it again ([KeystoreBox]; the tests use a plain one). */
interface TokenBox {
    fun seal(plain: String): String
    /** Null when it can't be opened (the key is gone: Android's backup restored the file onto another phone). */
    fun open(sealed: String): String?
}

/**
 * AES-GCM under a key that lives in the Android Keystore ([ALIAS]): the key never leaves the phone's secure hardware (or
 * its keystore daemon), so the sealed tokens in shared_prefs are useless anywhere else, a copied file included.
 */
class KeystoreBox : TokenBox {
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS, android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build(),
        )
        return gen.generateKey()
    }

    override fun seal(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return java.util.Base64.getEncoder().encodeToString(out)
    }

    override fun open(sealed: String): String? = runCatching {
        val all = java.util.Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, IV)) }
        String(cipher.doFinal(all, IV, all.size - IV), Charsets.UTF_8)
    }.getOrNull()

    /** The key goes with the tokens (Disconnect). */
    fun forget() = runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }

    companion object {
        const val ALIAS = "prism_spotify_tokens"
        private const val IV = 12
    }
}

/**
 * The Spotify connection kept on the phone. Two files:
 * - [AUTH_PREFS] ("spotify_auth"): the tokens, sealed by [box], and the account's id and name. Never in Prism's
 *   backups (Backup's PREFS_PARTS: null), never in Android's.
 * - [PREFS] ("spotify"): the Client ID the listener pasted, the features' switches and their sync state. No secret in
 *   it: a Client ID is public in PKCE. In backups with "Accounts", so a restored phone only needs Reconnect.
 */
class SpotifyStore(private val auth: SharedPreferences, val prefs: SharedPreferences, private val box: TokenBox) {
    var clientId: String
        get() = prefs.getString(CLIENT_ID, "").orEmpty()
        set(v) { prefs.edit().putString(CLIENT_ID, v.trim()).apply() }

    fun tokens(): SpotifyTokens? {
        val access = auth.getString(ACCESS, null)?.let(box::open) ?: return null
        val refresh = auth.getString(REFRESH, null)?.let(box::open)
        return SpotifyTokens(access, refresh, auth.getLong(EXPIRES, 0), auth.getString(SCOPE, "").orEmpty())
    }

    fun saveTokens(t: SpotifyTokens) {
        auth.edit().putString(ACCESS, box.seal(t.access)).apply {
            if (t.refresh != null) putString(REFRESH, box.seal(t.refresh))
        }.putLong(EXPIRES, t.expiresAt).putString(SCOPE, t.scope).putBoolean(REVOKED, false).commit()
    }

    var userId: String?
        get() = auth.getString(USER_ID, null)
        set(v) { auth.edit().putString(USER_ID, v).apply() }
    var userName: String?
        get() = auth.getString(USER_NAME, null)
        set(v) { auth.edit().putString(USER_NAME, v).apply() }

    /** Spotify took the access back (the refresh token was refused): the page offers Reconnect. */
    var revoked: Boolean
        get() = auth.getBoolean(REVOKED, false)
        set(v) { auth.edit().putBoolean(REVOKED, v).apply() }

    val connected: Boolean get() = connectedIn(auth)

    // The web-player sign-in (1.8.7.5). Kept beside the own-key tokens, in the same file that no backup carries.

    /** The listener signed in on Spotify's page and a token came for them. False again after [wipe] or [clearSession]. */
    val sessionOn: Boolean get() = auth.getBoolean(S_ON, false)

    /** Spotify answered for nobody (signed out there, or the password changed): the card offers "Sign in again". */
    var sessionEnded: Boolean
        get() = auth.getBoolean(S_ENDED, false)
        set(v) { auth.edit().putBoolean(S_ENDED, v).apply() }

    fun sessionToken(): SessionToken? {
        val access = auth.getString(S_ACCESS, null)?.let(box::open) ?: return null
        return SessionToken(access, auth.getLong(S_EXPIRES, 0))
    }

    fun saveSession(t: SessionToken) {
        auth.edit().putString(S_ACCESS, box.seal(t.access)).putLong(S_EXPIRES, t.expiresAt)
            .putBoolean(S_ON, true).putBoolean(S_ENDED, false).commit()
    }

    /** The session's token and marks go; the own-key tokens, if any, stay. */
    fun clearSession() { auth.edit().remove(S_ACCESS).remove(S_EXPIRES).remove(S_ON).remove(S_ENDED).commit() }

    /** Only the tokens and the account go (a sign-in that didn't finish): the switches and the Client ID stay. */
    fun clearTokens() { auth.edit().clear().commit() }

    /** Everything about the connection goes; the Client ID only when [clientIdToo]. */
    fun wipe(clientIdToo: Boolean) {
        auth.edit().clear().commit()
        val keep = if (clientIdToo) null else clientId
        prefs.edit().clear().apply { keep?.takeIf { it.isNotBlank() }?.let { putString(CLIENT_ID, it) } }.commit()
        (box as? KeystoreBox)?.forget()
    }

    companion object {
        const val AUTH_PREFS = "spotify_auth"
        const val PREFS = "spotify"
        private const val CLIENT_ID = "client_id"
        private const val ACCESS = "access"
        private const val REFRESH = "refresh"
        private const val EXPIRES = "expires_at"
        private const val SCOPE = "scope"
        private const val USER_ID = "user_id"
        private const val USER_NAME = "user_name"
        private const val REVOKED = "revoked"
        private const val S_ACCESS = "session_access"
        private const val S_EXPIRES = "session_expires_at"
        private const val S_ON = "session_on"
        private const val S_ENDED = "session_ended"

        /** Connected, read from [auth] ([AUTH_PREFS]) alone: nothing is unsealed, no keystore is touched. */
        fun connectedIn(auth: SharedPreferences): Boolean =
            (auth.contains(ACCESS) && !auth.getBoolean(REVOKED, false)) || (auth.getBoolean(S_ON, false) && !auth.getBoolean(S_ENDED, false))

        /**
         * Signed in with the web-player session, and Spotify hasn't ended it, read from [auth] alone (1.8.7.6: what
         * "Spotify's canvas first" needs; the listener's own developer app can't ask for a canvas).
         */
        fun sessionIn(auth: SharedPreferences): Boolean = auth.getBoolean(S_ON, false) && !auth.getBoolean(S_ENDED, false)
    }
}

// ============================================================================ SpotifyTop.kt

/** Spotify's top songs and artists, by its three time ranges, as last read. */
@Serializable
data class TopItems(
    val fetchedAt: Long = 0,
    val tracks: Map<String, List<SpotifyTrack>> = emptyMap(),
    val artists: Map<String, List<TopArtist>> = emptyMap(),
)

/**
 * "Top songs and artists" (1.8.1): Spotify's own measure of what the listener is into, over about four weeks, six months
 * and a year, read when connected and then weekly, and counted by the mixes, radio and Quick picks as if played
 * ([TasteBoost], through [com.prism.music.data.imports.TasteHistory]): the last four weeks weigh most. Replay never
 * counts it (it isn't plays). The songs go through matching like any import; until one is matched it can't be offered.
 */
class SpotifyTop(private val api: SpotifyApi, private val db: PrismDatabase, private val dir: File) {
    private val file = File(dir, "top.json")
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: TopItems? = null

    fun items(): TopItems = cached ?: (runCatching { json.decodeFromString(TopItems.serializer(), file.readText()) }.getOrNull() ?: TopItems()).also { cached = it }

    /** Old enough to read again (a week). */
    fun due(now: Long = System.currentTimeMillis()) = now - items().fetchedAt >= WEEK_MS

    suspend fun refresh(now: Long = System.currentTimeMillis()): TopItems {
        val tracks = LinkedHashMap<String, List<SpotifyTrack>>()
        val artists = LinkedHashMap<String, List<TopArtist>>()
        for (range in RANGES) {
            tracks[range] = SpotifyParse.topTracks(api.get("/me/top/tracks", mapOf("time_range" to range, "limit" to "50")))
            artists[range] = SpotifyParse.topArtists(api.get("/me/top/artists", mapOf("time_range" to range, "limit" to "50")))
        }
        val top = TopItems(now, tracks, artists)
        SpotifyQueue.remember(db, tracks.values.flatten())
        save(top)
        return top
    }

    private fun save(top: TopItems) {
        dir.mkdirs()
        val tmp = File(dir, "top.json.tmp")
        tmp.writeText(json.encodeToString(TopItems.serializer(), top))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        cached = top
    }

    fun forget() { file.delete(); cached = null }

    /** The top songs, whose matches the taste needs (kept when an import is removed). */
    fun matchKeys(): Set<String> = items().tracks.values.flatten().map(SpotifyQueue::key).toSet()

    /** What the mixes learn from, while [on] says so. */
    fun boost(on: () -> Boolean): TasteBoost = object : TasteBoost {
        override suspend fun songs(): List<SongPlays> {
            if (!on()) return emptyList()
            val weights = songWeights(items())
            if (weights.isEmpty()) return emptyList()
            val matched = SpotifyQueue.matched(db, weights.keys)
            return weights.mapNotNull { (key, plays) ->
                val s = matched[key] ?: return@mapNotNull null
                SongPlays(s.id, plays, plays * AVERAGE_PLAY_MS, s.title, s.artistText, s.thumbnail, s.album?.title, s.durationSec, s.artists.firstOrNull()?.id, s.primaryArtist)
            }
        }

        override suspend fun artists(): List<ArtistPlays> {
            if (!on()) return emptyList()
            return artistWeights(items()).map { (a, plays) -> ArtistPlays(a.name, plays, plays * AVERAGE_PLAY_MS, a.image, null) }
        }

        override fun version(): Int = if (on()) (items().fetchedAt / 1000).toInt() else 0
    }

    companion object {
        val RANGES = listOf("short_term", "medium_term", "long_term")
        private val RANGE_WEIGHT = mapOf("short_term" to 3, "medium_term" to 2, "long_term" to 1)
        const val WEEK_MS = 7 * 86_400_000L
        /** What one counted play stands for, so Spotify's top weighs like plays do (by time heard). */
        const val AVERAGE_PLAY_MS = 200_000L

        /** A place in a range's top as plays: the top of the last four weeks as 12, the 50th of the year as 1. */
        fun weight(range: String, rank: Int, of: Int): Int {
            val w = RANGE_WEIGHT[range] ?: 1
            return Math.round(w * 4 * (1.0 - rank.toDouble() / of.coerceAtLeast(1))).toInt().coerceAtLeast(1)
        }

        /** Each song's plays over the three ranges, by song key. */
        fun songWeights(top: TopItems): Map<String, Int> {
            val out = LinkedHashMap<String, Int>()
            top.tracks.forEach { (range, list) -> list.forEachIndexed { i, t -> out.merge(SpotifyQueue.key(t), weight(range, i, list.size), Int::plus) } }
            return out
        }

        fun artistWeights(top: TopItems): List<Pair<TopArtist, Int>> {
            val out = LinkedHashMap<String, Pair<TopArtist, Int>>()
            top.artists.forEach { (range, list) ->
                list.forEachIndexed { i, a ->
                    val k = com.prism.music.data.imports.ImportKeys.norm(a.name)
                    val w = weight(range, i, list.size)
                    out[k] = out[k]?.let { (old, n) -> (old.copy(image = old.image ?: a.image)) to n + w } ?: (a to w)
                }
            }
            return out.values.sortedByDescending { it.second }
        }
    }
}

// ============================================================================ SpotifyWebParse.kt

/**
 * Reads the web player's own answers ([SpotifyWeb.read]'s "data") into the same things [SpotifyParse] makes from the
 * Web API, so everything after reading (matching, mirroring, likes) is shared. Shapes as Meld (GPL-3.0) reads them and
 * as the A16 trial saw them on 2026-11-15 (field names only). These answers carry no ISRC: matching goes by title,
 * artist and length. Episodes, local files and anything without a track address are left out.
 */
object SpotifyWebParse {
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.o(k: String) = this[k]?.takeIf { it !is JsonNull } as? JsonObject
    private fun JsonObject.arr(k: String) = (this[k]?.takeIf { it !is JsonNull } as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull

    fun profile(data: JsonObject): SpotifyProfile {
        val p = data.o("me")?.o("profile") ?: throw IllegalArgumentException("no profile")
        val id = p.str("uri")?.substringAfterLast(':')?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("no user id")
        return SpotifyProfile(id, p.str("name")?.takeIf { it.isNotBlank() } ?: id)
    }

    /** The smallest picture that is at least 300 wide, else the biggest there is. */
    private fun image(sources: List<JsonObject>): String? {
        val sized = sources.filter { it.str("url") != null }
        return (sized.filter { (it.int("width") ?: 0) >= 300 }.minByOrNull { it.int("width") ?: 0 } ?: sized.maxByOrNull { it.int("width") ?: 0 })?.str("url")
    }

    /**
     * A track's "data" ([uri] from its wrapper when the data has none); null when it isn't a playable music track.
     * Liked songs give the length as `duration`, playlists as `trackDuration`.
     */
    fun track(data: JsonObject?, uri: String? = null): SpotifyTrack? {
        data ?: return null
        val address = (data.str("uri") ?: uri)?.takeIf { it.startsWith("spotify:track:") } ?: return null
        val title = data.str("name")?.takeIf { it.isNotBlank() } ?: return null
        val artists = data.o("artists")?.arr("items").orEmpty().mapNotNull { it.o("profile")?.str("name") }.filter { it.isNotBlank() }
        val album = data.o("albumOfTrack")
        val rating = data.o("contentRating")?.str("label")
        return SpotifyTrack(
            uri = address, title = title, artists = artists, album = album?.str("name"),
            durationMs = (data.o("duration") ?: data.o("trackDuration"))?.long("totalMilliseconds") ?: 0,
            isrc = null,
            explicit = rating == "EXPLICIT",
            image = album?.o("coverArt")?.arr("sources")?.let(::image),
        )
    }

    /** `fetchLibraryTracks`: a page of liked songs and how many there are in all. */
    fun liked(data: JsonObject): SpotifyPage<SavedTrack> {
        val t = data.o("me")?.o("library")?.o("tracks") ?: throw IllegalArgumentException("no liked songs")
        val list = t.arr("items").mapNotNull { item ->
            val wrap = item.o("track") ?: return@mapNotNull null
            val track = track(wrap.o("data"), wrap.str("_uri") ?: wrap.str("uri")) ?: return@mapNotNull null
            val at = item.o("addedAt")?.str("isoString")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
            SavedTrack(track, at)
        }
        return SpotifyPage(list, null, t.int("totalCount") ?: list.size)
    }

    /**
     * `libraryV3` filtered to playlists: the listener's own and the ones they follow. "Liked Songs" (a pseudo
     * playlist) and folders are left out. There is no snapshot id here: [SpotifyPlaylist.snapshot] stays empty.
     */
    fun playlists(data: JsonObject): SpotifyPage<SpotifyPlaylist> {
        val lib = data.o("me")?.o("libraryV3") ?: throw IllegalArgumentException("no library")
        val list = lib.arr("items").mapNotNull { item ->
            val wrap = item.o("item") ?: return@mapNotNull null
            val d = wrap.o("data") ?: return@mapNotNull null
            val id = (wrap.str("_uri") ?: d.str("uri"))?.takeIf { it.startsWith("spotify:playlist:") }?.substringAfterLast(':') ?: return@mapNotNull null
            val owner = d.o("ownerV2")?.o("data")
            val ownerId = owner?.str("uri")?.substringAfterLast(':') ?: owner?.str("username").orEmpty()
            SpotifyPlaylist(
                id = id, name = d.str("name").orEmpty().ifBlank { id }, ownerId = ownerId,
                ownerName = owner?.str("name")?.takeIf { it.isNotBlank() } ?: ownerId,
                collaborative = (d["collaborative"] as? JsonPrimitive)?.booleanOrNull ?: false,
                image = d.o("images")?.arr("items")?.firstOrNull()?.arr("sources")?.let(::image),
                total = d.int("count") ?: 0,
                description = d.str("description").orEmpty(),
            )
        }
        return SpotifyPage(list, null, lib.int("totalCount") ?: list.size)
    }

    /** `fetchPlaylist`: a page of one playlist's songs (null where an item isn't a track, so positions still count). */
    fun playlistItems(data: JsonObject): SpotifyPage<SpotifyTrack?> {
        val c = data.o("playlistV2")?.o("content") ?: throw IllegalArgumentException("no playlist")
        val list = c.arr("items").map { item ->
            val v2 = item.o("itemV2")
            if (v2?.str("__typename") == "TrackResponseWrapper" || v2?.str("__typename") == null) track(v2?.o("data"), v2?.str("_uri")) else null
        }
        return SpotifyPage(list, null, c.int("totalCount") ?: list.size)
    }

    /** `fetchPlaylist`'s name and description, for a mirrored playlist that was renamed. */
    fun playlistName(data: JsonObject): Pair<String?, String?> = data.o("playlistV2").let { it?.str("name") to it?.str("description") }
}

// ============================================================================ SpotifyWorker.kt

/**
 * The Spotify connection's background job (1.8.1): every few hours while connected and a feature is on, nothing
 * otherwise ([Spotify.schedule] cancels it). Each feature decides how often it really asks ([Spotify.run]).
 */
class SpotifyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        // Not connected (any more): nothing to do, and no reason to come back.
        if (!c.spotify.connected) { cancel(applicationContext); return Result.success() }
        val unmetered = runCatching {
            !(applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
        }.getOrDefault(false)
        for (f in SpotifyFeature.entries) {
            if (isStopped) break
            c.spotify.run(f, scheduled = true, unmetered = unmetered)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "spotify_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SpotifyWorker>(3, TimeUnit.HOURS).setConstraints(constraints).build(),
            )
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(NAME) }

        fun workName() = NAME
    }
}
