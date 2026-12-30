package com.prism.music.download

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.exoplayer.offline.Download
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.PrismLibrary
import com.prism.music.data.db.PlayEventEntity
import com.prism.music.data.db.toEntity
import com.prism.music.data.friendlyMessage
import com.prism.music.data.innertube.InnerTube
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.local.LocalLossless
import com.prism.music.data.local.LocalLossless.Companion.norm
import com.prism.music.data.local.OwnFiles
import com.prism.music.data.local.PlaySourceRule
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.data.stream.ForgetOnForbidden
import com.prism.music.tr
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Calendar
import java.util.IdentityHashMap
import java.util.TreeSet
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Why a download failed, in words (GitHub #98: "14 downloads failed" said nothing about which, or why). Media3 hands
 * the download manager's listener the exception a download ended on; this turns it into one short line for the list
 * of failed downloads.
 */
object DownloadFailures {
    fun describe(e: Throwable?): String {
        if (e == null) return tr(R.string.it_stopped_without_saying_why)
        val chain = generateSequence(e) { it.cause }.take(10).toList()
        val http = chain.firstNotNullOfOrNull { it as? HttpDataSource.InvalidResponseCodeException }
        val messages = chain.mapNotNull { it.message?.lowercase() }
        return when {
            http != null -> when (http.responseCode) {
                403 -> tr(R.string.youtube_refused_the_download_link_403)
                404, 410 -> tr(R.string.youtube_no_longer_has_this_song, http.responseCode)
                416 -> tr(R.string.the_saved_part_didn_t_match)
                429 -> tr(R.string.youtube_asked_prism_to_slow_down)
                in 500..599 -> tr(R.string.youtube_had_trouble_answering_try_again, http.responseCode)
                else -> tr(R.string.youtube_answered_with_an_error, http.responseCode)
            }
            messages.any { "enospc" in it || "no space left" in it } -> tr(R.string.the_phone_ran_out_of_space)
            chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException } -> tr(R.string.the_phone_was_offline)
            chain.any { it is SocketTimeoutException } -> tr(R.string.the_connection_timed_out)
            chain.any { it is SSLException } -> tr(R.string.couldn_t_connect_securely_public_wi)
            messages.any { "sign in" in it || "login_required" in it || "age" in it && "restrict" in it } ->
                tr(R.string.needs_a_signed_in_account_age)
            messages.any { "unavailable" in it || "not available" in it } -> tr(R.string.this_song_isn_t_available_to)
            chain.any { it is HttpDataSource.HttpDataSourceException } -> tr(R.string.the_connection_dropped_part_way)
            else -> e.friendlyMessage(if (chain.any { it is IOException }) tr(R.string.the_connection_dropped_part_way) else tr(R.string.something_went_wrong))
        }
    }
}

// ============================================================================ DownloadFallback.kt

/**
 * 1.8.7 (#408): when a song download that failed comes down as its music video's sound instead, by playback's own rule
 * for playing it so (PlaybackService: `wontPlayHere`, the same length within [SLACK_SEC]).
 */
internal object DownloadFallback {
    /** Playback's slack between a song's length and its video's (PlaybackService's SOUND_FROM_SLACK_SEC). */
    const val SLACK_SEC = 8

    /**
     * Whether [song]'s download, failed with [error], may come down as its music video's sound: a song (not a video, a
     * file on the phone, a live stream or an episode) YouTube refused (403) through the retries, or that no way gave a
     * link for, and not age-restricted, Premium-only or on a blocked network (the video won't help there). Not when it's
     * coming down that way [already].
     */
    fun mayTry(song: Song, error: Throwable, already: Boolean): Boolean =
        !already && !song.isVideo && !song.isLocal && !song.isLive && !song.isEpisode && !song.isRss &&
            com.prism.music.playback.wontPlayHere(error, refused = ForgetOnForbidden.refusedCode(error) == 403)

    /** The video runs as long as the song (within [SLACK_SEC]), so it's the same recording. */
    fun sameLength(songSec: Long, videoSec: Long): Boolean =
        videoSec > 0 && (songSec <= 0 || kotlin.math.abs(videoSec - songSec) <= SLACK_SEC)
}

// ============================================================================ LosslessSync.kt

/**
 * Lossless sync: lossless files that land on the phone (FLAC, WAV, AIFF — from a PC, a synced
 * folder, anywhere) are looked up on YouTube Music and show up in Downloads as songs, playing
 * from the file. New files are picked up as soon as Android indexes them, and every few hours
 * by [LosslessSyncWorker]. Only runs while lossless playback and the lossless add-on are on.
 * Removing one from Downloads only hides it; the file itself is never touched.
 * Since 1.8.1 (#314) "Use your own song files" adds MP3/AAC/Ogg files to the same sync, with or without lossless
 * playback ([OwnFiles]); a lossless file of the same song still comes first ([PlaySourceRule]).
 */
