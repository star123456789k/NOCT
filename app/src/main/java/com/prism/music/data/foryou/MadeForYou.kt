package com.prism.music.data.foryou

import android.content.Context
import android.util.Log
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
import com.prism.music.data.Notifications
import com.prism.music.data.db.ReleaseEntity
import com.prism.music.data.innertube.arr
import com.prism.music.data.innertube.str
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.ArtistPage
import com.prism.music.data.model.Song
import com.prism.music.tr
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit
import kotlin.math.exp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * The thinking behind Prism's mixes, apart from where the data comes from (so it's unit-tested): which of the
 * listener's artists belong together ([clusters]), how a mix mixes the songs they know with ones they don't
 * ([interleave]), and what the time-of-day mix is called ([TimeBucket]).
 */
object MadeForYou {
    const val RADAR = "radar"
    const val TIME = "time"
    fun daily(n: Int) = "daily:$n"
    const val MAX_DAILY = 6

    /**
     * A Daily Mix (1.7.9): 50 songs, half of them new to the listener, found from three of the day's familiar picks.
     * A mix of few artists lets each of them more songs (a one-artist mix is mostly that artist, with new ones like
     * them), a mix of many keeps each to a handful.
     */
    fun dailyRecipe(id: String, artists: Int): MixMaker.Recipe {
        val size = 50
        val share = 0.5
        val perArtist = maxOf(4, kotlin.math.ceil(size * (1 - share) / artists.coerceAtLeast(1)).toInt() + 2)
        return MixMaker.Recipe(id, size, share, seeds = 3, perArtist = perArtist)
    }

    /** The time-of-day mix: 30 songs, mostly what's played at this time, with new ones like them. */
    val timeRecipe = MixMaker.Recipe(TIME, size = 30, freshShare = 0.4, seeds = 2, perArtist = 4)

    /** A play, as the mixes see it. */
    data class Play(val songId: String, val artist: String, val at: Long, val weight: Double = 1.0)

    /** A group of artists that go together, heaviest listening first; [weight] is the group's share of the listening. */
    data class Cluster(val artists: List<String>, val weight: Double)

    /**
     * Groups the listener's artists into up to [max] clusters that go together: artists in the same genre and artists
     * played one after the other more often than chance are close. Average-linkage clustering over the
     * [top] most played artists (recent plays count most); small groups are dropped unless an artist is big alone.
     */
    fun clusters(plays: List<Play>, genres: Map<String, String?>, now: Long, max: Int = MAX_DAILY, top: Int = 40): List<Cluster> {
        if (plays.isEmpty()) return emptyList()
        val weight = artistWeights(plays, now)
        val artists = topArtists(plays, now, top)
        if (artists.isEmpty()) return emptyList()
        val index = artists.withIndex().associate { it.value to it.index }
        val n = artists.size

        // Played next to each other (one straight after the other, within a sitting), against what chance would give:
        // a shuffled library puts any two artists side by side now and then, a listener who plays them together
        // does it far more often. [lift] 1 is chance; the closeness only counts what's above it.
        val adjacent = Array(n) { DoubleArray(n) }
        val ends = DoubleArray(n)
        var pairs = 0.0
        var prev: Play? = null
        for (p in plays.sortedBy { it.at }) {
            val q = prev
            prev = p
            if (q == null || p.at - q.at > SITTING_GAP_MS || q.artist == p.artist) continue
            val a = index[q.artist] ?: continue
            val b = index[p.artist] ?: continue
            adjacent[a][b] += 1.0; adjacent[b][a] += 1.0
            ends[a] += 1.0; ends[b] += 1.0
            pairs += 1.0
        }

        val sim = Array(n) { a ->
            DoubleArray(n) { b ->
                if (a == b) 1.0 else {
                    val ga = genres[artists[a]]; val gb = genres[artists[b]]
                    val genre = when { ga == null || gb == null -> UNKNOWN_GENRE; ga == gb -> 1.0; else -> 0.0 }
                    val expected = if (pairs == 0.0) 0.0 else ends[a] * ends[b] / (2 * pairs)
                    val lift = if (expected <= 0.0) 0.0 else adjacent[a][b] / expected
                    // Twice chance or more counts in full; a single meeting proves nothing. An artist with too few plays
                    // beside others to tell gets the benefit of the doubt, so it can still join others of its genre.
                    val measured = if (adjacent[a][b] < 2) 0.0 else ((lift - 1) / (LIFT_FULL - 1)).coerceIn(0.0, 1.0)
                    val co = if (minOf(ends[a], ends[b]) < THIN_EVIDENCE) maxOf(measured, BENEFIT_OF_DOUBT) else measured
                    GENRE_WEIGHT * genre + (1 - GENRE_WEIGHT) * co
                }
            }
        }
        val groups = (0 until n).map { mutableListOf(it) }.toMutableList()
        while (groups.size > 1) {
            var best = -1.0; var bi = -1; var bj = -1
            for (i in groups.indices) for (j in i + 1 until groups.size) {
                var s = 0.0
                for (a in groups[i]) for (b in groups[j]) s += sim[a][b]
                s /= groups[i].size * groups[j].size
                if (s > best) { best = s; bi = i; bj = j }
            }
            if (best < MERGE_AT) break
            groups[bi].addAll(groups[bj]); groups.removeAt(bj)
        }
        val total = weight.values.sum().takeIf { it > 0 } ?: return emptyList()
        return groups
            .map { g -> Cluster(g.sortedByDescending { weight[artists[it]] }.map { artists[it] }, g.sumOf { weight[artists[it]] ?: 0.0 } / total) }
            .filter { it.weight >= if (it.artists.size == 1) SOLO_MIN else GROUP_MIN }
            .sortedByDescending { it.weight }
            .take(max)
    }

    /** Each artist's listening, recent plays counting most (a month's half-life, roughly). */
    fun artistWeights(plays: List<Play>, now: Long): Map<String, Double> {
        val weight = HashMap<String, Double>()
        for (p in plays) weight.merge(p.artist, p.weight * exp(-(now - p.at) / (30.0 * DAY)), Double::plus)
        return weight
    }

    /** The [top] artists [clusters] works with (look their genres up first). */
    fun topArtists(plays: List<Play>, now: Long, top: Int = 40): List<String> =
        artistWeights(plays, now).entries.sortedByDescending { it.value }.take(top).map { it.key }

