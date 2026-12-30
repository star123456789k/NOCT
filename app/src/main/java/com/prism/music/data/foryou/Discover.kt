package com.prism.music.data.foryou

import android.content.Context
import android.util.Log
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.data.ExplicitFilter
import com.prism.music.data.db.MixEntity
import com.prism.music.data.imports.ImportKeys
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.ArtistItem
import com.prism.music.data.model.CollectionPage
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.download.PlayLikelihood
import com.prism.music.tr
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Prism's Discover (1.8.2), all worked out on the phone from what it knows of the listener: New to you and Deep cuts
 * ([Discovery], made once a week, on the Monday), On this day ([onThisDay]), and what tuned radios go by ([radioSignals]).
 *
 * Nothing here runs unless it's asked for: the mixes are only made while their section is on Home (Customize Home adds
 * them), and they aren't part of Made for you, so a Home set up in 1.8.1 looks and costs the same as before.
 */
class Discover(private val c: AppContainer) {
    private val prefs = c.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val offered = MapSerializer(String.serializer(), ListSerializer(String.serializer()))

    /** The mixes made so far, by id. */
    val mixes: StateFlow<Map<String, Mix>> get() = c.forYou.discovered

    /** Makes the mix [id] when this week's isn't made yet. A week it can't be made (no connection, too little to go on) keeps last week's. */
    suspend fun refresh(id: String) = lock.withLock {
        val week = Discovery.weekOf(LocalDate.now())
        if (prefs.getString(WEEK + id, null) == week && c.db.mixes().get(id) != null) return@withLock
        val now = System.currentTimeMillis()
        // Asked each time the section comes into view: it doesn't try again for a while after a try that came to nothing.
        if (now - prefs.getLong(TRIED + id, 0) < RETRY_MS || !c.network.isOnline()) return@withLock
        c.quietNetwork()
        prefs.edit().putLong(TRIED + id, now).apply()
        runCatching { make(id, week) }.onFailure { Log.w(TAG, "$id failed", it) }
    }

    /** The listener's history changed (an import, "Make my mixes again"): the next look makes the mixes again. */
    fun markStale() {
        prefs.edit().apply { prefs.all.keys.filter { it.startsWith(WEEK) || it.startsWith(TRIED) }.forEach { remove(it) } }.apply()
        heardAt = 0
    }

    private suspend fun make(id: String, week: String) {
        val l = withContext(Dispatchers.IO) { listener(id) } ?: return
        val maker = Discovery(Asks(c.forYou.sources()))
        val made = if (id == NEW) maker.newToYou(l, week) else maker.deepCuts(l, week)
        Log.i(TAG, "$id for $week: ${made.songs.size} songs from ${made.seeds}, ${made.songs.map { it.primaryArtist }.distinct().size} artists (${l.heard.size} heard)")
        if (made.songs.size < Discovery.MIN_SONGS) return
        val artists = made.songs.map { it.primaryArtist }.filter { it.isNotBlank() }.distinct()
        if (id == NEW) c.forYou.saveMix(NEW, tr(R.string.section_new_to_you), tr(R.string.new_to_you_line), artists.take(4), NEW_COLOR, made.songs)
        else c.forYou.saveMix(DEEP, tr(R.string.section_deep_cuts), tr(R.string.deep_cuts_line), artists.take(4), DEEP_COLOR, made.songs)
        c.recFeedback.served(made.songs.map { it.id })
        prefs.edit().putString(WEEK + id, week).apply()
        remember(id, week, made.songs)
    }

    /** What each mix offered lately (a few weeks), so next Monday's are other songs. */
    private fun offered(id: String): Map<String, List<String>> =
        runCatching { json.decodeFromString(offered, prefs.getString(OFFERED + id, null) ?: "{}") }.getOrDefault(emptyMap())

    private fun remember(id: String, week: String, songs: List<Song>) {
        val kept = (offered(id) + (week to songs.map { LocalRadio.sameSong(it) })).entries.sortedByDescending { it.key }.take(REST_WEEKS).associate { it.key to it.value }
        prefs.edit().putString(OFFERED + id, json.encodeToString(offered, kept)).apply()
    }

    private suspend fun listener(id: String): Discovery.Listener? {
        val now = System.currentTimeMillis()
        val events = c.imports.taste.tasteEventsSince(now - YEAR)
        val liked = c.db.songs().liked().map { it.toSong() }
        val starred = c.artistPrefs.favorites.value.map { Discovery.LovedArtist(it.name, it.id, 0.0) }
        if (events.isEmpty() && liked.isEmpty() && starred.isEmpty()) return null
        val songs = events.map { it.songId }.distinct().chunked(500).flatMap { c.db.songs().getAll(it) }.associate { it.id to it.toSong() }
        val favorites = Discovery.favorites(events, songs, liked, now)
        val fb = c.recFeedback
        val explicit = c.settings.current.behavior.explicitContent
        return Discovery.Listener(
            favorites, Discovery.lovedArtists(favorites, starred), heard(),
            refused = { s -> c.library.isDisliked(s.id) || c.exclusions.blocks(s) || c.exclusions.isSongExcluded(s.id) || fb.turnedDown(s.id, known = false) || !ExplicitFilter.plays(explicit, s) },
            artistDoubt = fb::artistDoubt,
            servedDaysAgo = fb::servedDaysAgo,
            lastWeeks = offered(id).values.flatten().toSet(),
            albumsHeard = favorites.mapNotNull { it.song.album?.id }.toSet(),
        )
    }

    @Volatile private var heardNow: Heard = Heard.NOTHING
    @Volatile private var heardAt = 0L

    /** All the listener has ever heard ([Heard]). Kept a few minutes: a tuned radio asks at each top-up. */
    suspend fun heard(): Heard {
        val now = System.currentTimeMillis()
        if (now - heardAt < HEARD_FOR_MS) return heardNow
        return withContext(Dispatchers.IO) {
            val d = c.db.discover()
            val rows = d.heardSongs()
            val imported = d.importedSongs()
            val own = runCatching { c.downloads.completedSongs() + c.localMusic.tracks.value.map { it.song } }.getOrDefault(emptyList())
            Heard.of(
                d.playedIds() + rows.map { it.id } + imported.mapNotNull { it.matchedId } + own.map { it.id },
                rows.map { it.title to it.primaryArtist.ifBlank { it.artistName } } + imported.map { it.title to it.artist } + own.map { it.title to it.primaryArtist },
            ).also { heardNow = it; heardAt = now }
        }
    }

    private class OnThisDayShown(val day: LocalDate, val songs: List<Song>, val at: Long)
    private val thisDay = MutableStateFlow<OnThisDayShown?>(null)

    /** What was played on this day a year ago, for [today]; empty when nothing was, and the section stays away. */
    fun onThisDaySongs(today: LocalDate): List<Song> = thisDay.value?.takeIf { it.day == today }?.songs.orEmpty()

    /** The flow behind [onThisDaySongs], to watch. */
    val onThisDayChanged: StateFlow<*> get() = thisDay

    /**
     * Reads a year ago today from the history Replay counts ("Count history from": Prism's plays and the sources the
     * listener counts), most heard first. Reads again at most every few minutes, and when the date changes.
     */
    suspend fun loadOnThisDay(today: LocalDate) {
        val now = System.currentTimeMillis()
        thisDay.value?.let { if (it.day == today && now - it.at < HEARD_FOR_MS) return }
        val songs = withContext(Dispatchers.IO) { runCatching { onThisDay(today) }.getOrDefault(emptyList()) }
        thisDay.value = OnThisDayShown(today, songs, now)
    }