class LosslessSync(private val context: Context, private val c: AppContainer) {
    /** File uri -> the song it was matched to (JSON). */
    private val links = context.getSharedPreferences("lossless_links", Context.MODE_PRIVATE)
    /** File uri -> when a lookup last found nothing (tried again after a week). */
    private val misses = context.getSharedPreferences("lossless_misses", Context.MODE_PRIVATE)
    /** Song ids removed from Downloads by hand. */
    private val hidden = context.getSharedPreferences("lossless_hidden", Context.MODE_PRIVATE)

    private val _songs = MutableStateFlow<Map<String, Pair<Song, LocalLossless.Track>>>(emptyMap())
    /** Synced lossless songs, by video id, with the file each plays from. */
    val songs: StateFlow<Map<String, Pair<Song, LocalLossless.Track>>> = _songs
    private val _working = MutableStateFlow(false)
    /** True while files are being looked up. */
    val working: StateFlow<Boolean> = _working

    private val mutex = Mutex()
    private var pending: Job? = null

    /** Which files sync looks at now: lossless ones (lossless playback + its file access) and your own lossy ones (#314). */
    private fun kinds(): OwnFiles.Kinds = OwnFiles.kinds(c.settings.current)

    private fun enabled(): Boolean = kinds().any && c.localLossless.hasPermission()

    /**
     * For in-app tests: finds the song for a file instead of YouTube Music (tests have no account and no network), and
     * lets a sync look files up while offline. Null in the app.
     */
    @androidx.annotation.VisibleForTesting
    @Volatile var lookUpForTest: (suspend (LocalLossless.Track) -> Song?)? = null

