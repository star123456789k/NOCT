package com.prism.music.data.looks

import android.content.Context
import com.prism.music.R
import com.prism.music.tr
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** One Look in the community gallery's index (themes/index.json in Prism's GitHub repository). */
@Serializable
data class GalleryEntry(
    val id: String,
    val name: String,
    /** Who made it (their GitHub name). */
    val by: String = "",
    val note: String = "",
    /** The Look as a code (`PRISMLOOK1:…`): every entry has one, so its card can be drawn without a download. */
    val code: String,
    /** A `.prismlook` file beside the index, for a Look with its own photos or font; downloaded only when it's used. */
    val file: String? = null,
)

@Serializable
private data class GalleryIndex(val format: Int = 1, val looks: List<GalleryEntry> = emptyList())

/** A gallery Look: its entry, and the Look its code makes (checked like any shared Look). */
data class GalleryLook(val entry: GalleryEntry, val look: Look)

/**
 * The community gallery (1.7.3): Looks people add to Prism's GitHub repository (themes/, by pull request, each one
 * looked at before it's added). Prism downloads the index only when the listener opens the gallery (and again after
 * [MAX_AGE_MS]); GitHub sees a download, nothing else is sent. Each Look is checked exactly as a shared one is.
 */
class LookGallery(private val http: OkHttpClient, private val dir: File, private val kinds: () -> Map<String, Char>) {
    private val file get() = File(dir, "gallery.json")
    @Volatile private var cached: List<GalleryLook>? = null

    /** The gallery's Looks; [refresh] asks GitHub even when the copy on the phone is recent. */
    suspend fun looks(refresh: Boolean = false): List<GalleryLook> = withContext(Dispatchers.IO) {
        if (!refresh) cached?.let { return@withContext it }
        val stale = refresh || !file.isFile || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS
        if (stale) runCatching {
            val text = get("$RAW/index.json", MAX_INDEX)
            parse(text, kinds()) // only a readable index replaces the one kept
            dir.mkdirs()
            file.writeText(text)
        }.onFailure { if (!file.isFile) throw it }
        parse(file.readText(), kinds()).also { cached = it }
    }

    /** [g]'s whole Look: from its code, or its .prismlook file (with photos and font) when it has one. */
    suspend fun fetch(g: GalleryLook, store: LookStore): Look = withContext(Dispatchers.IO) {
        val name = g.entry.file ?: return@withContext g.look
        val bytes = getBytes("$RAW/$name", LookStore.MAX_FILE + 64 * 1024)
        store.readFile(bytes.inputStream()).copy(name = g.look.name, note = g.look.note)
    }

    private fun get(url: String, max: Long): String = getBytes(url, max).decodeToString()

    private fun getBytes(url: String, max: Long): ByteArray =
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException(tr(R.string.github_answered_http, resp.code))
            val body = resp.body
            if (body.contentLength() > max) throw IOException(tr(R.string.that_s_too_big_for_a))
            val out = java.io.ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > max) throw IOException(tr(R.string.that_s_too_big_for_a))
                }
            }
            out.toByteArray()
        }

    companion object {
        /** Where the gallery lives: Prism's repository on GitHub. */
        const val RAW = "https://raw.githubusercontent.com/Yigder/Prism/main/themes"
        /** Where to read how to add a Look. */
        const val ADD_YOURS = "https://github.com/Yigder/Prism/tree/main/themes"
        const val MAX_AGE_MS = 6L * 3600 * 1000
        private const val MAX_INDEX = 1L * 1024 * 1024
        private val json = Json { ignoreUnknownKeys = true }
        private val ID = Regex("[a-z0-9][a-z0-9-]{0,39}")

        /**
         * The index's Looks that can be used: a sensible id (once), a code that reads as a Look, and a file (if any) named
         * `<id>.prismlook`. Names and notes are kept short; anything else is skipped rather than failing the gallery.
         */
        fun parse(text: String, kinds: Map<String, Char>): List<GalleryLook> {
            val index = json.decodeFromString(GalleryIndex.serializer(), text)
            if (index.format > 1) throw IOException(tr(R.string.the_gallery_needs_a_newer_prism))
            val seen = HashSet<String>()
            return index.looks.mapNotNull { e ->
                if (!ID.matches(e.id) || !seen.add(e.id)) return@mapNotNull null
                if (e.file != null && e.file != "${e.id}.${LookStore.FILE_EXTENSION}") return@mapNotNull null
                val look = LookCode.decode(e.code, kinds) ?: return@mapNotNull null
                val by = e.by.filter { it.isLetterOrDigit() || it in "-_ ." }.take(39)
                val note = e.note.filter { !it.isISOControl() }.take(80)
                GalleryLook(
                    e.copy(by = by, note = note),
                    look.copy(
                        id = "gallery-${e.id}", name = e.name.filter { !it.isISOControl() }.trim().take(Look.MAX_NAME).ifBlank { look.name },
                        note = listOfNotNull(by.takeIf { it.isNotBlank() }?.let { tr(R.string.by_2, it) }, note.takeIf { it.isNotBlank() }).joinToString(" · "),
                    ),
                )
            }
        }
    }
}