    private suspend fun onThisDay(today: LocalDate): List<Song> {
        val day = OnThisDay.window(today, ZoneId.systemDefault())
        val top = c.imports.replay().topSongs(day.first, day.last, OnThisDay.MAX_SONGS * 4)
        val rows = top.map { it.songId }.chunked(500).flatMap { c.db.songs().getAll(it) }.associateBy { it.id }
        return top.mapNotNull { rows[it.songId]?.toSong() }
            .filter { !it.isEpisode && !it.isLive && !c.library.isDisliked(it.id) && !c.exclusions.blocks(it) }
            .distinctBy { LocalRadio.sameSong(it) }.take(OnThisDay.MAX_SONGS)
    }

    /** A few artists' Top songs on YouTube Music at a time, kept while Prism runs: what hits ↔ deep cuts goes by. */
    private val tops = ConcurrentHashMap<String, Set<String>>()

    /** What the phone knows of [songs] for [tune]. Whatever it doesn't know stays null, and doesn't move a song. */
    suspend fun radioSignals(songs: List<Song>, tune: RadioTune): RadioSignals {
        // Asked from the playback service, where a failed read would close Prism. (A mix being made lets it fail, and keeps last week's.)
        val known = if (tune.newness != 0f) com.prism.music.data.readOrElse<Heard?>("history", null) { heard() } else null
        if (tune.depth != 0f) learnTops(songs)
        return RadioSignals(
            heard = { s -> known?.has(s) },
            onTopList = { s -> s.artists.firstOrNull()?.id?.let { tops[it] }?.let { t -> s.id in t || Heard.key(s.title, s.primaryArtist) in t } },
            energy = { s -> if (tune.energy == 0f) null else RadioTuner.energyOf(c.mixTempo.djBpm(s.id), c.mixTempo.djLoudness(s.id)) },
        )
    }

    private suspend fun learnTops(songs: List<Song>) {
        val ask = songs.mapNotNull { it.artists.firstOrNull()?.id }.distinct().filter { !tops.containsKey(it) }.take(TOPS_A_BATCH)
        if (ask.isEmpty()) return
        withTimeoutOrNull(TOPS_WAIT_MS) {
            coroutineScope {
                ask.map { id ->
                    async {
                        runCatching { c.ytm.artistTopSongs(id) }.getOrNull()?.let { list ->
                            tops[id] = list.flatMap { listOfNotNull(it.id, Heard.key(it.title, it.primaryArtist)) }.toSet()
                        }
                    }
                }.awaitAll()
            }
        }
    }

    /** New to you's and Deep cuts' questions to YouTube, each once per run. */
    private inner class Asks(base: MixMaker.Sources) : Discovery.Sources, MixMaker.Sources by base {
        override suspend fun catalog(artist: Discovery.LovedArtist): Discovery.Catalog? = withContext(Dispatchers.IO) {
            val id = artist.id ?: c.ytm.artistIdByName(artist.name) ?: return@withContext null
            val shelves = c.ytm.artist(id).shelves
            val top = shelves.firstOrNull { s -> s.items.any { it is SongItem && !it.song.isVideo } }?.items.orEmpty().filterIsInstance<SongItem>().map { it.song }
            val all = shelves.flatMap { it.items }.filterIsInstance<AlbumItem>()
            // Albums, where it can tell: a single is mostly its hit.
            val albums = all.filter { it.subtitle.contains("Album") }.ifEmpty { all }
            Discovery.Catalog(top, albums)
        }

        override suspend fun album(item: AlbumItem) = withContext(Dispatchers.IO) { c.ytm.album(item.id) }
    }

    companion object {
        const val NEW = "discover:new"
        const val DEEP = "discover:deep"
        fun isDiscover(id: String) = id.startsWith("discover:")
        const val PREFS = "discover"

        private const val TAG = "Discover"
        private const val WEEK = "week:"
        private const val TRIED = "tried:"
        private const val OFFERED = "offered:"
        private const val YEAR = 365 * 86_400_000L
        private const val RETRY_MS = 6 * 3_600_000L
        private const val HEARD_FOR_MS = 10 * 60_000L
        /** A song a mix offered stays out of it this many weeks (unless there's too little else). */
        private const val REST_WEEKS = 4
        private const val TOPS_A_BATCH = 4
        private const val TOPS_WAIT_MS = 5_000L
        private val NEW_COLOR = 0xFF2F7F9E.toInt()
        private val DEEP_COLOR = 0xFF7A4E9C.toInt()
    }
}

// ============================================================================ Discovery.kt

/**
 * Everything the listener has heard, ever, as far as the phone knows: Prism's own plays however old (a Daily Mix only
 * looks back 90 days), songs started and skipped, likes, downloads, files on the phone, and every imported history,
 * counted in Replay or not (they did hear them). A song counts by its id and by its name ([ImportKeys.songKey]), so
 * another upload or a remaster of a song they know isn't "new to them".
 */
class Heard(private val ids: Set<String>, private val names: Set<String>) {
    fun has(song: Song): Boolean = song.id in ids || key(song.title, song.primaryArtist).let { it != null && it in names }

    val size: Int get() = ids.size

    companion object {
        val NOTHING = Heard(emptySet(), emptySet())

        /** A song's name as a key, null when its title has nothing to go by (all punctuation): then only its id counts. */
        fun key(title: String, artist: String): String? =
            ImportKeys.songKey(title, artist).takeIf { it.substringBeforeLast('|').isNotBlank() }

        fun of(ids: Collection<String>, names: Collection<Pair<String, String>>) = Heard(ids.toHashSet(), names.mapNotNullTo(HashSet()) { (t, a) -> key(t, a) })
    }
}

/**
 * How New to you and Deep cuts are made (1.8.2), apart from where the data comes from, so a run of Mondays can be tried in
 * a test. They share [MixMaker]'s and [Variety]'s rules (weighted chance, seeds that change, artists spread, turned-down
 * songs out); what's their own is that nothing the listener has ever heard goes in ([Heard]), not just the last 90 days.
 */
class Discovery(private val sources: Sources) {
    /** What it asks of YouTube besides what mixes ask ([MixMaker.Sources]). */
    interface Sources : MixMaker.Sources {
        /** An artist's page: their top songs and their albums. */
        suspend fun catalog(artist: LovedArtist): Catalog?
        suspend fun album(item: AlbumItem): CollectionPage
    }

    class Catalog(val top: List<Song>, val albums: List<AlbumItem>)

    /** A song the listener loves, and how much. */
    data class Favorite(val song: Song, val weight: Double)

    data class LovedArtist(val name: String, val id: String?, val weight: Double)

    /** The listener as these two see them. */
    class Listener(
        val favorites: List<Favorite>,
        val artists: List<LovedArtist>,
        val heard: Heard,
        /** Left out of recommendations (disliked, excluded, turned down). */
        val refused: (Song) -> Boolean = { false },
        val artistDoubt: (String) -> Double = { 0.0 },
        val servedDaysAgo: (String) -> Int? = { null },
        /** Songs this mix offered in the last few weeks: other songs first. */
        val lastWeeks: Set<String> = emptySet(),
        /** Albums they've played something from: their other tracks are the best deep cuts there are. */
        val albumsHeard: Set<String> = emptySet(),
    )

