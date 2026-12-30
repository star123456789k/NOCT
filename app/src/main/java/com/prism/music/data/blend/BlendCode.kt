package com.prism.music.data.blend

import android.content.Context
import com.prism.music.AppContainer
import com.prism.music.R
import com.prism.music.data.db.BlendEntity
import com.prism.music.data.db.mainArtist
import com.prism.music.data.model.ArtistRef
import com.prism.music.data.model.Song
import com.prism.music.tr
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An artist in a taste code: YouTube's channel id (when known), name, and how much they're played (1–99). */
data class CodeArtist(val id: String?, val name: String, val weight: Int) {
    /** What an artist is matched by across two codes: the name (ids are left out of codes that need the room). */
    val key: String get() = BlendCode.norm(name)
}

/** A song in a taste code: video id, title, its artist's name, and how much it's played (1–99). */
data class CodeSong(val id: String, val title: String, val artist: String, val artistId: String?, val weight: Int) {
    val artistKey: String get() = BlendCode.norm(artist)
}

/**
 * What one person shares to make a Blend: a random id for them ([who], made on their phone, nothing else about them),
 * the name they chose to show, their top artists and songs, and their genres (share of listening, percent). Nothing
 * else: no history, no times, no account.
 */
data class TasteCode(
    val who: String,
    val name: String,
    val artists: List<CodeArtist>,
    val songs: List<CodeSong>,
    val genres: Map<String, Int>,
)

/**
 * Taste codes as text: `PRISMBLEND1:` and the code deflated and in URL-safe Base64, small enough for a QR code
 * ([MAX_CHARS]; the least played songs and artists give way first). Fields are separated by control characters
 * that never occur in names, so nothing needs escaping.
 */
object BlendCode {
    const val PREFIX = "PRISMBLEND1:"
    /** Comfortably inside a QR code (version 40 at medium error correction holds 2,331 bytes). */
    const val MAX_CHARS = 1_800
    private const val FIELD = '\u001F'
    private const val LINE = '\u001E'
    private const val MID_SONGS = 35
    private const val MIN_SONGS = 15
    private const val MIN_ARTISTS = 10

    fun encode(code: TasteCode): String {
        // What gives way when it doesn't fit, in turn: artists' channel ids (names are what match), the least played
        // songs down to [MID_SONGS], the least played artists down to [MIN_ARTISTS], then songs down to [MIN_SONGS].
        var songs = code.songs.sortedByDescending { it.weight }
        var artists = code.artists.sortedByDescending { it.weight }
        while (true) {
            val text = PREFIX + pack(code.copy(songs = songs, artists = artists))
            if (text.length <= MAX_CHARS) return text
            when {
                artists.any { it.id != null } -> artists = artists.map { it.copy(id = null) }
                songs.size > MID_SONGS -> songs = songs.dropLast(1)
                artists.size > MIN_ARTISTS -> artists = artists.dropLast(1)
                songs.size > MIN_SONGS -> songs = songs.dropLast(1)
                else -> return text
            }
        }
    }

    /** The taste code somewhere in [text] (a message, a scanned QR code), or null. */
    fun findIn(text: String?): String? {
        val t = text ?: return null
        val at = t.indexOf(PREFIX)
        if (at < 0) return null
        val body = t.substring(at + PREFIX.length).takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        return if (body.isEmpty()) null else PREFIX + body
    }

