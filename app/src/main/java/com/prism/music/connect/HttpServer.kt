package com.prism.music.connect

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/** The local network: who Prism Connect's servers talk to (and the only addresses they answer). */
object Lan {
    fun isLocal(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
        if (a is Inet6Address) {
            val b = a.address
            if ((b[0].toInt() and 0xfe) == 0xfc) return true // unique local fc00::/7
            val mapped = b.size == 16 && (0 until 10).all { b[it].toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1
            if (mapped) return isLocal(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
        return false
    }

    /**
     * Whether a Host header names this machine the way a local link does: an IP address, "localhost" or a .local name.
     * A web page elsewhere can point its own domain at a local address (DNS rebinding); its requests then carry that
     * domain here, and are refused.
     */
    fun hostIsLocalName(host: String?): Boolean {
        val h = host?.trim()?.lowercase() ?: return false
        if (h.startsWith("[")) return h.substringBefore(']').removePrefix("[").let { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch == ':' || ch == '.' || ch == '%' } }
        val name = h.substringBefore(':')
        if (name == "localhost" || name.endsWith(".local")) return true
        val parts = name.split('.')
        return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true && p.length in 1..3 }
    }

    /** This phone's own address on the local network (Wi-Fi first, then its hotspot, then Ethernet), for links shown to people. */
    fun ownAddress(): String? = ownAddresses().firstOrNull()

    /** This device's own IPv4 addresses on the local network, Wi-Fi first, then its hotspot, then Ethernet. */
    fun ownAddresses(): List<String> = ownNetworks().map { it.first }.filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress }

    /** This device's own addresses and their networks' prefix lengths, Wi-Fi first (up, not loopback). */
    fun ownNetworks(): List<Pair<InetAddress, Int>> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { i -> listOf("wlan", "swlan", "ap", "eth").indexOfFirst { i.name.startsWith(it) }.let { if (it < 0) 9 else it } }
            .flatMap { i -> i.interfaceAddresses.mapNotNull { a -> a.address?.let { it to a.networkPrefixLength.toInt() } } }
    }.getOrDefault(emptyList())

    /** [a] is on one of [own]'s networks (address and prefix length): the same Wi-Fi, whatever its addresses look like. */
    fun sameNetwork(a: InetAddress, own: List<Pair<InetAddress, Int>>): Boolean = own.any { (mine, prefix) ->
        val x = a.address
        val y = mine.address
        if (x.size != y.size || prefix <= 0) return@any false
        val bits = minOf(prefix, x.size * 8)
        (0 until bits).all { b -> ((x[b / 8].toInt() shr (7 - b % 8)) and 1) == ((y[b / 8].toInt() shr (7 - b % 8)) and 1) }
    }
}

class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    /** Lower-case names. */
    val headers: Map<String, String>,
    val body: ByteArray,
    val remote: InetAddress,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    fun cookie(name: String): String? = header("cookie")?.split(';')?.map { it.trim() }
        ?.firstOrNull { it.substringBefore('=') == name }?.substringAfter('=', "")

    val bodyText: String get() = body.toString(Charsets.UTF_8)
}

/** One answer per connection (the connection closes after it), so a handler either [send]s or [start]s once. */
class HttpResponse internal constructor(private val out: OutputStream, private val head: Boolean) {
    var status = 0
        private set
    val sent: Boolean get() = status != 0

    fun send(status: Int, contentType: String?, body: ByteArray, headers: Map<String, String> = emptyMap()) {
        val h = LinkedHashMap(headers)
        if (contentType != null) h["Content-Type"] = contentType
        start(status, h, body.size.toLong()).apply { if (!head) write(body); flush() }
    }

    fun text(status: Int, text: String, headers: Map<String, String> = emptyMap()) =
        send(status, "text/plain; charset=utf-8", text.toByteArray(), headers)

    fun json(status: Int, json: String, headers: Map<String, String> = emptyMap()) =
        send(status, "application/json; charset=utf-8", json.toByteArray(), headers + ("Cache-Control" to "no-store"))

    /**
     * Writes the status line and headers; the body then goes to the stream returned (nothing for HEAD). [length] null:
     * the body runs until the connection closes (event streams).
     */
    fun start(status: Int, headers: Map<String, String>, length: Long?): OutputStream {
        check(!sent) { "already answered" }
        this.status = status
        val b = StringBuilder()
        b.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
        for ((k, v) in headers) b.append(k).append(": ").append(v.replace("\r", "").replace("\n", "")).append("\r\n")
        if (length != null) b.append("Content-Length: ").append(length).append("\r\n")
        b.append("Connection: close\r\n\r\n")
        out.write(b.toString().toByteArray(Charsets.ISO_8859_1))
        if (head) { out.flush(); return NullOut }
        return out
    }

    private object NullOut : OutputStream() { override fun write(b: Int) = Unit; override fun write(b: ByteArray, off: Int, len: Int) = Unit }

    companion object {
        fun reason(code: Int) = when (code) {
            200 -> "OK"; 204 -> "No Content"; 206 -> "Partial Content"; 302 -> "Found"; 304 -> "Not Modified"
            400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
            411 -> "Length Required"; 413 -> "Payload Too Large"; 416 -> "Range Not Satisfiable"; 429 -> "Too Many Requests"
            500 -> "Internal Server Error"; 503 -> "Service Unavailable"
            else -> "Status"
        }
    }
}

/**
 * A small HTTP/1.1 server for the local network: one request per connection, GET/HEAD/POST, bodies up to [maxBody].
 * Connections from anywhere but the local network ([Lan.isLocal]) are closed unanswered.
 */
