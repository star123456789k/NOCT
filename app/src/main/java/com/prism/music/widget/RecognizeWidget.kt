package com.prism.music.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prism.music.R
import com.prism.music.container
import com.prism.music.data.db.ArtistPlays
import com.prism.music.data.db.RecognitionEntity
import com.prism.music.data.db.SongPlays
import com.prism.music.data.db.mergeUploads
import com.prism.music.data.imports.PlayStats
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.tr
import com.prism.music.trp
import com.prism.music.ui.screens.Period
import com.prism.music.ui.screens.RecognizeActivity
import com.prism.music.ui.screens.listenTime
import com.prism.music.ui.screens.range
import com.prism.music.ui.screens.toSong
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The Recognize widget: a round button that opens the listening card ([RecognizeActivity]; the microphone can only be
 * used from the foreground, so the widget itself never listens). Made wider ([Shape]: a row at 3×1 / 4×1, a card from
 * 3×2) it also shows the last song recognized, with Play, or that one is saved to look up once there's a network.
 */
class RecognizeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = RecognizeWidgets.refresh(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = RecognizeWidgets.refresh(context)
}

object RecognizeWidgets {
    const val ACTION_PLAY = "com.prism.music.widget.RECOGNIZED_PLAY"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    enum class Shape(val layout: Int) {
        /** Just the round button (1×1, 2×1, or anything narrow). */
        BUTTON(R.layout.widget_recognize_small),
        /** One row: the last song, Play and the button (3×1, 4×1). */
        ROW(R.layout.widget_recognize_row),
        /** The last song as a card with a Play pill, beside a big button (3×2 and up). */
        CARD(R.layout.widget_recognize),
    }

    /** Which layout fits a widget [widthDp] × [heightDp] big. */
    fun shapeFor(widthDp: Int, heightDp: Int) = when {
        widthDp < 180 -> Shape.BUTTON
        heightDp < 130 -> Shape.ROW
        else -> Shape.CARD
    }

    /** The card's two lines for the newest recognition (or none yet). */
    fun lines(context: Context, r: RecognitionEntity?): Pair<String, String> = when {
        r == null -> com.prism.music.tr(R.string.widget_recognize_empty) to com.prism.music.tr(R.string.widget_recognize_empty_hint)
        r.status == "pending" -> com.prism.music.tr(R.string.widget_recognize_empty) to com.prism.music.tr(R.string.widget_recognize_waiting)
        else -> (r.title ?: "") to (r.artist ?: "")
    }