    /**
     * A mix's order: the songs the listener knows with new ones between them, two new in every five (so it's mostly
     * familiar, never a run of strangers), and the same artist never twice in a row where it can be helped.
     */
    fun <T> interleave(known: List<T>, fresh: List<T>, size: Int, artistOf: (T) -> String): List<T> {
        val out = ArrayList<T>(size)
        var k = 0; var f = 0
        while (out.size < size && (k < known.size || f < fresh.size)) {
            val wantFresh = out.size % 5 == 2 || out.size % 5 == 4
            out += when {
                wantFresh && f < fresh.size -> fresh[f++]
                k < known.size -> known[k++]
                else -> fresh[f++]
            }
        }
        // Same artist twice running: swap the second with the next song by someone else.
        for (i in 1 until out.size) {
            if (artistOf(out[i]) != artistOf(out[i - 1])) continue
            val j = (i + 1 until out.size).firstOrNull { artistOf(out[it]) != artistOf(out[i - 1]) } ?: continue
            val t = out[i]; out[i] = out[j]; out[j] = t
        }
        return out
    }

    /** "A, B and C", "A and more" style: up to three names, then "and more". */
    fun namesLine(names: List<String>): String = when {
        names.isEmpty() -> ""
        names.size == 1 -> names[0]
        names.size == 2 -> tr(R.string.and, names[0], names[1])
        names.size == 3 -> tr(R.string.and_2, names[0], names[1], names[2])
        else -> tr(R.string.and_more_5, names[0], names[1], names[2])
    }

    /** The parts of the day the time-of-day mix follows. */
    enum class TimeBucket(val label: String, val hours: IntRange) {
        MORNING("morning", 5..10),
        AFTERNOON("afternoon", 11..16),
        EVENING("evening", 17..20),
        NIGHT("night", 21..23),
        LATE("late-night", 0..4);

        operator fun contains(hour: Int) = hour in hours

        /** The part of the day in the listener's language, for the mix's name. */
        val shown: String get() = tr(when (this) { MORNING -> R.string.time_morning; AFTERNOON -> R.string.time_afternoon; EVENING -> R.string.time_evening; NIGHT -> R.string.time_night; LATE -> R.string.time_late })

        companion object {
            fun of(hour: Int): TimeBucket = entries.first { hour in it.hours }
        }
    }

    /** "Your Tuesday late-night hip-hop" (or "… mix" without a clear genre). */
    fun timeTitle(weekday: String, bucket: TimeBucket, genre: String?): String =
        tr(R.string.your, weekday, bucket.shown, genre?.takeIf { it.isNotBlank() }?.let { com.prism.music.data.meta.Genres.word(it) } ?: tr(R.string.mix_word))

    /**
     * What a mix can be called by: the genre of more than half its songs whose genre is known, with at least half its
     * songs known. Null otherwise ("… mix"): a plurality named a mix of 15 rock songs, 10 indie and 3 hip-hop "indie".
     */
    fun mainGenre(genres: List<String?>): String? {
        val known = genres.filterNotNull()
        if (known.isEmpty() || known.size * 2 < genres.size) return null
        val (top, count) = known.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        return top.takeIf { count * 2 > known.size }
    }

    const val DAY = 86_400_000.0
    private const val SITTING_GAP_MS = 30 * 60_000L
    /**
     * How much sharing a genre counts against being played in the same sittings: genre leads, since a shuffled
     * library puts every artist in the same sitting. Two artists in different genres can't group on sittings alone, and two in the
     * same (coarse) genre still need to be played together a little: metalcore and the Beatles are both \"Rock\".
     */
    private const val GENRE_WEIGHT = 0.45
    /** An artist whose genre isn't known: neither close nor far on that score. */
    private const val UNKNOWN_GENRE = 0.3
    private const val MERGE_AT = 0.5
    /** Played side by side this many times more often than chance: as close as listening can make two artists. */
    private const val LIFT_FULL = 2.0
    /** Fewer plays beside other artists than this can't say who an artist goes with. */
    private const val THIN_EVIDENCE = 6.0
    /** What such an artist's closeness by listening counts as: enough to join its genre, not to cross genres. */
    private const val BENEFIT_OF_DOUBT = 0.2
    /** A group needs this share of the listening to make a mix; one artist alone needs more. */
    private const val GROUP_MIN = 0.04
    private const val SOLO_MIN = 0.08
}

// ============================================================================ MixMaker.kt

/**
 * How a mix is made (1.7.9), apart from where its data comes from, so a week of mixes can be tried in a test:
 * 1. **Familiar**: songs the listener knows that fit the mix, drawn by weighted chance ([Variety.sample]) from all of
 *    them, each held back while it rests ([Variety.rest]: heard lately, on repeat, served in the last few days'
 *    mixes). Before, it was the same top thirty every day.
 * 2. **New**: found from a few of today's familiar picks (so the seeds change with them) through three ways at once:
 *    YouTube Music's radio of the song, its Related tab ("You might also like") and its similar artists' top songs. A
 *    song several of them agree on counts more. Nothing played in the last 90 days, nothing turned down
 *    ([RecFeedback]), and artists whose recommendations get skipped count for less. Drawn by chance as well, best
 *    weighted, so two days' new songs aren't the same.
 * 3. **Order**: [Variety.arrange]: new songs spread through it at [Recipe.freshShare], each artist a few times at most
 *    and never twice running, the mix's own artists taking turns.
 */
class MixMaker(private val sources: Sources) {
    interface Sources {
        suspend fun radio(seed: Song): List<Song>
        suspend fun related(seed: Song): com.prism.music.data.model.Related
        suspend fun artistTop(artist: ArtistItem): List<Song>
    }

    /** A song the listener knows, with what [Variety.rest] needs. */
    data class Known(
        val song: Song,
        /** How likely they are to want it now (PlayLikelihood), 0..1. */
        val score: Double,
        val playsLately: Int = 0,
        val hoursSinceLast: Double? = null,
        val servedDaysAgo: Int? = null,
    )

    /** What the maker knows of the listener, built once per run. */
    class Taste(
        val known: List<Known>,
        /** Songs (and same-song keys, [LocalRadio.sameSong]) played in the last 90 days: never offered as new. */
        val played: Set<String>,
        /** Left out of recommendations (disliked, excluded, turned down). [known] = the listener knows it. */
        val refused: (Song, Boolean) -> Boolean,
        /** 0..0.8: how much an artist's recommended songs get skipped ([RecFeedback.artistDoubt]). */
        val artistDoubt: (String) -> Double = { 0.0 },
        /** Days since a song was last offered, for new songs not to be offered again straight away. */
        val servedDaysAgo: (String) -> Int? = { null },
    )