// ============================================================================ SeasonPrompt.kt

/**
 * Holiday Mode (1.8.0): the first time Prism is opened in a seasonal month (after setting up and the tour), it asks once
 * whether to put the season's Look on. Either answer, or closing the question, counts as asked: it doesn't come back for
 * that season that year; next year it asks once more. Kept in the "prompts" preferences with Prism's other one-time
 * questions (and in backups with them).
 */
object SeasonPrompt {
    private const val PREFS = "prompts"
    private const val ASKED = "season_asked"

    /** The key of [season]'s question in [date]'s year ("HARVEST:2026"). */
    fun key(season: Season, date: LocalDate): String = "${season.name}:${date.year}"

    /**
     * The season to ask about on [date], or null: none when it isn't a seasonal month, it's been asked this season
     * ([asked]), Prism isn't set up yet ([onboarded]), or the listener is already on the season's Look ([currentLook]).
     */
    fun due(date: LocalDate, asked: Set<String>, onboarded: Boolean, currentLook: String?): Season? {
        val season = Seasons.current(date) ?: return null
        if (!onboarded || key(season, date) in asked || currentLook == season.lookId) return null
        return season
    }

    fun asked(context: Context): Set<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(ASKED, emptySet()).orEmpty()

    /** Records [season]'s question as asked for [date]'s year, whatever the answer. */
    fun markAsked(context: Context, season: Season, date: LocalDate) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(ASKED, asked(context) + key(season, date)).apply()
    }
}

// ============================================================================ Seasons.kt

/**
 * Prism's seasonal Looks (1.8.0): Harvest for Thanksgiving in November, Holiday for Christmas in December. Each is only
 * offered in its own month, in the phone's own time zone; outside it its Look, its light and its background are out of
 * the pickers, and a listener still on it at the turn goes back to the Look they had before ([LookStore.endSeasons]).
 */
enum class Season(
    /** Its built-in Look's id ([BuiltInLooks]). */
    val lookId: String,
    val month: Month,
    /** Its background's name (`Backdrop`). */
    val backdrop: String,
    /** Its split light's preset key (`SpectrumPresets`). */
    val light: String,
) {
    HARVEST("harvest", Month.NOVEMBER, "HARVEST", "HARVEST"),
    HOLIDAY("holiday", Month.DECEMBER, "HOLIDAY", "HOLIDAY");

    /** Whether [date] (a local date) is in this season. */
    fun contains(date: LocalDate): Boolean = date.month == month

    /** The year of this season's last month before [date] (it may be [date]'s own year or the year before). */
    fun lastYearBefore(date: LocalDate): Int = if (date.monthValue > month.value) date.year else date.year - 1
}

object Seasons {
    /** The clock seasons are read from; tests set a fixed one (null: the phone's clock and time zone, read each time). */
    @Volatile var clock: Clock? = null

    /** Today, on the phone's clock in its own time zone (or the test's [clock]). */
    fun today(): LocalDate = LocalDate.now(clock ?: Clock.systemDefaultZone())

    /** The local date at [instant] in [zone]. */
    fun dateAt(instant: Instant, zone: ZoneId): LocalDate = instant.atZone(zone).toLocalDate()

    /** The season [date] is in, if any. */
    fun current(date: LocalDate = today()): Season? = Season.entries.firstOrNull { it.contains(date) }

    /** The season whose Look is [lookId], if it's a seasonal one. */
    fun of(lookId: String?): Season? = Season.entries.firstOrNull { it.lookId == lookId }

    /** The season whose background is [backdrop] (a `Backdrop` name), if it's a seasonal one. */
    fun ofBackdrop(backdrop: String?): Season? = Season.entries.firstOrNull { it.backdrop == backdrop }

    /** The season whose light preset is [key], if it's a seasonal one. */
    fun ofLight(key: String?): Season? = Season.entries.firstOrNull { it.light == key }

    /** Whether the Look [lookId] may be shown on [date]: every Look but a seasonal one out of its month. */
    fun shown(lookId: String, date: LocalDate = today()): Boolean = of(lookId)?.contains(date) ?: true

    /** The seasons over by [date], each with the key of its last turn ("HARVEST:2026"), so each ends only once. */
    fun ended(date: LocalDate): List<Pair<Season, String>> =
        Season.entries.filter { !it.contains(date) }.map { it to "${it.name}:${it.lastYearBefore(date)}" }
}

// ============================================================================ SunClock.kt

