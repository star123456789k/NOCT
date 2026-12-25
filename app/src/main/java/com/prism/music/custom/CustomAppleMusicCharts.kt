package com.prism.music.custom

import com.prism.music.data.innertube.ChartCountry
import com.prism.music.data.innertube.SearchFilter
import com.prism.music.data.innertube.YouTubeMusic
import com.prism.music.data.model.AlbumItem
import com.prism.music.data.model.Song
import com.prism.music.data.model.SongItem
import com.prism.music.isKoreanLocale
import com.prism.music.trBi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Apple Music 공식 국가별 실시간 차트(Apple Marketing Tools RSS JSON API) 제공자 및
 * YouTube Music 음원 매칭 리졸버.
 *
 * - 순위·메타데이터·아트워크는 Apple Music 공식 실시간 차트에서 불러옵니다.
 * - 사용자가 곡이나 앨범을 선택하면 iTunes Lookup(영문 원제·정확한 재생 길이·앨범명)으로 보강한 뒤
 *   YouTube Music에서 가장 일치하는 공식 음원/앨범을 엄격한 검증으로 찾아 재생·이동합니다.
 */
object CustomAppleMusicCharts {

    data class AppleChartSong(
        val rank: Int,
        val id: String,
        val title: String,
        val artist: String,
        val artworkUrl: String?,
        val genre: String?,
        val explicit: Boolean,
    )

    data class AppleChartAlbum(
        val rank: Int,
        val id: String,
        val title: String,
        val artist: String,
        val artworkUrl: String?,
        val genre: String?,
    )

    data class AppleChartsPage(
        val countryCode: String,
        val countryName: String,
        val countries: List<ChartCountry>,
        val topSongs: List<AppleChartSong>,
        val topAlbums: List<AppleChartAlbum>,
    )

    internal data class AppleTrackMeta(
        val durationSec: Int?,
        val albumName: String?,
        val altTitles: List<String> = emptyList(),
        val altArtists: List<String> = emptyList(),
        val canonicalEnTitle: String? = null,
        val canonicalEnArtist: String? = null,
    )

    internal data class AppleAlbumMeta(
        val altTitles: List<String> = emptyList(),
        val altArtists: List<String> = emptyList(),
        val canonicalEnTitle: String? = null,
        val canonicalEnArtist: String? = null,
    )

    internal data class MatchEvaluation(
        val score: Int,
        val titleMatched: Boolean,
        val artistMatched: Boolean,
        val artistInChannel: Boolean,
        val durationIncompatible: Boolean,
    ) {
        val isAcceptable: Boolean
            get() = titleMatched && artistMatched && !durationIncompatible && score >= MIN_ACCEPT_SCORE
    }

    private data class CountryDef(val code: String, val ko: String, val en: String)

    private val COUNTRY_DEFS = listOf(
        CountryDef("KR", "대한민국", "South Korea"),
        CountryDef("US", "미국", "United States"),
        CountryDef("JP", "일본", "Japan"),
        CountryDef("GB", "영국", "United Kingdom"),
        CountryDef("TW", "대만", "Taiwan"),
        CountryDef("CA", "캐나다", "Canada"),
        CountryDef("AU", "호주", "Australia"),
        CountryDef("FR", "프랑스", "France"),
        CountryDef("DE", "독일", "Germany"),
        CountryDef("BR", "브라질", "Brazil"),
        CountryDef("MX", "멕시코", "Mexico"),
        CountryDef("ES", "스페인", "Spain"),
        CountryDef("IT", "이탈리아", "Italy"),
        CountryDef("NL", "네덜란드", "Netherlands"),
        CountryDef("SE", "스웨덴", "Sweden"),
        CountryDef("ID", "인도네시아", "Indonesia"),
        CountryDef("PH", "필리핀", "Philippines"),
        CountryDef("TH", "태국", "Thailand"),
        CountryDef("VN", "베트남", "Vietnam"),
        CountryDef("IN", "인도", "India"),
    )

    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val MAX_CHART_CACHE = 32
    private const val MAX_RESOLVED_SONGS = 1_000
    private const val MAX_RESOLVED_ALBUMS = 300
    private const val MAX_META_CACHE = 1_500
    private const val MIN_ACCEPT_SCORE = 60
    private const val LOOKUP_TIMEOUT_MS = 1_800L
    private val chartCache = ConcurrentHashMap<String, Pair<Long, AppleChartsPage>>()
    private val resolvedSongs = ConcurrentHashMap<String, Song>()
    private val resolvedAlbums = ConcurrentHashMap<String, AlbumItem>()
    private val trackMetaCache = ConcurrentHashMap<String, AppleTrackMeta>()
    private val albumMetaCache = ConcurrentHashMap<String, AppleAlbumMeta>()

    private fun isKo(): Boolean = isKoreanLocale()

    fun countries(): List<ChartCountry> {
        val ko = isKo()
        return COUNTRY_DEFS.map { ChartCountry(it.code, if (ko) it.ko else it.en) }
    }

    fun normalizeCountry(requested: String?): String {
        val upper = requested?.trim()?.uppercase(Locale.US)
        if (!upper.isNullOrBlank() && upper != "ZZ" && COUNTRY_DEFS.any { it.code == upper }) {
            return upper
        }
        val localeCountry = Locale.getDefault().country.uppercase(Locale.US)
        if (COUNTRY_DEFS.any { it.code == localeCountry }) return localeCountry
        return if (isKo()) "KR" else "US"
    }