    data class Recipe(
        val id: String,
        val size: Int,
        /** Share of new songs, 0..1. */
        val freshShare: Double,
        /** How many of the day's familiar picks seed the search for new songs. */
        val seeds: Int = 3,
        val perArtist: Int = 4,
        /** Similar artists' top songs looked at, per seed. */
        val similarArtists: Int = 2,
    )

    data class Made(val songs: List<Song>, val familiar: List<Song>, val fresh: List<Song>, val seeds: List<Song>)

    /** A mix of [recipe] from the known songs [fits] picks, made the same all of [day]. */
    suspend fun make(recipe: Recipe, taste: Taste, day: String, fits: (Known) -> Boolean): Made {
        val seed = Variety.daySeed(day, recipe.id)
        val candidates = taste.known.filter { fits(it) && usable(it.song) && !taste.refused(it.song, true) }
            .distinctBy { LocalRadio.sameSong(it.song) }
        val wantFamiliar = (recipe.size * (1 - recipe.freshShare)).toInt() + recipe.size / 10
        // Sharpness 1.5: favourites still come up more often than songs heard once, just not every time.
        val familiar = Variety.sample(candidates, wantFamiliar, seed, sharpness = 1.5) {
            it.score * Variety.rest(it.playsLately, it.hoursSinceLast, it.servedDaysAgo)
        }.map { it.song }
        // Seeds: today's picks, taken in turn across artists, so new songs come from around the whole mix.
        val seeds = Variety.roundRobin(familiar.ifEmpty { candidates.map { it.song } }) { it.primaryArtist }.take(recipe.seeds)
        val mixArtists = candidates.map { it.song.primaryArtist.lowercase() }.toSet()
        val fresh = discover(seeds, recipe, taste, mixArtists, seed, exclude = familiar.map { LocalRadio.sameSong(it) }.toSet())
        val songs = Variety.arrange(familiar, fresh, recipe.size, recipe.freshShare, recipe.perArtist) { it.primaryArtist.lowercase() }
        return Made(songs, familiar, fresh, seeds)
    }

    /**
     * New songs for [seeds]: every way's answers weighed together (a song found by several seeds or ways counts more,
     * earlier in a list counts more), then drawn by weighted chance.
     */
    suspend fun discover(
        seeds: List<Song>, recipe: Recipe, taste: Taste, mixArtists: Set<String>, seed: Long, exclude: Set<String>,
        /** How many to draw: by default what the recipe's share of new songs needs. */
        want: Int = (recipe.size * recipe.freshShare).toInt() + recipe.size / 10,
    ): List<Song> {
        val weight = HashMap<String, Double>()
        val byId = HashMap<String, Song>()
        fun add(list: List<Song>, base: Double) = list.forEachIndexed { rank, s ->
            weight.merge(s.id, base / (1.0 + rank / 8.0), Double::plus)
            byId.putIfAbsent(s.id, s)
        }
        val gate = Semaphore(3)
        val found = coroutineScope {
            seeds.map { s ->
                async {
                    val radio = gate.withPermit { runCatching { sources.radio(s) }.getOrDefault(emptyList()) }
                    val related = gate.withPermit { runCatching { sources.related(s) }.getOrNull() }
                    val similar = related?.artists.orEmpty()
                        .filter { it.title.lowercase() !in mixArtists }
                        .take(recipe.similarArtists)
                        .map { a -> gate.withPermit { runCatching { sources.artistTop(a) }.getOrDefault(emptyList()) } }
                    Triple(radio.filter { it.id != s.id }, related?.songs.orEmpty(), similar)
                }
            }.awaitAll()
        }
        for ((radio, related, similar) in found) {
            add(radio, 1.0)
            add(related, 1.2)
            similar.forEach { add(it.take(6), 0.9) }
        }
        val pool = byId.values.filter { s ->
            usable(s) && s.id !in taste.played && LocalRadio.sameSong(s) !in taste.played && LocalRadio.sameSong(s) !in exclude &&
                !taste.refused(s, false)
        }.distinctBy { LocalRadio.sameSong(it) }
        return Variety.sample(pool, want, seed + 1, sharpness = 1.3) { s ->
            val w = weight[s.id] ?: 0.0
            val artist = s.primaryArtist.lowercase()
            // Someone the mix is about: welcome, a little more than a stranger.
            val near = if (artist in mixArtists) 1.15 else 1.0
            // Offered a day or two ago and not taken up: something else first.
            val served = taste.servedDaysAgo(s.id)?.let { d -> if (d <= 1) 0.25 else if (d <= 3) 0.6 else 1.0 } ?: 1.0
            w * near * served * (1.0 - taste.artistDoubt(s.primaryArtist))
        }
    }

    private fun usable(s: Song) = !s.isVideo && !s.isLive && !s.isEpisode && !s.isLocal && (s.durationSec == 0 || s.durationSec in 60..900)
}

// ============================================================================ RadioTopUp.kt

/**
 * What goes on the end of the queue when autoplay or a radio nears its end ([com.prism.music.playback.PlaybackService.maybeAutoplay]),
 * apart from the player and the network, so a whole session of it can be played through in a test.
 *
 * With "No repeats this session" off (the default) and the radio untuned, this is exactly what 1.8.1 did: one answer
 * from YouTube, today's rests and refusals, [Variety.arrange]. With it on, nothing heard this session goes in, and a radio
 * that runs out of new songs isn't the end of the music: see [next].
 */
object RadioTopUp {
    /** A batch: a few by anyone, never twice running ([Variety.arrange]). */
    const val BATCH = 25
    const val PER_ARTIST = 3
    /** Below this many new songs, a top-up with no repeats looks further. */
    const val ENOUGH = 8
    /** How many more answers it may ask YouTube for in one top-up. */
    const val MAX_ASKS = 4
    /** #461: YouTube's share of a batch with "Your music in the mix: A little" (one song in five yours). */
    const val LITTLE_FRESH = 0.8

    /** One answer of a radio. */
    class Page(val songs: List<Song>, val continuation: String?)

    /** What leaves a song out of any batch: in the queue, heard in the last hours, skipped from a suggestion, not wanted. */
    class Rules(
        val inQueue: Set<String>,
        val heardLately: Set<String>,
        val turnedDown: (Song) -> Boolean,
        /** Not disliked, not excluded, allowed by the explicit filter. */
        val allowed: (Song) -> Boolean,
    )

