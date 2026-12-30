package com.prism.music.connect

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.connect.TvSync.cleaned
import com.prism.music.playback.QueueKind
import com.prism.music.playback.QueueSource
import com.prism.music.playback.toMediaItem
import com.prism.music.playback.toSong
import com.prism.music.playback.together.fromPeer
import com.prism.music.tr
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A renderer turned an action down ([code] is its UPnP error code, e.g. 714 "illegal MIME type"), or didn't answer. */
class UpnpException(message: String, val code: Int = -1) : IOException(message)

/** AVTransport's GetTransportInfo: PLAYING, PAUSED_PLAYBACK, STOPPED, TRANSITIONING, NO_MEDIA_PRESENT… and OK / ERROR_OCCURRED. */
data class TransportInfo(val state: String, val status: String) {
    val playing get() = state == "PLAYING"
    val paused get() = state == "PAUSED_PLAYBACK" || state == "PAUSED_RECORDING"
    val stopped get() = state == "STOPPED" || state == "NO_MEDIA_PRESENT"
    val transitioning get() = state == "TRANSITIONING"
    val failed get() = status.equals("ERROR_OCCURRED", true)
}

/** AVTransport's GetPositionInfo: the track it has, where it is in it, and how long it is (nulls when it doesn't say). */
data class PositionInfo(val trackUri: String?, val relMs: Long?, val durationMs: Long?)

/** Sends a renderer its UPnP actions (SOAP over HTTP) and reads their answers. */
class RendererControl(http: OkHttpClient, val renderer: Renderer) : RendererLink {
    private val client = with(LanHttp) { http.newBuilder().lanFirst() }
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val av = renderer.avTransport ?: throw IllegalArgumentException(tr(R.string.isn_t_a_upnp_renderer, renderer.name))

    suspend fun call(service: UpnpService, action: String, args: List<Pair<String, String>>): Map<String, String> = withContext(Dispatchers.IO) {
        val body = Soap.envelope(service.type, action, args).toRequestBody("text/xml; charset=\"utf-8\"".toMediaType())
        val request = Request.Builder()
            .url(service.controlUrl)
            .post(body)
            .header("SOAPACTION", Soap.actionHeader(service.type, action))
            .header("User-Agent", "Android UPnP/1.1 Prism/1.7")
            .build()
        client.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            when (val parsed = Soap.parse(text)) {
                is SoapResult.Fault -> throw UpnpException(tr(R.string.failed_3, renderer.name, action, parsed.code, parsed.description).trim(), parsed.code)
                is SoapResult.Ok -> if (r.isSuccessful) parsed.values else throw UpnpException(tr(R.string.failed_http, renderer.name, action, r.code), r.code)
                null -> if (r.isSuccessful) emptyMap() else throw UpnpException(tr(R.string.failed_http, renderer.name, action, r.code), r.code)
            }
        }
    }

    private val instance = "InstanceID" to "0"

    suspend fun setUri(url: String, metadata: String) =
        call(av, "SetAVTransportURI", listOf(instance, "CurrentURI" to url, "CurrentURIMetaData" to metadata))

    /** For gapless moves on: the song after this one. Not every renderer has it (error 401). */
    suspend fun setNextUri(url: String, metadata: String) =
        call(av, "SetNextAVTransportURI", listOf(instance, "NextURI" to url, "NextURIMetaData" to metadata))

    override suspend fun load(url: String, didl: String, media: CastMedia) { setUri(url, didl) }
    override suspend fun loadNext(url: String, didl: String, media: CastMedia) { setNextUri(url, didl) }

    override suspend fun play() { call(av, "Play", listOf(instance, "Speed" to "1")) }
    override suspend fun pause() { call(av, "Pause", listOf(instance)) }
    override suspend fun stop() { call(av, "Stop", listOf(instance)) }
    /** Whether seeks may carry milliseconds; turned off for a renderer that refuses them (it then gets the nearest second). */
    @Volatile var preciseSeeks = true
        private set

    override suspend fun seek(ms: Long) {
        if (preciseSeeks) {
            try {
                call(av, "Seek", listOf(instance, "Unit" to "REL_TIME", "Target" to UpnpTime.format(ms, fraction = true)))
                return
            } catch (e: UpnpException) {
                // 711 "illegal seek target" (or a plain HTTP error from a strict parser): whole seconds from now on.
                if (e.code == 701) throw e
                preciseSeeks = false
            }
        }
        call(av, "Seek", listOf(instance, "Unit" to "REL_TIME", "Target" to UpnpTime.format(ms + 500)))
    }

    override suspend fun transport(): TransportInfo = call(av, "GetTransportInfo", listOf(instance)).let {
        TransportInfo(it["CurrentTransportState"].orEmpty().trim(), it["CurrentTransportStatus"].orEmpty().trim())
    }

    override suspend fun position(): PositionInfo = call(av, "GetPositionInfo", listOf(instance)).let {
        PositionInfo(it["TrackURI"]?.trim()?.takeIf { u -> u.isNotEmpty() && u != "NOT_IMPLEMENTED" }, UpnpTime.parse(it["RelTime"]), UpnpTime.parse(it["TrackDuration"]))
    }

    /** 0–100 (most renderers' range), or null without RenderingControl. */
    override suspend fun volume(): Int? {
        val rc = renderer.rendering ?: return null
        return call(rc, "GetVolume", listOf(instance, "Channel" to "Master"))["CurrentVolume"]?.trim()?.toIntOrNull()
    }

    override suspend fun setVolume(v: Int) {
        val rc = renderer.rendering ?: return
        call(rc, "SetVolume", listOf(instance, "Channel" to "Master", "DesiredVolume" to v.coerceIn(0, 100).toString()))
    }

    /** The MIME types it says it plays; empty when it won't say (then WAV, which nearly all of them take). */
    override suspend fun sinkMimes(): Set<String> {
        val cm = renderer.connection ?: return emptySet()
        return runCatching { ProtocolInfo.sinkMimes(call(cm, "GetProtocolInfo", emptyList())["Sink"]) }.getOrDefault(emptySet())
    }

    companion object {
        /**
         * This phone's address as [host] sees it (the interface the route to it goes out of), for the links it's sent.
         * Nothing is sent: a UDP socket only picks its route on connect.
         */
        fun localAddressFor(host: String): String? = runCatching {
            DatagramSocket().use { s ->
                s.connect(InetAddress.getByName(host), 9)
                val a = s.localAddress ?: return@use null
                if (a.isAnyLocalAddress) null else if (a is Inet6Address) "[${a.hostAddress?.substringBefore('%')}]" else a.hostAddress
            }
        }.getOrNull()
    }
}

