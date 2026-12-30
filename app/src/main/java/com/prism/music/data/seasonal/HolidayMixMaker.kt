package com.prism.music.data.seasonal

import android.util.Log
import androidx.annotation.StringRes
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.data.foryou.LocalRadio
import com.prism.music.data.foryou.Mix
import com.prism.music.data.foryou.Variety
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.innertube.SearchRank
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.PlaylistItem
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.tr
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.IsoFields
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * How a holiday mix is made (1.8.0): each of its [HolidayMix.seeds] searched on YouTube Music signed out (the Songs
 * results, or YouTube Music's own playlists for it), then [assemble]d: one copy of each song (same title and main
 * artist), no karaoke, covers, sped-up or other knock-offs, an artist three times at most and never twice running, and
 * the week's own draw from what was found, so the mix changes a little each week while it's in season.
 */
class HolidayMixMaker(private val sources: Sources, private val atOnce: Int = AT_ONCE) {
    /** Where songs come from. Never the listener's account: these are anonymous searches. */
    interface Sources {
        /** Songs for [query] (YouTube Music's Songs filter), [pages] pages of them. */
        suspend fun songs(query: String, pages: Int): List<Song>
        /** YouTube Music's own playlists for [query] (Featured playlists). */
        suspend fun playlists(query: String): List<PlaylistItem>
        /** A public playlist's songs (its first page). */
        suspend fun playlistSongs(id: String): List<Song>
    }

    /** What one seed found, in YouTube's order ([lists]: the playlists it took them from, for a test to show). */
    data class Found(val seed: Seed, val songs: List<Song>, val lists: List<String> = emptyList())

    suspend fun build(mix: HolidayMix, week: String): List<Song> = assemble(mix, find(mix), week)

    /**
     * Every seed of [mix], [atOnce] requests at a time; a seed that fails finds nothing (the rest still make the mix). A
     * playlist taken by one seed isn't taken again by the next (two seeds finding "Latin Jazz Christmas" first would
     * otherwise make a third of a jazz mix Latin). The playlist searches go first, so their playlists are read while the
     * song searches are still answering, and a seed's playlists are read side by side; what's found is the same, in
     * the same order, however the answers come in.
     */
    suspend fun find(mix: HolidayMix): List<Found> = coroutineScope {
        // The gate lets waiting requests in in turn, so the playlist searches, asked first, mostly go first.
        val gate = Semaphore(atOnce)
        val lists = mix.seeds.map { seed ->
            async {
                if (!seed.playlist) emptyList<PlaylistItem>()
                else runCatching { gate.withPermit { sources.playlists(seed.query) }.filter { listFits(mix, seed, it.title) } }.getOrDefault(emptyList())
            }
        }
        val songs = mix.seeds.map { seed ->
            async {
                if (seed.playlist) emptyList<Song>()
                else runCatching { gate.withPermit { sources.songs(seed.query, SONG_PAGES) } }.getOrDefault(emptyList())
            }
        }
        // Which playlists each seed takes, in the seeds' order (only the playlist searches are waited for).
        val taken = async {
            val seen = HashSet<String>()
            mix.seeds.indices.map { i ->
                val mine = ArrayList<PlaylistItem>()
                for (p in lists[i].await()) {
                    if (mine.size >= mix.seeds[i].take) break
                    if (seen.add(p.id.removePrefix("VL"))) mine += p
                }
                mine
            }
        }
        mix.seeds.mapIndexed { i, seed ->
            async {
                if (!seed.playlist) Found(seed, songs[i].await())
                else {
                    val mine = taken.await()[i]
                    val read = mine.map { p ->
                        async { gate.withPermit { runCatching { sources.playlistSongs(p.id) }.getOrDefault(emptyList()) }.take(PER_PLAYLIST) }
                    }.awaitAll()
                    Found(seed, read.flatten(), mine.map { it.title })
                }
            }
        }.awaitAll()
    }