class HttpServer(
    private val name: String,
    private val preferredPort: Int,
    private val maxBody: Int = 64 * 1024,
    private val allow: (InetAddress) -> Boolean = Lan::isLocal,
    private val handler: (HttpRequest, HttpResponse) -> Unit,
) {
    @Volatile private var server: ServerSocket? = null
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue()) { r ->
        Thread(r, "$name-http").apply { isDaemon = true }
    }

    val port: Int get() = server?.localPort ?: -1
    val running: Boolean get() = server?.isClosed == false

    /** Listens on [preferredPort], else any free port. False if it couldn't listen at all. */
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        val ss = runCatching { ServerSocket(preferredPort) }.getOrNull() ?: runCatching { ServerSocket(0) }.getOrNull() ?: return false
        server = ss
        Thread({ acceptLoop(ss) }, "$name-accept").apply { isDaemon = true }.start()
        return true
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        val snapshot = activeSockets.toList()
        activeSockets.clear()
        snapshot.forEach { sock -> runCatching { sock.close() } }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val s = try { ss.accept() } catch (_: IOException) { break }
            if (!allow(s.inetAddress)) { runCatching { s.close() }; continue }
            try {
                pool.execute { serve(s) }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                runCatching { s.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) }
                runCatching { s.close() }
            }
        }
    }

    private fun serve(s: Socket) {
        activeSockets.add(s)
        try {
            s.soTimeout = 15_000
            s.tcpNoDelay = true
            val input = BufferedInputStream(s.getInputStream())
            val out = java.io.BufferedOutputStream(s.getOutputStream(), 64 * 1024)
            val req = read(input, s.inetAddress) ?: run {
                out.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush(); return
            }
            if (req === TOO_BIG) {
                out.write("HTTP/1.1 413 Payload Too Large\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush(); return
            }
            // Writing a long body can take as long as the other side takes to read it (a TV reads a song as it plays).
            s.soTimeout = 0
            val res = HttpResponse(out, req.method == "HEAD")
            try {
                handler(req, res)
                if (!res.sent) res.text(404, "Not found")
            } catch (e: SocketException) {
                // They went (a TV seeking closes its last request mid-song).
            } catch (e: IOException) {
                // Same.
            } catch (e: Exception) {
                if (!res.sent) runCatching { res.text(500, "Something went wrong") }
            }
            runCatching { out.flush() }
        } catch (_: Exception) {
        } finally {
            activeSockets.remove(s)
            runCatching { s.close() }
        }
    }

    private fun read(input: InputStream, remote: InetAddress): HttpRequest? {
        val head = readHead(input) ?: return null
        val lines = head.split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size < 3 || !parts[2].startsWith("HTTP/1.")) return null
        val method = parts[0].uppercase()
        val target = parts[1]
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val i = line.indexOf(':')
            if (i > 0) {
                val key = line.substring(0, i).trim().lowercase()
                val value = line.substring(i + 1).trim()
                if (key == "content-length") {
                    val prev = headers[key]
                    if (prev != null && prev != value) return null
                }
                headers[key] = value
            }
        }
        val length = parseContentLength(headers["content-length"]) ?: return null
        if (headers["transfer-encoding"] != null) return null
        if (length > maxBody) return TOO_BIG
        val body = ByteArray(length.toInt())
        var got = 0
        while (got < body.size) {
            val n = input.read(body, got, body.size - got)
            if (n < 0) return null
            got += n
        }
        val rawPath = target.substringBefore('?')
        val path = runCatching { URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
        return HttpRequest(method, path, parseQuery(target.substringAfter('?', "")), headers, body, remote)
    }

    /** Up to the blank line; null if it's longer than 16 KB or the connection ends first. */
    private fun readHead(input: InputStream): String? {
        val buf = java.io.ByteArrayOutputStream(512)
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0d0a0d0a) return buf.toString("ISO-8859-1").removeSuffix("\r\n\r\n")
            if (buf.size() > 16 * 1024) return null
        }
    }

    companion object {
        const val MAX_CONNECTIONS = 24
        private val TOO_BIG = HttpRequest("", "", emptyMap(), emptyMap(), ByteArray(0), InetAddress.getLoopbackAddress())

        /**
         * Strictly parses an HTTP Content-Length header: absent -> 0L, non-negative ASCII digits -> Long,
         * anything malformed (negative, signed, non-numeric, overflow) -> null (rejected as 400 Bad Request).
         */
        internal fun parseContentLength(rawHeader: String?): Long? {
            if (rawHeader == null) return 0L
            val trimmed = rawHeader.trim()
            if (trimmed.isEmpty() || !trimmed.all { it in '0'..'9' }) return null
            return trimmed.toLongOrNull()?.takeIf { it >= 0L }
        }

        fun parseQuery(q: String): Map<String, String> = q.split('&').filter { it.isNotEmpty() }.associate { kv ->
            val k = kv.substringBefore('=')
            val v = kv.substringAfter('=', "")
            dec(k) to dec(v)
        }

        private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }
}

/** A byte range asked for with a Range header, inclusive. */
sealed interface ByteRange {
    data object Whole : ByteRange
    data class Part(val start: Long, val end: Long) : ByteRange { val length get() = end - start + 1 }
    data object Unsatisfiable : ByteRange