    fun decode(text: String?): TasteCode? = runCatching {
        val code = findIn(text) ?: return null
        val bytes = Base64.getUrlDecoder().decode(code.removePrefix(PREFIX))
        val inflater = Inflater(true)
        inflater.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buf, 0, n)
            if (out.size() > 64 * 1024) return null
        }
        inflater.end()
        unpack(out.toString(Charsets.UTF_8.name()))
    }.getOrNull()

    private fun clean(s: String) = s.filter { it != FIELD && it != LINE && it != '\n' }.trim().take(80)

    /** "UC" + 22 characters is a channel id: kept without the "UC". */
    private fun shortId(id: String?) = when {
        id == null -> ""
        id.length == 24 && id.startsWith("UC") -> id.substring(2)
        else -> "=$id"
    }
    private fun longId(s: String) = when { s.isEmpty() -> null; s.startsWith("=") -> s.substring(1); else -> "UC$s" }

    private fun pack(c: TasteCode): String {
        val sb = StringBuilder()
        sb.append("1").append(LINE).append(clean(c.who)).append(LINE).append(clean(c.name)).append(LINE)
        sb.append(c.genres.entries.joinToString(FIELD.toString()) { "${clean(it.key)}=${it.value.coerceIn(0, 100)}" }).append(LINE)
        val artistIndex = HashMap<String, Int>()
        sb.append(c.artists.joinToString(FIELD.toString()) { a ->
            artistIndex[a.key] = artistIndex.size
            "${shortId(a.id)}$FIELD${clean(a.name)}$FIELD${a.weight.coerceIn(1, 99)}"
        }).append(LINE)
        // A song by one of the listed artists names them by their place in the list ("#3"), not again in full.
        sb.append(c.songs.joinToString(FIELD.toString()) { s ->
            val by = artistIndex[s.artistKey]?.let { "#$it" } ?: clean(s.artist)
            "${clean(s.id)}$FIELD${clean(s.title)}$FIELD$by$FIELD${s.weight.coerceIn(1, 99)}"
        })
        val raw = sb.toString().toByteArray(Charsets.UTF_8)
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    private fun unpack(text: String): TasteCode? {
        val lines = text.split(LINE)
        if (lines.size < 6 || lines[0] != "1") return null
        val genres = lines[3].split(FIELD).filter { it.contains('=') }
            .associate { it.substringBeforeLast('=') to (it.substringAfterLast('=').toIntOrNull() ?: 0) }
        val af = lines[4].split(FIELD)
        val artists = if (lines[4].isEmpty()) emptyList() else af.chunked(3).filter { it.size == 3 }
            .map { (id, name, w) -> CodeArtist(longId(id), name, w.toIntOrNull() ?: 1) }
        val sf = lines[5].split(FIELD)
        val songs = if (lines[5].isEmpty()) emptyList() else sf.chunked(4).filter { it.size == 4 }.mapNotNull { (id, title, by, w) ->
            if (id.length != 11) return@mapNotNull null
            val artist = by.takeIf { it.startsWith("#") }?.drop(1)?.toIntOrNull()?.let { artists.getOrNull(it) }
            CodeSong(id, title, artist?.name ?: by, artist?.id, w.toIntOrNull() ?: 1)
        }
        if (lines[1].isBlank()) return null
        return TasteCode(lines[1], lines[2].ifBlank { tr(R.string.a_friend) }, artists, songs, genres)
    }

    /** Names compared without case, accents or punctuation. */
    fun norm(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .filter { it.isLetterOrDigit() }
}

// ============================================================================ BlendExchange.kt

/**
 * Makes a Blend on both phones at once, with no server: while a phone shows its Blend QR code it listens on the local
 * network, and the code carries a line with its addresses, a port and a one-time key ([HINT]). The phone that scans it
 * makes its Blend, then sends its own code straight back over Wi-Fi with that key, so the first phone makes the very
 * same Blend. Only a phone that read the key off the screen gets in, and only from the local network. When the phones
 * can't reach each other (different networks, a code sent as a message), the old way still works: send yours back.
 */
class BlendExchange(
    /** Makes (or updates) the Blend from a friend's code, with this phone's own as it was shown ([Blends.import]). */
    private val receive: suspend (code: String, mine: String?) -> Blends.Import,
    /** The name this phone shows in Blends. */
    private val myName: () -> String,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private var accepting: Job? = null
    private var key: String? = null
    /** The code on screen: what the other phone's Blend was made from, so this phone's is made from the same. */
    private var shown: String? = null

    private val _made = MutableSharedFlow<Blends.Import.Added>(extraBufferCapacity = 4)
    /** A friend's phone sent its code back and the Blend was made here too. */
    val made: SharedFlow<Blends.Import.Added> = _made

    /**
     * Starts listening for the phone that scans [myCode] (this phone's code, as the QR shows it). The text to put in the
     * QR code with it: the code, and the line saying where to send one back (or just the code without a local address).
     */
    @Synchronized
    fun open(myCode: String): String {
        shown = myCode
        val addresses = localAddresses()
        if (addresses.isEmpty()) return myCode
        val s = server ?: runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }
            .recoverCatching { ServerSocket(0) }.getOrNull()?.also { server = it; accepting = scope.launch { acceptLoop(it) } }
            ?: return myCode
        val k = key ?: ByteArray(12).also { SecureRandom().nextBytes(it) }
            .let { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it) }.also { key = it }
        // Debug builds say where, so a test on a computer can play the scanning phone (BlendExchangeTest.sendToAPhone).
        if (com.prism.music.BuildConfig.DEBUG) runCatching { android.util.Log.d("PrismBlend", "listening on ${s.localPort} key $k") }
        return myCode + "\n" + HINT + addresses.joinToString(",") + ":" + s.localPort + ":" + k
    }

    /** For tests: where it listens and the key a sender needs. */
    internal val listeningPort: Int? get() = server?.localPort
    internal val currentKey: String? get() = key

    /** Stops listening (the Blend screen closed). */
    @Synchronized
    fun close() {
        runCatching { server?.close() }
        server = null
        accepting?.cancel()
        accepting = null
        key = null
    }

    private suspend fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val socket = runCatching { s.accept() }.getOrNull() ?: break
            scope.launch { socket.use { handle(it) } }
        }
    }

    private suspend fun handle(socket: Socket) {
        // Only a phone on the local network (a private address) is answered at all.
        val from = socket.inetAddress
        if (!(from.isSiteLocalAddress || from.isLinkLocalAddress || from.isLoopbackAddress)) return
        socket.soTimeout = 8_000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        val line = runCatching { readLimited(reader) }.getOrNull() ?: return
        val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
        val k = key
        val sentKey = line.substringBefore('\t')
        val code = line.substringAfter('\t', "")
        if (k == null || sentKey != k || BlendCode.findIn(code) == null) {
            writer.write("NO\n"); writer.flush(); return
        }
        when (val r = receive(code, shown)) {
            is Blends.Import.Added -> {
                writer.write("OK\t" + myName().ifBlank { tr(R.string.a_prism_listener) }.replace('\t', ' ').replace('\n', ' ') + "\n"); writer.flush()
                _made.tryEmit(r)
            }
            else -> { writer.write("NO\n"); writer.flush() }
        }
    }

    /** One line of at most 4 KB (a code is under 2). */
    private fun readLimited(reader: BufferedReader): String? {
        val sb = StringBuilder()
        while (sb.length < 4096) {
            val ch = reader.read()
            if (ch < 0) break
            if (ch == '\n'.code) return sb.toString()
            sb.append(ch.toChar())
        }
        return if (sb.isNotEmpty() && sb.length < 4096) sb.toString() else null
    }

    sealed interface SendBack {
        /** Their phone made the Blend too. */
        data class Done(val name: String) : SendBack
        /** The QR code had no way back (a code sent as a message, or from an older Prism). */
        data object NoWay : SendBack
        /** It had one, but their phone didn't answer (another network, or their Blend screen closed). */
        data object Unreachable : SendBack
    }

    /** After a Blend was made from [scanned] (a QR code's text), sends [myCode] back to the phone it came from. */
    suspend fun sendBack(scanned: String, myCode: String): SendBack = withContext(Dispatchers.IO) {
        val hint = parseHint(scanned) ?: return@withContext SendBack.NoWay
        for (host in hint.hosts) {
            val answer = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, hint.port), 2_500)
                    s.soTimeout = 15_000
                    val w = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
                    w.write(hint.key + "\t" + myCode + "\n"); w.flush()
                    BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8)).readLine()
                }
            }.getOrNull() ?: continue
            if (answer.startsWith("OK")) return@withContext SendBack.Done(answer.substringAfter('\t', "").ifBlank { tr(R.string.your_friend) })
        }
        SendBack.Unreachable
    }

    data class Hint(val hosts: List<String>, val port: Int, val key: String)

    companion object {
        const val HINT = "PRISMBLENDX:"
        /** Tried first, so a firewall rule or a capture is easy to set up; any free port otherwise. */
        const val PORT = 47324

        /** The way back in a scanned QR code's text, or null. */
        fun parseHint(text: String): Hint? {
            val line = text.lineSequence().firstOrNull { it.startsWith(HINT) }?.removePrefix(HINT)?.trim() ?: return null
            val parts = line.split(':')
            if (parts.size != 3) return null
            val hosts = parts[0].split(',').map { it.trim() }.filter { it.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) }.take(4)
            val port = parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val key = parts[2].takeIf { it.length in 8..64 && it.all { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' } } ?: return null
            return if (hosts.isEmpty()) null else Hint(hosts, port, key)
        }

        /** This phone's private IPv4 addresses on its networks (Wi-Fi, a hotspot), at most three. */
        fun localAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }
                .map { it.hostAddress ?: "" }.filter { it.isNotBlank() }
                .distinct().take(3)
        }.getOrDefault(emptyList())
    }
}