// ============================================================================ TvCast.kt

/**
 * Playing on a Prism TV (1.8.0), the phone's side, as casting is: the phone's own player carries on, muted, so the
 * queue, the notification, lyrics and play counts all go on as ever, and it leads what plays. Whenever that changes
 * (a song, play or pause, a seek, the queue, shuffle, repeat) the TV is sent the songs around the one playing
 * ([FollowState], [TvSync.window]); the TV leads where, so the phone's playhead follows the TV's ([TvSync.follow]).
 * What's done on the TV (its remote, its queue) comes back as [TvAct]s and is done here too. Runs on the main thread;
 * the connection's reading on a thread of its own, its writing on another.
 */
internal class TvCast(
    private val c: AppContainer,
    val renderer: Renderer,
    private val link: HLink,
    private val scope: CoroutineScope,
    private val player: () -> ExoPlayer?,
    /** The TV went (the connection was lost, or it stopped playing along): why. */
    private val lost: (String) -> Unit,
    /** Its volume, or whether the phone plays the song itself, changed. */
    private val changed: () -> Unit,
) {
    /** The TV's volume, 0–100, once it has said. */
    @Volatile var volume: Int? = null
        private set
    /** The song playing can't go to the TV (a file on the phone): the phone plays it itself, the TV waits. */
    var local = false
        private set

    private var seq = 0L
    /** The last state that moved the TV (another song, a seek): its place isn't followed until the TV has it. */
    private var syncSeq = 0L
    private var sentSong: String? = null
    private var sent: List<Int> = emptyList()
    private var sentIds: List<String> = emptyList()
    private var lastSeekAt = 0L
    private var lastFollowAt = 0L
    private var lastCommandAt = 0L
    /** A place the phone went to itself, to stay with the TV (or because the TV went there): not sent back. */
    private var followTarget: Long? = null
    private var lastWhere: TvWhere? = null
    private var lastWhereAt = 0L
    /** The last of the TV's own acts taken in here, said back with every state ([FollowState.acts]). */
    private var actsTaken = 0L
    /** When the volume was last set here: the TV's word on it, sent before that reached it, is old for a moment. */
    private var volumeSetAt = 0L
    private var closed = false
    private var soon: Job? = null
    private var keepalive: Job? = null
    private val out = Executors.newSingleThreadExecutor { r -> Thread(r, "tv-cast-out").apply { isDaemon = true } }

    /** The first state sent (with the connection), so what comes next counts on from it. */
    fun took(first: Built) {
        seq = first.state.seq
        syncSeq = seq
        sent = first.indices
        sentIds = first.state.songs.map { it.id }
        sentSong = sentIds.getOrNull(first.state.index)
        local = first.state.index < 0
    }

    fun start() {
        Thread({
            while (true) {
                val m = link.read() ?: break
                scope.launch { onMessage(m) }
            }
            scope.launch { if (!closed) lost(tr(R.string.lost_the_connection_to, renderer.name)) }
        }, "tv-cast-in").apply { isDaemon = true; start() }
        // A word every few seconds, so a quiet connection still shows it's there (and the TV's catches a lost one).
        keepalive = scope.launch { while (isActive && !closed) { delay(KEEPALIVE_MS); send() } }
    }

    /** Playing along is over ([back]: the music comes back to the phone). */
    fun end(back: Boolean) {
        if (closed) return
        closed = true
        soon?.cancel(); keepalive?.cancel()
        runCatching { out.execute { link.send(HMsg.FollowEnd(back)); link.close() } }
        out.shutdown()
    }

    fun setVolume(level: Int) {
        volume = level.coerceIn(0, 100)
        volumeSetAt = SystemClock.elapsedRealtime()
        post(HMsg.Volume(volume!!))
    }

    /**
     * Sends what plays now and where (the connection is up): the first state was made before it, which can be minutes
     * when the phone had to pair first (the review: the TV started the song and place from then).
     */
    fun resync() {
        val p = player() ?: return
        send(seekTo = p.currentPosition)
    }

    /** Where the TV was last heard to be in the song playing here, as of now (null: not known lately). */
    fun tvPlace(): Long? {
        val w = lastWhere ?: return null
        val p = player() ?: return null
        if (w.songId != p.currentMediaItem?.mediaId || SystemClock.elapsedRealtime() - lastWhereAt > 3_000) return null
        return w.positionMs + if (w.playing && !w.buffering) SystemClock.elapsedRealtime() - lastWhereAt else 0
    }

    // ------------------------------------------------------------ The phone's player changing

    fun onMediaItemTransition(reason: Int) {
        val p = player() ?: return
        lastCommandAt = SystemClock.elapsedRealtime()
        val natural = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        // A song picked here starts where the phone starts it (a queue resumed mid-song); one played into, from the top.
        sendSoon(if (!natural && p.currentPosition > 1_500) p.currentPosition else if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) 0 else -1)
    }

    fun onPlayWhenReadyChanged() { lastCommandAt = SystemClock.elapsedRealtime(); sendSoon() }

    fun onSeek(sameSong: Boolean, positionMs: Long) {
        if (!sameSong) return
        val target = followTarget
        followTarget = null
        // The phone going to where the TV is: nothing to send back.
        if (target != null && kotlin.math.abs(positionMs - target) < 400) return
        lastSeekAt = SystemClock.elapsedRealtime()
        send(seekTo = positionMs)
    }

    /** The queue, shuffle or repeat changed: what plays next is sent. */
    fun onQueueChanged() = sendSoon()

    private fun sendSoon(seekTo: Long = -1) {
        soon?.cancel()
        // A seek or a song going at once; the rest gathered (a queue edit is often several changes in a row).
        if (seekTo >= 0) { send(seekTo); return }
        soon = scope.launch { delay(100); send() }
    }

    private fun send(seekTo: Long = -1) {
        if (closed) return
        val p = player() ?: return
        val b = build(p, ++seq, seekTo, c.queue.source.value.title, actsTaken)
        sent = b.indices
        sentIds = b.state.songs.map { it.id }
        val song = sentIds.getOrNull(b.state.index)
        if (seekTo >= 0 || song != sentSong) syncSeq = seq
        sentSong = song
        if (local != (b.state.index < 0)) { local = b.state.index < 0; changed() }
        post(HMsg.FollowNow(b.state))
    }

    private fun post(m: HMsg) {
        if (closed && m !is HMsg.FollowEnd) return
        runCatching { out.execute { link.send(m) } }
    }

    // ------------------------------------------------------------ What the TV says

    private fun onMessage(m: HMsg) {
        if (closed) return
        when (m) {
            is HMsg.Where -> onWhere(m.at)
            is HMsg.Act -> onAct(m.act)
            is HMsg.FollowEnd -> lost(tr(R.string.lost_the_connection_to, renderer.name))
            else -> Unit
        }
    }

    private fun onWhere(w: TvWhere) {
        val now = SystemClock.elapsedRealtime()
        lastWhere = w
        lastWhereAt = now
        // Its volume, unless it's just been set here (a report sent before then would undo it while it's dragged).
        if (volume != w.volume && TvSync.takesVolume(now, volumeSetAt)) { volume = w.volume; changed() }
        val p = player() ?: return
        if (local || w.songId != p.currentMediaItem?.mediaId || w.seq < syncSeq) return
        if (!p.playWhenReady || p.playbackState != Player.STATE_READY) return
        if (now - lastSeekAt < 2_500 || now - lastFollowAt < 3_000 || now - lastCommandAt < 1_500) return
        val target = TvSync.follow(p.currentPosition, w, 0) ?: return
        lastFollowAt = now
        followTarget = target
        p.seekTo(target)
    }

    private fun onAct(a: TvAct) {
        // Taken in (whatever comes of it), and said back at once: the TV doesn't take states from before it.
        actsTaken = maxOf(actsTaken, a.n)
        sendSoon()
        val p = player() ?: return
        lastCommandAt = SystemClock.elapsedRealtime()
        when (a.kind) {
            TvAct.PLAY -> if (!p.playWhenReady) c.player.setPlaying(true)
            TvAct.PAUSE -> if (p.playWhenReady) c.player.setPlaying(false)
            TvAct.SEEK -> { followTarget = a.positionMs; p.seekTo(a.positionMs.coerceAtLeast(0)) }
            TvAct.PICK -> TvSync.pickIndex(a, sent, sentIds, { i -> p.getMediaItemAt(i).mediaId }, p.mediaItemCount, p.currentMediaItemIndex)
                ?.takeIf { it != p.currentMediaItemIndex }?.let { p.seekToDefaultPosition(it) }
            TvAct.REPLACE -> {
                val songs = a.songs.take(TvSync.MAX_SONGS).mapNotNull(TvSync::goes)
                val at = songs.indexOfFirst { it.id == a.songId }.takeIf { it >= 0 } ?: a.index.coerceIn(0, (songs.size - 1).coerceAtLeast(0))
                if (songs.isEmpty()) return
                c.player.playQueue(songs, at, QueueSource(QueueKind.OTHER, tr(R.string.from, renderer.name)))
                if (a.positionMs > 1_500) c.player.afterPending { followTarget = a.positionMs; c.player.seekTo(a.positionMs) }
            }
        }
        Log.i(TAG, "${renderer.name}: ${a.kind}")
    }

    /** A [FollowState] and the phone's queue indices its songs are. */
    class Built(val state: FollowState, val indices: List<Int>)

    companion object {
        private const val TAG = "PrismTvCast"
        private const val KEEPALIVE_MS = 3_000L

        /**
         * What's playing on [p] as the TV is sent it ([TvSync.window]): only what can play there (YouTube songs); a
         * song playing that can't is index -1.
         */
        fun build(p: Player, seq: Long, seekTo: Long, title: String = "", acts: Long = 0): Built {
            val shuffle = p.shuffleModeEnabled
            // Repeat one plays the same song again: the window is the queue's order, the TV repeating it itself.
            val repeat = if (p.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else p.repeatMode
            val tl = p.currentTimeline
            val cur = p.currentMediaItemIndex
            val (window, _) = if (tl.isEmpty || cur == C.INDEX_UNSET) emptyList<Int>() to 0 else TvSync.window(
                cur,
                previous = { i -> tl.getPreviousWindowIndex(i, repeat, shuffle).takeIf { it != C.INDEX_UNSET } },
                next = { i -> tl.getNextWindowIndex(i, repeat, shuffle).takeIf { it != C.INDEX_UNSET } },
            )
            val kept = window.mapNotNull { i -> p.getMediaItemAt(i).toSong()?.let(TvSync::goes)?.let { i to it } }
            val index = kept.indexOfFirst { it.first == cur }
            return Built(
                FollowState(
                    songs = kept.map { it.second }, index = index, playing = p.playWhenReady, seekTo = seekTo, seq = seq,
                    repeatOne = p.repeatMode == Player.REPEAT_MODE_ONE, title = title, acts = acts,
                ),
                kept.map { it.first },
            )
        }
    }
}