    /** The batch as 1.8.1 made it, tuned when a [tune] is set. */
    fun batch(
        mine: List<Song>, youtube: List<Song>, songRadio: Boolean, rules: Rules,
        tune: RadioTune = RadioTune(), signals: RadioSignals = RadioSignals(), seed: Long = 0,
        /** #461 (1.8.8.5): "Your music in the mix: A little": about one in five of yours instead of two in five. */
        littleOwn: Boolean = false,
    ): List<Song> {
        // Not what was heard in the last few hours, nor what the listener turned down (skipped at once when a
        // suggestion): YouTube's radio for a favourite brings the same songs back day after day otherwise.
        val theirs = RadioTuner.apply(youtube.filter { it.id !in rules.heardLately && !rules.turnedDown(it) }, tune, signals, seed)
        val own = RadioTuner.apply(mine, tune, signals, seed + 1)
        val base = when {
            songRadio || own.isEmpty() -> 1.0
            theirs.isEmpty() -> 0.0
            // Both: YouTube's radio leads, your own songs that belong with it in between (about two in five; one in
            // five with "A little", #461).
            else -> if (littleOwn) LITTLE_FRESH else 0.6
        }
        // An artist a few times a batch at most, never twice running.
        return Variety.arrange(own, theirs, BATCH, RadioTuner.freshShare(base, tune), PER_ARTIST) { it.primaryArtist.lowercase() }
            .distinctBy { it.id }
            .filter { it.id !in rules.inQueue && rules.allowed(it) }
    }

    /** No repeats: a session's heard songs, and how to ask for more. */
    class NoRepeats(
        val heard: (Song) -> Boolean,
        /** Songs the radio can move on to when its own runs out, most fitting first. */
        val otherSeeds: List<String>,
        /** Asks a radio: its next page with a token, its first without. Null when that failed. Null here: no asking (offline). */
        val ask: (suspend (seed: String, token: String?) -> Page?)?,
        /** Prism's own radio, from the listener's music, for when YouTube's have nothing new. */
        val ownRadio: suspend () -> List<Song>,
        /** The last resort: everything that could come round again, with when it was last heard. */
        val again: () -> List<Song>,
        val heardAt: (Song) -> Long?,
    )

    class Answer(
        val add: List<Song>,
        val continuation: String?,
        /** The radio [continuation] belongs to. */
        val seed: String,
        /** Nothing new was left anywhere: these are songs coming round again, the ones heard longest ago. */
        val cameRound: Boolean = false,
    )

    /**
     * The songs to add. Without [noRepeats], [batch] of [first]. With it:
     * 1. Everything heard this session is left out, and YouTube's next pages are read while there are too few new songs.
     * 2. When a radio's pages run out, the radio of another song from this session takes over (different artists first, so
     *    it goes somewhere new); the queue carries on with that radio from then on.
     * 3. Still nothing: Prism's own radio, from the listener's music.
     * 4. Still nothing, and it isn't only that YouTube couldn't be reached: the songs heard longest ago come round again,
     *    the older half only, rather than the music stopping dead. [Answer.cameRound] says so, for the listener to be told.
     */
    suspend fun next(
        first: Page?, seed: String, continuation: String?, mine: List<Song>, songRadio: Boolean, rules: Rules,
        tune: RadioTune = RadioTune(), signals: RadioSignals = RadioSignals(), shuffle: Long = 0,
        noRepeats: NoRepeats? = null,
        littleOwn: Boolean = false,
    ): Answer {
        if (noRepeats == null) return Answer(batch(mine, first?.songs.orEmpty(), songRadio, rules, tune, signals, shuffle, littleOwn), if (first != null) first.continuation else continuation, seed)
        val fresh: (Song) -> Boolean = { !noRepeats.heard(it) && it.id !in rules.inQueue && it.id !in rules.heardLately && !rules.turnedDown(it) && rules.allowed(it) }
        val found = LinkedHashMap<String, Song>()
        var page = first
        var from = seed
        var token = continuation
        var answered = first != null
        var asks = 0
        val seeds = ArrayDeque(noRepeats.otherSeeds.filter { it != seed })
        val ask = noRepeats.ask
        // Two answers failing is the network rather than one radio: no use going on. The radio keeps its place for next time.
        var failed = if (first == null && ask != null) 1 else 0
        while (true) {
            page?.let { p ->
                p.songs.filter(fresh).forEach { found.putIfAbsent(it.id, it) }
                token = p.continuation
            }
            if (found.size >= ENOUGH || ask == null || asks >= MAX_ASKS || failed >= 2) break
            asks++
            // Its next page; with no more pages, or when that page wouldn't come, another song's radio.
            val next = token.takeIf { page != null }
            val asking = if (next != null) from else seeds.removeFirstOrNull() ?: break
            page = ask(asking, next)
            if (page == null) failed++ else { from = asking; answered = true }
        }
        val own = mine.filter { !noRepeats.heard(it) }
        val add = batch(own, found.values.toList(), songRadio, rules, tune, signals, shuffle, littleOwn)
        if (add.isNotEmpty()) return Answer(add, token, from)
        val more = noRepeats.ownRadio().filter(fresh)
        val ownBatch = batch(more, emptyList(), false, rules, tune, signals, shuffle)
        if (ownBatch.isNotEmpty()) return Answer(ownBatch, token, from)
        // YouTube wasn't reached at all: not a reason to start repeating (the next song tries again).
        if (ask != null && !answered) return Answer(emptyList(), token, from)
        return Answer(comingRound(noRepeats.again(), noRepeats.heardAt, rules), token, from, cameRound = true)
    }

    /** Of [songs], the older half by [heardAt] (songs not heard yet count as oldest), oldest first, at most a batch. */
    fun comingRound(songs: List<Song>, heardAt: (Song) -> Long?, rules: Rules): List<Song> {
        val can = songs.distinctBy { it.id }.filter(rules.allowed).sortedBy { heardAt(it) ?: 0L }
        return can.take((can.size + 1) / 2).take(BATCH)
    }

    /**
     * Songs a dry radio can move on to: the session's, newest first, an artist once each, other artists than the
     * [current] one's first. Only real songs: a file or a live stream has no radio.
     */
    fun otherSeeds(session: List<Song>, current: Song?, count: Int = 3): List<String> {
        val artist = current?.primaryArtist?.lowercase().orEmpty()
        return session.asReversed().filter { !it.isLocal && !it.isLive && !it.isEpisode && it.id != current?.id }
            .distinctBy { it.primaryArtist.lowercase() }
            .sortedBy { it.primaryArtist.lowercase() == artist }
            .take(count).map { it.id }
    }
}