    data class Made(val songs: List<Song>, val seeds: List<String>)

    private val maker = MixMaker(sources)

    /**
     * About [NEW_SIZE] songs never heard, found from the radios, Related tabs and similar artists of a week's draw of
     * favorites ([MixMaker.discover]), an artist or two each. Songs it offered in the last weeks only come back when there's
     * too little else.
     */
    suspend fun newToYou(l: Listener, week: String): Made {
        val seed = Variety.daySeed(week, "new_to_you")
        val seeds = seedSongs(l, seed)
        if (seeds.isEmpty()) return Made(emptyList(), emptyList())
        val artists = l.artists.map { it.name.lowercase() }.toSet()
        val taste = MixMaker.Taste(
            known = emptyList(), played = emptySet(),
            refused = { s, _ -> l.heard.has(s) || l.refused(s) },
            artistDoubt = l.artistDoubt, servedDaysAgo = l.servedDaysAgo,
        )
        val recipe = MixMaker.Recipe("new_to_you", NEW_SIZE, freshShare = 1.0, seeds = seeds.size, perArtist = 2)
        // A wider draw than the mix needs, for [arrange] to spread its artists.
        val want = NEW_SIZE * 3
        var pool = maker.discover(seeds, recipe, taste, artists, seed, exclude = l.lastWeeks, want = want)
        if (pool.size < NEW_SIZE) pool = maker.discover(seeds, recipe, taste, artists, seed, exclude = emptySet(), want = want)
        return Made(spread(pool, NEW_SIZE, 2), seeds.map { it.title })
    }

    /** A week's seeds: favorites drawn by how much they're loved, an artist each; a starred artist's top song if there are too few. */
    private suspend fun seedSongs(l: Listener, seed: Long): List<Song> {
        val can = l.favorites.filter { !it.song.isLocal && !it.song.isEpisode && !it.song.isLive && !it.song.isUpload }
        val drawn = Variety.sample(can, SEEDS * 6, seed) { it.weight }.map { it.song }
        val out = Variety.roundRobin(drawn) { it.primaryArtist }.distinctBy { it.primaryArtist.lowercase() }.take(SEEDS).toMutableList()
        if (out.size < SEEDS) for (a in l.artists) {
            if (out.size >= SEEDS) break
            if (a.id == null || out.any { it.primaryArtist.equals(a.name, ignoreCase = true) }) continue
            runCatching { sources.artistTop(ArtistItem(a.id, a.name, "", null)) }.getOrNull()?.firstOrNull()?.let { out += it }
        }
        return out
    }

    /**
     * About [DEEP_SIZE] songs by artists they love that they've never heard: album tracks that are on neither the artist's
     * top songs nor the album's standouts ([CollectionPage.popularIds]), from a couple of albums each. No live takes,
     * remixes or other versions ([ImportKeys.versionMarks]), and the artist has to be on the track.
     */
    suspend fun deepCuts(l: Listener, week: String): Made {
        val seed = Variety.daySeed(week, "deep_cuts")
        val artists = Variety.sample(l.artists.take(TOP_ARTISTS), ARTISTS_A_WEEK, seed) { it.weight * (1.0 - l.artistDoubt(it.name)) }
        if (artists.isEmpty()) return Made(emptyList(), emptyList())
        val gate = Semaphore(3)
        val found = coroutineScope {
            artists.map { a ->
                async {
                    val catalog = gate.withPermit { runCatching { sources.catalog(a) }.getOrNull() } ?: return@async emptyList()
                    val hits = catalog.top.flatMap { listOfNotNull(it.id, Heard.key(it.title, it.primaryArtist)) }.toSet()
                    // Albums they've started on first, then by chance: a different couple most weeks.
                    val albums = Variety.sample(catalog.albums.distinctBy { it.id }, ALBUMS_EACH, seed + a.name.hashCode()) { if (it.id in l.albumsHeard) 3.0 else 1.0 }
                    albums.flatMap { album ->
                        val page = gate.withPermit { runCatching { sources.album(album) }.getOrNull() } ?: return@flatMap emptyList()
                        val standouts = page.popularIds
                        page.songs.filter { s ->
                            s.id !in standouts && s.id !in hits && Heard.key(s.title, s.primaryArtist) !in hits &&
                                s.artists.any { it.name.equals(a.name, ignoreCase = true) } && deepEnough(s)
                        }.map { s -> Triple(s, a, album.id in l.albumsHeard) }
                    }
                }
            }.awaitAll().flatten()
        }
        val known = found.filter { (s, _, _) -> !l.heard.has(s) && !l.refused(s) }.distinctBy { (s, _, _) -> LocalRadio.sameSong(s) }
        fun weigh(t: Triple<Song, LovedArtist, Boolean>): Double {
            val served = l.servedDaysAgo(t.first.id)?.let { d -> if (d <= 1) 0.25 else if (d <= 3) 0.6 else 1.0 } ?: 1.0
            return (if (t.third) 1.5 else 1.0) * served
        }
        val fresh = known.filter { (s, _, _) -> LocalRadio.sameSong(s) !in l.lastWeeks }
        val pool = (if (fresh.size >= DEEP_SIZE) fresh else known)
        val drawn = Variety.sample(pool, DEEP_SIZE * 3, seed + 1, weight = ::weigh).map { it.first }
        val perArtist = maxOf(3, DEEP_SIZE / maxOf(1, drawn.map { it.primaryArtist.lowercase() }.distinct().size) + 1)
        return Made(spread(drawn, DEEP_SIZE, perArtist), artists.map { it.name })
    }

    /** [Variety.arrange] with its artist limit raised only as far as it takes to fill the mix. */
    private fun spread(pool: List<Song>, size: Int, perArtist: Int): List<Song> {
        var best = emptyList<Song>()
        for (limit in perArtist..perArtist + 2) {
            best = Variety.arrange(emptyList(), pool, size, 1.0, limit) { it.primaryArtist.lowercase() }
            if (best.size >= size) break
        }
        return best
    }

    private fun deepEnough(s: Song) = !s.isVideo && !s.isLive && !s.isEpisode && !s.isLocal && (s.durationSec == 0 || s.durationSec in 60..900) &&
        (ImportKeys.versionMarks(s.title) - SAME_SONG).isEmpty()