    suspend fun loadCharts(http: OkHttpClient, countryCode: String?): AppleChartsPage = withContext(Dispatchers.IO) {
        val code = normalizeCountry(countryCode)
        val ko = isKo()
        val cacheKey = "${code}_${if (ko) "ko" else "en"}"
        val now = System.currentTimeMillis()
        chartCache[cacheKey]?.let { (ts, cached) ->
            if (now - ts < CACHE_TTL_MS && cached.topSongs.isNotEmpty()) return@withContext cached
        }

        val list = countries()
        val def = COUNTRY_DEFS.firstOrNull { it.code == code } ?: COUNTRY_DEFS.first()
        val countryName = if (ko) def.ko else def.en

        val (songs, albums) = coroutineScope {
            val songsDef = async {
                fetchSongs(http, code, 100).ifEmpty { fetchSongs(http, code, 50) }
            }
            val albumsDef = async {
                runCatching { fetchAlbums(http, code, 25) }.getOrDefault(emptyList())
            }
            songsDef.await() to albumsDef.await()
        }

        if (songs.isEmpty() && albums.isEmpty()) {
            throw IOException(trBi("Apple Music 차트를 불러오지 못했습니다 (%s)", "Failed to load Apple Music charts (%s)", countryName))
        }

        AppleChartsPage(
            countryCode = code,
            countryName = countryName,
            countries = list,
            topSongs = songs,
            topAlbums = albums,
        ).also {
            chartCache[cacheKey] = now to it
            CustomDiskIo.trimConcurrentMap(chartCache, MAX_CHART_CACHE)
        }
    }