    companion object {
        /** "bytes=a-b", "bytes=a-", "bytes=-n"; with several ranges only the first is served. Anything else: the whole. */
        fun parse(header: String?, total: Long): ByteRange {
            val h = header?.trim() ?: return Whole
            if (!h.startsWith("bytes=", ignoreCase = true)) return Whole
            val first = h.substring(6).split(',').first().trim()
            val dash = first.indexOf('-')
            if (dash < 0) return Whole
            val a = first.substring(0, dash).trim()
            val b = first.substring(dash + 1).trim()
            if (total <= 0) return Unsatisfiable
            return when {
                a.isEmpty() -> {
                    val n = b.toLongOrNull() ?: return Whole
                    if (n <= 0) Unsatisfiable else Part((total - n).coerceAtLeast(0), total - 1)
                }
                else -> {
                    val start = a.toLongOrNull() ?: return Whole
                    val end = if (b.isEmpty()) total - 1 else (b.toLongOrNull() ?: return Whole).coerceAtMost(total - 1)
                    if (start >= total || end < start) Unsatisfiable else Part(start, end)
                }
            }
        }
    }
}

// ============================================================================ LanHttp.kt

/**
 * Plain HTTP to a device on the local network (GitHub #239), for what speaks UPnP: its description and its SOAP actions.
 *
 * UPnP has no https. Android refuses an app's plain http by default from target SDK 28 (a network security config can't
 * name "the local network", only domains), and OkHttp keeps to that: it failed with "CLEARTEXT communication … not
 * permitted", so no UPnP speaker's description could be read and none was listed. A socket of Prism's own isn't under
 * that rule, so this goes through one for addresses [Describe.isLocalLink] calls local, and hands everything else on to
 * OkHttp as before: the rest of Prism stays https only.
 */
object LanHttp : Interceptor {
    /** A description or a SOAP answer: small. Anything longer isn't what was asked for. */
    private const val MAX_BODY = 2 * 1024 * 1024
    private const val MAX_HEAD = 64 * 1024

    /** A call without its own time limit still ends (a device that trickles bytes would otherwise never let go). */
    private val DEFAULT_LIMIT_MS = TimeUnit.SECONDS.toMillis(10)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!Describe.isLocalLink(request.url.toString())) return chain.proceed(request)
        val limitNs = chain.call().timeout().timeoutNanos()
        val limitMs = if (limitNs > 0) TimeUnit.NANOSECONDS.toMillis(limitNs) else DEFAULT_LIMIT_MS
        val until = System.currentTimeMillis() + limitMs
        return exchange(request, chain.connectTimeoutMillis(), chain.readTimeoutMillis(), until) { chain.call().isCanceled() }
    }

    /** Asked before any other interceptor on the client: a device on the local network is nobody else's to answer. */
    fun OkHttpClient.Builder.lanFirst() = apply { interceptors().add(0, LanHttp) }

    private fun exchange(request: Request, connectMs: Int, readMs: Int, until: Long, cancelled: () -> Boolean): Response {
        val url = request.url
        Socket().use { socket ->
            val connect = minOf(if (connectMs > 0) connectMs.toLong() else DEFAULT_LIMIT_MS, left(until))
            socket.connect(InetSocketAddress(InetAddress.getByName(url.host), url.port), connect.toInt())
            socket.tcpNoDelay = true
            socket.soTimeout = minOf(if (readMs > 0) readMs.toLong() else DEFAULT_LIMIT_MS, left(until)).toInt()
            val out = socket.getOutputStream()
            out.write(head(request))
            request.body?.let { b -> Buffer().also(b::writeTo).let { out.write(it.readByteArray()) } }
            out.flush()
            val input = socket.getInputStream().buffered()
            val check = { if (cancelled()) throw IOException("Canceled"); if (left(until) <= 1) throw SocketTimeoutException("No whole answer from ${url.host}") }
            while (true) {
                check()
                val status = statusLine(line(input, check))
                val headers = headers(input, check)
                // 100 Continue and the like: the real answer follows.
                if (status.code in 100..199) continue
                val noBody = request.method == "HEAD" || status.code == 204 || status.code == 304
                val bytes = if (noBody) ByteArray(0) else body(input, headers, check)
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(status.code)
                    .message(status.message)
                    .headers(headers)
                    .body(bytes.toResponseBody(headers["Content-Type"]?.toMediaTypeOrNull()))
                    .build()
            }
        }
    }

    private fun left(until: Long) = (until - System.currentTimeMillis()).coerceAtLeast(1)

    private fun head(request: Request): ByteArray {
        val url = request.url
        val host = (if (url.host.contains(':')) "[${url.host}]" else url.host) + (if (url.port != 80) ":${url.port}" else "")
        val query = url.encodedQuery?.let { "?$it" }.orEmpty()
        val b = StringBuilder("${request.method} ${url.encodedPath}$query HTTP/1.1\r\n")
        b.append("Host: ").append(host).append("\r\n")
        for ((name, value) in request.headers) {
            if (name.equals("Host", true) || name.equals("Connection", true)) continue
            b.append(name).append(": ").append(value).append("\r\n")
        }
        request.body?.let { body ->
            body.contentType()?.let { if (request.header("Content-Type") == null) b.append("Content-Type: ").append(it).append("\r\n") }
            b.append("Content-Length: ").append(body.contentLength()).append("\r\n")
        }
        b.append("Connection: close\r\n\r\n")
        return b.toString().toByteArray(Charsets.UTF_8)
    }

    private class Status(val code: Int, val message: String)

    private fun statusLine(line: String): Status {
        if (!line.startsWith("HTTP/1.", ignoreCase = true)) throw IOException("Not an HTTP answer")
        val parts = line.split(' ', limit = 3)
        val code = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 100..599 } ?: throw IOException("Not an HTTP answer")
        return Status(code, parts.getOrNull(2).orEmpty())
    }

    private fun headers(input: InputStream, check: () -> Unit): Headers {
        val b = Headers.Builder()
        var read = 0
        while (true) {
            val l = line(input, check)
            if (l.isEmpty()) return b.build()
            read += l.length
            if (read > MAX_HEAD) throw IOException("Answer's headers are too long")
            // A device's odd header isn't worth losing its answer for.
            runCatching { b.addLine(l) }
        }
    }

    /** One line, without its line end (some devices end lines with \n alone). A byte a second doesn't outlast the call's limit. */
    private fun line(input: InputStream, check: () -> Unit): String {
        val b = ByteArrayOutputStream()
        while (true) {
            check()
            val c = input.read()
            if (c < 0) { if (b.size() == 0) throw EOFException("The device closed the connection"); break }
            if (c == '\n'.code) break
            b.write(c)
            if (b.size() > MAX_HEAD) throw IOException("Answer's line is too long")
        }
        return b.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r")
    }

    private fun Headers.Builder.addLine(line: String) {
        val i = line.indexOf(':')
        if (i > 0) addUnsafeNonAscii(line.substring(0, i).trim(), line.substring(i + 1).trim())
    }

    private fun body(input: InputStream, headers: Headers, check: () -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val length = headers["Content-Length"]?.trim()?.toLongOrNull()
        when {
            headers["Transfer-Encoding"]?.contains("chunked", ignoreCase = true) == true -> {
                while (true) {
                    check()
                    val size = line(input, check).substringBefore(';').trim().toIntOrNull(16)?.takeIf { it >= 0 } ?: throw IOException("Bad chunk size")
                    if (size == 0) break
                    copy(input, out, size.toLong(), exact = true, check = check)
                    line(input, check)
                }
            }
            length != null -> copy(input, out, length, exact = true, check = check)
            // No length given: to the end of the connection.
            else -> copy(input, out, MAX_BODY.toLong(), exact = false, check = check)
        }
        return out.toByteArray()
    }

    private fun copy(input: InputStream, out: ByteArrayOutputStream, count: Long, exact: Boolean, check: () -> Unit) {
        if (exact && out.size() + count > MAX_BODY) throw IOException("Answer's too long")
        val buf = ByteArray(8192)
        var left = count
        while (left > 0) {
            check()
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) {
                if (exact) throw EOFException("The device's answer stopped short")
                return
            }
            out.write(buf, 0, n)
            left -= n
        }
    }
}