    companion object {
        const val NEW_SIZE = 30
        const val DEEP_SIZE = 30
        /** Fewer than this isn't a mix: the section stays away. */
        const val MIN_SONGS = 10
        const val SEEDS = 6
        private const val TOP_ARTISTS = 30
        private const val ARTISTS_A_WEEK = 8
        private const val ALBUMS_EACH = 2
        /** Marks that still leave the song itself: whole albums come remastered. */
        private val SAME_SONG = setOf("remaster", "rerecorded", "mono", "clean")

        /** The week a date belongs to: its Monday. What these mixes are made once for. */
        fun weekOf(date: LocalDate): String = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

        /**
         * Favorites from plays: every play counts for how much of the song was heard, fading slowly (half in about four
         * months: "love" outlasts a Daily Mix's fortnight), and a like adds to it.
         */
        fun favorites(plays: List<com.prism.music.data.db.PlayEventEntity>, songs: Map<String, Song>, liked: List<Song>, now: Long): List<Favorite> {
            val weight = HashMap<String, Double>()
            for (p in plays) {
                val song = songs[p.songId] ?: continue
                val age = (now - p.timestamp) / 86_400_000.0
                val dur = song.durationSec * 1000.0
                val heard = if (dur > 0) (p.playedMs / dur).coerceIn(0.1, 1.0) else 0.7
                weight.merge(song.id, heard * exp(-age / 180.0), Double::plus)
            }
            liked.forEach { weight.merge(it.id, 1.5, Double::plus) }
            val all = songs + liked.associateBy { it.id }
            return weight.mapNotNull { (id, w) -> all[id]?.let { Favorite(it, w) } }.sortedByDescending { it.weight }
        }

        /** The artists behind [favorites] (a song's main artist), most loved first, with the [starred] ones on top of that. */
        fun lovedArtists(favorites: List<Favorite>, starred: List<LovedArtist>): List<LovedArtist> {
            val byName = LinkedHashMap<String, LovedArtist>()
            for (f in favorites) {
                val name = f.song.primaryArtist.takeIf { it.isNotBlank() } ?: continue
                val k = name.lowercase()
                val id = f.song.artists.firstOrNull()?.id
                byName[k] = byName[k]?.let { it.copy(weight = it.weight + f.weight, id = it.id ?: id) } ?: LovedArtist(name, id, f.weight)
            }
            val top = byName.values.maxOfOrNull { it.weight } ?: 1.0
            for (s in starred) {
                val k = s.name.lowercase()
                // A starred artist counts as a good part of the top artist, however little they've been played.
                byName[k] = byName[k]?.let { it.copy(weight = it.weight + top * 0.5, id = s.id ?: it.id) } ?: s.copy(weight = top * 0.5)
            }
            return byName.values.sortedByDescending { it.weight }
        }
    }
}

/** "On this day": the day a year before [today], as times to ask the play history between. */
object OnThisDay {
    /** Local midnight to the last moment of that day ([PlayStats] asks BETWEEN, both ends in). A leap day's year-ago is Feb 28. */
    fun window(today: LocalDate, zone: ZoneId): LongRange {
        val day = today.minusYears(1)
        return day.atStartOfDay(zone).toInstant().toEpochMilli() until day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    const val MAX_SONGS = 30
}

// ============================================================================ Exclusions.kt

/** Something left out: an artist (by id where known, and name), a playlist or a song, with what to call it. */
@Serializable
data class Excluded(val id: String, val name: String, val thumbnail: String? = null)

/**
 * What the listener has left out (Settings → Library & Replay → Exclusions):
 * - **Artists not to play**: never in a radio, autoplay, Smart Shuffle, a mix or Smart Downloads (asked for by name,
 *   they still play).
 * - **Playlists and songs left out of your taste**: they play as usual, but their plays don't shape recommendations
 *   (a sleep or kids' playlist, a song played for someone else). Replay still counts them.
 * Kept on the phone (`exclusions` prefs).
 */
class Exclusions(context: Context) {
    private val prefs = context.getSharedPreferences("exclusions", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private fun load(key: String): List<Excluded> =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString<List<Excluded>>(it) }.getOrNull() } ?: emptyList()

    private val _artists = MutableStateFlow(load(ARTISTS))
    val artists: StateFlow<List<Excluded>> = _artists
    private val _playlists = MutableStateFlow(load(PLAYLISTS))
    val playlists: StateFlow<List<Excluded>> = _playlists
    private val _songs = MutableStateFlow(load(SONGS))
    val songs: StateFlow<List<Excluded>> = _songs

    /** Reads them again (after "Bring your Prism" merged a phone's in, 1.8.0). */
    fun reload() {
        _artists.value = load(ARTISTS)
        _playlists.value = load(PLAYLISTS)
        _songs.value = load(SONGS)
    }

    private fun save(key: String, flow: MutableStateFlow<List<Excluded>>, list: List<Excluded>) {
        flow.value = list
        prefs.edit().putString(key, json.encodeToString(list)).apply()
    }

    fun setArtist(e: Excluded, excluded: Boolean) = save(ARTISTS, _artists, _artists.value.filter { !same(it, e) } + listOfNotNull(e.takeIf { excluded }))
    fun setPlaylist(e: Excluded, excluded: Boolean) = save(PLAYLISTS, _playlists, _playlists.value.filter { it.id != e.id } + listOfNotNull(e.takeIf { excluded }))
    fun setSong(e: Excluded, excluded: Boolean) = save(SONGS, _songs, _songs.value.filter { it.id != e.id } + listOfNotNull(e.takeIf { excluded }))

    fun isArtistExcluded(id: String?, name: String?): Boolean = _artists.value.any { a ->
        (id != null && a.id == id) || (name != null && a.name.equals(name.trim(), ignoreCase = true))
    }
    fun isPlaylistExcluded(id: String?) = id != null && _playlists.value.any { it.id == id }
    fun isSongExcluded(id: String) = _songs.value.any { it.id == id }

    /** Not to be recommended or played by Prism's own picks: any of its artists is one the listener doesn't want. */
    fun blocks(song: Song): Boolean = song.artists.any { isArtistExcluded(it.id, it.name) }

    /** A play of [song] from the queue started from [originId] that shouldn't count towards taste. */
    fun outOfTaste(song: Song, originId: String?): Boolean = isSongExcluded(song.id) || isPlaylistExcluded(originId) || blocks(song)

    private fun same(a: Excluded, b: Excluded) = a.id == b.id || a.name.equals(b.name, ignoreCase = true)

    private companion object {
        const val ARTISTS = "artists"
        const val PLAYLISTS = "playlists"
        const val SONGS = "songs"
    }
}

// ============================================================================ ForYou.kt

/** A mix as the screens use it. */
data class Mix(
    val id: String,
    val title: String,
    val subtitle: String,
    val artists: List<String>,
    val color: Int,
    val createdAt: Long,
    val songs: List<Song>,
) {
    /** Up to four different covers for its picture. */
    val covers: List<String> get() = songs.mapNotNull { it.thumbnail }.distinct().take(4)
}

/**
 * Made for you, all on the phone from the listener's own plays (nothing about them leaves it; YouTube is only asked
 * for radios to find new songs):
 * - **Daily Mixes** (up to six): the listener's artists grouped by what goes together ([MadeForYou.clusters]), each a
 *   50-song mix of songs they know by those artists and new ones like them. Made once a day, so they stay the same
 *   all day (and offline).
 * - **The time-of-day mix**: what they play at this time of day, plus more like it ("Your Tuesday evening hip-hop"),
 *   made again when the part of the day changes.
 * Disliked songs and excluded artists never appear; what was heard or served lately rests ([MixMaker], [Variety]).
 */