// ============================================================================ TvFollower.kt

/**
 * A Prism TV playing along with a phone (1.8.0), for as long as the connection lasts ([run], blocking): it plays what the
 * phone says ([FollowState], by [TvSync.plan]), says where it is about once a second ([TvWhere]), and says what's done
 * on it, its remote, its own player and its queue ([TvAct]), for the phone to do too. One phone at a time: a new one
 * takes over. When the connection ends, for whatever reason, the TV pauses.
 */
internal class TvFollower(private val c: AppContainer, private val link: HLink, private val from: String) : Player.Listener {
    /** The last state taken in (main thread). */
    private var taken: FollowState? = null
    @Volatile private var seq = 0L
    /** Set while this applies the phone's state: what the player says then is the phone's doing, not the TV's. */
    private var applying = false
    private var appliedSeekAt = 0L
    /** The TV's own acts so far ([TvAct.n]); a state the phone sent before the latest isn't taken ([TvSync.current]). */
    private var acts = 0L
    /** The song the TV last played into the next from by itself, until the phone has caught up ([TvSync.plan]). */
    private var reachedFrom: String? = null
    private var lastSong: String? = null
    @Volatile private var over = false
    private val out = Executors.newSingleThreadExecutor { r -> Thread(r, "tv-follow-out").apply { isDaemon = true } }