/**
 * Sunrise and sunset for a Look schedule (1.7.3), worked out on the phone with no location: the time zone's main place
 * ([ZonePlaces]) stands in for where the phone is, which is close enough for "light by day, dark by night".
 */
object SunClock {
    /** Day or night: which of a schedule's two Looks is on. */
    enum class Part { DAY, NIGHT }

    /** A change from one part to the other at [at]. */
    data class Turn(val at: Instant, val to: Part)

    /**
     * Sunrise and sunset (as instants) on [date] at [lat], [lon], by NOAA's solar equations; a null means the sun doesn't
     * rise (polar night) or set (midnight sun) that day.
     */
    fun sunriseSunset(date: LocalDate, lat: Double, lon: Double): Pair<Instant?, Instant?> {
        val g = 2 * PI / 365 * (date.dayOfYear - 1)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
            0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val phi = Math.toRadians(lat)
        val x = cos(Math.toRadians(90.833)) / (cos(phi) * cos(decl)) - tan(phi) * tan(decl)
        if (x > 1 || x < -1) return null to null
        val ha = Math.toDegrees(acos(x))
        val midnight = date.atStartOfDay(ZoneId.of("UTC")).toInstant()
        fun at(minutes: Double) = midnight.plusSeconds((minutes * 60).toLong())
        return at(720 - 4 * (lon + ha) - eqTime) to at(720 - 4 * (lon - ha) - eqTime)
    }

    /** Whether the sun stays up all day on [date] (midnight sun) rather than down (polar night). Only asked when it doesn't rise or set. */
    private fun sunUpAllDay(date: LocalDate, lat: Double): Boolean {
        val g = 2 * PI / 365 * (date.dayOfYear - 1)
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g)
        return (lat > 0) == (decl > 0)
    }

    /**
     * The turns around [now]: the last one before it (which part is on) and the next one after it. [sun] uses sunrise and
     * sunset at [place]; otherwise [dayAt] and [nightAt], minutes after midnight in [zone].
     */
    fun around(now: Instant, zone: ZoneId, sun: Boolean, dayAt: Int, nightAt: Int, place: Pair<Double, Double>): Pair<Turn, Turn> {
        val today = now.atZone(zone).toLocalDate()
        val turns = (-2L..2L).flatMap { d ->
            val date = today.plusDays(d)
            if (sun) {
                val (rise, set) = sunriseSunset(date, place.first, place.second)
                if (rise == null || set == null) {
                    // No sunrise or sunset: the day is all one part, from its start.
                    listOf(Turn(date.atStartOfDay(zone).toInstant(), if (sunUpAllDay(date, place.first)) Part.DAY else Part.NIGHT))
                } else listOf(Turn(rise, Part.DAY), Turn(set, Part.NIGHT))
            } else listOf(
                Turn(ZonedDateTime.of(date, LocalTime.of(dayAt / 60 % 24, dayAt % 60), zone).toInstant(), Part.DAY),
                Turn(ZonedDateTime.of(date, LocalTime.of(nightAt / 60 % 24, nightAt % 60), zone).toInstant(), Part.NIGHT),
            )
        }.sortedBy { it.at }
        val last = turns.lastOrNull { !it.at.isAfter(now) } ?: turns.first()
        val next = turns.firstOrNull { it.at.isAfter(now) && it.to != last.to } ?: turns.last()
        return last to next
    }
}

/**
 * Each time zone's main place (latitude, longitude), from the tz database's zone1970.tab and its old names from
 * `backward` (public domain), in assets/looks/zones.txt. A zone that isn't listed is placed by its UTC offset.
 */
object ZonePlaces {
    @Volatile private var table: Map<String, String>? = null

    fun load(lines: Sequence<String>): Map<String, String> = lines
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { l -> l.split('\t').takeIf { it.size >= 2 }?.let { f -> f[0] to f.drop(1).joinToString("\t") } }
        .toMap()

    fun of(context: android.content.Context, zone: ZoneId): Pair<Double, Double> {
        val t = table ?: runCatching {
            context.assets.open("looks/zones.txt").bufferedReader().useLines { load(it) }
        }.getOrDefault(emptyMap()).also { table = it }
        return of(t, zone)
    }

    fun of(t: Map<String, String>, zone: ZoneId): Pair<Double, Double> {
        var id = zone.id
        repeat(4) {
            val row = t[id] ?: return@repeat
            if (row.startsWith("=")) { id = row.substring(1); return@repeat }
            val f = row.split('\t')
            val lat = f.getOrNull(0)?.toDoubleOrNull()
            val lon = f.getOrNull(1)?.toDoubleOrNull()
            if (lat != null && lon != null) return lat to lon
        }
        // Not listed: the longitude the zone's offset belongs to (15° an hour), at a middling northern latitude.
        val offset = zone.rules.getStandardOffset(Instant.now()).totalSeconds
        return 40.0 to offset / 240.0
    }
}