// ============================================================================ LinkCrypto.kt

/*
 * The Prism link's security (1.8.0, plan-1.8.0 §4): what lets a phone send its sign-in to a TV across a home network.
 * - Pairing: an X25519 key agreement, confirmed by the six-digit code shown on the TV in twenty rounds of commitments
 *   (Bluetooth's passkey entry), so someone in the middle can't try codes offline: each wrong bit is caught live.
 * - Every connection after: fresh X25519 keys, both sides proving they hold the pairing's key, then every message
 *   sealed with AES-GCM under per-direction keys and a counter (a replayed, reordered or altered message is refused).
 */

/** X25519 (RFC 7748), in plain Kotlin: Android's own is only on 12 and later, and many TVs run 9 to 11. */
object X25519 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24: BigInteger = BigInteger.valueOf(121_665)
    private val BASE = ByteArray(32).also { it[0] = 9 }
    private val random = SecureRandom()

    fun newPrivateKey(): ByteArray = ByteArray(32).also { random.nextBytes(it) }
    fun publicKey(privateKey: ByteArray): ByteArray = scalarMult(privateKey, BASE)

    /** The shared secret of [privateKey] and the other side's [publicKey]; null for a key that would make it all zeros. */
    fun shared(privateKey: ByteArray, publicKey: ByteArray): ByteArray? =
        scalarMult(privateKey, publicKey).takeUnless { s -> s.all { it == 0.toByte() } }

    fun scalarMult(scalar: ByteArray, u: ByteArray): ByteArray {
        require(scalar.size == 32 && u.size == 32)
        val k = scalar.copyOf().also { it[0] = (it[0].toInt() and 248).toByte(); it[31] = ((it[31].toInt() and 127) or 64).toByte() }
        val x1 = decode(u.copyOf().also { it[31] = (it[31].toInt() and 127).toByte() })
        var x2 = BigInteger.ONE; var z2 = BigInteger.ZERO; var x3 = x1; var z3 = BigInteger.ONE
        var swap = 0
        for (t in 254 downTo 0) {
            val kt = (k[t / 8].toInt() shr (t % 8)) and 1
            swap = swap xor kt
            if (swap == 1) { val tx = x2; x2 = x3; x3 = tx; val tz = z2; z2 = z3; z3 = tz }
            swap = kt
            val a = x2.add(z2).mod(P); val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P); val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P); val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P); val cb = c.multiply(b).mod(P)
            x3 = da.add(cb).pow(2).mod(P)
            z3 = x1.multiply(da.subtract(cb).pow(2)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e))).mod(P)
        }
        if (swap == 1) { x2 = x3; z2 = z3 }
        return encode(x2.multiply(z2.modPow(P.subtract(BigInteger.valueOf(2)), P)).mod(P))
    }

    private fun decode(le: ByteArray) = BigInteger(1, le.reversedArray())
    private fun encode(n: BigInteger): ByteArray {
        val be = n.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        return ByteArray(32).also { out -> be.reversedArray().copyInto(out) }
    }
}