class ForYou(private val c: AppContainer) {
    private val prefs = c.app.getSharedPreferences("for_you", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val songList = ListSerializer(Song.serializer())
    private val lock = Mutex()
    private var retitledAt = 0L

    /**
     * The mixes, read once per change and kept (null until the first read). Their songs are stored as JSON; decoding a
     * few hundred songs happened on the main thread every time Made for you scrolled back onto Home (1.7.4).
     */
    val mixes: StateFlow<List<Mix>?> = c.db.mixes().allFlow().map { list -> list.filterNot { Discover.isDiscover(it.id) }.map(::toMix).sortedBy(::order) }
        .flowOn(Dispatchers.Default)
        .stateIn(c.scope, SharingStarted.Eagerly, null)

    /** New to you and Deep cuts ([Discover]): their own sections on Home, not part of Made for you. Read once anything looks. */
    val discovered: StateFlow<Map<String, Mix>> = c.db.mixes().allFlow().map { list -> list.filter { Discover.isDiscover(it.id) }.map(::toMix).associateBy { it.id } }
        .flowOn(Dispatchers.Default)
        .stateIn(c.scope, SharingStarted.Lazily, emptyMap())

    suspend fun mix(id: String): Mix? = c.db.mixes().get(id)?.let(::toMix)

    private fun toMix(e: MixEntity) = Mix(
        e.id, e.title, e.subtitle, e.seedArtists.split('|').filter { it.isNotBlank() }, e.color, e.createdAt,
        runCatching { json.decodeFromString(songList, e.songsJson) }.getOrDefault(emptyList()),
    )

    /** Time-of-day first, then Daily Mixes, then Release Radar. */
    private fun order(m: Mix) = when {
        m.id == MadeForYou.TIME -> 0
        m.id.startsWith("daily:") -> 1 + (m.id.substringAfter(':').toIntOrNull() ?: 9)
        else -> 20
    }

    suspend fun saveMix(id: String, title: String, subtitle: String, artists: List<String>, color: Int, songs: List<Song>) {
        c.db.mixes().put(MixEntity(id, title, subtitle, artists.joinToString("|"), color, System.currentTimeMillis(), json.encodeToString(songList, songs)))
    }

    /** Makes whatever is due: the Daily Mixes once a day, the time-of-day mix when the part of the day changes. */
    suspend fun refresh(force: Boolean = false) = lock.withLock {
        // New history (an import) or "Make my mixes again": New to you and Deep cuts are made again too, if they're on Home.
        if (force) c.discover.markStale()
        val today = LocalDate.now().toString()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val bucket = MadeForYou.TimeBucket.of(hour)
        val dailyDue = force || prefs.getString(DAILY_DAY, null) != today
        val timeDue = force || prefs.getString(TIME_KEY, null) != "$today|${bucket.name}"
        // Made for you asks for this each time it comes into view on Home: the name is looked at again every ten minutes.
        if (!timeDue && System.currentTimeMillis() - retitledAt > 10 * 60_000L) {
            retitledAt = System.currentTimeMillis()
            runCatching { retitleTimeMix() }.onFailure { Log.w(TAG, "time mix title failed", it) }
        }
        if (!dailyDue && !timeDue) return@withLock
        c.quietNetwork()
        val data = withContext(Dispatchers.IO) { Listening.load(c) } ?: return@withLock
        if (dailyDue) runCatching { makeDaily(data) }.onFailure { Log.w(TAG, "daily mixes failed", it) }
            .onSuccess { prefs.edit().putString(DAILY_DAY, today).apply() }
        if (timeDue) runCatching { makeTimeMix(data, bucket) }.onFailure { Log.w(TAG, "time mix failed", it) }
            .onSuccess { prefs.edit().putString(TIME_KEY, "$today|${bucket.name}").apply() }
    }

    /** What the mixes are made from: 90 days of plays that count towards taste, the songs, likes, and a play model. */
    private class Listening(
        val events: List<com.prism.music.data.db.PlayEventEntity>,
        val songs: Map<String, Song>,
        val liked: List<Song>,
        val model: PlayLikelihood,
        val now: Long,
    ) {
        val played90 = events.map { it.songId }.toSet()

        companion object {
            suspend fun load(c: AppContainer): Listening? {
                val now = System.currentTimeMillis()
                val events = c.imports.taste.tasteEventsSince(now - 90 * DAY)
                val liked = c.db.songs().liked().map { it.toSong() }
                if (events.isEmpty() && liked.isEmpty()) return null
                val songs = events.map { it.songId }.distinct().chunked(500).flatMap { c.db.songs().getAll(it) }.associate { it.id to it.toSong() }.toMutableMap()
                liked.forEach { songs.putIfAbsent(it.id, it) }
                return Listening(events, songs, liked, PlayLikelihood(events, songs, liked.map { it.id }.toSet(), now), now)
            }
        }
    }

    private fun ok(s: Song) = !s.isLocal && !s.isEpisode && !s.isLive && !c.library.isDisliked(s.id) && !c.exclusions.blocks(s)

    /**
     * The listener as the mix maker sees them: every song they know scored, with how much it's been heard and served
     * lately, what's been played (never "new"), and what they've turned down.
     */
    private fun taste(data: Listening): MixMaker.Taste {
        val now = data.now
        val lately = data.events.filter { now - it.timestamp < Variety.LATELY_DAYS * DAY }.groupingBy { it.songId }.eachCount()
        val last = HashMap<String, Long>()
        data.events.forEach { e -> if (e.timestamp > (last[e.songId] ?: 0L)) last[e.songId] = e.timestamp }
        val fb = c.recFeedback
        val known = data.songs.values.filter { ok(it) }.map { s ->
            MixMaker.Known(
                s, data.model.score(s), lately[s.id] ?: 0,
                last[s.id]?.let { (now - it) / 3_600_000.0 }, fb.servedDaysAgo(s.id),
            )
        }
        val played = data.played90 + data.played90.mapNotNull { data.songs[it] }.map { LocalRadio.sameSong(it) }
        return MixMaker.Taste(
            known, played,
            refused = { s, knownSong -> !ok(s) || c.exclusions.isSongExcluded(s.id) || fb.turnedDown(s.id, knownSong) },
            artistDoubt = fb::artistDoubt,
            servedDaysAgo = fb::servedDaysAgo,
        )
    }

    /**
     * Where new songs come from: YouTube Music's radio of a song, its Related tab and its similar artists' top songs.
     * Each asked once per run (several mixes can share a seed or an artist).
     */
    internal fun sources() = object : MixMaker.Sources {
        private val radios = java.util.concurrent.ConcurrentHashMap<String, List<Song>>()
        private val related = java.util.concurrent.ConcurrentHashMap<String, com.prism.music.data.model.Related>()
        private val tops = java.util.concurrent.ConcurrentHashMap<String, List<Song>>()
        override suspend fun radio(seed: Song) = radios[seed.id] ?: withContext(Dispatchers.IO) {
            c.radio(seed.id, "RDAMVM${seed.id}").songs
        }.also { radios[seed.id] = it }
        override suspend fun related(seed: Song) = related[seed.id] ?: withContext(Dispatchers.IO) {
            c.ytm.related(seed.id, seed.title)
        }.also { related[seed.id] = it }
        override suspend fun artistTop(artist: com.prism.music.data.model.ArtistItem) = tops[artist.id] ?: withContext(Dispatchers.IO) {
            c.ytm.artistTopSongs(artist.id)
        }.also { tops[artist.id] = it }
    }

    private suspend fun makeDaily(data: Listening) {
        val day = LocalDate.now().toString()
        val plays = data.events.mapNotNull { e -> data.songs[e.songId]?.let { MadeForYou.Play(e.songId, it.primaryArtist, e.timestamp) } } +
            data.liked.map { MadeForYou.Play(it.id, it.primaryArtist, data.now - 7 * DAY, 0.5) }
        val genres = artistGenres(MadeForYou.topArtists(plays.filter { it.artist.isNotBlank() }, data.now), data)
        val clusters = MadeForYou.clusters(plays.filter { it.artist.isNotBlank() }, genres, data.now)
        val taste = taste(data)
        val maker = MixMaker(sources())
        val made = ArrayList<String>()
        val served = ArrayList<String>()
        for (cl in clusters) {
            // Numbered by the mixes actually made: a group without enough songs is skipped without leaving a gap.
            val n = made.size + 1
            val members = cl.artists.map { it.lowercase() }.toSet()
            val recipe = MadeForYou.dailyRecipe(MadeForYou.daily(n), members.size)
            val mix = maker.make(recipe, taste, day) { it.song.primaryArtist.lowercase() in members }
            if (mix.songs.size < 10) continue
            saveMix(MadeForYou.daily(n), tr(R.string.daily_mix, n), MadeForYou.namesLine(cl.artists), cl.artists.take(4), COLORS[(n - 1) % COLORS.size], mix.songs)
            made += MadeForYou.daily(n)
            served += mix.songs.map { it.id }
            Log.i(TAG, "daily mix $n: ${mix.familiar.size} known, ${mix.fresh.size} new, seeds ${mix.seeds.map { it.title }}")
        }
        c.recFeedback.served(served)
        // Mixes from a day with more groups than today's go.
        c.db.mixes().deleteOthers("daily:%", made.ifEmpty { listOf("-") })
        Log.i(TAG, "daily mixes: ${clusters.joinToString(" | ") { "${it.artists} %.0f%%".format(it.weight * 100) }}")
    }

    private suspend fun makeTimeMix(data: Listening, bucket: MadeForYou.TimeBucket) {
        val day = LocalDate.now().toString() + bucket.name
        val cal = Calendar.getInstance()
        val weight = HashMap<String, Double>()
        for (e in data.events) {
            cal.timeInMillis = e.timestamp
            if (cal.get(Calendar.HOUR_OF_DAY) !in bucket) continue
            weight.merge(e.songId, 1.0, Double::plus)
        }
        val top = weight.values.maxOrNull() ?: 0.0
        if (weight.size < 5) { c.db.mixes().deleteOthers(MadeForYou.TIME, listOf("-")); return }
        // What's played at this time of day, in proportion to how often: the time counts as much as the liking.
        val base = taste(data)
        val taste = MixMaker.Taste(
            base.known.map { k -> k.copy(score = k.score * (0.4 + 0.6 * (weight[k.song.id] ?: 0.0) / top)) },
            base.played, base.refused, base.artistDoubt, base.servedDaysAgo,
        )
        val mix = MixMaker(sources()).make(MadeForYou.timeRecipe, taste, day) { it.song.id in weight }
        if (mix.familiar.size < 5) { c.db.mixes().deleteOthers(MadeForYou.TIME, listOf("-")); return }
        val songs = mix.songs
        c.recFeedback.served(songs.map { it.id })
        // Artists whose genre isn't known yet are looked up first (briefly), so the name has the whole mix to go by.
        withTimeoutOrNull(6_000) {
            val known = c.meta.cachedGenres(songs)
            val missing = songs.filter { it.id !in known }.map { it.primaryArtist }.filter { it.isNotBlank() }.distinct()
            coroutineScope { missing.map { a -> async { runCatching { c.meta.artistGenre(a) } } }.awaitAll() }
        }
        val weekday = LocalDate.now().dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        val artists = mix.familiar.map { it.primaryArtist }.distinct()
        saveMix(MadeForYou.TIME, MadeForYou.timeTitle(weekday, bucket, timeGenre(songs)), MadeForYou.namesLine(artists),
            artists.take(4), TIME_COLORS.getValue(bucket), songs)
    }
    /** The genre word in the time-of-day mix's name ("indie", "hip-hop"), or null for "mix". */
    private suspend fun timeGenre(songs: List<Song>): String? {
        val g = c.meta.cachedGenres(songs)
        return MadeForYou.mainGenre(songs.map { g[it.id] })
    }

    /**
     * The time-of-day mix named again from what's known of its songs' genres now. A new mix is named while most
     * artists only have Deezer's quick genre, and Apple's (looked up in the background) can differ: Deezer files
     * Bring Me The Horizon and A Day To Remember under Alternative, Apple under Rock, so a mix of them was called
     * "indie" while its own page listed it as mostly rock.
     */
    private suspend fun retitleTimeMix() {
        val e = c.db.mixes().get(MadeForYou.TIME) ?: return
        val made = java.time.Instant.ofEpochMilli(e.createdAt).atZone(java.time.ZoneId.systemDefault())
        val bucket = MadeForYou.TimeBucket.of(made.hour)
        val title = MadeForYou.timeTitle(made.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()), bucket, timeGenre(toMix(e).songs))
        if (title != e.title) {
            c.db.mixes().put(e.copy(title = title))
            Log.i(TAG, "time mix renamed: ${e.title} -> $title")
        }
    }