    companion object {
        /** About fifty songs a mix. */
        const val SIZE = 50
        const val PER_ARTIST = 3
        /** Requests a mix has out at once (it's about twenty: searches, their second pages, playlists). */
        const val AT_ONCE = 6
        private const val SONG_PAGES = 2
        private const val PER_PLAYLIST = 80

        /**
         * The mix from what its seeds [found]: each song weighed by how high and how often it came up (a playlist's
         * songs count as found there), the week's draw of [SIZE] of them (heavier ones likelier), then arranged so no
         * artist comes more than [PER_ARTIST] times or twice running.
         */
        fun assemble(mix: HolidayMix, found: List<Found>, week: String): List<Song> {
            val weight = HashMap<String, Double>()
            val first = LinkedHashMap<String, Song>()
            for ((seed, songs) in found) {
                songs.forEachIndexed { rank, s ->
                    if (!fits(mix, s, fromPlaylist = seed.playlist)) return@forEachIndexed
                    val key = LocalRadio.sameSong(s)
                    // A music video counts a little less than the song itself, which takes its place when both are found.
                    weight.merge(key, seed.weight / (1.0 + rank / 12.0) * (if (s.isVideo) 0.8 else 1.0), Double::plus)
                    if (first[key]?.isVideo != false) first[key] = s.takeIf { !it.isVideo } ?: first[key] ?: s
                }
            }
            val pool = first.entries.map { it.value to (weight[it.key] ?: 0.0) }
            // More than the mix needs, so the artist limit still leaves it full.
            val drawn = Variety.sample(pool, SIZE * 2, Variety.daySeed(week, mix.id), sharpness = 1.4) { it.second }
                .sortedByDescending { it.second }.map { it.first }
            val arranged = Variety.arrange(drawn, emptyList(), SIZE, 0.0, PER_ARTIST) { it.primaryArtist.lowercase() }
            // Near the end only one artist may be left to take: one song shorter rather than the same artist twice running.
            return arranged.filterIndexed { i, s -> i == 0 || !s.primaryArtist.equals(arranged[i - 1].primaryArtist, ignoreCase = true) }
        }

        /**
         * Whether one of YouTube Music's playlists, by its [title], is one to take a mix's songs from: a Christmas
         * playlist for a Christmas mix (its songs are then taken as Christmas songs, so "80s Pop Party" for "holiday
         * classics" won't do), none for a mix that isn't about Christmas.
         */
        fun listFits(mix: HolidayMix, seed: Seed, title: String): Boolean {
            val t = SearchRank.norm(title.replace('-', ' '))
            if (HALLOWEEN.containsMatchIn(t)) return false
            if (mix.holidayOnly && !HOLIDAY_WORDS.containsMatchIn(t)) return false
            if (mix.noHoliday && CHRISTMAS_WORDS.containsMatchIn(t)) return false
            // About what the seed asked for: one of its words (or [Seed.lists]) in the title, as a word or a word's start
            // ("classic" in "Classical Christmas"; "r" only as "R&B").
            val want = seed.lists?.map { SearchRank.norm(it) } ?: SearchRank.norm(seed.query.replace('-', ' ')).split(" ")
                .filter { it.isNotEmpty() && it !in LIST_STOP && !HOLIDAY_WORDS.matches(it) }
            if (want.isEmpty()) return true
            val words = t.split(" ").filter { it.isNotEmpty() }
            return want.any { w -> if (' ' in w) t.contains(w) else words.any { sameWord(it, w) } }
        }

        private fun sameWord(a: String, b: String) =
            a == b || (a.length >= 4 && b.length >= 4 && (a.startsWith(b) || b.startsWith(a)))

        private val LIST_STOP = setOf("the", "and", "of", "songs", "song", "music", "hits", "a", "for")

        /** Whether [s] belongs in [mix] at all (before it's weighed). */
        fun fits(mix: HolidayMix, s: Song, fromPlaylist: Boolean): Boolean = whyNot(mix, s, fromPlaylist) == null

        /** Why [s] is left out of [mix] (a word for a test's report), or null when it belongs. */
        fun whyNot(mix: HolidayMix, s: Song, fromPlaylist: Boolean): String? {
            // YouTube Music's own playlists hold many of their songs as the music video: those are welcome (they play as
            // the song's sound, as anywhere else in Prism); a search's videos aren't (lyric videos, live clips, fans').
            if ((s.isVideo && !fromPlaylist) || s.isLive || s.isEpisode || s.isLocal || s.isUpload) return "not a song"
            if (s.durationSec != 0 && s.durationSec !in 60..900) return "length"
            if (s.primaryArtist.isBlank()) return "no artist"
            if (isKnockoff(s, mix.asks)) return "knock-off"
            if (isFiller(mix, s, fromPlaylist)) return "filler"
            val words = SearchRank.norm(s.title + " " + s.album?.title.orEmpty())
            if (HALLOWEEN.containsMatchIn(words)) return "halloween"
            if (mix.noHoliday && CHRISTMAS_WORDS.containsMatchIn(words)) return "christmas"
            // A search for "rock christmas" turns up the band's other songs too; YouTube Music's own Christmas playlists
            // are Christmas songs throughout.
            if (mix.holidayOnly && !fromPlaylist && !HOLIDAY_WORDS.containsMatchIn(words)) return "not the holiday"
            return null
        }

        /**
         * A version that isn't the song: karaoke, a cover, sped up, an instrumental, a tribute act… by the marks in its
         * title's brackets or tail ([SearchRank.knockoffMarks], less what the mix itself [asks] for), or by who made it
         * (karaoke and tribute "artists", "made famous by" uploads).
         */
        fun isKnockoff(s: Song, asks: Set<String> = emptySet()): Boolean {
            val asked = asks.joinToString(" ")
            if (SearchRank.knockoffMarks(s.title, SearchRank.norm(asked)).isNotEmpty()) return true
            val artist = SearchRank.norm(s.artistText)
            if (KNOCKOFF_ARTISTS.containsMatchIn(artist)) return true
            val title = SearchRank.norm(s.title)
            // "Sped Up" and "Karaoke Version" with no brackets round them.
            return KNOCKOFF_TITLES.findAll(title).any { m -> m.value.split(" ").any { it !in asks.flatMap { a -> a.split(" ") } } }
        }

        /**
         * Uploads made to be found rather than heard: "Christmas Jazz" by "Jazzy Christmas", "Lofi Christmas Study Beats",
         * "Classic Country Christmas Songs for You" by "Country Christmas Music All-Stars". By an "artist" named after a
         * genre or a playlist, a title made for searches (a "|" list of keywords, "for studying"), or (from a search) a
         * title of nothing but the search's own words.
         */
        fun isFiller(mix: HolidayMix, s: Song, fromPlaylist: Boolean): Boolean {
            if ('|' in s.title) return true
            val asked = mix.asks.flatMap { it.split(" ") }.toSet()
            if (s.artists.any { a -> FILLER_ARTISTS.findAll(SearchRank.norm(a.name)).any { m -> m.value.split(" ").any { it !in asked } } }) return true
            val title = SearchRank.norm(s.title)
            if (FILLER_TITLES.containsMatchIn(title)) return true
            if (!fromPlaylist) {
                val words = title.split(" ").filter { it.isNotEmpty() }
                val generic = GENERIC + mix.seeds.flatMap { SearchRank.norm(it.query).split(" ") }
                if (words.size >= 2 && words.all { it in generic }) return true
            }
            return false
        }

        private val FILLER_ARTISTS = Regex(
            "\\b(christmas|xmas|santa claus|lofi|lo fi|music|songs|hits|beats|relaxing|all stars|allstars|dj collective|djs collective|party dj|party djs|new years|new year|piano covers|cafe|lounge|studio|sounds|playlist|vibes|chill|instrumentals?)\\b",
        )
        private val FILLER_TITLES = Regex(
            "\\b(for (streaming|study|studying|sleep|sleeping|relaxing|relaxation|focus|work|working|the office|office)|study beats|no lyrics|background music|playlist|compilation|non stop|nonstop|1 hour|one hour|(music|songs|beats|tracks|sounds|vibes) (to|for)|atmosphere|ambience|ambiance)\\b",
        )
        private val GENERIC = setOf(
            "music", "songs", "song", "beats", "mix", "playlist", "vibes", "best", "top", "hits", "the", "for", "of", "and", "a",
            "you", "your", "my", "to", "with", "in", "on", "edition", "version", "vol", "classic", "classics", "party", "dance",
            "holiday", "holidays", "lofi", "lo", "fi", "jazz", "pop", "rock", "country", "hip", "hop", "rap", "rnb", "r", "b",
            "soul", "christmas", "xmas", "cozy", "chill", "acoustic", "fall", "autumn", "kids", "family", "piano", "smooth",
        )
        private val HALLOWEEN = Regex("\\b(halloween|spooky|witch|witches|zombie|haunted)\\b")

        private val KNOCKOFF_ARTISTS = Regex(
            "\\b(karaoke|tribute|made famous|sing king|backing track|cover band|the hit crew|party tyme|ameritz|zoom karaoke|sunfly|8d audio|nightcore)\\b",
        )
        private val KNOCKOFF_TITLES = Regex("\\b(karaoke|sped up|slowed( and| ?\\+ ?)? reverb|nightcore|8d audio|made famous|in the style of|backing track)\\b")

        /** Christmas itself: left out of the mixes that aren't about it (November's, Winter Chill, New Year's Eve). */
        private val CHRISTMAS_WORDS = Regex(
            "\\b(christmas|xmas|navidad|navideno|navidena|noel|santa|sleigh|jingle|mistletoe|rudolph|reindeer|silent night|holy night|nativity|feliz navidad|deck the halls|little drummer|frosty|north pole|elves|nochebuena|villancico)\\b",
        )
        /** The season, for a December mix's search results: Christmas, winter and the new year. */
        private val HOLIDAY_WORDS = Regex(
            "\\b(christmas|xmas|navidad|navideno|navidena|noel|nol|santa|claus|sleigh|jingle|bells?|mistletoe|rudolph|reindeer|snow|snowman|winter|wonderland|holiday|holidays|december|silent night|holy night|carol|carols|nativity|bethlehem|manger|angels?|hark|joy to the world|merry|feliz|nochebuena|villancicos?|aguinaldo|posada|parranda|reyes|nieve|frosty|elf|elves|north pole|chimney|stocking|presents?|gifts?|ornaments?|tree|mele kalikimaka|auld lang syne|new year|ano nuevo|nutcracker|grinch|yule|yuletide|advent|o come|emmanuel|first noel|wise men|kings|peace on earth|cold outside|fireplace|cocoa|eggnog|tinsel|candy cane|gingerbread)\\b",
        )
    }
}