object LinkKeys {
    private val random = SecureRandom()

    fun nonce(): ByteArray = ByteArray(16).also { random.nextBytes(it) }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    /** HKDF with SHA-256 (RFC 5869): [length] bytes of key from [ikm]. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray {
        val prk = hmac(salt.takeIf { it.isNotEmpty() } ?: ByteArray(32), ikm)
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (out.size() < length) {
            t = hmac(prk, t + info.toByteArray() + byteArrayOf(i.toByte()))
            out.write(t); i++
        }
        return out.toByteArray().copyOf(length)
    }

    fun same(a: ByteArray, b: ByteArray) = MessageDigest.isEqual(a, b)

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray? = runCatching {
        require(s.length % 2 == 0)
        ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }.getOrNull()

    /** The pairing's key, from the key agreement and everything both sides said ([transcript]). */
    fun pairingKey(shared: ByteArray, transcript: String): ByteArray = hkdf(shared, "prism-pair".toByteArray(), "prism-pair|$transcript", 32)

    /** One connection's two keys (caller → receiver, receiver → caller), from its key agreement and the pairing key. */
    fun sessionKeys(shared: ByteArray, pairingKey: ByteArray, transcript: String): Pair<ByteArray, ByteArray> {
        val k = hkdf(shared, pairingKey, "prism-session|$transcript", 64)
        return k.copyOfRange(0, 32) to k.copyOfRange(32, 64)
    }

    /** Proof of holding [pairingKey] in this connection ([side] "c" for the caller, "s" for the receiver). */
    fun proof(pairingKey: ByteArray, side: String, transcript: String): String = hex(hmac(pairingKey, "prism-auth|$side|$transcript".toByteArray()))
}

/**
 * Pairing by code (Bluetooth's passkey entry): the code's twenty bits are confirmed one by one, each side committing to a
 * fresh random number and the bit before either reveals. Someone in the middle has to commit before learning a bit,
 * so each round catches them with even odds: 2⁻²⁰ to get through all twenty, live, once per try (and tries are
 * limited). [side] is "c" for the caller, "s" for the receiver; [own] and [other] are the two public keys.
 */
object Passkey {
    const val ROUNDS = 20

    fun bit(code: String, round: Int): Int = ((code.toIntOrNull() ?: 0) shr round) and 1

    fun commit(nonce: ByteArray, side: String, own: ByteArray, other: ByteArray, bit: Int): String =
        LinkKeys.hex(LinkKeys.hmac(nonce, "$side|".toByteArray() + own + other + byteArrayOf(bit.toByte())))

    /** Whether [revealed] opens the other side's [commitment] with [bit] (the bit of the code this side holds). */
    fun opens(commitment: String, revealed: ByteArray, side: String, theirs: ByteArray, mine: ByteArray, bit: Int): Boolean =
        LinkKeys.same(commit(revealed, side, theirs, mine, bit).toByteArray(), commitment.toByteArray())
}

/**
 * One connection's sealing: each message is AES-GCM under this direction's key, its nonce the message's number. The
 * receiving side expects the numbers in order, so a message played again, dropped or swapped fails to open.
 */
class SealedChannel(private val sendKey: ByteArray, private val receiveKey: ByteArray) {
    private var sent = 0L
    private var received = 0L

    @Synchronized fun seal(plain: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, sendKey, sent++).doFinal(plain)

    /** The message, or null if it doesn't open (altered, replayed, out of order, or not for this key). */
    @Synchronized fun open(sealed: ByteArray): ByteArray? =
        runCatching { cipher(Cipher.DECRYPT_MODE, receiveKey, received).doFinal(sealed) }.getOrNull()?.also { received++ }

    private fun cipher(mode: Int, key: ByteArray, counter: Long): Cipher {
        val iv = ByteArray(12)
        for (i in 0 until 8) iv[4 + i] = (counter shr (56 - 8 * i)).toByte()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
    }
}

// ============================================================================ MediaServer.kt

/**
 * Serves songs to renderers on the local network: `GET/HEAD /cast/<token>/<key>` with Range support and the DLNA
 * headers TVs look for. [token] is new for every cast session, so a link only works while it's being cast, and only
 * the few songs around the one playing are on offer at a time.
 */