/**
 * How a radio is tuned (1.8.2), each from -1 to 1, 0 being as it comes. Each moves only on what the phone really knows:
 * - [newness]: familiar (-1) to new (1), from the listener's own history: exact. Also how much of a batch is their own
 *   music.
 * - [depth]: hits (-1) to deep cuts (1), from whether a song is on its artist's Top songs on YouTube Music, looked up for
 *   a few artists a batch. An artist not looked up yet says nothing.
 * - [energy]: calm (-1) to energetic (1), from the tempo and loudness of songs already scanned ([RadioTuner.energyOf]). A
 *   song not scanned says nothing, and most songs new to a listener aren't scanned: this one is weak on new music.
 */
data class RadioTune(val newness: Float = 0f, val depth: Float = 0f, val energy: Float = 0f) {
    val neutral: Boolean get() = newness == 0f && depth == 0f && energy == 0f
}

/** What the phone knows of a song. Null: it doesn't know, and the song isn't moved either way. */
class RadioSignals(
    val heard: (Song) -> Boolean? = { null },
    val onTopList: (Song) -> Boolean? = { null },
    val energy: (Song) -> Double? = { null },
)

object RadioTuner {
    /** A tuned list never comes out smaller than this while it has more to give: a radio has to carry on. */
    const val MIN_LEFT = 5

    /** How likely [song] is to stay in the batch: 1 as it comes, 0 never, above 1 leads it. Unknown signals leave it at 1. */
    fun chance(song: Song, tune: RadioTune, signals: RadioSignals): Double {
        var w = 1.0
        if (tune.newness != 0f) signals.heard(song)?.let { known -> w *= if (known) 1.0 - tune.newness else 1.0 + tune.newness }
        if (tune.depth != 0f) signals.onTopList(song)?.let { top -> w *= if (top) 1.0 - tune.depth else 1.0 + tune.depth }
        if (tune.energy != 0f) signals.energy(song)?.let { e -> w *= 1.0 + tune.energy * (2 * e - 1) }
        return w.coerceAtLeast(0.0)
    }

    /**
     * [list] as tuned: each song stays by its [chance], and those that are left are ordered with the most fitting towards
     * the front. Neutral, [list] itself, untouched. [seed] makes one batch's draw repeatable.
     */
    fun apply(list: List<Song>, tune: RadioTune, signals: RadioSignals, seed: Long): List<Song> {
        if (tune.neutral || list.isEmpty()) return list
        val rnd = java.util.Random(seed)
        val scored = list.map { it to chance(it, tune, signals) }
        val (kept, dropped) = scored.partition { (_, w) -> rnd.nextDouble() < w }
        val topUp = dropped.sortedByDescending { it.second }.take((MIN_LEFT - kept.size).coerceAtLeast(0))
        val left = kept + topUp
        // Stable: songs nothing is known of keep YouTube's own order, which is how well they fit the seed.
        return left.sortedByDescending { it.second }.map { it.first }
    }

    /** The share of a batch that's YouTube's rather than the listener's own, moved by the familiar ↔ new slider. */
    fun freshShare(base: Double, tune: RadioTune): Double = when {
        tune.newness > 0 -> base + (1 - base) * tune.newness
        tune.newness < 0 -> base * (1 + 0.8 * tune.newness)
        else -> base
    }

    /**
     * 0 (calm) .. 1 (energetic) from a scan: tempo (70 to 170 BPM) and loudness (-20 to -6 LUFS), whichever are known. Null
     * when neither is. Rough on purpose: a tempo can read half or double, and loud isn't the same as lively.
     */
    fun energyOf(bpm: Double?, lufs: Float?): Double? {
        val parts = listOfNotNull(
            bpm?.let { ((it - 70.0) / 100.0).coerceIn(0.0, 1.0) },
            lufs?.let { ((it + 20.0) / 14.0).coerceIn(0.0, 1.0) },
        )
        return if (parts.isEmpty()) null else parts.average()
    }
}

// ============================================================================ RecFeedback.kt

/**
 * What the listener made of Prism's recommendations (1.7.9), kept on the phone: which songs Prism served on which day
 * (a Daily Mix, the time-of-day mix, radio and autoplay), and which of those they skipped straight away or heard
 * through. Plays under ten seconds never reach the play history, so before this a recommendation skipped at once
 * left no trace and came back the next day.
 * - Served songs rest for a few days ([servedDaysAgo], [Variety.rest]): tomorrow's mixes don't repeat today's.
 * - A song skipped from a recommendation ([turnedDown]): a new one once, one you know twice, is left out of them
 *   for [Variety.SKIP_DAYS] days. Hearing it through clears that.
 * - An artist whose recommended songs are skipped again and again, and never heard through, counts for less
 *   ([artistDoubt]).
 */