    fun run(first: FollowState) {
        synchronized(TvFollower) { active?.stop(); active = this }
        onMain { start(first) }
        val ticker = Thread({
            while (!over) {
                where()?.let { send(HMsg.Where(it)) }
                runCatching { Thread.sleep(WHERE_EVERY_MS) }
            }
        }, "tv-follow-where").apply { isDaemon = true; start() }
        try {
            while (!over) {
                when (val m = link.read() ?: break) {
                    is HMsg.FollowNow -> { onMain { apply(m.state.cleaned()) }; where()?.let { send(HMsg.Where(it)) } }
                    is HMsg.Volume -> setVolume(m.level)
                    is HMsg.FollowEnd -> break
                    else -> Unit
                }
            }
        } finally {
            over = true
            ticker.interrupt()
            onMain { end() }
            out.shutdown()
            link.close()
        }
    }

    /** Another phone took over: this connection ends. */
    private fun stop() {
        over = true
        send(HMsg.FollowEnd())
        out.execute { link.close() }
    }

    private fun start(first: FollowState) {
        c.queue.followingHost = true
        apply(first.cleaned())
        c.player.afterPending { c.player.player?.addListener(this) }
        Log.i(TAG, "playing along with $from")
    }

    private fun end() {
        c.player.player?.removeListener(this)
        synchronized(TvFollower) { if (active !== this) return; active = null }
        c.queue.followingHost = false
        c.player.setPlaying(false)
        Log.i(TAG, "stopped playing along with $from")
    }