class MediaServer(preferredPort: Int = PORT) {
    @Volatile var token: String = newToken()
        private set
    private val bodies = object : LinkedHashMap<String, CastBody>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CastBody>?) = size > KEEP
    }
    /** Requests served, for the log and tests: "GET key bytes=a-b". */
    val log = java.util.concurrent.ConcurrentLinkedQueue<String>()

    private val http = HttpServer("prism-cast", preferredPort, maxBody = 0, handler = ::handle)

    val port: Int get() = http.port

    fun start(): Boolean = http.start()

    fun stop() {
        http.stop()
        synchronized(bodies) { bodies.clear() }
    }

    /** A new session: links from the last one stop working. */
    fun newSession() {
        token = newToken()
        synchronized(bodies) { bodies.clear() }
    }

    /** Offers [body] as [key] (e.g. "dQw4w9WgXcQ.wav"); returns its link as seen from [host] (this phone's address). */
    fun publish(key: String, body: CastBody, host: String): String {
        synchronized(bodies) { bodies[key] = body }
        return url(host, key)
    }

    fun url(host: String, key: String) = "http://$host:$port/cast/$token/$key"

    fun has(key: String) = synchronized(bodies) { bodies.containsKey(key) }

    private fun handle(req: HttpRequest, res: HttpResponse) {
        if (req.method != "GET" && req.method != "HEAD") { res.text(405, "GET only", mapOf("Allow" to "GET, HEAD")); return }
        val parts = req.path.removePrefix("/").split('/')
        if (parts.size != 3 || parts[0] != "cast" || parts[1] != token) { res.text(404, "Not found"); return }
        val key = parts[2]
        val body = synchronized(bodies) { bodies[key] } ?: run { res.text(404, "Not found"); return }
        val total = body.length
        val headers = linkedMapOf(
            "Content-Type" to body.mime,
            "Accept-Ranges" to "bytes",
            "Cache-Control" to "no-cache",
            "transferMode.dlna.org" to "Streaming",
            "contentFeatures.dlna.org" to ProtocolInfo.of(body.mime, body.converted).substringAfterLast(':'),
            "Server" to "Android UPnP/1.1 Prism/1.7",
        )
        val range = ByteRange.parse(req.header("range"), total)
        log += "${req.method} $key ${req.header("range") ?: "whole"}"
        when (range) {
            ByteRange.Unsatisfiable -> res.send(416, null, ByteArray(0), headers + ("Content-Range" to "bytes */$total"))
            ByteRange.Whole -> {
                val out = res.start(200, headers, total)
                if (req.method == "GET") body.write(0, total - 1, out)
                out.flush()
            }
            is ByteRange.Part -> {
                val out = res.start(206, headers + ("Content-Range" to "bytes ${range.start}-${range.end}/$total"), range.length)
                if (req.method == "GET") body.write(range.start, range.end, out)
                out.flush()
            }
        }
    }

    companion object {
        const val PORT = 47322
        private const val KEEP = 8
        private val random = SecureRandom()

        fun newToken(): String = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}

// ============================================================================ RemoteServer.kt

/** A browser paired with Prism's web remote. [id] is a short, harmless handle on it (from its key's hash). */
data class PairedBrowser(val id: String, val name: String, val pairedAt: Long, val lastSeen: Long)

/**
 * Who may use the web remote: browsers that entered the six-digit code shown on the phone get a long random key (a
 * cookie); only its hash is kept. Wrong codes are slowed down, and too many from one address, or in all, lock pairing
 * for a while (and, in all, change the code), so it can't be guessed.
 */
class RemoteAuth(private val store: Store, private val clock: () -> Long = System::currentTimeMillis) {
    /** Where pairings live (shared preferences on the phone). */
    interface Store {
        fun all(): Map<String, String>
        fun put(key: String, value: String)
        fun remove(key: String)
    }

    sealed interface PairResult {
        data class Paired(val token: String) : PairResult
        data object Wrong : PairResult
        data class Locked(val seconds: Long) : PairResult
    }

    private val random = SecureRandom()
    @Volatile var code: String = newCodeValue()
        private set
    private val failures = ConcurrentHashMap<String, Pair<Int, Long>>()
    private val recent = java.util.ArrayDeque<Long>()
    @Volatile private var lockedUntil = 0L
    /** Bumped when pairings or the code change, for the settings page. */
    val changes = AtomicInteger()

    private fun newCodeValue() = (100_000 + random.nextInt(900_000)).toString()

    fun newCode() {
        code = newCodeValue()
        changes.incrementAndGet()
    }

    @Synchronized
    fun pair(entered: String, name: String, from: String): PairResult {
        val now = clock()
        if (now < lockedUntil) return PairResult.Locked((lockedUntil - now + 999) / 1000)
        failures[from]?.let { (n, until) -> if (n >= PER_ADDRESS && now < until) return PairResult.Locked((until - now + 999) / 1000) }
        val digits = entered.filter { it.isDigit() }
        if (!MessageDigest.isEqual(digits.toByteArray(), code.toByteArray())) {
            val (n, _) = failures[from] ?: (0 to 0L)
            val count = n + 1
            // Locked a minute after five misses, then twice as long each time.
            val lock = if (count >= PER_ADDRESS) now + LOCK_MS * (1L shl (count - PER_ADDRESS).coerceAtMost(6)) else 0L
            failures[from] = count to lock
            recent.addLast(now)
            while (recent.isNotEmpty() && recent.first < now - WINDOW_MS) recent.removeFirst()
            if (recent.size >= IN_ALL) {
                recent.clear()
                lockedUntil = now + LOCK_MS
                newCode()
            }
            return PairResult.Wrong
        }
        failures.remove(from)
        val token = ByteArray(32).also { random.nextBytes(it) }.hex()
        store.put(KEY + hash(token), listOf(name.trim().take(60).ifBlank { "A browser" }, now, now).joinToString(SEP))
        // A code is good for one browser.
        newCode()
        return PairResult.Paired(token)
    }

    private val lastTouched = ConcurrentHashMap<String, Long>()

    /** The browser [token] belongs to, or null. Its "last used" moves on at most once a minute. */
    fun check(token: String?): PairedBrowser? {
        if (token.isNullOrBlank() || token.length != 64 || !token.all { it in '0'..'9' || it in 'a'..'f' }) return null
        val h = hash(token)
        val v = store.all()[KEY + h] ?: return null
        val b = parse(h, v) ?: return null
        val now = clock()
        if (now - (lastTouched[h] ?: 0L) > 60_000) {
            lastTouched[h] = now
            store.put(KEY + h, listOf(b.name, b.pairedAt, now).joinToString(SEP))
        }
        return b
    }

    fun browsers(): List<PairedBrowser> = store.all().filterKeys { it.startsWith(KEY) }
        .mapNotNull { (k, v) -> parse(k.removePrefix(KEY), v) }.sortedByDescending { it.lastSeen }