class RecFeedback(context: Context) {
    private val prefs = context.getSharedPreferences("for_you_feedback", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var state: State = runCatching { json.decodeFromString(State.serializer(), prefs.getString(KEY, null) ?: "{}") }.getOrDefault(State())

    @Serializable
    data class State(
        /** Song id → the epoch day Prism last served it. */
        val served: Map<String, Int> = emptyMap(),
        /** Song id → the epoch days it was skipped from a recommendation. */
        val skipped: Map<String, List<Int>> = emptyMap(),
        /** Song ids heard through from a recommendation (kept as known-good). */
        val heard: Map<String, Int> = emptyMap(),
        /** Main artist (lower case) → recent skips of their recommended songs, and recent songs heard through. */
        val artistSkips: Map<String, List<Int>> = emptyMap(),
        val artistHeard: Map<String, List<Int>> = emptyMap(),
    )

    private fun today() = LocalDate.now().toEpochDay().toInt()

    @Synchronized
    private fun change(f: (State) -> State) {
        val now = today()
        val s = f(state).let { s ->
            // Only what still matters is kept: two weeks of serving, two months of skips.
            s.copy(
                served = s.served.filterValues { now - it <= 14 }.let { m -> if (m.size > MAX_SERVED) m.entries.sortedByDescending { it.value }.take(MAX_SERVED).associate { it.key to it.value } else m },
                skipped = s.skipped.mapValues { (_, d) -> d.filter { now - it <= Variety.SKIP_DAYS } }.filterValues { it.isNotEmpty() },
                heard = s.heard.filterValues { now - it <= 180 },
                artistSkips = s.artistSkips.mapValues { (_, d) -> d.filter { now - it <= 30 }.takeLast(20) }.filterValues { it.isNotEmpty() },
                artistHeard = s.artistHeard.mapValues { (_, d) -> d.filter { now - it <= 30 }.takeLast(20) }.filterValues { it.isNotEmpty() },
            )
        }
        state = s
        prefs.edit().putString(KEY, json.encodeToString(State.serializer(), s)).apply()
    }

    /** Prism offered [ids] today (a mix made, songs added by radio or autoplay). */
    fun served(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val d = today()
        change { s -> s.copy(served = s.served + ids.associateWith { d }) }
    }

    /** Days since Prism last offered [id] (0 = today), or null. */
    fun servedDaysAgo(id: String): Int? = state.served[id]?.let { today() - it }

    /** The ids Prism offered [daysAgo] days ago (yesterday's mixes, for one). */
    fun servedOn(daysAgo: Int): Set<String> { val d = today() - daysAgo; return state.served.filterValues { it == d }.keys }

    /** [songId] (by [artist]) from a recommendation was skipped within its first moments. */
    fun skipped(songId: String, artist: String) {
        val d = today()
        change { s ->
            s.copy(
                skipped = s.skipped + (songId to (s.skipped[songId].orEmpty() + d)),
                artistSkips = if (artist.isBlank()) s.artistSkips else s.artistSkips + (artist.lowercase() to (s.artistSkips[artist.lowercase()].orEmpty() + d)),
            )
        }
    }

    /** [songId] from a recommendation was heard through: it's welcome again. */
    fun heard(songId: String, artist: String) {
        val d = today()
        change { s ->
            s.copy(
                skipped = s.skipped - songId,
                heard = s.heard + (songId to d),
                artistHeard = if (artist.isBlank()) s.artistHeard else s.artistHeard + (artist.lowercase() to (s.artistHeard[artist.lowercase()].orEmpty() + d)),
            )
        }
    }

    /** Whether [songId] is left out of recommendations for now: skipped once if it was new to them, twice if known. */
    fun turnedDown(songId: String, known: Boolean): Boolean {
        val n = state.skipped[songId]?.size ?: return false
        return n >= if (known) 2 else 1
    }

    /**
     * 0..1, how much an artist's songs are held back as recommendations: their recommended songs skipped often lately
     * and rarely heard through. 0 for most artists.
     */
    fun artistDoubt(artist: String): Double {
        val a = artist.lowercase()
        val skips = state.artistSkips[a]?.size ?: 0
        val heard = state.artistHeard[a]?.size ?: 0
        if (skips < 3) return 0.0
        return ((skips - 2 * heard) / 6.0).coerceIn(0.0, 0.8)
    }

    /** Everything forgotten (Settings → Recommendations → start over). */
    fun clear() = change { State() }

    private companion object {
        const val KEY = "state"
        const val MAX_SERVED = 3000
    }
}

// ============================================================================ ReleaseRadar.kt

/**
 * Release Radar: new albums, singles and EPs from the listener's artists (starred, saved in the library, and the 30
 * most played lately), found by looking at each artist's page now and then (every three days, about one page a
 * second) and comparing it with what was there before. The first look at an artist is a quiet baseline: their back
 * catalogue is never announced. Exact release dates come from Deezer (no key; matched by artist name and fans, then
 * by title); without one, the day Prism first saw it stands in.
 *
 * It makes the "New releases" page, Home's section, a Release Radar playlist (rebuilt each Friday: every song of new
 * singles and EPs, the three most played of new albums, up to 40) and, for starred artists, a notification.
 */
class ReleaseRadar(private val c: AppContainer) {
    private val prefs = c.app.getSharedPreferences("release_radar", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private val _running = MutableStateFlow(false)
    /** A look round the artists is under way (the New releases page shows it). */
    val running: StateFlow<Boolean> = _running

    /** It's been three days or more since the last look round (or there's never been one). */
    fun due() = System.currentTimeMillis() - prefs.getLong(LAST_RUN, 0) > 3 * 86_400_000L

    /** The releases worth showing as new: from the last [days] days, newest first. */
    suspend fun fresh(days: Int = 90): List<ReleaseEntity> {
        val today = LocalDate.now()
        return c.db.releases().fresh(today.year - 1).filter { isRecent(it, today, days) }
    }

    /** Looks round the listener's artists (if it hasn't for [minHours]), finds new releases, and updates the playlist. */
    suspend fun refresh(minHours: Int = 0): Int = lock.withLock {
        val now = System.currentTimeMillis()
        if (minHours > 0 && now - prefs.getLong(LAST_RUN, 0) < minHours * 3_600_000L) return@withLock 0
        _running.value = true
        try {
            val artists = artists()
            if (artists.isEmpty()) return@withLock 0
            val checked = prefs.getStringSet(CHECKED, emptySet())!!.toMutableSet()
            val today = LocalDate.now()
            var found = 0
            for ((i, a) in artists.withIndex()) {
                if (i > 0) delay(PAGE_GAP_MS)
                val page = runCatching { withContext(Dispatchers.IO) { c.ytm.artist(a.id) } }.getOrNull() ?: continue
                val known = c.db.releases().idsFor(a.id).toSet()
                val first = a.id !in checked
                val seen = discography(page).filter { it.id !in known }
                if (seen.isEmpty()) { checked += a.id; continue }
                // Dates for this year's (and late last year's) releases; older ones are back catalogue whatever happens.
                val dates = if (seen.any { it.year >= today.year - 1 }) runCatching { deezerDates(page.name) }.getOrDefault(emptyMap()) else emptyMap()
                val rows = seen.map { r ->
                    val date = Deezer.dateFor(dates, r.title)?.takeIf { d -> d.startsWith(r.year.toString()) || r.year == 0 }
                    // Back catalogue on a first look, unless it's out within the last month (that's still news).
                    val recentlyOut = date?.let { runCatching { ChronoUnit.DAYS.between(LocalDate.parse(it), today) in 0..30 }.getOrDefault(false) } == true
                    ReleaseEntity(
                        id = r.id, artistId = a.id, artistName = page.name, title = r.title, kind = r.kind, year = r.year,
                        releaseDate = date, thumbnail = r.thumbnail, playlistId = r.playlistId, firstSeenAt = now,
                        baseline = first && !recentlyOut,
                        // Found on a first look: shown, never announced.
                        notifiedAt = if (first) now else 0,
                    )
                }
                c.db.releases().insertAll(rows)
                found += rows.count { !it.baseline }
                checked += a.id
                // Kept as it goes: a look cut short (Prism closed, the phone busy) doesn't take a first look again.
                if (i % 10 == 9) prefs.edit().putStringSet(CHECKED, HashSet(checked)).apply()
            }
            prefs.edit().putStringSet(CHECKED, checked).putLong(LAST_RUN, now).apply()
            notify()
            rebuildPlaylist(force = found > 0 && !prefs.contains(PLAYLIST_WEEK))
            Log.i(TAG, "looked at ${artists.size} artists: $found new releases")
            found
        } finally {
            _running.value = false
        }
    }

    /**
     * The artists to keep an eye on: starred, followed on YouTube Music (signed in; Reddit 1.7: "not only the ones I've
     * played in Prism"), saved, then the most played lately (up to [MAX_ARTISTS]), less excluded ones. Only who's
     * watched for new releases: Prism's own mixes from your music don't use this.
     */
    private suspend fun artists(): List<FavoriteRef> {
        val now = System.currentTimeMillis()
        val starred = c.artistPrefs.favorites.value.map { FavoriteRef(it.id, it.name) }
        val played = c.imports.taste.tasteTopArtists(now - 90L * 86_400_000, now, 60).filter { it.artistId != null }
            .map { FavoriteRef(it.artistId!!, it.artistName) }
        val followed = if (!c.settings.current.isLoggedIn) emptyList() else
            runCatching { withContext(Dispatchers.IO) { c.ytm.librarySubscriptions() } }.getOrNull().orEmpty().map { FavoriteRef(it.id, it.title) }
        val library = c.library.artists.value.map { FavoriteRef(it.id, it.title) }
        val turn = prefs.getInt(TURN, 0)
        val list = watchList(starred, played, followed, library, turn) { c.exclusions.isArtistExcluded(it.id, it.name) }
        prefs.edit().putInt(TURN, turn + 1).apply()
        return list
    }

    data class FavoriteRef(val id: String, val name: String)

    /** One notification for new releases by starred artists ("New from X, Y and 3 more"); every new release is marked as announced. */
    private suspend fun notify() {
        val pending = c.db.releases().fresh(LocalDate.now().year - 1).filter { it.notifiedAt == 0L }
        if (pending.isEmpty()) return
        val starred = c.artistPrefs.favorites.value.map { it.id }.toSet()
        val worth = pending.filter { it.artistId in starred }
        if (worth.isNotEmpty() && c.settings.current.releaseNotifications) {
            val names = worth.map { it.artistName }.distinct()
            val title = when (names.size) {
                1 -> tr(R.string.new_from, names[0])
                2 -> tr(R.string.new_from_and, names[0], names[1])
                else -> tr(R.string.new_from_and_more, names[0], names[1], names.size - 2)
            }
            val text = worth.take(4).joinToString(" · ") { "${it.title} (${it.kind.lowercase()})" }
            Notifications.post(c.app, Notifications.NEW_RELEASES, NOTIFICATION_ID, title, text, "prism://releases")
        }
        c.db.releases().setNotified(pending.map { it.id }, System.currentTimeMillis())
    }

    /**
     * The Release Radar playlist, made once a week (the week starts on Friday, when most music comes out) or when
     * [force]d: new singles and EPs whole, new albums' three most played songs, from the last 14 days, up to 40.
     */
    suspend fun rebuildPlaylist(force: Boolean = false) {
        val today = LocalDate.now()
        val week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.FRIDAY)).toString()
        if (!force && prefs.getString(PLAYLIST_WEEK, null) == week && c.db.mixes().get(MadeForYou.RADAR) != null) return
        val releases = c.db.releases().fresh(today.year - 1).filter { isRecent(it, today, 14) }
        val songs = ArrayList<Song>()
        for (r in releases) {
            if (songs.size >= MAX_SONGS) break
            val page = runCatching { withContext(Dispatchers.IO) { c.ytm.album(r.id) } }.getOrNull() ?: continue
            val tracks = page.songs.filter { !c.library.isDisliked(it.id) }
            val picked = if (r.kind == "Album") tracks.sortedByDescending { page.trackPlays[it.id] ?: 0L }.take(3) else tracks
            picked.forEach { if (songs.size < MAX_SONGS && songs.none { s -> s.id == it.id }) songs += it }
        }
        val artists = releases.map { it.artistName }.distinct()
        c.forYou.saveMix(
            MadeForYou.RADAR, tr(R.string.release_radar),
            if (songs.isEmpty()) tr(R.string.new_music_from_your_artists_will) else tr(R.string.new_from, MadeForYou.namesLine(artists)),
            artists.take(4), RADAR_COLOR, songs,
        )
        prefs.edit().putString(PLAYLIST_WEEK, week).apply()
    }