    private fun apply(f: FollowState) {
        if (over) return
        // Sent before the phone had the TV's last act (a keepalive crossing a Next or a Pause on the TV): out of date.
        if (!TvSync.current(f, acts)) return
        seq = f.seq
        taken = f
        val p = c.player.player
        val have = if (p == null) TvSync.Have(emptyList(), -1, -1) else TvSync.Have(
            (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }, p.currentMediaItemIndex,
            if (p.duration > 0) (p.duration - p.currentPosition).coerceAtLeast(0) else -1,
        )
        val plan = TvSync.plan(have, f, reachedFrom)
        // The phone has caught up with the song the TV went on to by itself.
        if (f.songs.getOrNull(f.index)?.id != reachedFrom) reachedFrom = null
        applying = true
        try {
            when {
                plan.load -> c.player.follow(f.songs, plan.startMs, f.title.ifBlank { tr(R.string.from, from) }, plan.playing, index = f.index)
                plan.around && p != null -> around(p, f)
            }
            if (plan.seekTo != null && !plan.load) { appliedSeekAt = System.currentTimeMillis(); c.player.seekTo(plan.seekTo) }
            c.player.afterPending {
                val pp = c.player.player ?: return@afterPending
                if (!plan.load && !plan.wait && pp.playWhenReady != plan.playing) c.player.setPlaying(plan.playing)
                pp.repeatMode = if (f.repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            }
        } finally {
            applying = false
        }
    }

    /** The songs around the one playing set to the phone's, without a gap in it. */
    private fun around(p: Player, f: FollowState) {
        val idx = p.currentMediaItemIndex
        if (idx + 1 < p.mediaItemCount) p.removeMediaItems(idx + 1, p.mediaItemCount)
        p.addMediaItems(f.songs.drop(f.index + 1).map { it.toMediaItem() })
        if (idx > 0) p.removeMediaItems(0, idx)
        if (f.index > 0) p.addMediaItems(0, f.songs.take(f.index).map { it.toMediaItem() })
    }

    // ------------------------------------------------------------ What's done on the TV

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val before = lastSong
        lastSong = mediaItem?.mediaId
        if (applying || over) return
        // A song ending into the next: the phone gets there by itself (a moment later, its muted player being behind).
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) { if (before != mediaItem?.mediaId) reachedFrom = before; return }
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        val p = c.player.player ?: return
        val f = taken ?: return
        val id = mediaItem?.mediaId ?: return
        val at = p.currentMediaItemIndex
        val sameList = p.mediaItemCount == f.songs.size && (0 until p.mediaItemCount).all { p.getMediaItemAt(it).mediaId == f.songs[it].id }
        when {
            // What the phone asked for (applied later than expected): nothing to say.
            sameList && at == f.index -> Unit
            sameList -> act(TvAct(TvAct.PICK, index = at, songId = id))
            else -> {
                // A queue of the TV's own (picked on the TV): the phone plays it too.
                val from = (at - TvSync.MAX_SONGS / 2).coerceAtLeast(0)
                val songs = (from until minOf(p.mediaItemCount, from + TvSync.MAX_SONGS)).mapNotNull { i ->
                    p.getMediaItemAt(i).toSong()?.let(TvSync::goes)
                }
                val i = songs.indexOfFirst { it.id == id }
                if (i >= 0) act(TvAct(TvAct.REPLACE, positionMs = p.currentPosition, index = i, songs = songs))
            }
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (applying || over || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) return
        // The phone is playing a file of its own (the TV can't have it): Play here would play the last song the TV had
        // under it, so it's turned back at once.
        if (playWhenReady && taken?.index == -1) { applying = true; try { c.player.setPlaying(false) } finally { applying = false }; return }
        act(TvAct(if (playWhenReady) TvAct.PLAY else TvAct.PAUSE))
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (applying || over || reason != Player.DISCONTINUITY_REASON_SEEK || oldPosition.mediaItemIndex != newPosition.mediaItemIndex) return
        // The phone's own seek, done a moment later than asked.
        if (System.currentTimeMillis() - appliedSeekAt < 1_500) return
        act(TvAct(TvAct.SEEK, positionMs = newPosition.positionMs))
    }