    fun forget(id: String) {
        store.all().keys.filter { it.startsWith(KEY) && it.removePrefix(KEY).startsWith(id) }.forEach { store.remove(it) }
        changes.incrementAndGet()
    }

    fun forgetAll() {
        store.all().keys.filter { it.startsWith(KEY) }.forEach { store.remove(it) }
        changes.incrementAndGet()
    }

    private fun parse(hash: String, v: String): PairedBrowser? {
        val p = v.split(SEP)
        if (p.size != 3) return null
        return PairedBrowser(hash.take(12), p[0], p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0)
    }

    companion object {
        private const val KEY = "b:"
        private const val SEP = "\u0001"
        const val PER_ADDRESS = 5
        const val IN_ALL = 20
        const val LOCK_MS = 60_000L
        const val WINDOW_MS = 10 * 60_000L

        fun hash(token: String): String = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).hex()
        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    }
}

/** What the web remote can see and do; the phone's side is [WebRemote], tests have their own. Answers are JSON. */
interface RemoteApi {
    fun phoneName(): String
    fun state(): String
    /** "play", "pause", "toggle", "next", "previous", "seek" (ms), "volume" (0–100), "shuffle", "repeat". */
    fun control(action: String, value: Long?): Boolean
    /** "jump" / "remove" ([index]), "move" ([index] to [to]). */
    fun queue(action: String, index: Int, to: Int): Boolean
    fun search(query: String): String
    /** [song] as the page got it from [search]; [mode] "now", "next" or "later". */
    fun play(song: JsonObject, mode: String): Boolean
    fun lyrics(): String
    /** A local song's cover: its type and bytes. */
    fun art(id: String): Pair<String, ByteArray>?
    /** A counter that moves on whenever what's playing changes; [awaitChange] waits for it to move past [seen]. */
    fun awaitChange(seen: Long, timeoutMs: Long): Long
}

/**
 * The web remote's HTTP side: the page (from [asset]), pairing, and the API, on the local network only. Every request
 * must name this phone by address (a page elsewhere pointing its own domain here is turned away), every API call but
 * pairing needs a paired browser's key, and every change needs the `X-Prism` header, which other sites' pages can't
 * send here without asking first (and they aren't answered).
 */