// ============================================================================ BlendMaths.kt

/** A song in a Blend, and whose taste it comes from: [FIRST], [SECOND] (in [Blend.people] order) or [BOTH]. */
data class BlendSong(val song: CodeSong, val from: Int) {
    companion object { const val FIRST = 0; const val SECOND = 1; const val BOTH = 2 }
}

/**
 * Two people's Blend. [people] is the two codes in a fixed order (by their ids), so both phones work it out the same.
 */
data class Blend(
    val people: Pair<TasteCode, TasteCode>,
    /** How close their tastes are, 0–100. */
    val match: Int,
    /** Artists both play, most shared first. */
    val sharedArtists: List<String>,
    /** Genres both play, most shared first. */
    val sharedGenres: List<String>,
    val songs: List<BlendSong>,
)

/**
 * Works a Blend out from two taste codes, the same on both phones whichever code is "yours": the codes are taken in
 * the order of their ids, and nothing random is used.
 *
 * - **Match**: artists in common (cosine over the artists' weights, square-rooted, since two people rarely share many
 *   artists exactly) and genres in common (cosine over their shares), 40 : 60.
 * - **The playlist** (up to [size]): songs both play first; then the two people's own songs in turns (each person's songs
 *   by artists the other plays come first in their list). The same artist never twice in a row where it can be helped.
 */