    /** Syncs now and whenever the setting changes or Android adds or removes audio files. */
    fun start() {
        c.scope.launch {
            c.settings.flow.map { OwnFiles.kinds(it) }.distinctUntilChanged().collect { kinds ->
                // The look every few hours only while it's on: off, it used to wake Prism up for nothing.
                runCatching { if (kinds.any) LosslessSyncWorker.schedule(context) else LosslessSyncWorker.cancel(context) }
                // Your own files turned off go back to the stream at once: this rescan leaves them out of Downloads.
                sync()
            }
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (enabled()) syncSoon()
            }
        }
        runCatching { context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer) }
    }

    /** Copying an album fires a burst of changes: wait for it to settle, then sync once. */
    private fun syncSoon() {
        pending?.cancel()
        pending = c.scope.launch { delay(15_000); sync() }
    }

    /** Rescans the phone for lossless files and adds any new ones to Downloads. */
    suspend fun sync(lookUp: Boolean = true) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!enabled()) {
                c.localLossless.linked = emptyMap()
                _songs.value = emptyMap()
                return@withLock
            }
            val kinds = kinds()
            c.localLossless.scan(lossless = kinds.lossless, lossy = kinds.lossy)
            val tracks = c.localLossless.tracks
            val present = tracks.map { it.key }.toSet()
            // Files that are gone take their song out of Downloads. Only the kinds this scan looked for: your own files'
            // matches are kept while their switch is off, so turning it back on doesn't look them all up again.
            fun scanned(key: String) = if (OwnFiles.isOwnKey(key)) kinds.lossy else kinds.lossless
            links.all.keys.filter { it !in present && scanned(it) }.let { gone ->
                if (gone.isNotEmpty()) links.edit().apply { gone.forEach { remove(it) } }.apply()
            }
            misses.all.keys.filter { it !in present && scanned(it) }.let { gone ->
                if (gone.isNotEmpty()) misses.edit().apply { gone.forEach { remove(it) } }.apply()
            }
            publish(tracks)

            if (!lookUp || (lookUpForTest == null && !online())) return@withLock
            val now = System.currentTimeMillis()
            // Already matched, or found nothing lately (a week for lossless files; your own files, of which a phone may
            // hold thousands, only after [OwnFiles.MISS_RETRY_MS] or once the file changes, whose key then changes too).
            val todo = tracks.filter { t ->
                val key = t.key
                !links.contains(key) && now - misses.getLong(key, 0L) > (if (t.lossy) OwnFiles.MISS_RETRY_MS else 7 * 86_400_000L)
            }.take(MAX_LOOKUPS)
            if (todo.isEmpty()) return@withLock
            _working.value = true
            var found = 0
            try {
                for (t in todo) {
                    val song = runCatching { lookUp(t) }.getOrElse { e ->
                        Log.w("LosslessSync", "lookup failed for ${t.title}", e)
                        null
                    }
                    val key = t.key
                    if (song != null) {
                        links.edit().putString(key, InnerTube.json.encodeToString(Song.serializer(), song)).apply()
                        found++
                        // Shows up in Downloads as it's found, not all at the end.
                        if (found % 5 == 0) publish(tracks)
                    } else {
                        misses.edit().putLong(key, now).apply()
                    }
                    if (lookUpForTest == null) delay(400) // gentle on YouTube Music
                }
            } finally {
                _working.value = false
                publish(tracks)
            }
            Log.i("LosslessSync", "${tracks.count { !it.lossy }} lossless files, ${tracks.count { it.lossy }} of your own; looked up ${todo.size}, matched $found")
            Unit
        }
    }

    private fun publish(tracks: List<LocalLossless.Track>) {
        val byKey = tracks.associateBy { it.key }
        val out = LinkedHashMap<String, Pair<Song, LocalLossless.Track>>()
        for ((key, json) in links.all) {
            val track = byKey[key] ?: continue
            val song = runCatching { InnerTube.json.decodeFromString(Song.serializer(), json as String) }.getOrNull() ?: continue
            // Two files of one song: the lossless one wins over your own lossy one ([PlaySourceRule]); else the first.
            val had = out[song.id]
            if (had == null || PlaySourceRule.choose(listOf(had.second, track)) !== had.second) out[song.id] = song to track
        }
        c.localLossless.linked = out.mapValues { it.value.second.uri }
        _songs.value = out.filterKeys { !hidden.contains(it) }
    }

    /** The YouTube Music song a file is: same title, same artist, about the same length. */
    private suspend fun lookUp(t: LocalLossless.Track): Song? {
        lookUpForTest?.let { return it(t) }
        if (t.lossy) return lookUpOwn(t)
        val title = norm(t.title).ifBlank { return null }
        val artist = norm(t.artist.substringBefore(";").substringBefore(","))
        val results = c.ytm.search("${t.artist} ${t.title}".trim(), SearchFilter.SONGS).items
            .mapNotNull { (it as? SongItem)?.song }.filter { !it.isVideo }
        fun lengthOk(s: Song, slack: Int) = s.durationSec <= 0 || t.durationMs <= 0 || kotlin.math.abs(t.durationMs / 1000 - s.durationSec) <= slack
        fun titleOk(s: Song) = norm(s.title).let { it == title || it.contains(title) || title.contains(it) }
        fun artistOk(s: Song) = artist.isBlank() || s.artists.any { a -> norm(a.name).let { it.isNotBlank() && (it.contains(artist) || artist.contains(it)) } }
        return results.firstOrNull { titleOk(it) && artistOk(it) && lengthOk(it, 4) }
            ?: results.firstOrNull { titleOk(it) && lengthOk(it, 2) && t.durationMs > 0 && it.durationSec > 0 }
    }

    /**
     * The song one of your own files is (#314). Their tags are often worse than lossless files' ("03 - Artist - Title",
     * no artist), and a wrong file playing for a song is worse than the stream, so the match is strict
     * ([OwnFiles.sameSong]): searched by the cleaned-up tags, the same title, a shared artist and both lengths known.
     */
    private suspend fun lookUpOwn(t: LocalLossless.Track): Song? {
        val tags = OwnFiles.clean(t.title, t.artist)
        if (tags.artist.isBlank() || norm(tags.title).isBlank() || t.durationMs <= 0) return null
        val results = c.ytm.search("${tags.artist} ${tags.title}".trim(), SearchFilter.SONGS).items
            .mapNotNull { (it as? SongItem)?.song }
        return pickOwn(t, results)
    }

    fun isSynced(id: String) = _songs.value.containsKey(id)

    /** Takes a song out of Downloads; its file stays where it is. */
    fun hide(ids: Collection<String>) {
        val local = ids.filter { _songs.value.containsKey(it) }
        if (local.isEmpty()) return
        hidden.edit().apply { local.forEach { putBoolean(it, true) } }.apply()
        _songs.value = _songs.value - local.toSet()
    }

    /** Puts a hidden song back in Downloads. True if it has a lossless file to play from. */
    fun unhide(id: String): Boolean {
        if (!hidden.contains(id) || !c.localLossless.linked.containsKey(id)) return false
        hidden.edit().remove(id).apply()
        c.scope.launch { sync(lookUp = false) }
        return true
    }

    private fun online(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        /** Lookups per sync; a big library fills in over a few runs. */
        private const val MAX_LOOKUPS = 300

        /** Of a search's songs, the one your file [t] is, strictly ([OwnFiles.sameSong]); videos never. */
        fun pickOwn(t: LocalLossless.Track, results: List<Song>): Song? =
            results.firstOrNull { !it.isVideo && OwnFiles.sameSong(t.title, t.artist, t.durationMs, it) }
    }
}

/** Looks for new lossless files every few hours, even when Prism hasn't been opened. */
class LosslessSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.container.losslessSync.sync()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<LosslessSyncWorker>(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("lossless_sync", ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork("lossless_sync")
        }
    }
}

// ============================================================================ PlaylistDownloads.kt

/**
 * Downloading a whole list: which of its songs count (#221) and what keeping it downloaded still has to fetch (#298).
 * Pure, so what decides a playlist's downloads can be tested without a phone.
 */