class RemoteServer(
    private val auth: RemoteAuth,
    private val api: RemoteApi,
    private val asset: (String) -> ByteArray?,
    port: Int = PORT,
    /** Wrong codes wait this long before the answer. */
    private val wrongDelayMs: Long = 700,
) {
    private val http = HttpServer("prism-remote", port, maxBody = 16 * 1024, handler = ::handle)
    private val streams = AtomicInteger()
    private val json = Json { ignoreUnknownKeys = true }

    val port: Int get() = http.port
    val running: Boolean get() = http.running

    fun start(): Boolean = http.start()
    fun stop() = http.stop()

    private val security = mapOf(
        "Content-Security-Policy" to "default-src 'self'; img-src 'self' data: https://*.ytimg.com https://*.googleusercontent.com https://*.ggpht.com; " +
            "style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
        "X-Frame-Options" to "DENY",
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to "no-referrer",
        "Cache-Control" to "no-store",
    )

    private fun handle(req: HttpRequest, res: HttpResponse) {
        if (!Lan.hostIsLocalName(req.header("host"))) { res.text(403, "Open Prism's remote by the phone's address", security); return }
        val path = req.path
        if (!path.startsWith("/api/")) { page(path, res); return }
        val change = req.method == "POST"
        if (req.method != "GET" && !change) { res.text(405, "", security + ("Allow" to "GET, POST")); return }
        if (change && req.header("x-prism") != "1") { res.json(403, """{"error":"header"}""", security); return }
        when (path) {
            "/api/hello" -> {
                val paired = auth.check(req.cookie(COOKIE)) != null
                res.json(200, """{"paired":$paired,"name":${q(api.phoneName())},"version":$VERSION}""", security)
                return
            }
            "/api/pair" -> { if (change) pair(req, res) else res.text(405, "", security); return }
        }
        if (auth.check(req.cookie(COOKIE)) == null) { res.json(401, """{"error":"pair"}""", security); return }
        val body = if (change) runCatching { json.parseToJsonElement(req.bodyText) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap()) else null
        when {
            path == "/api/state" && !change -> res.json(200, api.state(), security)
            path == "/api/events" && !change -> events(res)
            path == "/api/lyrics" && !change -> res.json(200, api.lyrics(), security)
            path == "/api/search" && !change -> res.json(200, api.search(req.query["q"].orEmpty().take(200)), security)
            path == "/api/art" && !change -> {
                val a = api.art(req.query["id"].orEmpty())
                if (a == null) res.text(404, "", security) else res.send(200, a.first, a.second, security - "Cache-Control" + ("Cache-Control" to "max-age=3600"))
            }
            path == "/api/control" && change -> {
                val action = body!!.str("action") ?: return res.json(400, """{"error":"action"}""", security)
                ok(res, api.control(action, body["value"]?.jsonPrimitive?.longOrNull))
            }
            path == "/api/queue" && change -> {
                val action = body!!.str("action") ?: return res.json(400, """{"error":"action"}""", security)
                ok(res, api.queue(action, body.int("index") ?: -1, body.int("to") ?: -1))
            }
            path == "/api/play" && change -> {
                val song = body!!["song"] as? JsonObject ?: return res.json(400, """{"error":"song"}""", security)
                ok(res, api.play(song, body.str("mode") ?: "now"))
            }
            path == "/api/forget" && change -> {
                auth.check(req.cookie(COOKIE))?.let { auth.forget(it.id) }
                res.json(200, """{"ok":true}""", security + ("Set-Cookie" to "$COOKIE=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict"))
            }
            else -> res.json(404, """{"error":"unknown"}""", security)
        }
    }

    private fun ok(res: HttpResponse, done: Boolean) = res.json(if (done) 200 else 409, """{"ok":$done}""", security)

    private fun pair(req: HttpRequest, res: HttpResponse) {
        val body = runCatching { json.parseToJsonElement(req.bodyText) as? JsonObject }.getOrNull()
        val code = body?.str("code").orEmpty()
        val name = body?.str("name").orEmpty()
        when (val r = auth.pair(code, name, req.remote.hostAddress ?: "?")) {
            is RemoteAuth.PairResult.Paired -> res.json(200, """{"ok":true}""",
                security + ("Set-Cookie" to "$COOKIE=${r.token}; Path=/; Max-Age=31536000; HttpOnly; SameSite=Strict"))
            RemoteAuth.PairResult.Wrong -> {
                Thread.sleep(wrongDelayMs)
                res.json(403, """{"error":"code"}""", security)
            }
            is RemoteAuth.PairResult.Locked -> res.json(429, """{"error":"locked","seconds":${r.seconds}}""", security + ("Retry-After" to r.seconds.toString()))
        }
    }

    /** Server-sent events: the state now, then whenever it changes (and every few seconds regardless). */
    private fun events(res: HttpResponse) {
        if (streams.incrementAndGet() > MAX_STREAMS) {
            streams.decrementAndGet()
            res.json(503, """{"error":"busy"}""", security)
            return
        }
        try {
            val out = res.start(200, security + mapOf("Content-Type" to "text/event-stream; charset=utf-8", "X-Accel-Buffering" to "no"), null)
            out.write("retry: 3000\n\n".toByteArray())
            out.flush()
            var seen = -1L
            while (http.running && !Thread.currentThread().isInterrupted) {
                val now = api.awaitChange(seen, if (seen < 0) 0 else HEARTBEAT_MS)
                if (!http.running || Thread.currentThread().isInterrupted) break
                // Changes come in bursts (a skip changes the song, the queue and the playhead): one message for them.
                if (now != seen && seen >= 0) Thread.sleep(80)
                if (!http.running || Thread.currentThread().isInterrupted) break
                seen = maxOf(now, api.awaitChange(-2, 0))
                out.write(("event: state\ndata: " + api.state().replace("\n", "") + "\n\n").toByteArray())
                out.flush()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            streams.decrementAndGet()
        }
    }

    private fun page(path: String, res: HttpResponse) {
        val name = when (path) { "/", "/index.html" -> "index.html"; else -> path.removePrefix("/") }
        if (name.contains("..") || name.contains('/') || name.contains('\\')) { res.text(404, "", security); return }
        val type = when (name.substringAfterLast('.')) {
            "html" -> "text/html; charset=utf-8"; "js" -> "text/javascript; charset=utf-8"; "css" -> "text/css; charset=utf-8"
            "svg" -> "image/svg+xml"; "png" -> "image/png"; "json" -> "application/manifest+json"; "ttf" -> "font/ttf"
            else -> { res.text(404, "", security); return }
        }
        val bytes = asset(name) ?: run { res.text(404, "", security); return }
        res.send(200, type, bytes, security)
    }

    private fun JsonObject.str(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toIntOrNull()

    companion object {
        const val PORT = 47320
        const val COOKIE = "prism_remote"
        const val VERSION = 1
        private const val MAX_STREAMS = 6
        private const val HEARTBEAT_MS = 5_000L

        /** A JSON string literal. */
        fun q(s: String): String = Json.encodeToString(kotlinx.serialization.json.JsonPrimitive(s))
    }
}

// ============================================================================ RendererLink.kt

/** What a song being sent is, for a device that wants it as data rather than as DIDL-Lite (Google Cast). */
data class CastMedia(
    val title: String,
    val artist: String,
    val album: String?,
    val artUrl: String?,
    /** The MIME type it's served as ("audio/wav", "audio/mpeg"…). */
    val mime: String,
    val durationMs: Long,
)

/**
 * The device on the other end of Prism Connect, however it's spoken to: a UPnP / DLNA renderer ([RendererControl]) or a
 * Google Cast device ([GoogleCastLink]). [Cast] drives either the same way: load a song, play, pause, seek, and poll
 * where it is.
 */
interface RendererLink {
    /** Hands it [url] to play (paused until [play]). [didl] is the song as DIDL-Lite, [media] the same as data. */
    suspend fun load(url: String, didl: String, media: CastMedia)

    /** For gapless moves on: the song after this one. Throws where the device has no such thing. */
    suspend fun loadNext(url: String, didl: String, media: CastMedia)

    suspend fun play()
    suspend fun pause()
    suspend fun stop()
    suspend fun seek(ms: Long)

    /** Whether it's playing, paused, stopped… (asks it afresh). */
    suspend fun transport(): TransportInfo

    /** The track it has and where it is in it (as of the last [transport] for devices that report both at once). */
    suspend fun position(): PositionInfo

    /** 0–100, or null when it doesn't say. */
    suspend fun volume(): Int?
    suspend fun setVolume(v: Int)

    /** The MIME types it plays; empty when it won't say. */
    suspend fun sinkMimes(): Set<String>

    /** Casting is over: whatever it showed for Prism goes away, and any connection is closed. */
    suspend fun close() {}
}