    // ------------------------------------------------------------------ Deezer dates

    /** The artist's releases on Deezer, normalized title -> release date ("2026-10-16"); the artist's Deezer id is kept. */
    private suspend fun deezerDates(artist: String): Map<String, String> {
        val key = "dz:${norm(artist)}"
        val id = prefs.getString(key, null) ?: (Deezer.artistId(c.http, artist) ?: "").also { prefs.edit().putString(key, it).apply() }
        return if (id.isEmpty()) emptyMap() else Deezer.releaseDates(c.http, id)
    }

    /** Deezer's public API (no key), paced gently. */
    object Deezer {
        private val json = Json { ignoreUnknownKeys = true }

        private suspend fun get(http: okhttp3.OkHttpClient, url: okhttp3.HttpUrl): JsonObject = withContext(Dispatchers.IO) {
            delay(DEEZER_GAP_MS)
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw java.io.IOException(tr(R.string.deezer_answered_http, r.code))
                json.parseToJsonElement(r.body.string()).jsonObject
            }
        }

        /** The artist of exactly that name with the most fans (null when there's none). */
        suspend fun artistId(http: okhttp3.OkHttpClient, name: String): String? =
            get(http, "https://api.deezer.com/search/artist".toHttpUrl().newBuilder().addQueryParameter("q", name).addQueryParameter("limit", "10").build())
                .arr("data").orEmpty().mapNotNull { it as? JsonObject }
                .filter { norm(it.str("name") ?: "") == norm(name) }
                .maxByOrNull { it.str("nb_fan")?.toLongOrNull() ?: 0L }
                ?.str("id")

        /**
         * The artist's releases' dates, by title: under its exact title ([exact], "=…"), and under its loose one
         * ([norm]) with the earliest date among editions sharing it (the original, not a later "Track by Track" or
         * acoustic edition). Look up with [dateFor].
         */
        suspend fun releaseDates(http: okhttp3.OkHttpClient, artistId: String): Map<String, String> {
            val albums = get(http, "https://api.deezer.com/artist/$artistId/albums".toHttpUrl().newBuilder().addQueryParameter("limit", "60").build())
            val out = HashMap<String, String>()
            albums.arr("data").orEmpty().mapNotNull { it as? JsonObject }.forEach { a ->
                val title = a.str("title") ?: return@forEach
                val date = a.str("release_date") ?: return@forEach
                out.merge("=" + exact(title), date) { old, new -> minOf(old, new) }
                out.merge(norm(title), date) { old, new -> minOf(old, new) }
            }
            return out
        }