    /** Each artist's genre (Prism's genre buckets), from what's been looked up; the ones not known yet are looked up (briefly). */
    private suspend fun artistGenres(artists: List<String>, data: Listening): Map<String, String?> {
        val bySong = c.meta.cachedGenres(data.songs.values.toList())
        val out = HashMap<String, String?>()
        val votes = HashMap<String, HashMap<String, Int>>()
        for (s in data.songs.values) bySong[s.id]?.let { g -> votes.getOrPut(s.primaryArtist) { HashMap() }.merge(g, 1, Int::plus) }
        for (a in artists) out[a] = votes[a]?.maxByOrNull { it.value }?.key
        // The rest are looked up (Deezer / iTunes, cached for good after), each given its own time so one slow
        // answer doesn't cost the others theirs.
        val missing = artists.filter { out[it] == null }
        if (missing.isNotEmpty()) coroutineScope {
            missing.map { a -> async { a to withTimeoutOrNull(15_000) { runCatching { c.meta.artistGenre(a) }.getOrNull() } } }.awaitAll()
        }.forEach { (a, g) -> if (g != null) out[a] = g }
        Log.i(TAG, "genres for ${artists.size} artists, ${out.values.count { it != null }} known: " + artists.joinToString { "$it=${out[it]}" })
        return out
    }

    companion object {
        /** A queue started from one of Prism's mixes (a Daily Mix, the time mix, Release Radar, a mix from your music). */
        fun isMixId(id: String) = id.startsWith("daily:") || id == MadeForYou.TIME || id == MadeForYou.RADAR || YourMusic.isLibraryMix(id) || Discover.isDiscover(id)

        private const val TAG = "ForYou"
        private const val DAILY_DAY = "daily_day"
        private const val TIME_KEY = "time_key"
        private const val DAY = 86_400_000L
        private val COLORS = listOf(0xFFE0533D, 0xFF3D7BE0, 0xFF8E44AD, 0xFF27AE60, 0xFFD4A017, 0xFFD6336C).map { it.toInt() }
        private val TIME_COLORS = mapOf(
            MadeForYou.TimeBucket.MORNING to 0xFFF2A541.toInt(),
            MadeForYou.TimeBucket.AFTERNOON to 0xFF4FB3BF.toInt(),
            MadeForYou.TimeBucket.EVENING to 0xFFE76F51.toInt(),
            MadeForYou.TimeBucket.NIGHT to 0xFF5C6BC0.toInt(),
            MadeForYou.TimeBucket.LATE to 0xFF37474F.toInt(),
        )
    }
}

// ============================================================================ LocalRadio.kt