object PlaylistDownloads {
    /** [id] was marked to skip, itself or (for a video row) the song it comes down as. */
    fun isSkipped(id: String, skipped: Set<String>, standIns: Map<String, String>): Boolean =
        id in skipped || standIns[id]?.let { it in skipped } == true

    /** The songs a list's download means: all but the skipped. */
    fun wanted(songs: List<Song>, skipped: Set<String>, standIns: Map<String, String>): List<Song> =
        if (skipped.isEmpty()) songs else songs.filterNot { isSkipped(it.id, skipped, standIns) }

    /** A list counts as downloaded when every song it wants is here; one with nothing it wants doesn't. */
    fun allDownloaded(songs: List<Song>, skipped: Set<String>, standIns: Map<String, String>, done: (String) -> Boolean): Boolean {
        val want = wanted(songs, skipped, standIns)
        return want.isNotEmpty() && want.all { done(it.id) }
    }

    /**
     * What keeping a list downloaded still has to fetch: its wanted songs with no download of any kind yet. One that
     * failed before is left for Failed downloads ([failed] and failed entries in [known]), so a song YouTube won't serve
     * isn't asked for again each time the list is looked at. Nor is one the listener [deleted] while the list was kept.
     */
    fun toFetch(
        songs: List<Song>, skipped: Set<String>, standIns: Map<String, String>, known: Set<String>, failed: Set<String>,
        deleted: Set<String> = emptySet(),
    ): List<Song> = wanted(songs, skipped, standIns).filter { s ->
        val kept = standIns[s.id] ?: s.id
        !s.isLocal && !s.isRss && !s.isLive && s.id !in known && kept !in known && s.id !in failed && kept !in failed &&
            s.id !in deleted && kept !in deleted
    }

    /** A list's record of what was deleted, once all of the list has been read: what's left the list needn't stay in it. */
    fun stillDeleted(deleted: Set<String>, songs: List<Song>, standIns: Map<String, String>): Set<String> {
        val on = songs.flatMapTo(HashSet()) { listOfNotNull(it.id, standIns[it.id]) }
        return deleted.filterTo(HashSet()) { it in on }
    }

    /** May a kept list be read and fetched now: online, and on Wi-Fi if downloads wait for that. */
    fun mayFetch(online: Boolean, metered: Boolean, wifiOnly: Boolean) = online && (!metered || !wifiOnly)

    /** How a playlist is remembered, whichever way it was opened ("VLPL…" or "PL…"). */
    fun keepKey(id: String) = id.removePrefix("VL")

    /** L3 (1.8.8.5, #608): the kept list a song was just added to ([playlistId], either spelling), or null. */
    fun keptFor(playlistId: String, kept: Set<String>): String? = keepKey(playlistId).takeIf { it in kept }

    /** Whether a playlist can be kept: a mix is different every time it's opened. */
    fun canKeep(id: String) = !PrismLibrary.isMix(id) && keepKey(id) != "LM"

    /** A YouTube playlist is read again at most this often by itself, since each read is a request. */
    const val READ_GAP_MS = 60 * 60_000L

    fun readDue(lastRead: Long, now: Long) = now - lastRead >= READ_GAP_MS || lastRead > now
}

/**
 * Songs marked to skip when a whole list downloads (#221), by song id, wherever they're listed: the same song stays
 * skipped in another playlist, and Failed downloads has no playlist to name. A song downloaded by itself still downloads.
 */
class DownloadSkips(context: Context) {
    private val prefs = context.getSharedPreferences("download_skips", Context.MODE_PRIVATE)
    private val _ids = MutableStateFlow<Set<String>>(prefs.all.keys.toSet())
    val ids: StateFlow<Set<String>> = _ids

    fun set(id: String, skip: Boolean) {
        if (skip) prefs.edit().putBoolean(id, true).apply() else prefs.edit().remove(id).apply()
        _ids.value = if (skip) _ids.value + id else _ids.value - id
    }
}

/**
 * Playlists kept downloaded (#298, idea and first version by stuntsnakee in PR #304): new songs in a chosen playlist come
 * down by themselves. Following the Wi-Fi-only setting, this doesn't even read the playlist while it would have to wait.
 * Skipped songs ([DownloadSkips]) and failed ones are left alone. Nothing is ever deleted here: a song taken out of the
 * playlist keeps its download. And a download the listener deleted stays deleted: each kept list has a short record of
 * those, in the same prefs as its reads (so it's in backups with Downloads), until the song leaves the list, is
 * downloaded again, or the list stops being kept.
 */
class KeptPlaylists(private val c: AppContainer) {
    private val reads by lazy { c.app.getSharedPreferences("kept_playlists", Context.MODE_PRIVATE) }
    private val deletedLock = Any()
    /** Goes up as every download is deleted: a read that started before that doesn't bring any of them back. */
    @Volatile private var stops = 0