/** [HolidayMixMaker.Sources] from YouTube Music, signed out ([com.prism.music.data.innertube.InnerTube.postAnonymous]). */
class YouTubeHolidaySources(private val ytm: YouTubeMusic) : HolidayMixMaker.Sources {
    override suspend fun songs(query: String, pages: Int): List<Song> {
        val out = ArrayList<Song>()
        var page = ytm.search(query, SearchFilter.SONGS)
        repeat(pages) { i ->
            out += page.items.filterIsInstance<SongItem>().map { it.song }
            val next = page.continuation ?: return out
            if (i < pages - 1) page = runCatching { ytm.search(query, SearchFilter.SONGS, next) }.getOrNull() ?: return out
        }
        return out
    }

    override suspend fun playlists(query: String): List<PlaylistItem> =
        ytm.search(query, SearchFilter.FEATURED_PLAYLISTS).items.filterIsInstance<PlaylistItem>().filter { !it.isMix }

    override suspend fun playlistSongs(id: String): List<Song> = ytm.publicPlaylistSongs(id)
}

// ============================================================================ HolidayMixes.kt

/**
 * The seasons Prism makes holiday mixes for (1.8.0), the same windows as the seasonal Looks: Thanksgiving through
 * November, Christmas from the 1st to the 31st of December, in the phone's own time zone.
 */