    private fun act(a: TvAct) {
        send(HMsg.Act(a.copy(n = ++acts)))
        out.execute { where()?.let { link.send(HMsg.Where(it)) } }
    }

    // ------------------------------------------------------------ Where it is

    private fun where(): TvWhere? = runCatching {
        onMain {
            val p = c.player.player ?: return@onMain null
            TvWhere(
                p.currentMediaItem?.mediaId, p.currentPosition, p.playWhenReady, p.playbackState == Player.STATE_BUFFERING,
                p.duration.coerceAtLeast(0), volume(), seq,
            )
        }
    }.getOrNull()

    private fun volume(): Int {
        val a = c.app.getSystemService(android.media.AudioManager::class.java) ?: return 0
        val max = a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return a.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun setVolume(level: Int) {
        val a = c.app.getSystemService(android.media.AudioManager::class.java) ?: return
        val max = a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        runCatching { a.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (level.coerceIn(0, 100) * max + 50) / 100, 0) }
    }

    private fun send(m: HMsg) {
        if (out.isShutdown) return
        runCatching { out.execute { link.send(m) } }
    }

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    companion object {
        private const val TAG = "PrismTvFollow"
        /** How often the TV says where it is. */
        const val WHERE_EVERY_MS = 1_000L
        /** The phone this TV is playing along with now. */
        @Volatile private var active: TvFollower? = null
    }
}

// ============================================================================ TvInstall.kt

/**
 * Prism on a TV (1.8.0): while Settings → Speakers, TVs & browser → "Share Prism with a TV" is on, this phone hands its
 * own copy of Prism to a TV on the same Wi-Fi. A TV can't scan a QR code and a phone can't install an app on another
 * device, so the TV fetches it: the address goes into the Downloader app (or a TV browser), and the address itself is
 * the APK (no page to click through with a remote). Local network only ([Lan.isLocal]); stops when the page goes.
 */
class TvInstall(private val apk: () -> File?) {
    private val server = HttpServer("PrismTv", PORT, handler = ::handle)
    private val _sent = MutableStateFlow(0)
    /** Whole copies a TV finished fetching since sharing started. */
    val sent: StateFlow<Int> = _sent

    val running: Boolean get() = server.running
    val port: Int get() = server.port

    /** What to type on the TV: "192.168.1.40:47325" (Downloader adds the http:// itself). Null off Wi-Fi or stopped. */
    val address: String? get() = if (!server.running) null else Lan.ownAddress()?.let { "$it:${server.port}" }

    /** False when there's nothing to hand over (a copy installed in parts) or nowhere to listen. */
    fun start(): Boolean {
        if (apk() == null) return false
        _sent.value = 0
        return server.start()
    }

    fun stop() = server.stop()