    /** Draws every placed Recognize widget from the newest recognition. Called when one is found, saved or removed. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app) ?: return
        val ids = runCatching { manager.getAppWidgetIds(ComponentName(app, RecognizeWidget::class.java)) }.getOrNull()
        if (ids == null || ids.isEmpty()) return
        scope.launch {
            val latest = runCatching { app.container.db.recognitions().latest() }.getOrNull()
            val art = latest?.cover?.let { Widgets.squareCover(app, it, 168, 0.14f) }
            for (id in ids) runCatching { manager.updateAppWidget(id, views(app, manager, id, latest, art)) }
        }
    }

    private fun views(context: Context, manager: AppWidgetManager, id: Int, r: RecognitionEntity?, art: android.graphics.Bitmap?): RemoteViews {
        // Android 12+ picks the layout by the size it's drawn at; older launchers say the size in the options.
        if (Build.VERSION.SDK_INT >= 31) return RemoteViews(
            mapOf(
                SizeF(40f, 40f) to small(context),
                SizeF(180f, 40f) to song(context, Shape.ROW, r, art),
                SizeF(180f, 130f) to song(context, Shape.CARD, r, art),
            ),
        )
        val o = manager.getAppWidgetOptions(id)
        return when (val shape = shapeFor(o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))) {
            Shape.BUTTON -> small(context)
            else -> song(context, shape, r, art)
        }
    }

    private fun listen(context: Context) = PendingIntent.getActivity(
        context, 20, Intent(context, RecognizeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun small(context: Context) = RemoteViews(context.packageName, R.layout.widget_recognize_small).apply {
        setOnClickPendingIntent(R.id.rw_listen, listen(context))
        if (Widgets.whiteLight(context)) setInt(R.id.rw_disc, "setBackgroundResource", R.drawable.widget_circle)
    }

    private fun song(context: Context, shape: Shape, r: RecognitionEntity?, art: android.graphics.Bitmap?) = RemoteViews(context.packageName, shape.layout).apply {
        val (title, artist) = lines(context, r)
        setTextViewText(R.id.rw_title, title)
        setTextViewText(R.id.rw_artist, artist)
        if (art != null) setImageViewBitmap(R.id.rw_art, art) else setImageViewResource(R.id.rw_art, R.drawable.ic_tile_recognize)
        setOnClickPendingIntent(R.id.rw_listen, listen(context))
        if (shape == Shape.CARD && Widgets.whiteLight(context)) setInt(R.id.rw_listen, "setBackgroundResource", R.drawable.widget_circle)
        setOnClickPendingIntent(
            R.id.rw_open,
            PendingIntent.getActivity(
                context, 21,
                Intent(context, com.prism.music.PrismActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("prism://recognized"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        // Play only for a song found on YouTube Music.
        val videoId = r?.videoId?.takeIf { r.status == "found" }
        setViewVisibility(R.id.rw_play, if (videoId != null) View.VISIBLE else View.GONE)
        if (videoId != null && r != null) setOnClickPendingIntent(
            R.id.rw_play,
            PendingIntent.getBroadcast(
                context, 22,
                Intent(context, WidgetActionReceiver::class.java).setAction(ACTION_PLAY)
                    .putExtra("id", videoId).putExtra("title", r.title).putExtra("artist", r.artist).putExtra("cover", r.cover),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
    }

    /** The song the widget's Play button stands for. */
    fun songFrom(intent: Intent): Song? {
        val id = intent.getStringExtra("id") ?: return null
        return Song(id = id, title = intent.getStringExtra("title").orEmpty(), artists = listOf(ArtistRef(intent.getStringExtra("artist").orEmpty())), thumbnail = intent.getStringExtra("cover"))
    }
}

// ============================================================================ ReplayWidget.kt

/**
 * The Replay widgets (1.8.5): this week's top song (2×2), and beside it the top artist (4×2), counted as Replay counts
 * them (its "This week" chip, and the histories counted under "Count history from"). Read on the phone; nothing leaves it.
 * Drawn when one is added, when Replay opens, and once a day (a periodic job that only exists while a Replay widget does).
 */
abstract class ReplayWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ReplayWidgets.schedule(context)
        ReplayWidgets.refresh(context)
    }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = ReplayWidgets.refresh(context)
    override fun onEnabled(context: Context) = ReplayWidgets.schedule(context)
    override fun onDisabled(context: Context) = ReplayWidgets.unscheduleIfNone(context)
}

/** "Prism · Top song": the top song alone (2×2; made 4 wide, it shows the artist too). */
class ReplayWidget : ReplayWidgetProvider()

/** "Prism · Replay": the top song and the top artist side by side (4×2). */
class ReplayWideWidget : ReplayWidgetProvider()

/** This week's top song and artist (none: nothing played), and the artist's photo when one is stored. */
@Serializable
data class ReplayWeek(val song: SongPlays? = null, val artist: ArtistPlays? = null, val artistPhoto: String? = null) {
    val isEmpty: Boolean get() = song == null
}

/** The daily redraw of the Replay widgets ([ReplayWidgets.schedule]). */
class ReplayWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { ReplayWidgets.draw(applicationContext) }
        return Result.success()
    }
}

object ReplayWidgets {
    private const val WORK = "replay_widget"
    private const val PREFS = "replay_widget"
    /** From this width (dp) the artist sits beside the song. */
    const val WIDE_DP = 250

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val providers = listOf(ReplayWidget::class.java, ReplayWideWidget::class.java)

    /** Every placed Replay widget, by its provider. */
    private fun placed(context: Context): Map<Class<*>, IntArray> {
        val manager = AppWidgetManager.getInstance(context) ?: return emptyMap()
        return providers.associateWith { runCatching { manager.getAppWidgetIds(ComponentName(context, it)) }.getOrNull() ?: IntArray(0) }
            .filterValues { it.isNotEmpty() }
    }