object BlendMaths {
    fun blend(a: TasteCode, b: TasteCode, size: Int = 50): Blend {
        val (p, q) = if (a.who <= b.who) a to b else b to a
        val match = (100 * (0.4 * sqrt(cosine(weights(p.artists), weights(q.artists))) + 0.6 * cosine(p.genres.mapValues { it.value.toDouble() }, q.genres.mapValues { it.value.toDouble() })))
            .roundToInt().coerceIn(0, 100)

        val pa = p.artists.associateBy { it.key }
        val qa = q.artists.associateBy { it.key }
        val shared = pa.keys.intersect(qa.keys).sortedWith(compareByDescending<String> { minOf(pa[it]!!.weight, qa[it]!!.weight) }.thenBy { it })
            .map { pa[it]!!.name }
        val sharedGenres = p.genres.keys.intersect(q.genres.keys)
            .sortedWith(compareByDescending<String> { minOf(p.genres[it]!!, q.genres[it]!!) }.thenBy { it })

        val ps = p.songs.sortedWith(order)
        val qs = q.songs.sortedWith(order)
        val qIds = qs.associateBy { it.id }
        val pIds = ps.associateBy { it.id }
        val out = LinkedHashMap<String, BlendSong>()
        fun add(s: CodeSong, from: Int) { if (out.size < size && s.id !in out) out[s.id] = BlendSong(s, from) }

        ps.filter { it.id in qIds }.sortedWith(compareByDescending<CodeSong> { it.weight + qIds[it.id]!!.weight }.thenBy { it.id })
            .forEach { add(it, BlendSong.BOTH) }
        fun turns(x: List<CodeSong>, y: List<CodeSong>) {
            val n = maxOf(x.size, y.size)
            for (i in 0 until n) { x.getOrNull(i)?.let { add(it, BlendSong.FIRST) }; y.getOrNull(i)?.let { add(it, BlendSong.SECOND) } }
        }
        // Each person's list (songs by artists the other plays first, then their other favourites), taken in turns,
        // so neither takes over the Blend.
        fun own(x: List<CodeSong>, others: Set<String>, theirs: Map<String, CodeArtist>) =
            x.filter { it.id !in others }.let { l -> l.filter { it.artistKey in theirs } + l.filter { it.artistKey !in theirs } }
        turns(own(ps, qIds.keys, qa), own(qs, pIds.keys, pa))

        return Blend(p to q, match, shared, sharedGenres, spreadArtists(out.values.toList()))
    }