/**
 * Prism's own radio: what to play after some songs, picked from the listener's own music (what they've played, liked,
 * downloaded and keep on the phone), with nothing asked of anyone. A song scores for:
 * - being played around the seeds before ([coListen]: the same sitting, a few songs apart) — the strongest sign two
 *   songs belong together for this listener;
 * - the seed's artist, and its genre;
 * - keys that blend (when DJ mode has read both);
 * - how much the listener likes it ([affinity], 0..1).
 * The most recent seed counts most. Picks never run the same artist twice in a row, and take at most [PER_ARTIST]
 * songs by anyone.
 */
object LocalRadio {
    /** Songs played within this of each other are one sitting. */
    const val SESSION_GAP_MS = 30L * 60_000
    /** How many songs apart still count as "played around" a song. */
    const val WINDOW = 3
    const val PER_ARTIST = 3

    data class Play(val songId: String, val timestamp: Long)

    /**
     * The same song under another upload (YouTube often has two "Beat It"s): its title without bracketed parts
     * ("(feat. …)", "(Remastered)") and its main artist.
     */
    fun sameSong(s: Song): String =
        s.title.lowercase().replace(BRACKETS, "").replace(SPACES, " ").trim() + "|" + s.primaryArtist.lowercase()

    private val BRACKETS = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val SPACES = Regex("""\s+""")

    /** For each song, the songs played around it in the same sitting, weighted 1/distance and summed over all plays. */
    fun coListen(plays: List<Play>): Map<String, Map<String, Double>> {
        val out = HashMap<String, HashMap<String, Double>>()
        val sorted = plays.sortedBy { it.timestamp }
        var start = 0
        for (i in sorted.indices) {
            if (i > 0 && sorted[i].timestamp - sorted[i - 1].timestamp > SESSION_GAP_MS) start = i
            for (j in maxOf(start, i - WINDOW) until i) {
                val a = sorted[i].songId
                val b = sorted[j].songId
                if (a == b) continue
                val w = 1.0 / (i - j)
                out.getOrPut(a) { HashMap() }.merge(b, w, Double::plus)
                out.getOrPut(b) { HashMap() }.merge(a, w, Double::plus)
            }
        }
        return out
    }

    /**
     * Played around a seed this much (summed 1/distance: twice right next to it, or more often further off) and it
     * belongs with the seed on its own, when there's no genre to go by. Once is chance: whatever came before a song
     * picked from search (#461).
     */
    const val CO_CLOSE = 2.0
    /** Two known tempos further apart than this (after reading one at half or double) aren't one sound. */
    const val TEMPO_APART = 1.2

    class Pool(
        val songs: List<Song>,
        val coListen: Map<String, Map<String, Double>>,
        val affinity: (Song) -> Double,
        val genreOf: (String) -> String?,
        /** 0..1: how well two songs' keys blend (0 when either isn't known). */
        val keyFit: (String, String) -> Double = { _, _ -> 0.0 },
        /** A song's measured tempo (DJ mode's scan), null when it hasn't been measured. */
        val bpmOf: (String) -> Double? = { null },
    )

    /**
     * How close a pick is to the seeds, for playing beside YouTube's radio ([besideYouTube]):
     * - [CLOSE]: the seed's artist; the seed's genre (and not a far tempo, when both are measured); or, with no genre
     *   to go by, played around the seed again and again ([CO_CLOSE]).
     * - [APART]: both genres known and different, or the same genre at tempos far apart: never beside the radio.
     * - [UNKNOWN]: nothing to tell either way.
     */
    enum class Fit { CLOSE, UNKNOWN, APART }

    /** [related]: anything ties it to the seeds (how it's scored); [fit]: whether it may play beside YouTube's radio. */
    data class Pick(val song: Song, val score: Double, val related: Boolean, val fit: Fit = Fit.UNKNOWN)

    /**
     * Your picks to play beside YouTube's radio: only the ones close to the seeds ([Fit.CLOSE]), and ones nothing is
     * known of whose artist is on YouTube's own radio for them ([radio]). Favourites that have nothing to do with them
     * fill in only when your music is all there is ([onlyYours]: offline, after a file on the phone, or "Your music").
     * Reddit, after 1.7.8: "if I select rock it plays NSYNC, if I select opera, NSYNC too". #461: an amapiano song from
     * search brought the phonk, R&B and pop played before it.
     */
    fun besideYouTube(picks: List<Pick>, onlyYours: Boolean, radio: List<Song> = emptyList()): List<Pick> {
        if (onlyYours) return picks
        val ids = radio.mapTo(HashSet()) { it.id }
        val artists = radio.map { it.primaryArtist.lowercase() }.filterTo(HashSet()) { it.isNotBlank() }
        return picks.filter { p ->
            p.fit == Fit.CLOSE || p.song.id in ids || (p.fit == Fit.UNKNOWN && p.song.primaryArtist.lowercase() in artists)
        }
    }

    /** True when both tempos are known and far apart, even taking one as read at half or double. */
    fun tempoApart(a: Double?, b: Double?): Boolean {
        if (a == null || b == null || a <= 0 || b <= 0) return false
        val off = listOf(0.5, 1.0, 2.0).minOf { k -> kotlin.math.abs(kotlin.math.ln(a * k / b)) }
        return off > kotlin.math.ln(TEMPO_APART)
    }

    /**
     * Up to [count] songs to follow [seeds] (newest last), from [pool], leaving out [exclude]. [jitter]: a small
     * per-song shake (0.9–1.1) so the same seed doesn't always give the same order.
     */
    fun pick(seeds: List<Song>, pool: Pool, exclude: Set<String>, count: Int, jitter: (String) -> Double = { 1.0 }): List<Pick> {
        if (seeds.isEmpty()) return emptyList()
        val weights = seeds.asReversed().take(3).mapIndexed { i, s -> s to listOf(1.0, 0.6, 0.4)[i] }
        val seedIds = seeds.map { it.id }.toSet()
        val seedSongs = seeds.map { sameSong(it) }.toSet()
        val seedGenres = weights.associate { (seed, _) -> seed.id to pool.genreOf(seed.id) }
        val seedBpm = HashMap<String, Double?>()
        val scored = pool.songs.asSequence()
            .filter { it.id !in exclude && it.id !in seedIds && sameSong(it) !in seedSongs }
            .distinctBy { it.id }
            .map { x ->
                var rel = 0.0
                var related = false
                var close = false
                var apart = false
                val xGenre = pool.genreOf(x.id)
                for ((seed, w) in weights) {
                    val co = pool.coListen[seed.id]?.get(x.id) ?: 0.0
                    val sameArtist = seed.primaryArtist.isNotBlank() && seed.primaryArtist.equals(x.primaryArtist, ignoreCase = true)
                    val g = seedGenres[seed.id]
                    val sameGenre = g != null && g == xGenre
                    val fit = pool.keyFit(seed.id, x.id)
                    if (co > 0 || sameArtist || sameGenre) related = true
                    rel += w * (3.0 * min(1.0, co / 2.0) + 1.2 * (if (sameArtist) 1.0 else 0.0) + 0.8 * (if (sameGenre) 1.0 else 0.0) + 0.5 * fit)
                    // Closeness, for beside YouTube's radio: the genre decides when both are known (a sitting's
                    // neighbours don't make R&B belong with amapiano); without one, only a lasting habit does.
                    when {
                        sameArtist -> close = true
                        g != null && xGenre != null ->
                            if (sameGenre && !tempoApart(seedBpm.getOrPut(seed.id) { pool.bpmOf(seed.id) }, pool.bpmOf(x.id))) close = true else apart = true
                        co >= CO_CLOSE -> close = true
                    }
                }
                val like = pool.affinity(x).coerceIn(0.0, 1.0)
                // Something the seeds have nothing to do with only fills in, a long way behind.
                val score = (rel + 1.0 * like) * (if (related) 1.0 else 0.3) * jitter(x.id)
                Pick(x, score, related, if (close) Fit.CLOSE else if (apart) Fit.APART else Fit.UNKNOWN)
            }
            .sortedByDescending { it.score }
            .distinctBy { sameSong(it.song) }
            .toList()
        // Greedy, for variety: not the artist just picked (nor the last seed's, first), and a few songs each at most.
        val out = ArrayList<Pick>(count)
        val perArtist = HashMap<String, Int>()
        var last = seeds.last().primaryArtist.lowercase()
        val rest = scored.toMutableList()
        while (out.size < count && rest.isNotEmpty()) {
            val i = rest.indexOfFirst { p ->
                val a = p.song.primaryArtist.lowercase()
                (a.isBlank() || a != last) && (perArtist[a] ?: 0) < PER_ARTIST
            }.takeIf { it >= 0 } ?: rest.indexOfFirst { (perArtist[it.song.primaryArtist.lowercase()] ?: 0) < PER_ARTIST }.takeIf { it >= 0 } ?: break
            val p = rest.removeAt(i)
            out += p
            val a = p.song.primaryArtist.lowercase()
            perArtist.merge(a, 1, Int::plus)
            last = a
        }
        return out
    }
}