    private fun handle(req: HttpRequest, res: HttpResponse) {
        if (req.method != "GET" && req.method != "HEAD") { res.text(405, "GET only", mapOf("Allow" to "GET, HEAD")); return }
        // A page elsewhere pointing its own name at this phone (DNS rebinding) is refused, as on the other servers.
        if (!Lan.hostIsLocalName(req.header("host"))) { res.text(403, "Forbidden"); return }
        if (req.path != "/" && !req.path.equals("/Prism.apk", ignoreCase = true)) { res.text(404, "Not found"); return }
        val file = apk() ?: run { res.text(404, "Not found"); return }
        val total = file.length()
        val headers = linkedMapOf(
            "Content-Type" to MIME,
            "Content-Disposition" to "attachment; filename=\"Prism.apk\"",
            "Accept-Ranges" to "bytes",
            "Cache-Control" to "no-store",
        )
        when (val range = ByteRange.parse(req.header("range"), total)) {
            ByteRange.Unsatisfiable -> res.send(416, null, ByteArray(0), headers + ("Content-Range" to "bytes */$total"))
            ByteRange.Whole -> {
                val out = res.start(200, headers, total)
                if (req.method == "GET") { copy(file, 0, total, out); _sent.value++ }
                out.flush()
            }
            is ByteRange.Part -> {
                val out = res.start(206, headers + ("Content-Range" to "bytes ${range.start}-${range.end}/$total"), range.length)
                if (req.method == "GET") { copy(file, range.start, range.length, out); if (range.end == total - 1) _sent.value++ }
                out.flush()
            }
        }
    }

    private fun copy(file: File, from: Long, length: Long, out: java.io.OutputStream) {
        RandomAccessFile(file, "r").use { f ->
            f.seek(from)
            val buf = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                val n = f.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                out.write(buf, 0, n)
                left -= n
            }
        }
    }

    companion object {
        const val PORT = 47325
        const val MIME = "application/vnd.android.package-archive"

        /**
         * The AFTVnews Downloader code for `releases/latest/download/Prism.apk` (go.aftvnews.com; codes are permanent and
         * the link always names the newest release). Also aftv.news/8986606 in a browser.
         */
        const val DOWNLOADER_CODE = "8986606"

        /** The installed copy when it's one file (sideloaded Prism always is); null for a copy installed in parts. */
        fun installedApk(info: android.content.pm.ApplicationInfo): File? =
            if (!info.splitSourceDirs.isNullOrEmpty()) null else File(info.sourceDir).takeIf { it.isFile }
    }
}

// ============================================================================ TvSync.kt

/**
 * Playing on a Prism TV from the phone (1.8.0): the rules both sides follow, worked out without a player. The phone
 * leads what plays (its own player carries on, muted, and sends the songs around the one playing); the TV leads where
 * (it's what's heard, so the phone's playhead follows the TV's, as when casting).
 */
object TvSync {
    /** Off by more than this, the phone's playhead goes to the TV's (Listen Together's tolerance). */
    const val DRIFT_MS = 650L
    /** A song the TV has nearly finished isn't cut short when the phone got to the next one first: it runs out. */
    const val LET_FINISH_MS = 4_000L
    /** The phone sends the song before the one playing (so Previous on the TV works) and this many after it. */
    const val BEFORE = 1
    const val AHEAD = 24

    /** The TV's queue as it stands: the songs' ids, the one playing, and how much of it is left (ms; -1: not known). */
    data class Have(val ids: List<String>, val index: Int, val remainingMs: Long)

    /**
     * What the TV does with a [FollowState]: [load] the songs and start at [startMs]; or keep the song playing and only
     * set the songs [around] it; [seekTo] a place in it; [wait] for the song to run out into the next by itself.
     */
    data class Plan(
        val playing: Boolean,
        val load: Boolean = false,
        val startMs: Long = 0,
        val around: Boolean = false,
        val seekTo: Long? = null,
        val wait: Boolean = false,
    )

    /**
     * Whether the TV takes [f] at all: not when the phone sent it before it had the TV's latest act ([actsDone], the
     * TV's last [TvAct.n]); a Next or a Pause on the TV then a state from before it reloaded the song or played again.
     */
    fun current(f: FollowState, actsDone: Long): Boolean = f.acts >= actsDone