    /** Heaviest first, then by id, so ties fall the same way on both phones. */
    private val order = compareByDescending<CodeSong> { it.weight }.thenBy { it.id }

    private fun weights(list: List<CodeArtist>) = list.associate { it.key to it.weight.toDouble() }

    fun cosine(a: Map<String, Double>, b: Map<String, Double>): Double {
        var dot = 0.0
        for ((k, v) in a) b[k]?.let { dot += v * it }
        val na = sqrt(a.values.sumOf { it * it }); val nb = sqrt(b.values.sumOf { it * it })
        return if (na == 0.0 || nb == 0.0) 0.0 else (dot / (na * nb)).coerceIn(0.0, 1.0)
    }

    /** The same artist twice in a row: the second swaps with the next song by someone else. */
    private fun spreadArtists(list: List<BlendSong>): List<BlendSong> {
        val out = list.toMutableList()
        for (i in 1 until out.size) {
            if (out[i].song.artistKey != out[i - 1].song.artistKey) continue
            val j = (i + 1 until out.size).firstOrNull { out[it].song.artistKey != out[i - 1].song.artistKey } ?: continue
            val t = out[i]; out[i] = out[j]; out[j] = t
        }
        return out
    }
}

// ============================================================================ Blends.kt

/**
 * Blend: two people's tastes in one playlist, made on each phone from the taste codes they swap (by QR code, or as
 * text shared into Prism). No server is involved: the code itself carries everything, and only what [myCode] shows
 * the listener ([TasteCode]) is in it.
 */
class Blends(private val c: AppContainer) {
    private val prefs = c.app.getSharedPreferences("blend", Context.MODE_PRIVATE)