    /**
     * This week (Replay's "This week" chip: from the first day of the week as the phone's region starts it, to [now])
     * in [stats]: its most listened song (uploads of one song counted together, as Replay lists them) and artist.
     * [photo] is the stored picture of an artist (by id and name), if there is one.
     */
    suspend fun week(
        stats: PlayStats,
        now: Long = System.currentTimeMillis(),
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
        firstDay: java.time.DayOfWeek = java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek,
        photo: (String?, String) -> String? = { _, _ -> null },
    ): ReplayWeek {
        val (from, to) = range(Period.WEEK, now, zone, firstDay)
        val song = stats.topSongs(from, to, 20).mergeUploads().firstOrNull() ?: return ReplayWeek()
        val artist = stats.topArtists(from, to, 1).firstOrNull()
        return ReplayWeek(song, artist, artist?.let { photo(it.artistId, it.artistName) })
    }

    /**
     * What the widget shows: this week's [fresh] answer; while history is [paused] and the week has nothing (no plays
     * are kept), the [last] one shown; when the plays couldn't be read (null), the last one too, never an error.
     */
    fun shown(fresh: ReplayWeek?, last: ReplayWeek?, paused: Boolean): ReplayWeek = when {
        fresh == null -> last ?: ReplayWeek()
        fresh.isEmpty && paused -> last ?: fresh
        else -> fresh
    }

    /** The song's line under its title: plays and time, as Replay says them. */
    fun songStat(song: SongPlays, hours: Boolean): String = trp(R.plurals.n_plays, song.plays, song.plays) + " · " + listenTime(song.ms, hours)