    private fun kept() = c.settings.current.behavior.keptPlaylists

    private fun mayFetch() = PlaylistDownloads.mayFetch(c.network.isOnline(), c.network.metered.value, c.settings.current.downloadWifiOnly)

    /** Keeps [id] from now on, starting with what it has now (or stops, leaving its downloads as they are). */
    fun set(id: String, keep: Boolean) {
        val key = PlaylistDownloads.keepKey(id)
        c.settings.setKeptPlaylist(key, keep)
        // Asked to keep it: all of it, what was deleted before included.
        synchronized(deletedLock) { reads.edit().remove(DELETED + key).apply() }
        if (keep) c.scope.launch(Dispatchers.IO) { runCatching { sync(key, now = true) } }
    }

    /** Every download deleted: nothing stays kept, or the next look at each list would fetch all of it again. */
    fun stopAll() {
        stops++
        val lists = kept()
        lists.forEach { c.settings.setKeptPlaylist(it, false) }
        if (lists.isEmpty()) return
        synchronized(deletedLock) {
            val e = reads.edit()
            reads.all.keys.filter { it.startsWith(DELETED) }.forEach(e::remove)
            e.apply()
        }
    }

    /** The listener deleted these downloads: the lists kept now leave them out from here on. */
    fun noteDeleted(ids: Set<String>) {
        val lists = kept()
        if (lists.isEmpty() || ids.isEmpty()) return
        val standIns = c.downloadStandIns.value
        synchronized(deletedLock) {
            val e = reads.edit()
            for (id in lists) {
                // One of Prism's own says what's on it. A YouTube one isn't asked here: its next read drops what isn't.
                val mine = id.startsWith(PrismLibrary.PREFIX)
                if (mine && c.prismLibrary.list(id)?.songs?.any { it.id in ids || standIns[it.id] in ids } != true) continue
                e.putStringSet(DELETED + id, deleted(id) + ids)
            }
            e.apply()
        }
    }

    /** Downloaded again: wanted after all, on every list. */
    fun forgive(ids: Set<String>) {
        if (kept().isEmpty()) return
        synchronized(deletedLock) {
            val e = reads.edit()
            for (key in reads.all.keys) {
                if (!key.startsWith(DELETED)) continue
                val had = reads.getStringSet(key, null).orEmpty()
                if (had.any { it in ids }) e.putStringSet(key, had - ids)
            }
            e.apply()
        }
    }

    private fun deleted(id: String): Set<String> = reads.getStringSet(DELETED + id, null).orEmpty()

    /** While any playlist is kept: each time downloads may run again, and when a song goes into one of Prism's own. */
    suspend fun watch(): Unit = coroutineScope {
        // Not with Prism's own start, nor before the first song has come in.
        delay(START_WAIT_MS)
        launch {
            combine(c.network.online, c.network.metered, c.settings.flow.map { it.downloadWifiOnly }.distinctUntilChanged()) { on, metered, wifiOnly ->
                PlaylistDownloads.mayFetch(on, metered, wifiOnly)
            }.distinctUntilChanged().collectLatest { may -> if (may) { c.quietNetwork(); syncAll() } }
        }
        launch {
            c.prismLibrary.lists.drop(1).collectLatest {
                delay(2_000)
                if (mayFetch()) kept().filter { it.startsWith(PrismLibrary.PREFIX) }.forEach { id -> runCatching { sync(id) } }
            }
        }
    }

    /** Every kept playlist, those on YouTube only when they haven't been read lately. */
    suspend fun syncAll() = withContext(Dispatchers.IO) {
        if (!mayFetch()) return@withContext
        val since = stops
        for (id in kept()) {
            try { sync(id, since = since) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Next time. */ }
        }
    }

    /**
     * L3 (1.8.8.5, #608): songs just added in Prism to [playlistId]: when it's kept downloaded they come down now, not at
     * its next read (an hour away at the least). Prism's own lists are already watched ([watch]).
     */
    fun added(playlistId: String, songs: List<Song>) {
        val key = PlaylistDownloads.keptFor(playlistId, kept()) ?: return
        if (!mayFetch() || songs.isEmpty()) return
        runCatching { fetch(key, songs) }
    }

    /** The songs an open page has loaded already: no request for the playlist, just what's on it. */
    fun fromPage(id: String, songs: List<Song>) {
        val key = PlaylistDownloads.keepKey(id)
        if (key !in kept() || !mayFetch()) return
        fetch(key, songs)
    }