enum class Holiday(@StringRes val section: Int) {
    THANKSGIVING(R.string.section_thanksgiving),
    CHRISTMAS(R.string.section_holiday_music);

    companion object {
        /** The season [date] falls in, or null outside both. */
        fun on(date: LocalDate): Holiday? = when (date.monthValue) {
            11 -> THANKSGIVING
            12 -> CHRISTMAS
            else -> null
        }
    }
}

/** What's drawn on a holiday mix's cover (simple shapes, drawn by Prism: no downloaded pictures). */
enum class Motif { LEAF, PUMPKIN, MUG, MOON, HEART, FOOTBALL, NOTE, WHEAT, ORNAMENT, STAR, SNOWFLAKE, TREE, GIFT, BELL, CANDY_CANE, MIC, BOLT, FLOWER, SNOWMAN, DISCO, SPARKLE, PINE }

/**
 * One of the mix's seed searches on YouTube Music (signed out). [query] is a search, not text anyone reads. A [playlist]
 * seed takes YouTube Music's own playlists for it (Featured), [take] of them; otherwise the Songs results. [weight]: how
 * much its songs count against the other seeds'. [lists]: words one of a playlist's title must have for it to be taken
 * (null: the query's own words, less the holiday's: "kids christmas" wants a kids' playlist, not "Christmas Hits").
 */
data class Seed(val query: String, val playlist: Boolean = false, val weight: Double = 1.0, val take: Int = 1, val lists: Set<String>? = null)

/**
 * A holiday mix: its name and line ([name], [blurb]), its cover ([top], [bottom], [motif]), the days it's shown, and
 * how its songs are found ([seeds]). [asks]: knock-off words the mix itself wants (Merry Lo-fi wants lo-fi);
 * [holidayOnly]: a song found by a search must sound like the holiday (its title or album), as a Christmas mix should;
 * [noHoliday]: no Christmas songs at all (November's mixes, Winter Chill).
 */
data class HolidayMix(
    val key: String,
    val holiday: Holiday,
    @StringRes val name: Int,
    @StringRes val blurb: Int,
    val top: Int,
    val bottom: Int,
    val motif: Motif,
    val seeds: List<Seed>,
    val asks: Set<String> = emptySet(),
    val holidayOnly: Boolean = false,
    val noHoliday: Boolean = false,
    val from: MonthDay = if (holiday == Holiday.THANKSGIVING) MonthDay.of(11, 1) else MonthDay.of(12, 1),
    val to: MonthDay = if (holiday == Holiday.THANKSGIVING) MonthDay.of(11, 30) else MonthDay.of(12, 31),
) {
    /** Its id as a mix (pages, queues, pins): "season:<key>". */
    val id: String get() = HolidayMixes.PREFIX + key

    fun shownOn(date: LocalDate): Boolean {
        val d = MonthDay.from(date)
        return Holiday.on(date) == holiday && !d.isBefore(from) && !d.isAfter(to)
    }
}

/**
 * Prism's holiday mixes, presented as Spotify's and Apple Music's seasonal hubs are: the standards, and around them
 * the season in every style (soul, lo-fi, jazz, country, hip-hop, rock, Latin, kids', a party, a quiet winter one).
 */
object HolidayMixes {
    const val PREFIX = "season:"

    fun isId(id: String) = id.startsWith(PREFIX)

    fun byId(id: String): HolidayMix? = all.firstOrNull { it.id == id }

    /** The mixes shown on [date], in their order on Home. */
    fun on(date: LocalDate): List<HolidayMix> = all.filter { it.shownOn(date) }

    private fun c(v: Long) = v.toInt()

    /** Knock-off words a lo-fi mix wants, and the "artist" words its uploaders go by. */
    private val LOFI = setOf("lofi", "lo fi", "beats", "chill")
    private val JAZZ = setOf("jazz", "swing", "crooners", "lounge", "big band")
    private val LATIN = setOf("navidad", "navidena", "latina", "latin", "fiesta", "villancicos", "aguinaldos", "parranda", "salsa", "feliz")
    private val PARTY = setOf("party", "dance", "upbeat", "fun", "rockin", "bangers")