        /** [title]'s date in [dates] ([releaseDates]): the exact title's, else the loose one's. */
        fun dateFor(dates: Map<String, String>, title: String): String? = dates["=" + exact(title)] ?: dates[norm(title)]

        private fun exact(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    }

    companion object {
        private const val TAG = "ReleaseRadar"
        private const val LAST_RUN = "last_run"
        private const val CHECKED = "checked"
        private const val PLAYLIST_WEEK = "playlist_week"
        private const val TURN = "turn"
        /** Artists looked at in one go (about a second each): 200 since 1.8.1 (was 150). */
        const val MAX_ARTISTS = 200
        /** Followed and library artists looked at each time however many are starred and played. */
        private const val MIN_ROTATING = 50
        private const val MAX_SONGS = 40
        private const val PAGE_GAP_MS = 1_000L
        private const val DEEZER_GAP_MS = 250L
        private const val NOTIFICATION_ID = 4101
        private const val RADAR_COLOR = 0xFF2E7D6B.toInt()

        /**
         * Who to look at this time ([turn] counts the looks). Starred artists and the 30 most played lately always (Reddit,
         * 1.7.9: "New from your artists" missed some of the listener's artists: followed and library artists came first,
         * so with many of them the cap was reached before the ones actually played, which were never looked at). The
         * followed and library artists past the cap take turns, a different stretch each look, so every one of them
         * comes up within a few looks instead of the same ones always being left out.
         */
        fun watchList(
            starred: List<FavoriteRef>, played: List<FavoriteRef>, followed: List<FavoriteRef>, library: List<FavoriteRef>,
            turn: Int, max: Int = MAX_ARTISTS, excluded: (FavoriteRef) -> Boolean = { false },
        ): List<FavoriteRef> {
            val must = (starred + played.take(30)).distinctBy { it.id }.filterNot(excluded)
            val mustIds = must.map { it.id }.toSet()
            val rest = (followed + library).distinctBy { it.id }.filter { it.id !in mustIds && !excluded(it) }
            val room = (max - must.size).coerceAtLeast(MIN_ROTATING)
            if (rest.size <= room) return must + rest
            val start = ((turn.toLong() * room) % rest.size).toInt()
            return must + (rest.drop(start) + rest.take(start)).take(room)
        }

        /** The releases on an artist's page: its shelves of albums (YouTube's Albums, Singles & EPs, in any language). */
        fun discography(page: ArtistPage): List<Seen> = page.shelves
            .filter { s -> s.items.isNotEmpty() && s.items.all { it is AlbumItem } }
            .flatMap { s -> s.items.filterIsInstance<AlbumItem>() }
            .distinctBy { it.id }
            .map { a -> val (kind, year) = kindAndYear(a.subtitle); Seen(a.id, a.title, kind, year, a.thumbnail, a.playlistId) }

        data class Seen(val id: String, val title: String, val kind: String, val year: Int, val thumbnail: String?, val playlistId: String?)

        /** "Single • 2026" -> (Single, 2026); "2024" (an album) -> (Album, 2024); "EP • 2025" -> (EP, 2025). */
        fun kindAndYear(subtitle: String): Pair<String, Int> {
            val parts = subtitle.split('•', '·').map { it.trim() }.filter { it.isNotEmpty() }
            val year = parts.lastOrNull { it.length == 4 && it.all(Char::isDigit) }?.toInt() ?: 0
            val kind = when (parts.firstOrNull()?.lowercase()) { "single" -> "Single"; "ep" -> "EP"; else -> "Album" }
            return kind to year
        }

        /** A title (or name) to match by: lower case, without bracketed parts, an "EP"/"Single" tag, or punctuation. */
        fun norm(s: String): String = s.lowercase()
            .replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "")
            .replace(Regex("""\s+-\s+(single|ep)$"""), "")
            .replace(Regex("""\s+(ep|single)$"""), "")
            .filter { it.isLetterOrDigit() }

        /**
         * #311 (1.8.1): the New releases page's "Favorite artists only" (kept with its other filters, in the library's
         * sort choices; Home's section follows it). Off, every watched artist's releases show, as before.
         */
        const val STARRED_ONLY = "releases:starred_only"

        /** The releases by the starred artists ([starred], their ids). */
        fun fromFavorites(releases: List<ReleaseEntity>, starred: Set<String>): List<ReleaseEntity> = releases.filter { it.artistId in starred }

        /**
         * The artists to pick one of on the New releases page (#311): those with releases in [releases], the ones played
         * most lately ([mostPlayed], artist ids, most first) leading, then by name; as (id, name).
         */
        fun artistsToPick(releases: List<ReleaseEntity>, mostPlayed: List<String>, max: Int = 12): List<Pair<String, String>> {
            val rank = mostPlayed.withIndex().associate { (i, id) -> id to i }
            return releases.distinctBy { it.artistId }
                .sortedWith(compareBy<ReleaseEntity> { rank[it.artistId] ?: Int.MAX_VALUE }.thenBy { it.artistName.lowercase() })
                .take(max)
                .map { it.artistId to it.artistName }
        }

        /** Out within the last [days] days, by its date where known, else by when Prism first saw it. */
        fun isRecent(r: ReleaseEntity, today: LocalDate, days: Int): Boolean {
            val date = r.releaseDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: java.time.Instant.ofEpochMilli(r.firstSeenAt).atZone(ZoneId.systemDefault()).toLocalDate()
            val age = ChronoUnit.DAYS.between(date, today)
            return age in -7..days
        }

        /** Every three days, on any network (an artist page is small), and once soon after start-up when it's due. */
        fun schedule(context: Context) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                wm.enqueueUniquePeriodicWork(
                    "release_radar", ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<ReleaseRadarWorker>(3, TimeUnit.DAYS).setConstraints(net).build(),
                )
            }
        }

        /** Looks now (Home's first load when it's been a while, or after picking artists). */
        fun runSoon(context: Context) {
            runCatching {
                val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "release_radar_now", ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<ReleaseRadarWorker>().setConstraints(net).build(),
                )
            }
        }
    }
}

class ReleaseRadarWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        return runCatching { c.releaseRadar.refresh(minHours = 12) }.fold({ Result.success() }, { Result.retry() })
    }
}