    private fun fetchJson(http: OkHttpClient, url: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "application/json")
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) null else JSONObject(body)
            }
        }.getOrNull()
    }

    private fun upgradeArtwork(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return raw.replace("100x100bb", "600x600bb")
            .replace("200x200bb", "600x600bb")
    }

    private fun fetchSongs(http: OkHttpClient, countryCode: String, limit: Int): List<AppleChartSong> {
        val cc = countryCode.lowercase(Locale.US)
        val root = fetchJson(http, "https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/$limit/songs.json")
            ?: return emptyList()
        val results = root.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<AppleChartSong>(results.length())
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            val artist = item.optString("artistName", "").trim()
            val id = item.optString("id", "").ifBlank { "$cc-s-$i" }
            if (name.isEmpty()) continue
            val genres = item.optJSONArray("genres")
            val primaryGenre = if (genres != null && genres.length() > 0) {
                genres.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
            } else null
            val advisory = item.optString("contentAdvisoryRating", "")
            out += AppleChartSong(
                rank = out.size + 1,
                id = id,
                title = name,
                artist = artist,
                artworkUrl = upgradeArtwork(item.optString("artworkUrl100", "").takeIf { it.isNotBlank() }),
                genre = primaryGenre,
                explicit = advisory.startsWith("Expl", ignoreCase = true),
            )
        }
        return out
    }

    private fun fetchAlbums(http: OkHttpClient, countryCode: String, limit: Int): List<AppleChartAlbum> {
        val cc = countryCode.lowercase(Locale.US)
        val root = fetchJson(http, "https://rss.marketingtools.apple.com/api/v2/$cc/music/most-played/$limit/albums.json")
            ?: return emptyList()
        val results = root.optJSONObject("feed")?.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<AppleChartAlbum>(results.length())
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            val artist = item.optString("artistName", "").trim()
            val id = item.optString("id", "").ifBlank { "$cc-a-$i" }
            if (name.isEmpty()) continue
            val genres = item.optJSONArray("genres")
            val primaryGenre = if (genres != null && genres.length() > 0) {
                genres.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
            } else null
            out += AppleChartAlbum(
                rank = out.size + 1,
                id = id,
                title = name,
                artist = artist,
                artworkUrl = upgradeArtwork(item.optString("artworkUrl100", "").takeIf { it.isNotBlank() }),
                genre = primaryGenre,
            )
        }
        return out
    }

    private suspend fun enrichTrackMeta(http: OkHttpClient?, track: AppleChartSong, countryCode: String?): AppleTrackMeta {
        trackMetaCache[track.id]?.let { return it }
        if (http == null || track.id.isBlank() || !track.id.all(Char::isDigit)) {
            return AppleTrackMeta(durationSec = null, albumName = null)
        }
        val cc = normalizeCountry(countryCode).lowercase(Locale.US)
        val fetched = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            coroutineScope {
                val localDef = async {
                    fetchJson(http, "https://itunes.apple.com/lookup?id=${track.id}&country=$cc")
                        ?.optJSONArray("results")?.optJSONObject(0)
                }
                val usDef = if (cc != "us") {
                    async {
                        fetchJson(http, "https://itunes.apple.com/lookup?id=${track.id}&country=us")
                            ?.optJSONArray("results")?.optJSONObject(0)
                    }
                } else null
                localDef.await() to usDef?.await()
            }
        } ?: return AppleTrackMeta(durationSec = null, albumName = null)

        val (localObj, usObj) = fetched
        val enObj = usObj ?: if (cc == "us") localObj else null
        val durationMs = localObj?.optLong("trackTimeMillis", 0L)?.takeIf { it > 0L }
            ?: usObj?.optLong("trackTimeMillis", 0L)?.takeIf { it > 0L }
        val durationSec = durationMs?.let { (it / 1000.0).roundToInt().takeIf { s -> s > 0 } }
        val albumName = enObj?.optString("collectionName", "")?.trim()?.takeIf { it.isNotEmpty() }
            ?: localObj?.optString("collectionName", "")?.trim()?.takeIf { it.isNotEmpty() }
        val canonicalEnTitle = enObj?.optString("trackName", "")?.trim()?.takeIf { it.isNotEmpty() }
        val canonicalEnArtist = enObj?.optString("artistName", "")?.trim()?.takeIf { it.isNotEmpty() }
        val altTitles = listOfNotNull(
            localObj?.optString("trackName", "")?.trim()?.takeIf { it.isNotEmpty() },
            usObj?.optString("trackName", "")?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()
        val altArtists = listOfNotNull(
            localObj?.optString("artistName", "")?.trim()?.takeIf { it.isNotEmpty() },
            usObj?.optString("artistName", "")?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()

        return AppleTrackMeta(
            durationSec = durationSec,
            albumName = albumName,
            altTitles = altTitles,
            altArtists = altArtists,
            canonicalEnTitle = canonicalEnTitle,
            canonicalEnArtist = canonicalEnArtist,
        ).also { meta ->
            if (meta.durationSec != null || meta.altTitles.isNotEmpty() || meta.altArtists.isNotEmpty()) {
                trackMetaCache[track.id] = meta
                CustomDiskIo.trimConcurrentMap(trackMetaCache, MAX_META_CACHE)
            }
        }
    }

    private suspend fun enrichAlbumMeta(http: OkHttpClient?, album: AppleChartAlbum, countryCode: String?): AppleAlbumMeta {
        albumMetaCache[album.id]?.let { return it }
        if (http == null || album.id.isBlank() || !album.id.all(Char::isDigit)) {
            return AppleAlbumMeta()
        }
        val cc = normalizeCountry(countryCode).lowercase(Locale.US)
        val fetched = withTimeoutOrNull(LOOKUP_TIMEOUT_MS) {
            coroutineScope {
                val localDef = async {
                    fetchJson(http, "https://itunes.apple.com/lookup?id=${album.id}&country=$cc")
                        ?.optJSONArray("results")?.optJSONObject(0)
                }
                val usDef = if (cc != "us") {
                    async {
                        fetchJson(http, "https://itunes.apple.com/lookup?id=${album.id}&country=us")
                            ?.optJSONArray("results")?.optJSONObject(0)
                    }
                } else null
                localDef.await() to usDef?.await()
            }
        } ?: return AppleAlbumMeta()

        val (localObj, usObj) = fetched
        val enObj = usObj ?: if (cc == "us") localObj else null
        val canonicalEnTitle = enObj?.optString("collectionName", "")?.trim()?.takeIf { it.isNotEmpty() }
        val canonicalEnArtist = enObj?.optString("artistName", "")?.trim()?.takeIf { it.isNotEmpty() }
        val altTitles = listOfNotNull(
            localObj?.optString("collectionName", "")?.trim()?.takeIf { it.isNotEmpty() },
            usObj?.optString("collectionName", "")?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()
        val altArtists = listOfNotNull(
            localObj?.optString("artistName", "")?.trim()?.takeIf { it.isNotEmpty() },
            usObj?.optString("artistName", "")?.trim()?.takeIf { it.isNotEmpty() },
        ).distinct()

        return AppleAlbumMeta(
            altTitles = altTitles,
            altArtists = altArtists,
            canonicalEnTitle = canonicalEnTitle,
            canonicalEnArtist = canonicalEnArtist,
        ).also { meta ->
            if (meta.altTitles.isNotEmpty() || meta.altArtists.isNotEmpty()) {
                albumMetaCache[album.id] = meta
                CustomDiskIo.trimConcurrentMap(albumMetaCache, MAX_META_CACHE)
            }
        }
    }

    /** 기존 호출부 호환용 오버로드 ([http] 없이 호출). */
    suspend fun resolveToYouTubeSong(ytm: YouTubeMusic, track: AppleChartSong): Song? =
        resolveToYouTubeSong(http = null, ytm = ytm, track = track, countryCode = null)

    /**
     * Apple Music 차트 곡을 YouTube Music 공식 음원([Song])으로 매칭합니다.
     * - 1) iTunes Lookup으로 영문 원제/아티스트/정확한 재생 길이/앨범명을 보강합니다.
     * - 2) `SearchFilter.SONGS` -> 비로그인/KR 대응 `searchTopSongsAndVideos` -> `SearchFilter.VIDEOS` 순서로 탐색합니다.
     * - 3) 제목/아티스트/재생 길이 검증을 통과하지 못한 오매칭 후보는 반환하지 않습니다.
     */
    suspend fun resolveToYouTubeSong(
        http: OkHttpClient?,
        ytm: YouTubeMusic,
        track: AppleChartSong,
        countryCode: String? = null,
    ): Song? = withContext(Dispatchers.IO) {
        resolvedSongs[track.id]?.let { return@withContext it }

        val meta = enrichTrackMeta(http, track, countryCode)
        val altTitles = meta.altTitles.filterNot { it.equals(track.title, ignoreCase = true) }
        val altArtists = meta.altArtists.filterNot { it.equals(track.artist, ignoreCase = true) }
        val enTitle = meta.canonicalEnTitle ?: track.title
        val enArtist = meta.canonicalEnArtist ?: track.artist
        val enPrimaryArtist = primaryArtistOf(enArtist)
        val localPrimaryArtist = primaryArtistOf(track.artist)
        val cleanEnTitle = stripParens(enTitle)
        val cleanLocalTitle = stripParens(track.title)
        val cleanAlbum = meta.albumName?.let(::stripReleaseSuffix).orEmpty()

        val primaryQueries = buildList {
            val enQuery = "$cleanEnTitle $enPrimaryArtist".trim()
            if (enQuery.isNotBlank()) add(enQuery to "en")
            val localQuery = "$cleanLocalTitle $localPrimaryArtist".trim()
            if (localQuery.isNotBlank() && !localQuery.equals(enQuery, ignoreCase = true)) {
                add(localQuery to null)
            }
        }.distinctBy { (q, hl) -> "${q.lowercase(Locale.US)}|${hl.orEmpty()}" }

        val albumQuery = if (cleanAlbum.isNotBlank() && !norm(cleanAlbum).equals(norm(cleanEnTitle))) {
            "$cleanEnTitle $enPrimaryArtist $cleanAlbum".trim().takeIf { it.isNotBlank() }
        } else null

        var bestSong: Song? = null
        var bestEval: MatchEvaluation? = null
        val seenIds = HashSet<String>()

        fun consider(item: SongItem, idx: Int, isTopCard: Boolean = false) {
            if (!seenIds.add(item.song.id) && !isTopCard) return
            val ev = evaluateSongCandidate(
                track = track,
                meta = meta,
                altTitles = altTitles,
                altArtists = altArtists,
                candidate = item.song,
                plays = item.plays,
                rankIndex = idx,
                isTopCard = isTopCard,
            )
            if (bestEval == null ||
                (ev.isAcceptable && !bestEval!!.isAcceptable) ||
                (ev.isAcceptable == bestEval!!.isAcceptable && ev.score > bestEval!!.score)
            ) {
                bestEval = ev
                bestSong = item.song
            }
        }

        // Stage 1: 공식 음원 검색 (SONGS)
        for ((q, hlOverride) in primaryQueries) {
            val candidates = runCatching {
                ytm.search(q, SearchFilter.SONGS, hlOverride = hlOverride).items.filterIsInstance<SongItem>()
            }.onFailure { e ->
                if (e is CancellationException) throw e
            }.getOrDefault(emptyList())
            candidates.take(10).forEachIndexed { idx, item -> consider(item, idx) }
            val curEval = bestEval
            val curSong = bestSong
            if (curEval != null && curSong != null && curEval.isAcceptable && !curSong.isVideo && curEval.artistInChannel && curEval.score >= 150) {
                break
            }
        }

        // 앨범명 보조 쿼리 (1차 SONGS 결과가 충분하지 않은 경우)
        if (albumQuery != null && (bestEval == null || !bestEval!!.isAcceptable || bestSong?.isVideo == true || bestEval!!.score < 140)) {
            val candidates = runCatching {
                ytm.search(albumQuery, SearchFilter.SONGS, hlOverride = "en").items.filterIsInstance<SongItem>()
            }.onFailure { e ->
                if (e is CancellationException) throw e
            }.getOrDefault(emptyList())
            candidates.take(8).forEachIndexed { idx, item -> consider(item, idx) }
        }

        // Stage 2: 통합 검색 (KR 비로그인/무료 티어 등 SONGS 탭이 비어 반환되는 환경 대응)
        val hasAudioMatch = bestEval?.isAcceptable == true && bestSong?.isVideo == false
        if (!hasAudioMatch) {
            for ((q, hlOverride) in primaryQueries) {
                val (card, rows) = runCatching {
                    ytm.searchTopSongsAndVideos(q, hlOverride = hlOverride)
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                }.getOrDefault(null to emptyList())
                card?.let { consider(it, 0, isTopCard = true) }
                rows.take(10).forEachIndexed { idx, item -> consider(item, idx) }
                val curEval = bestEval
                if (curEval != null && curEval.isAcceptable && curEval.artistInChannel && curEval.score >= 155) {
                    break
                }
            }
        }

        // Stage 3: 동영상 검색 (Stage 1~2에서 신뢰 가능한 일치를 찾지 못한 경우에만)
        if (bestEval == null || !bestEval!!.isAcceptable || bestEval!!.score < 125) {
            for ((q, hlOverride) in primaryQueries) {
                val videoCandidates = runCatching {
                    ytm.search(q, SearchFilter.VIDEOS, hlOverride = hlOverride).items.filterIsInstance<SongItem>()
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                }.getOrDefault(emptyList())
                videoCandidates.take(8).forEachIndexed { idx, item -> consider(item, idx) }
                val curEval = bestEval
                if (curEval != null && curEval.isAcceptable && curEval.artistInChannel && curEval.score >= 145) {
                    break
                }
            }
        }

        val accepted = bestSong?.takeIf { bestEval?.isAcceptable == true }
        accepted?.let {
            resolvedSongs[track.id] = it
            CustomDiskIo.trimConcurrentMap(resolvedSongs, MAX_RESOLVED_SONGS)
        }
        accepted
    }

    /** 기존 호출부 호환용 오버로드 ([http] 없이 호출). */
    suspend fun resolveToYouTubeAlbum(ytm: YouTubeMusic, album: AppleChartAlbum): AlbumItem? =
        resolveToYouTubeAlbum(http = null, ytm = ytm, album = album, countryCode = null)

    /** Apple Music 차트 앨범을 YouTube Music 앨범([AlbumItem])으로 매칭합니다. */
    suspend fun resolveToYouTubeAlbum(
        http: OkHttpClient?,
        ytm: YouTubeMusic,
        album: AppleChartAlbum,
        countryCode: String? = null,
    ): AlbumItem? = withContext(Dispatchers.IO) {
        resolvedAlbums[album.id]?.let { return@withContext it }

        val meta = enrichAlbumMeta(http, album, countryCode)
        val allTitles = (listOf(album.title) + meta.altTitles).map(::stripReleaseSuffix).filter { it.isNotBlank() }.distinct()
        val allArtists = (listOf(album.artist) + meta.altArtists).filter { it.isNotBlank() }.distinct()
        val enTitle = stripReleaseSuffix(meta.canonicalEnTitle ?: album.title)
        val enArtist = primaryArtistOf(meta.canonicalEnArtist ?: album.artist)
        val localTitle = stripReleaseSuffix(album.title)
        val localArtist = primaryArtistOf(album.artist)

        val queries = buildList {
            val enQuery = "$enTitle $enArtist".trim()
            if (enQuery.isNotBlank()) add(enQuery to "en")
            val localQuery = "$localTitle $localArtist".trim()
            if (localQuery.isNotBlank() && !localQuery.equals(enQuery, ignoreCase = true)) {
                add(localQuery to null)
            }
        }

        var bestAlbum: AlbumItem? = null
        var bestScore = Int.MIN_VALUE
        for ((q, hlOverride) in queries) {
            val candidates = runCatching {
                ytm.search(q, SearchFilter.ALBUMS, hlOverride = hlOverride).items.filterIsInstance<AlbumItem>()
            }.onFailure { e ->
                if (e is CancellationException) throw e
            }.getOrDefault(emptyList())
            for ((idx, c) in candidates.take(10).withIndex()) {
                val ct = norm(stripReleaseSuffix(c.title))
                val cs = norm(c.subtitle)
                val titleScore = allTitles.maxOfOrNull { t ->
                    val nt = norm(t)
                    when {
                        nt.isEmpty() -> 0
                        ct == nt -> 70
                        ct.contains(nt) && nt.length >= 2 -> 48
                        nt.contains(ct) && ct.length >= 2 && ct.length.toDouble() / nt.length >= 0.65 -> 42
                        else -> 0
                    }
                } ?: 0
                val artistScore = allArtists.flatMap { listOf(it) + artistTokens(it) }.maxOfOrNull { a ->
                    val na = norm(a)
                    when {
                        na.isEmpty() -> 0
                        cs.contains(na) && na.length >= 2 -> 45
                        else -> 0
                    }
                } ?: 0
                if (titleScore == 0 || (allArtists.isNotEmpty() && artistScore == 0)) continue
                val sc = (10 - idx * 2).coerceAtLeast(0) + titleScore + artistScore
                if (sc > bestScore) {
                    bestScore = sc
                    bestAlbum = c
                }
            }
            if (bestAlbum != null && bestScore >= 110) break
        }
        bestAlbum?.let {
            resolvedAlbums[album.id] = it
            CustomDiskIo.trimConcurrentMap(resolvedAlbums, MAX_RESOLVED_ALBUMS)
        }
        bestAlbum
    }

    private fun evaluateSongCandidate(
        track: AppleChartSong,
        meta: AppleTrackMeta,
        altTitles: List<String>,
        altArtists: List<String>,
        candidate: Song,
        plays: Long?,
        rankIndex: Int,
        isTopCard: Boolean,
    ): MatchEvaluation = evaluateYouTubeMatchCandidate(
        targetTitle = track.title,
        targetArtist = track.artist,
        targetExplicit = track.explicit,
        targetDurationSec = meta.durationSec,
        candidateTitle = candidate.title,
        candidateArtist = candidate.artistText,
        candidateDurationSec = candidate.durationSec,
        candidateIsVideo = candidate.isVideo,
        candidateHasAlbum = candidate.album != null,
        candidateExplicit = candidate.explicit,
        candidatePlays = plays,
        rankIndex = rankIndex,
        altTargetTitles = altTitles,
        altTargetArtists = altArtists,
        targetAlbum = meta.albumName,
        candidateAlbum = candidate.album?.title,
        isTopCard = isTopCard,
    )

    private val UNWANTED_VARIANT_TOKENS = listOf(
        "karaoke", "instrumental", "nightcore", "slowed", "sped up", "8d", "10d",
        "cover", "live", "remix", "acoustic", "piano ver", "concert", "fancam", "fullcam",
        "mr", "off vocal", "1 hour", "1시간", "노래방", "반주", "커버",
        "라이브", "직캠", "풀캠", "피아노", "리믹스", "어쿠스틱", "떼창", "inst.",
        "릴레이댄스", "교차편집", "stage mix", "zumba", "choreography", "flashmob",
        "dance practice", "dance performance", "dance cover", "mirrored", "거울모드",
        "reaction", "mashup", "extended", "loop", "male version", "female version",
        "tribute", "jersey club", "안무", "쇼! 음악중심", "인기가요", "엠카운트다운",
        "뮤직뱅크", "더 시즌즈", "screener", "superfestive", "naughty version",
    )

    private val SOFT_UNOFFICIAL_TOKENS = listOf(
        "lyrics", "lyric", "color coded", "가사", "한글자막", "번역", "韓繁中字", "和訳", "easy lyrics",
    )

    private val ASCII_BOUNDARY_VARIANTS = setOf(
        "mr", "8d", "10d", "live", "cover", "remix", "acoustic", "concert", "fancam", "fullcam",
        "karaoke", "nightcore", "loop", "lyric", "lyrics", "screener",
    )

    private val BROADCAST_DATE_PREFIX_REGEX = Regex("^\\d{6}\\s+")
    private val PAREN_NOISE_REGEX = Regex(
        "\\s*[(\\[](?:feat\\.?|ft\\.?|featuring|with|single\\s+ver\\w*|radio\\s+edit|album\\s+ver\\w*|ver\\.?|version|remaster\\w*|deluxe|from\\s+|official\\s+(?:music\\s+)?video|official\\s+m/?v|official\\s+audio|m/?v|mv|audio|lyrics?|가사|번역|한글자막|color\\s+coded)[^)\\]]*[)\\]]",
        RegexOption.IGNORE_CASE,
    )
    private val RELEASE_SUFFIX_REGEX = Regex("\\s*[-–—]\\s*(?:single|ep|remaster(?:ed)?(?:\\s+\\d{4})?|deluxe(?:\\s+(?:edition|version))?)\\s*$", RegexOption.IGNORE_CASE)
    private val ARTIST_SPLIT_REGEX = Regex("\\s*(?:&|,|feat\\.?|ft\\.?|featuring|with|및|\\+|/|\\(|\\)|x\\s+)\\s*", RegexOption.IGNORE_CASE)
    private val TITLE_SEP_REGEX = Regex("\\s*[-–—|]\\s*")
    private val variantRegexCache = ConcurrentHashMap<String, Regex>()

    private fun containsVariantToken(haystackLower: String, token: String): Boolean {
        if (token in ASCII_BOUNDARY_VARIANTS) {
            val regex = variantRegexCache.getOrPut(token) {
                Regex("(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])")
            }
            return regex.containsMatchIn(haystackLower)
        }
        return token in haystackLower
    }

    /**
     * Apple Music 차트 곡과 YouTube Music 검색 후보 간의 적합도 점수 및 허용 여부를 함께 반환합니다.
     * - 제목/아티스트 모두 일치해야 허용하며(다른 아티스트·다른 곡 오재생 원천 차단),
     *   다국어 별칭(예: 체포하겠어 ↔ You're Under Arrest, 아일릿 ↔ ILLIT), 재생 길이 오차,
     *   공식 음원/Topic 채널/앨범 메타데이터, 커버·라이브·직캠·쇼츠·노래방 변형 페널티를 종합 평가합니다.
     */
    internal fun evaluateYouTubeMatchCandidate(
        targetTitle: String,
        targetArtist: String,
        targetExplicit: Boolean = false,
        targetDurationSec: Int? = null,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Int = 0,
        candidateIsVideo: Boolean = false,
        candidateHasAlbum: Boolean = false,
        candidateExplicit: Boolean = false,
        candidatePlays: Long? = null,
        rankIndex: Int = 0,
        altTargetTitles: List<String> = emptyList(),
        altTargetArtists: List<String> = emptyList(),
        targetAlbum: String? = null,
        candidateAlbum: String? = null,
        isTopCard: Boolean = false,
    ): MatchEvaluation {
        val allTitles = (listOf(targetTitle) + altTargetTitles).filter { it.isNotBlank() }.distinct()
        val allArtists = (listOf(targetArtist) + altTargetArtists).filter { it.isNotBlank() }.distinct()
        val atomicTargetArtists = allArtists.flatMap { listOf(it) + artistTokens(it) }.filter { it.isNotBlank() }.distinct()
        val candArtistTokens = artistTokens(candidateArtist).map(::norm).filter { it.isNotEmpty() }.toSet()

        val candTitleRawNorm = norm(candidateTitle)
        val candTitleStripped = stripParens(candidateTitle)
        val candTitleStrippedNorm = norm(candTitleStripped)
        val candTitleWords = normWords(candTitleStripped).toSet()
        val candAllWords = normWords(candidateTitle).toSet()
        val candArtistNorm = norm(candidateArtist)
        val candArtistWords = normWords(candidateArtist).toSet()

        // 2. 아티스트 일치도 (채널/아티스트 필드 우선, 없다면 영상 제목 내 "Artist - Title" 표기 확인)
        var bestArtistScore = 0
        var artistInChannel = false
        for (a in atomicTargetArtists) {
            val na = norm(a)
            if (na.isEmpty()) continue
            val aWords = normWords(a)
            when {
                candArtistNorm == na || candArtistNorm == "${na}topic" || candArtistNorm == "${na}vevo" || candArtistNorm == "${na}official" -> {
                    if (60 > bestArtistScore) bestArtistScore = 60
                    artistInChannel = true
                }
                candArtistTokens.any { it == na || it == "${na}topic" || it == "${na}vevo" } -> {
                    if (54 > bestArtistScore) bestArtistScore = 54
                    artistInChannel = true
                }
                na.length >= 2 && (candArtistNorm.contains(na) || (candArtistNorm.length >= 2 && na.contains(candArtistNorm) && candArtistNorm.length.toDouble() / na.length >= 0.6)) -> {
                    if (48 > bestArtistScore) bestArtistScore = 48
                    artistInChannel = true
                }
                aWords.isNotEmpty() && aWords.all { it in candArtistWords } -> {
                    if (48 > bestArtistScore) bestArtistScore = 48
                    artistInChannel = true
                }
                !artistInChannel && na.length >= 2 && (
                    (aWords.isNotEmpty() && aWords.all { it in candAllWords }) ||
                        (na.length >= 3 && candTitleRawNorm.contains(na))
                    ) -> {
                    if (26 > bestArtistScore) bestArtistScore = 26
                }
            }
        }
        val artistMatched = allArtists.isEmpty() || bestArtistScore > 0

        // "Artist - Song Title" 형식의 영상 제목에서 아티스트 접두부 제거 후보도 비교
        val strippedSegments = candidateTitle.split(TITLE_SEP_REGEX).map(::stripParens).filter { it.isNotBlank() }
        val candidateTitleForms = buildList {
            if (candTitleStripped.isNotBlank()) add(candTitleStripped)
            if (strippedSegments.size >= 2) {
                for (seg in strippedSegments) {
                    val segNorm = norm(seg)
                    val isArtistPrefix = atomicTargetArtists.any { a ->
                        val na = norm(a)
                        na.isNotEmpty() && (segNorm == na || (na.length >= 3 && segNorm.contains(na) && segNorm.length <= na.length + 12))
                    }
                    if (!isArtistPrefix) add(seg)
                }
            }
        }.distinct()

        // 1. 제목 일치도
        var bestTitleScore = 0
        for (t in allTitles) {
            val tStripped = stripParens(t)
            val nt = norm(tStripped)
            if (nt.isEmpty()) continue
            val tWords = normWords(tStripped)
            if (candTitleStrippedNorm == nt || candTitleRawNorm == nt) {
                bestTitleScore = maxOf(bestTitleScore, 70)
                continue
            }
            for (form in candidateTitleForms) {
                val nf = norm(form)
                if (nf.isEmpty()) continue
                if (nf == nt) {
                    bestTitleScore = maxOf(bestTitleScore, 70)
                } else if (nf.contains(nt) && nt.length >= 2) {
                    val ratio = nt.length.toDouble() / nf.length.coerceAtLeast(1)
                    bestTitleScore = maxOf(bestTitleScore, if (ratio >= 0.55) 58 else 42)
                } else if (nt.contains(nf) && nf.length >= 2 && nf.length.toDouble() / nt.length >= 0.65) {
                    bestTitleScore = maxOf(bestTitleScore, 48)
                }
            }
            if (bestTitleScore < 50 && tWords.isNotEmpty()) {
                val hits = tWords.count { it in candTitleWords }
                val cov = hits.toDouble() / tWords.size
                if (cov >= 0.8) bestTitleScore = maxOf(bestTitleScore, 50)
                else if (cov >= 0.5 && (hits >= 2 || (tWords.size == 1 && hits == 1))) bestTitleScore = maxOf(bestTitleScore, 30)
            }
        }
        val titleMatched = allTitles.isEmpty() || bestTitleScore >= 30

        var score = (14 - rankIndex * 2).coerceAtLeast(0)
        score += if (titleMatched) bestTitleScore else -120
        score += when {
            !artistMatched -> -120
            artistInChannel -> bestArtistScore
            else -> bestArtistScore - 8 // 공식 아티스트 채널 우선
        }

        // 3. 공식 음원·Top 카드·앨범·채널·재생수 보너스
        if (isTopCard && titleMatched && artistMatched) score += 12
        if (!candidateIsVideo) score += 24
        if (candidateHasAlbum) score += 14
        if (!targetAlbum.isNullOrBlank() && !candidateAlbum.isNullOrBlank()) {
            val nta = norm(stripReleaseSuffix(targetAlbum))
            val nca = norm(stripReleaseSuffix(candidateAlbum))
            if (nta.length >= 2 && nca.length >= 2 && (nta == nca || nta.contains(nca) || nca.contains(nta))) {
                score += 16
            }
        }

        val candArtistLow = candidateArtist.lowercase(Locale.US)
        if (artistMatched && ("- topic" in candArtistLow || "official" in candArtistLow || "vevo" in candArtistLow)) {
            score += 14
        }
        if (targetExplicit && candidateExplicit) score += 6
        if (candidatePlays != null) {
            if (candidatePlays >= 1_000_000L) score += 8
            else if (candidatePlays >= 100_000L) score += 4
        }

        // 4. 재생 길이 검증 (iTunes 정확한 길이와 대조해 쇼츠/커버/방송 편집본/다른 곡 배제)
        var durationIncompatible = false
        if (targetDurationSec != null && targetDurationSec > 0 && candidateDurationSec > 0) {
            val delta = abs(candidateDurationSec - targetDurationSec)
            score += when {
                delta <= 5 -> 30
                delta <= 12 -> 16
                delta <= 22 -> 0
                delta <= 40 -> -35
                else -> {
                    if (delta > 55) durationIncompatible = true
                    -95
                }
            }
        } else if (candidateDurationSec > 0) {
            if (candidateDurationSec < 45 || candidateDurationSec > 600) score -= 70
        }

        // 5. 원곡에 없는 변형(커버/라이브/직캠/풀캠/노래방/MR/속도조절/리믹스 등) 페널티
        val targetLowAll = allTitles.joinToString(" ").lowercase(Locale.US)
        val candLow = candidateTitle.lowercase(Locale.US)
        for (tag in UNWANTED_VARIANT_TOKENS) {
            val inTarget = containsVariantToken(targetLowAll, tag)
            val inCandTitle = containsVariantToken(candLow, tag)
            val inCandArtist = containsVariantToken(candArtistLow, tag)
            if (inTarget) {
                score += if (inCandTitle) 18 else -16
            } else {
                if (inCandTitle) score -= 65
                else if (inCandArtist) score -= 45
            }
        }
        for (tag in SOFT_UNOFFICIAL_TOKENS) {
            if (!containsVariantToken(targetLowAll, tag) && containsVariantToken(candLow, tag)) {
                score -= 14
            }
        }
        if (BROADCAST_DATE_PREFIX_REGEX.containsMatchIn(candidateTitle.trim())) {
            score -= 20
        }

        return MatchEvaluation(
            score = score,
            titleMatched = titleMatched,
            artistMatched = artistMatched,
            artistInChannel = artistInChannel,
            durationIncompatible = durationIncompatible,
        )
    }

    /**
     * Apple Music 차트 곡과 YouTube Music 검색 후보 간의 적합도 점수를 계산합니다.
     * 기존 호출부 및 단위 테스트 시그니처와 호환되며 내부적으로 [evaluateYouTubeMatchCandidate]에 위임합니다.
     */
    internal fun scoreYouTubeMatchCandidate(
        targetTitle: String,
        targetArtist: String,
        targetExplicit: Boolean = false,
        targetDurationSec: Int? = null,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Int = 0,
        candidateIsVideo: Boolean = false,
        candidateHasAlbum: Boolean = false,
        candidateExplicit: Boolean = false,
        candidatePlays: Long? = null,
        rankIndex: Int = 0,
        altTargetTitles: List<String> = emptyList(),
        altTargetArtists: List<String> = emptyList(),
        targetAlbum: String? = null,
        candidateAlbum: String? = null,
        isTopCard: Boolean = false,
    ): Int = evaluateYouTubeMatchCandidate(
        targetTitle = targetTitle,
        targetArtist = targetArtist,
        targetExplicit = targetExplicit,
        targetDurationSec = targetDurationSec,
        candidateTitle = candidateTitle,
        candidateArtist = candidateArtist,
        candidateDurationSec = candidateDurationSec,
        candidateIsVideo = candidateIsVideo,
        candidateHasAlbum = candidateHasAlbum,
        candidateExplicit = candidateExplicit,
        candidatePlays = candidatePlays,
        rankIndex = rankIndex,
        altTargetTitles = altTargetTitles,
        altTargetArtists = altTargetArtists,
        targetAlbum = targetAlbum,
        candidateAlbum = candidateAlbum,
        isTopCard = isTopCard,
    ).score

    private fun artistTokens(artist: String): List<String> =
        artist.split(ARTIST_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun primaryArtistOf(artist: String): String =
        artistTokens(artist).firstOrNull().orEmpty().ifBlank { artist.trim() }

    private fun stripReleaseSuffix(text: String): String =
        stripParens(text).replace(RELEASE_SUFFIX_REGEX, "").trim()

    private fun stripParens(text: String): String =
        text.replace(PAREN_NOISE_REGEX, "").replace(RELEASE_SUFFIX_REGEX, "").trim()

    private fun norm(s: String): String {
        val d = Normalizer.normalize(s.lowercase(Locale.US), Normalizer.Form.NFD)
        val out = StringBuilder(d.length)
        var i = 0
        while (i < d.length) {
            val cp = d.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isLetterOrDigit(cp)) out.appendCodePoint(cp)
        }
        return out.toString()
    }

    private fun normWords(s: String): List<String> {
        val d = Normalizer.normalize(s.lowercase(Locale.US), Normalizer.Form.NFD)
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < d.length) {
            val cp = d.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp).toByte()
            if (Character.isLetterOrDigit(cp)) {
                cur.appendCodePoint(cp)
            } else if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK) {
                if (cur.isNotEmpty()) {
                    out += cur.toString()
                    cur.setLength(0)
                }
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }
}