    /** This phone's random Blend id: tells friends' phones which Blend a new code belongs to, and nothing about anyone. */
    val myWho: String
        get() = prefs.getString(WHO, null) ?: ByteArray(9).also { SecureRandom().nextBytes(it) }
            .let { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
            .also { prefs.edit().putString(WHO, it).apply() }

    /** The name friends see (the account's first name until changed). */
    var myName: String
        get() = prefs.getString(NAME, null) ?: c.displayName(first = true)
        set(v) { prefs.edit().putString(NAME, v.trim().take(30)).apply() }

    val blends: Flow<List<BlendEntity>> = c.db.blends().allFlow()

    /** A code shared into Prism (or scanned) waiting for the listener to say yes to it. */
    val pending = MutableStateFlow<String?>(null)

    /**
     * The listener's taste as a code: half a year of plays that count towards taste (excluded artists, playlists and
     * songs left out), their liked songs where plays are few, and their genres.
     */
    suspend fun myCode(): TasteCode {
        val now = System.currentTimeMillis()
        val since = now - 180L * 86_400_000
        val plays = c.db.plays()
        val excluded = c.exclusions
        val artists = plays.tasteTopArtists(since, now, 60)
            .map { it.artistName to it }
            .filter { (name, a) -> name.isNotBlank() && !excluded.isArtistExcluded(a.artistId, name) }
            .distinctBy { it.first.lowercase() }
            .take(30)
        val maxArtist = artists.maxOfOrNull { it.second.plays }?.toDouble() ?: 1.0
        val codeArtists = artists.map { (name, a) -> CodeArtist(a.artistId, name, weight(a.plays.toDouble(), maxArtist)) }

        val top = plays.tasteTopSongs(since, now, 120)
        val songs = ArrayList<CodeSong>()
        val maxSong = top.maxOfOrNull { it.plays }?.toDouble() ?: 1.0
        for (s in top) {
            if (s.songId.length != 11 || excluded.isSongExcluded(s.songId)) continue
            val artist = s.mainArtist
            if (artist.isBlank() || excluded.isArtistExcluded(s.artistId, artist)) continue
            songs += CodeSong(s.songId, s.title, artist, s.artistId, weight(s.plays.toDouble(), maxSong))
            if (songs.size >= 50) break
        }
        // Little played yet: liked songs fill in, as lightly played.
        if (songs.size < 50) for (l in c.db.songs().liked()) {
            if (songs.size >= 50) break
            if (l.id.length != 11 || songs.any { it.id == l.id } || excluded.isSongExcluded(l.id)) continue
            val artist = l.toSong().primaryArtist
            if (artist.isBlank() || excluded.isArtistExcluded(l.artistId, artist)) continue
            songs += CodeSong(l.id, l.title, artist, l.artistId, 5)
        }
        val genres = runCatching { c.taste.profile() }.getOrDefault(emptyMap())
            .entries.sortedByDescending { it.value }.take(8)
            .associate { it.key to (it.value * 100).roundToInt() }.filterValues { it > 0 }
        return TasteCode(myWho, myName.ifBlank { tr(R.string.a_prism_listener) }, codeArtists, songs, genres)
    }

    /** 1–99 on a log scale against the most played: a favourite played 200 times doesn't drown everything else. */
    private fun weight(n: Double, max: Double) = (99 * ln(1 + n) / ln(1 + max)).roundToInt().coerceIn(1, 99)

    sealed interface Import {
        data class Added(val who: String, val name: String, val updated: Boolean) : Import
        data object NotACode : Import
        data object Yours : Import
    }

    /**
     * Takes a friend's code: a new Blend, or their newer code for one there already. [mine]: this phone's code as the
     * friend got it (the QR code they scanned), so both phones make the very same Blend; else it's worked out now.
     */
    suspend fun import(text: String, mine: String? = null): Import {
        val code = BlendCode.findIn(text) ?: return Import.NotACode
        val friend = BlendCode.decode(code) ?: return Import.NotACode
        if (friend.who == myWho) return Import.Yours
        val old = c.db.blends().get(friend.who)
        val now = System.currentTimeMillis()
        val shown = mine?.let(BlendCode::findIn)?.takeIf { BlendCode.decode(it)?.who == myWho }
        val mineGiven = shown != null
        val mine = shown ?: BlendCode.encode(myCode())
        c.db.blends().put(BlendEntity(friend.who, friend.name, code, mine, old?.createdAt ?: now, now))
        // Sent back over Wi-Fi by the phone that scanned this one's code: it made the Blend from the same two.
        if (mineGiven) markOnBothPhones(friend.who)
        return Import.Added(friend.who, friend.name, old != null)
    }

    /** Both phones made this Blend from the same two codes ([BlendExchange]): nothing to send back. */
    fun onBothPhones(who: String) = prefs.getBoolean("both:$who", false)
    fun markOnBothPhones(who: String) = prefs.edit().putBoolean("both:$who", true).apply()

    suspend fun remove(who: String) {
        c.db.blends().delete(who)
        clearCover(who)
    }

    // ------------------------------------------------------------ Covers

    private val _coverStamp = MutableStateFlow(0)
    /** Moves on whenever a Blend's own cover is set or cleared (so pictures showing it reload). */
    val coverStamp: StateFlow<Int> = _coverStamp.asStateFlow()

    /** The picture the listener picked for the Blend with [who] (it may not exist: then Prism draws one). */
    fun coverFile(who: String): File = File(c.app.filesDir, "blends/" + who.filter { it.isLetterOrDigit() || it == '-' || it == '_' } + ".jpg")

    /** Uses a picture from the photo picker as the Blend's cover, cut square. Only this phone sees it. */
    suspend fun setCover(who: String, uri: android.net.Uri): Boolean =
        com.prism.music.data.Pictures.saveSquare(c.app, uri, coverFile(who)).also { if (it) _coverStamp.value++ }

    /** Back to the cover Prism draws. */
    fun clearCover(who: String) {
        if (coverFile(who).delete()) _coverStamp.value++
    }

    suspend fun get(who: String) = c.db.blends().get(who)

    /** The Blend worked out from what's stored (null if a code no longer reads). */
    fun blendOf(e: BlendEntity): Blend? {
        val friend = BlendCode.decode(e.friendCode) ?: return null
        val mine = BlendCode.decode(e.myCode) ?: return null
        return BlendMaths.blend(mine, friend)
    }

    /** A Blend song as a song to play (its cover from YouTube's own picture for it, until the player loads more). */
    fun songOf(s: CodeSong) = Song(
        id = s.id, title = s.title, artists = listOf(ArtistRef(s.artist, s.artistId)),
        thumbnail = "https://i.ytimg.com/vi/${s.id}/hqdefault.jpg",
    )

    private companion object {
        const val WHO = "who"
        const val NAME = "name"
    }
}