    private suspend fun sync(id: String, now: Boolean = false, since: Int = stops) {
        if (!mayFetch()) return
        var whole = true
        val songs = if (id.startsWith(PrismLibrary.PREFIX)) {
            // One of Prism's own, deleted: nothing left to keep.
            val list = c.prismLibrary.list(id)
            if (list == null) set(id, false)
            list?.songs.orEmpty()
        } else {
            val time = System.currentTimeMillis()
            if (!now && !PlaylistDownloads.readDue(reads.getLong(id, 0L), time)) return
            reads.edit().putLong(id, time).apply()
            c.ytm.playlistAll(id, notAll = { whole = false }).songs
        }
        if (since != stops) return
        if (whole && songs.isNotEmpty()) synchronized(deletedLock) {
            val had = deleted(id)
            val left = PlaylistDownloads.stillDeleted(had, songs, c.downloadStandIns.value)
            if (left.size != had.size) reads.edit().putStringSet(DELETED + id, left).apply()
        }
        fetch(id, songs)
    }

    private fun fetch(id: String, songs: List<Song>) {
        val d = c.downloads
        // What the download list says, not what's been loaded of it yet: a finished song added again would be fetched again.
        val known = d.knownIds() ?: return
        val deleted = synchronized(deletedLock) { deleted(id) }
        PlaylistDownloads.toFetch(songs, c.downloadSkips.ids.value, c.downloadStandIns.value, known, d.failures.value.keys, deleted).forEach(d::download)
    }

    private companion object {
        const val START_WAIT_MS = 20_000L
        /** Before a list's key in the prefs: the ids deleted from it. */
        const val DELETED = "deleted:"
    }
}

// ============================================================================ SmartCacheEvictor.kt

/**
 * The song cache's half of Smart Downloads: songs you've streamed stay on the phone in whatever of Smart Downloads'
 * space its picks don't use ([maxBytes], asked afresh each time, so it follows the setting and the picks without a
 * restart). When it's full, the songs least likely to come back go first: the longest unplayed, with liked songs
 * ([favoured]) held as if played [FAVOURED_BONUS_MS] later than they were.
 */
@OptIn(UnstableApi::class)
class SmartCacheEvictor(
    private val maxBytes: () -> Long,
    private val favoured: (String) -> Boolean,
    /** All of Smart Downloads' space; below 1 GB (256 and 512 MB, 1.8.3 D42) the floor shrinks with it. */
    private val totalBytes: () -> Long = { Long.MAX_VALUE },
    /**
     * #535: a room the cache never goes past whatever the space says, from what it holds now (a TV box's
     * [com.prism.music.data.TvCacheRoom.songCache]); none on a phone.
     */
    private val roomCap: (usedBytes: Long) -> Long = { Long.MAX_VALUE },
) : CacheEvictor {
    /** Each span's eviction rank, fixed when it's added (the set's order mustn't change under it). */
    private val rank = IdentityHashMap<CacheSpan, Long>()
    private val spans = TreeSet<CacheSpan> { a, b ->
        val d = (rank[a] ?: a.lastTouchTimestamp).compareTo(rank[b] ?: b.lastTouchTimestamp)
        if (d != 0) d else a.compareTo(b)
    }
    private var size = 0L

    override fun requiresCacheSpanTouches() = true

    override fun onCacheInitialized() {}

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evict(cache, length)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        rank[span] = span.lastTouchTimestamp + if (favoured(span.key)) FAVOURED_BONUS_MS else 0L
        spans.add(span)
        size += span.length
        evict(cache, 0)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        if (spans.remove(span)) size -= span.length
        rank.remove(span)
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        onSpanAdded(cache, newSpan)
    }

    /** Brings the cache within its space now (after the setting shrank, or the picks grew). */
    fun trim(cache: Cache) = synchronized(cache) { evict(cache, 0) }

    private fun evict(cache: Cache, required: Long) {
        val max = minOf(limit(maxBytes(), totalBytes()), roomCap(size))
        while (size + required > max && spans.isNotEmpty()) {
            val first = spans.first()
            cache.removeSpan(first)
            // removeSpan reports back through onSpanRemoved; if it didn't, don't spin on the same span.
            if (spans.contains(first)) { spans.remove(first); rank.remove(first); size -= first.length }
        }
    }

    companion object {
        /** However full Smart Downloads' picks are, songs being played always have this much room. */
        const val MIN_BYTES = 256L * 1024 * 1024
        /** Liked songs are kept as if they'd been played this much more recently. */
        const val FAVOURED_BONUS_MS = 30L * 86_400_000

        /**
         * The cache's room: what the picks leave, never under [MIN_BYTES], or under the picks' unused share
         * (a quarter) of a space smaller than 1 GB, so picks and cache together keep within a 256 or 512 MB choice.
         */
        fun limit(left: Long, total: Long): Long =
            left.coerceAtLeast(minOf(MIN_BYTES, (total * (1 - SmartDownloadWorker.PICK_SHARE)).toLong()))
    }
}

// ============================================================================ SmartDownloads.kt

/**
 * Predicts how likely you are to play a song soon, from your own listening:
 * a small logistic model over recency-weighted plays, how often you finish
 * it (vs skip), whether you liked it, how much you play the artist, whether
 * you tend to play it at this time of day, and — for recommendations — how
 * strongly the songs it was recommended from are favourites.
 * Everything runs on the phone; nothing about your listening leaves it.
 */