    /**
     * [reachedFrom]: the song the TV just played into the next from by itself, a moment ahead of the phone; a state
     * still naming it (the phone's muted player not there yet) leaves the TV where it is rather than starting it over.
     */
    fun plan(have: Have, f: FollowState, reachedFrom: String? = null): Plan {
        // Nothing the TV can play (a file on the phone): it pauses, and the phone plays it itself.
        val target = f.songs.getOrNull(f.index)?.id ?: return Plan(playing = false)
        val ids = f.songs.map { it.id }
        val seek = f.seekTo.takeIf { it >= 0 }
        val current = have.ids.getOrNull(have.index)
        return when {
            seek == null && reachedFrom != null && target == reachedFrom && current != null && current == ids.getOrNull(f.index + 1) -> Plan(f.playing)
            current == target -> Plan(f.playing, around = have.ids != ids, seekTo = seek)
            seek == null && have.ids.getOrNull(have.index + 1) == target && have.remainingMs in 0..LET_FINISH_MS -> Plan(f.playing, wait = true)
            else -> Plan(f.playing, load = true, startMs = seek ?: 0)
        }
    }

    /**
     * The play-order window the phone sends around [current] (queue indices, by [previous] and [next] in play order):
     * up to [before] songs before it, it, and up to [ahead] after; with where [current] is in it. A queue that loops
     * (repeat all) is sent once round.
     */
    fun window(current: Int, previous: (Int) -> Int?, next: (Int) -> Int?, before: Int = BEFORE, ahead: Int = AHEAD): Pair<List<Int>, Int> {
        val seen = hashSetOf(current)
        val back = ArrayList<Int>()
        var i: Int? = previous(current)
        while (i != null && back.size < before && seen.add(i)) { back.add(0, i); i = previous(i) }
        val forward = ArrayList<Int>()
        i = next(current)
        while (i != null && forward.size < ahead && seen.add(i)) { forward += i; i = next(i) }
        return (back + current + forward) to back.size
    }

    /**
     * Where the phone's playhead goes to stay with the TV ([w], received [ageMs] ago), or null when it's close enough or
     * the TV isn't moving (paused, or still loading the song).
     */
    fun follow(phoneMs: Long, w: TvWhere, ageMs: Long): Long? {
        if (!w.playing || w.buffering) return null
        val tv = w.positionMs + ageMs.coerceIn(0, 2_000)
        return if (abs(phoneMs - tv) > DRIFT_MS) tv else null
    }

    /**
     * A song picked on the TV as the phone's queue index now: the sent window's ([picked]) if the phone's queue still
     * has that song there ([idAt], of [count] songs); else the same song where it is now, the nearest to the one
     * playing ([current]); null when it's gone (the review: a queue edit, then a pick, went to the wrong song).
     */
    fun pickIndex(act: TvAct, sent: List<Int>, sentIds: List<String>, idAt: (Int) -> String?, count: Int, current: Int): Int? {
        val id = act.songId ?: return null
        picked(act, sent, sentIds)?.let { i -> if (i < count && idAt(i) == id) return i }
        if (act.kind != TvAct.PICK) return null
        return (0 until count).filter { idAt(it) == id }.minByOrNull { abs(it - current) }
    }

    /** How long a volume set on the phone outranks what the TV last said its volume is. */
    const val VOLUME_SETTLE_MS = 2_000L

    /** Whether the TV's word on its volume is taken ([setAtMs]: when the phone last set it, 0 never; [nowMs]: now). */
    fun takesVolume(nowMs: Long, setAtMs: Long): Boolean = setAtMs == 0L || nowMs - setAtMs > VOLUME_SETTLE_MS

    /** At most this many songs either way ([FollowState.songs], or a queue the TV started of its own). */
    const val MAX_SONGS = 200

    /** [s] as it goes between the phone and the TV, or null when it can't: only YouTube songs ([fromPeer]). */
    fun goes(s: com.prism.music.data.model.Song): com.prism.music.data.model.Song? =
        com.prism.music.TestHooks.prismTvSong?.invoke(s) ?: s.fromPeer()

    /**
     * A [FollowState] made safe to play on the TV: only YouTube songs, pictures only from YouTube's own image servers
     * (as any song from another device), [FollowState.index] moved to match (-1 when the song playing was one that
     * can't come).
     */
    fun FollowState.cleaned(): FollowState {
        val kept = songs.take(MAX_SONGS).mapIndexedNotNull { i, s -> goes(s)?.let { i to it } }
        return copy(
            songs = kept.map { it.second }, index = kept.indexOfFirst { it.first == index },
            seekTo = seekTo.coerceAtLeast(-1), title = title.take(200),
        )
    }

    /**
     * A song picked on the TV ([act], a [TvAct.PICK]) as the phone's queue index: the [sent] window's index for it, if it's
     * still the song that was sent there ([sentIds]).
     */
    fun picked(act: TvAct, sent: List<Int>, sentIds: List<String>): Int? {
        if (act.kind != TvAct.PICK) return null
        val at = act.index.takeIf { it in sent.indices } ?: return null
        return sent[at].takeIf { sentIds.getOrNull(at) == act.songId }
    }
}