    /** Lines the daily redraw up (once; a second call keeps the first). */
    fun schedule(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<ReplayWidgetWorker>(1, TimeUnit.DAYS).build(),
            )
        }
    }

    /** The last Replay widget of one kind went: the daily redraw stops unless one of the other kind is still placed. */
    fun unscheduleIfNone(context: Context) {
        if (placed(context.applicationContext).isNotEmpty()) return
        runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK) }
    }

    /** Draws every placed Replay widget again (off the main thread). Cheap when none is placed. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        if (placed(app).isEmpty()) return
        scope.launch { runCatching { draw(app) } }
    }

    /** Reads the week and draws every placed Replay widget. */
    suspend fun draw(context: Context) = lock.withLock {
        val app = context.applicationContext
        val placed = placed(app)
        if (placed.isEmpty()) return@withLock
        val manager = AppWidgetManager.getInstance(app) ?: return@withLock
        val c = app.container
        val fresh = runCatching {
            week(c.imports.replay(), photo = { id, name -> c.library.artistPhoto(c.library.artistThumbs.value, id, name) })
        }.getOrNull()
        val paused = runCatching { com.prism.music.data.HistoryPause.paused(c.settings.current.behavior) }.getOrDefault(false)
        val w = shown(fresh, last(app), paused)
        if (fresh != null && !fresh.isEmpty) save(app, fresh)
        val hours = runCatching { c.settings.current.replayHours }.getOrDefault(false)
        val white = Widgets.whiteLight(app)
        val cover = w.song?.let { s -> (com.prism.music.data.PlaylistCovers.artOf(s.toSong()) ?: s.thumbnail)?.let { Widgets.squareCover(app, it, 168, 0.14f) } }
        val photo = w.artistPhoto?.let { Widgets.squareCover(app, it, 144, 0.5f) }
        for ((provider, ids) in placed) for (id in ids) {
            runCatching { manager.updateAppWidget(id, views(app, manager, id, provider == ReplayWideWidget::class.java, w, cover, photo, hours, white)) }
        }
    }

    /** From this height (dp) the song widget has its cover above the title; shorter, the compact one (cover beside its label). */
    const val TALL_DP = 160

    /**
     * The layout an Android 11 or older launcher gets, from the size it says in the options ([minWidth], and the
     * [height] it is drawn at, both dp). A launcher that hasn't said (0) gets the widget's own: the wide one wide.
     */
    fun layoutFor(wideWidget: Boolean, minWidth: Int, height: Int): Int = when {
        (if (minWidth <= 0) wideWidget else minWidth >= WIDE_DP) -> R.layout.widget_replay
        height in 1 until TALL_DP -> R.layout.widget_replay_compact
        else -> R.layout.widget_replay_small
    }

    private fun views(
        context: Context, manager: AppWidgetManager, id: Int, wideWidget: Boolean, w: ReplayWeek, cover: Bitmap?, photo: Bitmap?, hours: Boolean, white: Boolean,
    ): RemoteViews {
        // Android 12+ picks the layout by the size it's drawn at; older launchers say the size in the options.
        if (Build.VERSION.SDK_INT >= 31) return RemoteViews(
            mapOf(
                SizeF(40f, 40f) to views(context, R.layout.widget_replay_compact, w, cover, photo, hours, white),
                SizeF(40f, TALL_DP.toFloat()) to views(context, R.layout.widget_replay_small, w, cover, photo, hours, white),
                SizeF(WIDE_DP.toFloat(), 40f) to views(context, R.layout.widget_replay, w, cover, photo, hours, white),
            ),
        )
        val options = manager.getAppWidgetOptions(id)
        // Upright, a widget is its min width wide and its max height tall.
        val layout = layoutFor(wideWidget, options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))
        return views(context, layout, w, cover, photo, hours, white)
    }

    /** One widget: [wide] with the artist beside the song. Its words come from [w]; [white]: White light. */
    fun views(context: Context, wide: Boolean, w: ReplayWeek, cover: Bitmap?, photo: Bitmap?, hours: Boolean, white: Boolean): RemoteViews =
        views(context, if (wide) R.layout.widget_replay else R.layout.widget_replay_small, w, cover, photo, hours, white)

    /** One widget in [layout] (wide, small or compact). */
    fun views(context: Context, layout: Int, w: ReplayWeek, cover: Bitmap?, photo: Bitmap?, hours: Boolean, white: Boolean): RemoteViews =
        RemoteViews(context.packageName, layout).apply {
            val wide = layout == R.layout.widget_replay
            val open = PendingIntent.getActivity(
                context, 30,
                // Replay (MainActivity: prism://replay).
                Intent(context, com.prism.music.PrismActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("prism://replay"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            setOnClickPendingIntent(R.id.rp_open, open)
            val song = w.song
            setViewVisibility(R.id.rp_content, if (song == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.rp_empty, if (song == null) View.VISIBLE else View.GONE)
            // White light: the spectrum dash in white, like the other widgets' rings.
            if (white) setInt(R.id.rp_dash, "setColorFilter", 0xFFFFFFFF.toInt())
            if (song == null) {
                setTextViewText(R.id.rp_empty_text, tr(R.string.widget_replay_empty))
                return@apply
            }
            setTextViewText(R.id.rp_song_label, tr(R.string.widget_replay_song_label))
            setTextViewText(R.id.rp_title, song.title)
            setTextViewText(R.id.rp_artist, song.artistName)
            setContentDescription(R.id.rp_open, tr(R.string.widget_replay_open) + ". " + tr(R.string.widget_replay_song_label) + ": " + song.title + ", " + song.artistName)
            val pad = ((if (layout == R.layout.widget_replay_compact) 10 else 14) * context.resources.displayMetrics.density).toInt()
            if (cover != null) {
                setImageViewBitmap(R.id.rp_song_art, cover)
                setViewPadding(R.id.rp_song_art, 0, 0, 0, 0)
            } else {
                setImageViewResource(R.id.rp_song_art, R.drawable.ic_notification)
                setViewPadding(R.id.rp_song_art, pad, pad, pad, pad)
            }
            if (!wide) return@apply
            setTextViewText(R.id.rp_stat, songStat(song, hours))
            val artist = w.artist
            setViewVisibility(R.id.rp_artist_box, if (artist == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.rp_divider, if (artist == null) View.GONE else View.VISIBLE)
            if (artist == null) return@apply
            setTextViewText(R.id.rp_artist_label, tr(R.string.widget_replay_artist_label))
            setTextViewText(R.id.rp_artist_name, artist.artistName)
            setTextViewText(R.id.rp_artist_time, listenTime(artist.ms, hours))
            setContentDescription(
                R.id.rp_open,
                tr(R.string.widget_replay_open) + ". " + tr(R.string.widget_replay_song_label) + ": " + song.title + ", " + song.artistName +
                    ". " + tr(R.string.widget_replay_artist_label) + ": " + artist.artistName,
            )
            val small = (7 * context.resources.displayMetrics.density).toInt()
            if (photo != null) {
                setImageViewBitmap(R.id.rp_artist_photo, photo)
                setViewPadding(R.id.rp_artist_photo, 0, 0, 0, 0)
            } else {
                setImageViewResource(R.id.rp_artist_photo, R.drawable.ic_notification)
                setViewPadding(R.id.rp_artist_photo, small, small, small, small)
            }
        }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun last(context: Context): ReplayWeek? = prefs(context).getString("last", null)?.let {
        runCatching { json.decodeFromString(ReplayWeek.serializer(), it) }.getOrNull()
    }

    private fun save(context: Context, w: ReplayWeek) {
        prefs(context).edit().putString("last", json.encodeToString(ReplayWeek.serializer(), w)).apply()
    }
}

// ============================================================================ WidgetOptions.kt

/**
 * A widget's background (1.7.7): as its style draws it, a color of yours, the cover's color, or see-through; #262
 * (1.8.8.5): or the wallpaper's colors, Android 12+ only ([shown]).
 */
enum class WidgetBackground(val label: String) {
    DESIGN(tr(R.string.as_designed)), COLOR(tr(R.string.your_color)), COVER(tr(R.string.the_cover_s_color)), CLEAR(tr(R.string.see_through)),
    WALLPAPER(tr(R.string.widget_wallpaper_colors));

    companion object {
        /** The choices this phone offers: the wallpaper's colors only from Android 12 ([sdk]), where Android makes them. */
        fun shown(sdk: Int = android.os.Build.VERSION.SDK_INT): List<WidgetBackground> = entries.filter { it != WALLPAPER || sdk >= 31 }
    }
}

/** The widget's words: as its style has them, or always white or black. */
enum class WidgetText(val label: String) { AUTO(tr(R.string.as_designed)), WHITE(tr(R.string.white)), BLACK(tr(R.string.black)) }

/**
 * The play button's and progress line's color (1.7.9, Reddit: "a setting to change THIS color?"): your light, as
 * before, or white, the cover's color, or one of yours. A widget's views can only be tinted from Android 12 on.
 */
enum class WidgetButtons(val label: String) { LIGHT(tr(R.string.your_light)), WHITE(tr(R.string.white)), COVER(tr(R.string.the_cover_s_color)), COLOR(tr(R.string.your_color)) }

/**
 * One placed widget's own settings (1.7.7, W1): two Prism widgets on a home screen can look different. Stored per
 * appWidgetId; a widget without any looks as its style was designed, as before 1.7.7.
 */
@Serializable
data class WidgetOptions(
    val background: WidgetBackground = WidgetBackground.DESIGN,
    /** [WidgetBackground.COLOR]'s color. */
    val color: Int = 0xFF1B1B22.toInt(),
    /** How solid the background is (0.2 … 1), for Your color and the cover's color. */
    val opacity: Float = 1f,
    val text: WidgetText = WidgetText.AUTO,
    val cover: Boolean = true,
    val like: Boolean = true,
    val skips: Boolean = true,
    val progress: Boolean = true,
    val buttons: WidgetButtons = WidgetButtons.LIGHT,
    /** [WidgetButtons.COLOR]'s color. */
    val buttonColor: Int = 0xFFFFFFFF.toInt(),
) {
    val isDefault: Boolean get() = this == WidgetOptions()
}

/** Where each widget's [WidgetOptions] are kept ("widget_options" prefs, one JSON per id). */
object WidgetOptionsStore {
    private fun prefs(context: Context) = context.getSharedPreferences("widget_options", Context.MODE_PRIVATE)
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    fun get(context: Context, id: Int): WidgetOptions =
        prefs(context).getString(id.toString(), null)?.let { runCatching { json.decodeFromString(WidgetOptions.serializer(), it) }.getOrNull() }
            ?: WidgetOptions()

    fun set(context: Context, id: Int, o: WidgetOptions) {
        prefs(context).edit().apply { if (o.isDefault) remove(id.toString()) else putString(id.toString(), json.encodeToString(WidgetOptions.serializer(), o)) }.apply()
    }

    /** The widgets taken off the home screen forget their settings. */
    fun remove(context: Context, ids: IntArray) {
        prefs(context).edit().apply { ids.forEach { remove(it.toString()) } }.apply()
    }
}