class PlayLikelihood(events: List<PlayEventEntity>, songs: Map<String, Song>, private val liked: Set<String>, now: Long = System.currentTimeMillis()) {
    private class Stats(var decayed: Double = 0.0, var completionSum: Double = 0.0, var n: Int = 0, var last: Long = 0, var atThisHour: Int = 0)

    private val bySong = HashMap<String, Stats>()
    private val artistWeight = HashMap<String, Double>()
    private val maxArtist: Double
    private val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    init {
        val cal = Calendar.getInstance()
        for (e in events) {
            val ageDays = (now - e.timestamp) / 86_400_000.0
            val dur = (songs[e.songId]?.durationSec ?: 0) * 1000.0
            val completion = if (dur > 0) (e.playedMs / dur).coerceIn(0.0, 1.0) else 0.7
            // A play only counts as much as it was listened to: a skip barely counts at all.
            val w = exp(-ageDays / 14.0) * ((completion - 0.15) / 0.55).coerceIn(0.05, 1.0)
            val st = bySong.getOrPut(e.songId) { Stats() }
            st.decayed += w
            st.completionSum += completion
            st.n++
            if (e.timestamp > st.last) st.last = e.timestamp
            cal.timeInMillis = e.timestamp
            val h = cal.get(Calendar.HOUR_OF_DAY)
            if (kotlin.math.abs(h - hour).let { minOf(it, 24 - it) } <= 2) st.atThisHour++
            songs[e.songId]?.primaryArtist?.takeIf { it.isNotBlank() }?.let { artistWeight.merge(it.lowercase(), w, Double::plus) }
        }
        maxArtist = artistWeight.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    }

    /** How much the songs you play most are by this artist, 0..1. */
    fun artistAffinity(song: Song) = (artistWeight[song.primaryArtist.lowercase()] ?: 0.0) / maxArtist

    /** Probability-like score in 0..1. [recommendedFrom] is the seed song's score, for radio picks. */
    fun score(song: Song, recommendedFrom: Double = 0.0, rank: Int = 0): Double {
        val st = bySong[song.id]
        var z = -2.6
        if (st != null) {
            z += 1.5 * ln(1 + st.decayed)
            z += 2.2 * ((st.completionSum / st.n) - 0.55) // finishing it vs skipping it
            z += 0.6 * (st.atThisHour.toDouble() / st.n)
            val idleDays = (System.currentTimeMillis() - st.last) / 86_400_000.0
            if (idleDays > 60) z -= 0.8
        }
        if (song.id in liked) z += 1.1
        z += 1.7 * artistAffinity(song)
        if (recommendedFrom > 0) z += 1.4 * recommendedFrom * (1.0 - (rank / 60.0).coerceAtMost(0.8))
        return 1 / (1 + exp(-z))
    }
}

/**
 * Smart downloads, like YouTube Music's: songs you're most likely to play are
 * kept offline, ranked by [PlayLikelihood]. It fills its share of the space you allow
 * gradually — a slice each run (twice a day, on Wi-Fi unless mobile data is allowed),
 * never all at once — and slowly rotates out songs you've moved on from. The rest of
 * the space holds the songs you stream ([SmartCacheEvictor]).
 */
class SmartDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        val s = c.settings.current
        if (!s.smartDownloads) return Result.success()
        val quality = s.audioQuality
        val now = System.currentTimeMillis()
        val downloads = c.downloads.downloads.value

        // Plays the listener left out of their taste don't count.
        val events = c.db.plays().tasteEventsSince(now - 120L * 86_400_000)
        val songIds = events.map { it.songId }.distinct()
        val known = songIds.chunked(500).flatMap { c.db.songs().getAll(it) }.associate { it.id to it.toSong() }.toMutableMap()
        val liked = c.db.songs().liked().map { it.toSong() }
        liked.forEach { known.putIfAbsent(it.id, it) }
        val model = PlayLikelihood(events, known, liked.map { it.id }.toSet(), now)

        // Candidates: what you play and like, plus recommendations seeded from your strongest favourites.
        val scored = HashMap<String, Pair<Song, Double>>()
        fun consider(song: Song, score: Double) {
            if (song.durationSec > 1200 || song.isVideo || song.isLocal || c.library.isDisliked(song.id) || c.exclusions.blocks(song)) return
            val prev = scored[song.id]
            if (prev == null || prev.second < score) scored[song.id] = song to score
        }
        known.values.forEach { consider(it, model.score(it)) }
        val seeds = scored.values.sortedByDescending { it.second }.take(12)
        for ((seed, seedScore) in seeds) {
            if (isStopped) break
            runCatching { c.ytm.next(seed.id, "RDAMVM${seed.id}") }.getOrNull()?.songs?.forEachIndexed { i, r ->
                consider(r, model.score(r, recommendedFrom = seedScore, rank = i))
            }
        }
        val ranked = scored.values.sortedByDescending { it.second }

        // The full target set for the space allowed (never more than what's free, less 1 GB).
        val sizeOf = { song: Song -> downloads[song.id]?.takeIf { it.state == Download.STATE_COMPLETED }?.bytes ?: estimatedSongBytes(song.durationSec, quality) }
        val free = applicationContext.filesDir.usableSpace - 1_073_741_824L
        val smartIds = c.db.songs().smartDownloads().map { it.id }.toSet()
        val smartBytes = smartIds.sumOf { downloads[it]?.bytes ?: 0L }
        // Picks get up to three quarters of Smart Downloads' space; the songs you stream (the song cache) have the rest.
        val budget = minOf((s.offlineGb * PICK_SHARE * 1_073_741_824.0).toLong(), free + smartBytes).coerceAtLeast(0)
        val target = LinkedHashMap<String, Pair<Song, Double>>()
        var total = 0L
        for ((song, score) in ranked) {
            val size = sizeOf(song)
            if (total + size > budget) continue
            target[song.id] = song to score
            total += size
        }

        // A run adds at most a slice — about an eighth of the space (150 MB – 1.5 GB), best first —
        // and only every ~10 hours (or right after the setting changes), so it fills over days.
        val prefs = applicationContext.getSharedPreferences("smart_downloads", Context.MODE_PRIVATE)
        val canAdd = inputData.getBoolean(KEY_FORCE, false) || now - prefs.getLong("last_added", 0) > 10 * 3_600_000L
        val slice = if (!canAdd) 0L else (budget / 8).coerceIn(150L * 1_048_576, 1_536L * 1_048_576)
        val have = { id: String -> downloads[id]?.state.let { it == Download.STATE_COMPLETED || it == Download.STATE_DOWNLOADING } }
        val toAdd = ArrayList<Song>()
        var added = 0L
        for ((song, _) in target.values) {
            if (have(song.id) || added >= slice) continue
            toAdd += song
            added += sizeOf(song)
        }

        // Queued smart downloads that didn't make this slice are cancelled (they'll come back
        // in a later run if they still rank); finished ones that fell out of the target rotate
        // out a few at a time.
        val addIds = toAdd.map { it.id }.toSet()
        var removed = 0
        var rotated = 0
        smartIds.forEach { id ->
            val st = downloads[id]?.state
            when {
                c.library.isDisliked(id) -> { c.downloads.remove(id, byListener = false); removed++ }
                st == Download.STATE_QUEUED && id !in addIds && canAdd -> { c.downloads.remove(id, byListener = false); removed++ }
                st == Download.STATE_QUEUED && id !in target -> { c.downloads.remove(id, byListener = false); removed++ }
                st == Download.STATE_COMPLETED && id !in target && rotated < 25 -> { c.downloads.remove(id, byListener = false); rotated++ }
            }
        }
        toAdd.forEach { song ->
            c.db.songs().upsert(song.toEntity(c.db.songs().get(song.id)).copy(smartDownload = true))
            c.downloads.download(song)
        }
        if (toAdd.isNotEmpty()) prefs.edit().putLong("last_added", now).apply()
        c.downloads.refreshSmartIds()
        Log.i("SmartDownloads", "target ${target.size} songs (${total / 1_048_576} MB of ${budget / 1_048_576} MB); adding ${toAdd.size} (${added / 1_048_576} MB), cancelled $removed, rotated out $rotated")
        return Result.success()
    }

    companion object {
        /** The share of Smart Downloads' space its picks may fill; the song cache keeps the rest. */
        const val PICK_SHARE = 0.75

        /** Wi-Fi only, unless Smart Downloads may use mobile data. */
        private fun constraints(cellular: Boolean) = Constraints.Builder()
            .setRequiredNetworkType(if (cellular) NetworkType.CONNECTED else NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()

        /** [cellular]: whether it may run on mobile data (the setting, unless it's just been changed). */
        fun schedule(context: Context, enabled: Boolean, cellular: Boolean = context.container.settings.current.smartDownloadsCellular) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork("smart_downloads")
                return
            }
            val req = PeriodicWorkRequestBuilder<SmartDownloadWorker>(12, TimeUnit.HOURS).setConstraints(constraints(cellular)).build()
            wm.enqueueUniquePeriodicWork("smart_downloads", ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        private const val KEY_FORCE = "force"

        /** [force] lets this run add a slice even if one was added recently (e.g. the size setting changed). */
        fun runNow(context: Context, force: Boolean = true, cellular: Boolean = context.container.settings.current.smartDownloadsCellular) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "smart_downloads_now", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SmartDownloadWorker>()
                    .setConstraints(constraints(cellular))
                    .setInputData(androidx.work.workDataOf(KEY_FORCE to force))
                    .build(),
            )
        }
    }
}