    val all: List<HolidayMix> = listOf(
        // ------------------------------------------------------------------------------------------- November
        HolidayMix(
            "thanksgiving_dinner", Holiday.THANKSGIVING, R.string.holiday_thanksgiving_dinner, R.string.holiday_thanksgiving_dinner_blurb,
            c(0xFFC8642A), c(0xFF5A1F12), Motif.PUMPKIN,
            listOf(
                Seed("motown classics", playlist = true, weight = 1.3), Seed("motown hits"), Seed("classic soul hits"),
                Seed("70s soul classics", playlist = true), Seed("soul classics", playlist = true),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "friendsgiving", Holiday.THANKSGIVING, R.string.holiday_friendsgiving, R.string.holiday_friendsgiving_blurb,
            c(0xFFE8A33D), c(0xFF8A3B12), Motif.HEART,
            listOf(
                Seed("feel good pop", playlist = true, weight = 1.2), Seed("feel good indie", playlist = true, lists = setOf("indie", "alternative", "happy", "feel")),
                Seed("feel good indie pop songs"), Seed("happy pop hits"), Seed("good vibes", playlist = true),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "cozy_fall_acoustic", Holiday.THANKSGIVING, R.string.holiday_cozy_fall_acoustic, R.string.holiday_cozy_fall_acoustic_blurb,
            c(0xFFB5763A), c(0xFF3E2A1C), Motif.MUG,
            listOf(
                Seed("sweater weather", playlist = true, weight = 1.3), Seed("acoustic hits", playlist = true), Seed("coffeehouse acoustic", playlist = true),
                Seed("indie folk", playlist = true), Seed("autumn acoustic songs"), Seed("indie folk acoustic"),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "autumn_lofi", Holiday.THANKSGIVING, R.string.holiday_autumn_lofi, R.string.holiday_autumn_lofi_blurb,
            c(0xFFD98C4A), c(0xFF2D2140), Motif.LEAF,
            listOf(Seed("autumn lofi", playlist = true, weight = 1.3), Seed("jazzy lofi", playlist = true), Seed("autumn lofi"), Seed("lofi hip hop chill beats")),
            asks = LOFI, noHoliday = true,
        ),
        HolidayMix(
            "gratitude", Holiday.THANKSGIVING, R.string.holiday_gratitude, R.string.holiday_gratitude_blurb,
            c(0xFFD4A04C), c(0xFF6B2A2A), Motif.SPARKLE,
            listOf(
                Seed("gospel classics", playlist = true, weight = 1.2), Seed("thankful gospel songs"), Seed("gratitude gospel"),
                Seed("soul gospel", playlist = true), Seed("praise and worship gospel"),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "football_sunday", Holiday.THANKSGIVING, R.string.holiday_football_sunday, R.string.holiday_football_sunday_blurb,
            c(0xFF6E8B3D), c(0xFF1E2A14), Motif.FOOTBALL,
            listOf(
                Seed("stadium rock anthems", playlist = true, weight = 1.3), Seed("hip hop workout hype", playlist = true),
                Seed("pump up", playlist = true, lists = setOf("pump", "hype", "energy", "workout", "anthems")), Seed("rock anthems"), Seed("hip hop anthems"),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "fall_jazz", Holiday.THANKSGIVING, R.string.holiday_fall_jazz, R.string.holiday_fall_jazz_blurb,
            c(0xFF9C4A2E), c(0xFF22161A), Motif.NOTE,
            listOf(
                Seed("autumn jazz", playlist = true, weight = 1.3), Seed("jazz classics", playlist = true),
                Seed("autumn leaves jazz"), Seed("cozy jazz standards"), Seed("jazz piano trio"),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "harvest_country", Holiday.THANKSGIVING, R.string.holiday_harvest_country, R.string.holiday_harvest_country_blurb,
            c(0xFFC9A04A), c(0xFF4A3420), Motif.WHEAT,
            listOf(
                Seed("country fall", playlist = true, weight = 1.3), Seed("country bonfire", playlist = true),
                Seed("country back roads songs"), Seed("classic country hits"), Seed("country classics", playlist = true),
            ),
            noHoliday = true,
        ),
        // ------------------------------------------------------------------------------------------- December
        HolidayMix(
            "christmas_classics", Holiday.CHRISTMAS, R.string.holiday_christmas_classics, R.string.holiday_christmas_classics_blurb,
            c(0xFFC0272D), c(0xFF4A0D12), Motif.ORNAMENT,
            listOf(
                Seed("christmas classics", playlist = true, weight = 1.4, take = 2, lists = setOf("classic", "hits", "essential", "oldies", "crooners")),
                Seed("christmas classics"), Seed("christmas songs 1950s 1960s"), Seed("holiday classics", playlist = true, lists = setOf("classic", "hits", "oldies")),
            ),
            holidayOnly = true,
        ),
        HolidayMix(
            "christmas_pop_hits", Holiday.CHRISTMAS, R.string.holiday_christmas_pop_hits, R.string.holiday_christmas_pop_hits_blurb,
            c(0xFFE0457B), c(0xFF5B0F2E), Motif.STAR,
            listOf(Seed("christmas pop", playlist = true, weight = 1.4, take = 2), Seed("christmas pop hits"), Seed("new christmas pop songs")),
            holidayOnly = true,
        ),
        HolidayMix(
            "cozy_christmas_acoustic", Holiday.CHRISTMAS, R.string.holiday_cozy_christmas_acoustic, R.string.holiday_cozy_christmas_acoustic_blurb,
            c(0xFF8C5A3C), c(0xFF2A1B14), Motif.MUG,
            listOf(Seed("acoustic christmas", playlist = true, weight = 1.4, take = 2), Seed("acoustic christmas"), Seed("christmas indie folk")),
            holidayOnly = true,
        ),
        HolidayMix(
            "merry_lofi", Holiday.CHRISTMAS, R.string.holiday_merry_lofi, R.string.holiday_merry_lofi_blurb,
            c(0xFF4C6FA8), c(0xFF1A1636), Motif.MOON,
            listOf(Seed("lofi christmas", playlist = true, weight = 1.4, take = 2), Seed("christmas lofi"), Seed("lofi christmas beats"),
                Seed("christmas lofi hip hop"), Seed("chill christmas beats"),
            ),
            asks = LOFI, holidayOnly = true,
        ),
        HolidayMix(
            "christmas_jazz", Holiday.CHRISTMAS, R.string.holiday_christmas_jazz, R.string.holiday_christmas_jazz_blurb,
            c(0xFF1F4E5F), c(0xFF0C1A22), Motif.NOTE,
            listOf(Seed("christmas jazz", playlist = true, weight = 1.4, lists = JAZZ), Seed("jazz christmas", playlist = true, weight = 1.2, lists = JAZZ),
                Seed("christmas crooners", playlist = true, lists = JAZZ),
                Seed("christmas jazz standards"), Seed("christmas swing"), Seed("a charlie brown christmas"),
            ),
            holidayOnly = true,
        ),
        HolidayMix(
            "rnb_christmas", Holiday.CHRISTMAS, R.string.holiday_rnb_christmas, R.string.holiday_rnb_christmas_blurb,
            c(0xFF7B2D8E), c(0xFF240B2C), Motif.MIC,
            listOf(Seed("r&b christmas", playlist = true, weight = 1.4, take = 2), Seed("r&b christmas songs"), Seed("soul christmas")),
            holidayOnly = true,
        ),
        HolidayMix(
            "hip_hop_christmas", Holiday.CHRISTMAS, R.string.holiday_hip_hop_christmas, R.string.holiday_hip_hop_christmas_blurb,
            c(0xFF2F8F5B), c(0xFF0B2416), Motif.GIFT,
            listOf(Seed("hip hop christmas", playlist = true, weight = 1.4, take = 2), Seed("hip hop christmas"), Seed("rap christmas songs")),
            holidayOnly = true,
        ),
        HolidayMix(
            "country_christmas", Holiday.CHRISTMAS, R.string.holiday_country_christmas, R.string.holiday_country_christmas_blurb,
            c(0xFFA8432F), c(0xFF33190F), Motif.PINE,
            listOf(Seed("country christmas", playlist = true, weight = 1.4, take = 2), Seed("country christmas"), Seed("classic country christmas")),
            holidayOnly = true,
        ),
        HolidayMix(
            "rock_christmas", Holiday.CHRISTMAS, R.string.holiday_rock_christmas, R.string.holiday_rock_christmas_blurb,
            c(0xFF2B2B2B), c(0xFF8E1B1B), Motif.BOLT,
            listOf(Seed("rock christmas", playlist = true, weight = 1.4, take = 2, lists = setOf("rock", "punk", "metal", "twisted", "alternative")),
                Seed("rock christmas"), Seed("punk christmas"), Seed("metal christmas"),
            ),
            holidayOnly = true,
        ),
        HolidayMix(
            "navidad_latina", Holiday.CHRISTMAS, R.string.holiday_navidad_latina, R.string.holiday_navidad_latina_blurb,
            c(0xFFD9363E), c(0xFF0F5132), Motif.FLOWER,
            listOf(
                Seed("navidad", playlist = true, take = 2, lists = LATIN), Seed("fiesta navideña", playlist = true, lists = LATIN), Seed("villancicos", weight = 1.2),
                Seed("navidad salsa", weight = 1.2), Seed("aguinaldos navideños", weight = 1.2), Seed("canciones de navidad", weight = 1.2),
            ),
            holidayOnly = true,
        ),
        HolidayMix(
            "kids_christmas", Holiday.CHRISTMAS, R.string.holiday_kids_christmas, R.string.holiday_kids_christmas_blurb,
            c(0xFF3FA7D6), c(0xFF1B3C73), Motif.SNOWMAN,
            listOf(Seed("kids christmas", playlist = true, weight = 1.4, take = 2, lists = setOf("kids", "family", "children", "disney", "sing along")),
                Seed("christmas songs for kids"), Seed("disney christmas"), Seed("christmas sing along"),
            ),
            holidayOnly = true,
        ),
        HolidayMix(
            "christmas_party", Holiday.CHRISTMAS, R.string.holiday_christmas_party, R.string.holiday_christmas_party_blurb,
            c(0xFFE6B422), c(0xFF6A1B4D), Motif.DISCO,
            listOf(Seed("upbeat christmas", playlist = true, weight = 1.3, lists = PARTY), Seed("christmas dance party", playlist = true, weight = 1.2, lists = PARTY),
                Seed("fun christmas", playlist = true, lists = PARTY), Seed("christmas party", playlist = true, lists = PARTY),
                Seed("christmas dance hits"), Seed("christmas remix"), Seed("christmas party songs"),
            ),
            asks = setOf("remix"), holidayOnly = true,
        ),
        HolidayMix(
            "winter_chill", Holiday.CHRISTMAS, R.string.holiday_winter_chill, R.string.holiday_winter_chill_blurb,
            c(0xFF8FB8DE), c(0xFF22344F), Motif.SNOWFLAKE,
            listOf(
                Seed("cold weather", playlist = true, weight = 1.3), Seed("winter", playlist = true, take = 2, lists = setOf("winter", "snow", "cold", "frost")),
                Seed("cozy winter indie"), Seed("winter indie folk"), Seed("snowy day songs"), Seed("winter songs"),
            ),
            noHoliday = true,
        ),
        HolidayMix(
            "new_years_eve", Holiday.CHRISTMAS, R.string.holiday_new_years_eve, R.string.holiday_new_years_eve_blurb,
            c(0xFF1C1C3A), c(0xFFB8860B), Motif.SPARKLE,
            listOf(
                Seed("new year's eve", playlist = true, weight = 1.4, take = 2), Seed("new years eve party songs"),
                Seed("party anthems", playlist = true), Seed("throwback party", playlist = true, lists = setOf("party")), Seed("countdown songs"),
            ),
            asks = setOf("remix"), noHoliday = true, from = MonthDay.of(12, 26),
        ),
    )
}

// ============================================================================ SeasonalMixes.kt

/**
 * The holiday mixes on this phone (1.8.0): made when one is opened in its season, or ahead of that while Home's row of
 * them is on screen on Wi-Fi ([makeAhead]; never at start, never on mobile data), kept in files/seasonal/ for the season
 * and made again about once a week, from YouTube Music signed out ([YouTubeHolidaySources]). Nothing about the listener
 * goes into them, and nothing of theirs goes out.
 */
class SeasonalMixes internal constructor(
    private val dir: File,
    private val scope: CoroutineScope,
    /** Makes a mix's songs for a week (YouTube Music's searches, [HolidayMixMaker.build]); a test makes its own. */
    private val build: suspend (HolidayMix, String) -> List<Song>,
    /** Waits until no song is starting or buffering ([AppContainer.quietNetwork]): only work in the background waits. */
    private val quietNetwork: suspend () -> Unit,
    /** On a network that doesn't charge by use (Wi-Fi), as making ahead needs. */
    private val unmetered: () -> Boolean,
    /** How long Home's row is shown before making ahead starts: Home's own loading goes first. */
    private val aheadAfterMs: Long = AHEAD_AFTER_MS,
) {
    constructor(c: AppContainer) : this(
        File(c.app.filesDir, "seasonal"),
        c.scope,
        { mix, week -> HolidayMixMaker(YouTubeHolidaySources(c.ytm)).build(mix, week) },
        { c.quietNetwork() },
        { c.network.isOnline() && !c.network.metered.value },
    )

    /** The clock the season is read from: the phone's own (its time zone too); a test sets a date of its own. */
    @Volatile var clock: Clock? = null

    fun today(): LocalDate = LocalDate.now(clock ?: Clock.systemDefaultZone())

    /** The season now, or null outside both. */
    fun holiday(): Holiday? = Holiday.on(today())

    /** The mixes Home shows today. */
    fun shown(): List<HolidayMix> = HolidayMixes.on(today())

    @Serializable
    data class Kept(val id: String, val season: String, val made: Long, val songs: List<Song>)

    private val json = Json { ignoreUnknownKeys = true }
    private val memory = ConcurrentHashMap<String, Kept>()
    /** Each mix being made now, so a page and the row's making ahead (or two pages) share one making. */
    private val building = ConcurrentHashMap<String, Deferred<Kept?>>()
    /**
     * Work in the background (the weekly remake, making ahead) one mix at a time: each is a dozen searches, and the phone
     * has better things to do. A mix that's opened never waits on it: it's made at once beside it.
     */
    private val background = Mutex()
    @Volatile private var ahead: Job? = null

    private fun file(mix: HolidayMix) = File(dir, mix.key + ".json")

    /** This season's key: a mix kept last Christmas isn't this Christmas's. */
    private fun season(mix: HolidayMix, date: LocalDate = today()) = "${date.year}-${mix.holiday.name}"

    private fun week(date: LocalDate = today()) = "${date.get(IsoFields.WEEK_BASED_YEAR)}-W${date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"

    /** [mix] as kept for this season, if it is (no network). */
    suspend fun kept(mix: HolidayMix): Kept? {
        val want = season(mix)
        memory[mix.id]?.takeIf { it.season == want }?.let { return it }
        return withContext(Dispatchers.IO) {
            val f = file(mix)
            val k = runCatching { json.decodeFromString(Kept.serializer(), f.readText()) }.getOrNull()
            if (k != null && k.season != want) { f.delete(); null }
            else k?.also { memory[mix.id] = it }
        }
    }

    /** Kept already in memory, for a menu that opens at once. */
    fun keptNow(id: String): Kept? = HolidayMixes.byId(id)?.let { m -> memory[id]?.takeIf { it.season == season(m) } }

    private fun fresh(k: Kept?) = k != null && System.currentTimeMillis() - k.made <= WEEK_MS

    /**
     * Mix [id] for its page, the car or a pinned section: the kept one (made again behind it once it's a week old), else
     * made now, without waiting for the network to be quiet (the listener is waiting for it). Null out of its season, or
     * when it couldn't be made.
     */
    suspend fun mix(id: String): Mix? {
        val def = HolidayMixes.byId(id) ?: return null
        if (!def.shownOn(today())) return null
        val k = kept(def)
        if (k != null) {
            if (!fresh(k)) scope.launch { runCatching { remake(def) } }
            return toMix(def, k)
        }
        return making(def).await()?.let { toMix(def, it) }
    }

    /** Makes [mix] again in the background, after any song that's starting ([quietNetwork]); the old one stays if this falls short. */
    private suspend fun remake(mix: HolidayMix) {
        background.withLock {
            quietNetwork()
            // Made by another call while this one waited.
            if (fresh(kept(mix))) return
            making(mix).await()
        }
    }

    /**
     * Makes Home's holiday [mixes] ahead, so opening or playing one is instant: while their row is shown (call it when it
     * is; the phone's Home does, and the TV's can), [aheadAfterMs] in, one at a time in their order on Home, each after any
     * song that's starting, on Wi-Fi only (stopping when the phone moves to mobile data). Only the mixes not kept yet this
     * season: a kept one opens at once already. Calling it again while it runs changes nothing. The searches are
     * anonymous, as for a mix that's opened.
     */
    @Synchronized fun makeAhead(mixes: List<HolidayMix>): Job {
        ahead?.takeIf { it.isActive }?.let { return it }
        val todo = mixes.filter { it.shownOn(today()) }.distinctBy { it.id }
        return scope.launch {
            if (todo.isEmpty() || !unmetered()) return@launch
            delay(aheadAfterMs)
            for (mix in todo) {
                if (kept(mix) != null) continue
                background.withLock {
                    quietNetwork()
                    if (!unmetered()) return@launch
                    if (kept(mix) == null) runCatching { making(mix).await() }.onFailure { if (it is CancellationException) throw it }
                }
            }
        }.also { ahead = it }
    }

    /** [mix] being made: the making that's already under way, else a new one (on Prism's scope, so leaving its page doesn't waste it). */
    private fun making(mix: HolidayMix): Deferred<Kept?> {
        building[mix.id]?.let { return it }
        val job = scope.async(start = CoroutineStart.LAZY) { make(mix) }
        building.putIfAbsent(mix.id, job)?.let { job.cancel(); return it }
        job.invokeOnCompletion { building.remove(mix.id, job) }
        job.start()
        return job
    }

    private suspend fun make(mix: HolidayMix): Kept? {
        val songs = withContext(Dispatchers.IO) {
            try { build(mix, week()) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.w(TAG, "${mix.key} not made", e)
                emptyList()
            }
        }
        Log.i(TAG, "${mix.key}: ${songs.size} songs")
        if (songs.size < MIN_SONGS) return kept(mix)
        return put(mix, songs)
    }

    /** [songs] kept as [id] for this season, made now (also how a test puts one in place). */
    suspend fun keep(id: String, songs: List<Song>) { HolidayMixes.byId(id)?.let { put(it, songs) } }

    private suspend fun put(mix: HolidayMix, songs: List<Song>): Kept {
        val k = Kept(mix.id, season(mix), System.currentTimeMillis(), songs)
        memory[mix.id] = k
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            runCatching { file(mix).writeText(json.encodeToString(Kept.serializer(), k)) }
        }
        return k
    }

    fun toMix(mix: HolidayMix, k: Kept): Mix {
        val artists = k.songs.map { it.primaryArtist }.filter { it.isNotBlank() }.distinct()
        return Mix(mix.id, tr(mix.name), tr(mix.blurb), artists.take(4), mix.top, k.made, k.songs)
    }

    companion object {
        private const val TAG = "PrismHoliday"
        internal const val WEEK_MS = 7 * 86_400_000L
        /** Fewer than this and the mix isn't kept (YouTube answered badly): the last one stays. */
        private const val MIN_SONGS = 20
        private const val AHEAD_AFTER_MS = 8_000L
    }
}