// ============================================================================ Variety.kt

/**
 * What keeps Prism's recommendations from going round in circles (1.7.9, Reddit: "it always plays the same songs").
 * Pure, so it's unit-tested apart from where the songs come from:
 * - [rest]: how much a song the listener knows is held back today (played a lot lately, served in yesterday's mixes);
 * - [sample]: the familiar part of a mix drawn by weighted chance, so every song that fits gets its turn, not the
 *   same top thirty every day;
 * - [arrange]: a mix's order, familiar and new in turn, its artists spread out (a few songs each at most, never two
 *   running) and taken in turn across the mix's artists rather than mostly the first one.
 */
object Variety {
    /**
     * 0..1, how much of a known song's weight it keeps today. [playsLately] = plays in the last [LATELY_DAYS] days,
     * [hoursSinceLast] since it last played (null: never), [servedDaysAgo] since a mix last offered it (null: never).
     */
    fun rest(playsLately: Int, hoursSinceLast: Double?, servedDaysAgo: Int?): Double {
        var keep = 1.0
        // Heard today or yesterday: it can wait.
        if (hoursSinceLast != null) keep *= (hoursSinceLast / 48.0).coerceIn(0.15, 1.0)
        // Played again and again this week: on repeat already, Prism needn't add to it.
        if (playsLately > 2) keep *= 0.6.pow((playsLately - 2).coerceAtMost(4))
        // In a mix yesterday or the day before: something else today.
        if (servedDaysAgo != null) keep *= when (servedDaysAgo) { 0 -> 0.05; 1 -> 0.2; 2 -> 0.45; 3 -> 0.7; else -> 1.0 }
        return keep.coerceIn(0.0, 1.0)
    }

    /**
     * [n] of [items] drawn without putting back, each in proportion to [weight] (Efraimidis–Spirakis: the n largest
     * u^(1/w)). [seed] makes a day's draw the same all day; [sharpness] above 1 favours the heavy ones more.
     */
    fun <T> sample(items: List<T>, n: Int, seed: Long, sharpness: Double = 1.0, weight: (T) -> Double): List<T> {
        if (n <= 0 || items.isEmpty()) return emptyList()
        val rnd = java.util.Random(seed)
        return items.mapNotNull { item ->
            val w = weight(item).coerceAtLeast(0.0).pow(sharpness)
            if (w <= 0.0) null else item to ln(rnd.nextDouble().coerceAtLeast(1e-12)) / w
        }.sortedByDescending { it.second }.take(n).map { it.first }
    }

    /**
     * A mix of [size] from [known] and [fresh] (each best first): new songs make up [freshShare] of it, spread through
     * it; no artist more than [perArtist] times; never the same artist twice running; and the known songs taken in turn
     * across their artists (the first artist's top song, then the second's…) so a mix of five artists isn't mostly one.
     */
    fun <T> arrange(
        known: List<T>, fresh: List<T>, size: Int, freshShare: Double, perArtist: Int, artistOf: (T) -> String,
    ): List<T> {
        val k = roundRobin(known, artistOf).toMutableList()
        val f = fresh.toMutableList()
        val out = ArrayList<T>(size)
        val count = HashMap<String, Int>()
        var freshTaken = 0
        fun fits(t: T, strict: Boolean): Boolean {
            val a = artistOf(t)
            if (a.isBlank()) return true
            if ((count[a] ?: 0) >= perArtist) return false
            return !strict || out.isEmpty() || artistOf(out.last()) != a
        }
        while (out.size < size && (k.isNotEmpty() || f.isNotEmpty())) {
            // New songs come in step: after this pick, the mix's share of them should be close to [freshShare].
            val wantFresh = f.isNotEmpty() && (k.isEmpty() || freshTaken < (out.size + 1) * freshShare - 0.001)
            val first = if (wantFresh) f else k
            val second = if (wantFresh) k else f
            val pick = sequenceOf(first to true, second to true, first to false, second to false)
                .firstNotNullOfOrNull { (list, strict) -> list.firstOrNull { fits(it, strict) }?.let { list to it } }
            if (pick == null) {
                // Every artist left is at its limit: the mix ends shorter rather than overloaded with one.
                break
            }
            val (list, item) = pick
            list.remove(item)
            if (list === f) freshTaken++
            out += item
            artistOf(item).takeIf { it.isNotBlank() }?.let { count.merge(it, 1, Int::plus) }
        }
        return out
    }

    /** [list] (best first) reordered so its artists take turns, each keeping its own songs' order. */
    fun <T> roundRobin(list: List<T>, artistOf: (T) -> String): List<T> {
        val queues = LinkedHashMap<String, ArrayDeque<T>>()
        list.forEach { queues.getOrPut(artistOf(it).lowercase()) { ArrayDeque() }.addLast(it) }
        val out = ArrayList<T>(list.size)
        while (queues.values.any { it.isNotEmpty() }) queues.values.forEach { q -> q.removeFirstOrNull()?.let(out::add) }
        return out
    }

    /** Of two days' mixes, the share of [today] that was already in [yesterday] (0..1). */
    fun overlap(yesterday: Collection<String>, today: Collection<String>): Double =
        if (today.isEmpty()) 0.0 else today.count { it in yesterday.toSet() }.toDouble() / today.size

    /** A day's seed for [sample], different for each [salt] (a mix's id). */
    fun daySeed(day: String, salt: String): Long = (day + "|" + salt).hashCode().toLong() * 2654435761L

    /** How long a song skipped from a recommendation stays out of them. */
    const val SKIP_DAYS = 60
    /** Plays in this many days count as "lately" for [rest]. */
    const val LATELY_DAYS = 7
}
