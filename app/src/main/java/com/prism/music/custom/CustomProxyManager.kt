package com.prism.music.custom

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.prism.music.trBi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.lang.ref.WeakReference
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 한국 사용자 및 무료 티어 환경을 위한 내장 검색·탐색 전용 프록시 관리자.
 *
 * - 사용자가 직접 입력한 HTTP / SOCKS5 프록시 서버(예: Proton VPN 로컬 프록시, 개인/공용 프록시 등)를
 *   YouTube Music의 검색(search)·탐색(browse)·추천(next) 요청에만 선택적으로 적용합니다.
 * - 오디오/영상 스트리밍(`StreamResolver`, `streamHttp`, `googlevideo`)과 다운로드·가사·AI 요청은
 *   직접 연결을 유지해 재생 지연이나 버퍼링에 영향을 주지 않습니다.
 */
object CustomProxyManager {

    const val PREFS_NAME = "star_proxy_prefs"

    private const val KEY_ENABLED = "proxy_enabled"
    private const val KEY_PROTOCOL = "proxy_protocol"
    private const val KEY_HOST = "proxy_host"
    private const val KEY_PORT = "proxy_port"
    private const val KEY_USERNAME = "proxy_username"
    private const val KEY_PASSWORD = "proxy_password"
    private const val PROXY_PASSWORD_SECRET_SLOT = "__proxy_password__"

    private const val TEST_URL = "https://music.youtube.com/generate_204"
    private const val TEST_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    enum class ProxyProtocol(val label: String, val defaultPort: Int) {
        HTTP("HTTP", 8080),
        SOCKS5("SOCKS5", 1080);

        companion object {
            fun fromName(raw: String?): ProxyProtocol =
                entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: HTTP
        }
    }

    data class ProxyConfig(
        val enabled: Boolean = false,
        val protocol: ProxyProtocol = ProxyProtocol.HTTP,
        val host: String = "",
        val port: Int = ProxyProtocol.HTTP.defaultPort,
        val username: String = "",
        val password: String = "",
    ) {
        val trimmedHost: String
            get() {
                val t = host.trim()
                return if (t.startsWith("[") && t.endsWith("]") && t.length >= 3) {
                    t.substring(1, t.length - 1).trim()
                } else {
                    t
                }
            }
        val trimmedUser: String get() = username.trim()

        /** 호스트와 포트 형식이 유효한지 검사합니다. */
        fun isAddressValid(): Boolean =
            trimmedHost.isNotBlank() &&
                port in 1..65535 &&
                trimmedHost.none { it.isWhitespace() || it == '/' || it == '@' || it == '[' || it == ']' }

        /** 프록시가 켜져 있고 주소도 유효해 실제 라우팅에 적용될 상태인지 여부입니다. */
        fun isActive(): Boolean = enabled && isAddressValid()

        /** 현재 설정을 Java [Proxy] 객체로 변환합니다. 비활성이거나 유효하지 않으면 [Proxy.NO_PROXY]를 반환합니다. */
        fun toJavaProxy(forceEnable: Boolean = false): Proxy {
            if ((!enabled && !forceEnable) || !isAddressValid()) return Proxy.NO_PROXY
            val javaType = when (protocol) {
                ProxyProtocol.HTTP -> Proxy.Type.HTTP
                ProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
            }
            return Proxy(javaType, InetSocketAddress.createUnresolved(trimmedHost, port))
        }

        fun summaryText(): String = when {
            !enabled && !isAddressValid() -> trBi("사용 안 함", "Off")
            !enabled -> trBi("꺼짐 · %s %s:%d", "Off · %s %s:%d", protocol.label, trimmedHost, port)
            !isAddressValid() -> trBi("켜짐 · 서버 주소 입력 필요", "On · Server address required")
            else -> trBi("%s · %s:%d (검색·탐색 전용)", "%s · %s:%d (Search & browse only)", protocol.label, trimmedHost, port)
        }

        override fun toString(): String =
            "ProxyConfig(enabled=$enabled, protocol=$protocol, host=$host, port=$port, username=$username, password=${if (password.isNotEmpty()) "[REDACTED]" else ""})"
    }

    enum class ParsedProxyKind {
        DIRECT_PROXY,
        WIREGUARD_PROFILE,
    }

    data class ParsedProxyInput(
        val protocol: ProxyProtocol,
        val host: String,
        val port: Int,
        val username: String = "",
        val password: String = "",
        val kind: ParsedProxyKind = ParsedProxyKind.DIRECT_PROXY,
        val label: String = "",
        val note: String? = null,
    ) {
        override fun toString(): String =
            "ParsedProxyInput(protocol=$protocol, host=$host, port=$port, username=$username, password=${if (password.isNotEmpty()) "[REDACTED]" else ""}, kind=$kind, label=$label, note=$note)"
    }

    sealed interface ProxyTestResult {
        data class Success(val latencyMs: Long, val statusCode: Int, val message: String) : ProxyTestResult
        data class Failure(val reason: String) : ProxyTestResult
    }

    @Volatile
    private var _flow: MutableStateFlow<ProxyConfig>? = null

    private val changeListeners = CopyOnWriteArrayList<() -> Unit>()
    private val boundClients = CopyOnWriteArrayList<WeakReference<OkHttpClient>>()

    @Volatile
    private var socksAuthInstalled = false

    fun addOnChangeListener(listener: () -> Unit) {
        changeListeners.addIfAbsent(listener)
    }

    private fun notifyConfigChanged() {
        val iterator = boundClients.iterator()
        while (iterator.hasNext()) {
            val ref = iterator.next()
            val client = ref.get()
            if (client == null) {
                boundClients.remove(ref)
            } else {
                runCatching { client.connectionPool.evictAll() }
            }
        }
        changeListeners.forEach { runCatching { it() } }
    }

    private fun getOrCreateFlow(context: Context): MutableStateFlow<ProxyConfig> {
        return _flow ?: synchronized(this) {
            _flow ?: MutableStateFlow(loadFromPrefs(context.applicationContext)).also {
                _flow = it
                syncSocksAuthenticator(it.value)
            }
        }
    }

    private fun loadFromPrefs(context: Context): ProxyConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val protocol = ProxyProtocol.fromName(prefs.getString(KEY_PROTOCOL, ProxyProtocol.HTTP.name))
        val secretPw = AiSecretStore.getApiKey(context, PROXY_PASSWORD_SECRET_SLOT)
        val legacyPw = prefs.getString(KEY_PASSWORD, "").orEmpty()
        val resolvedPw = when {
            secretPw.isNotBlank() -> {
                if (legacyPw.isNotEmpty()) prefs.edit().remove(KEY_PASSWORD).apply()
                secretPw
            }
            legacyPw.isNotBlank() -> {
                AiSecretStore.setApiKey(context, PROXY_PASSWORD_SECRET_SLOT, legacyPw)
                prefs.edit().remove(KEY_PASSWORD).apply()
                legacyPw
            }
            else -> ""
        }
        return ProxyConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            protocol = protocol,
            host = prefs.getString(KEY_HOST, "").orEmpty(),
            port = prefs.getInt(KEY_PORT, protocol.defaultPort).coerceIn(1, 65535),
            username = prefs.getString(KEY_USERNAME, "").orEmpty(),
            password = resolvedPw,
        )
    }

    fun currentConfig(context: Context): ProxyConfig = getOrCreateFlow(context).value

    fun flow(context: Context): StateFlow<ProxyConfig> = getOrCreateFlow(context).asStateFlow()

    @Composable
    fun rememberProxyConfig(): ProxyConfig {
        val context = LocalContext.current
        val state by flow(context).collectAsState()
        return state
    }

    fun updateConfig(context: Context, config: ProxyConfig) {
        val sanitized = config.copy(
            host = config.trimmedHost,
            port = config.port.coerceIn(1, 65535),
            username = config.username.trim(),
        )
        val appCtx = context.applicationContext
        AiSecretStore.setApiKey(appCtx, PROXY_PASSWORD_SECRET_SLOT, sanitized.password)
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, sanitized.enabled)
            .putString(KEY_PROTOCOL, sanitized.protocol.name)
            .putString(KEY_HOST, sanitized.host)
            .putInt(KEY_PORT, sanitized.port)
            .putString(KEY_USERNAME, sanitized.username)
            .remove(KEY_PASSWORD)
            .apply()
        getOrCreateFlow(appCtx).value = sanitized
        syncSocksAuthenticator(sanitized)
        notifyConfigChanged()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        updateConfig(context, currentConfig(context).copy(enabled = enabled))
    }

    fun reload(context: Context) {
        val appCtx = context.applicationContext
        val fresh = loadFromPrefs(appCtx)
        getOrCreateFlow(appCtx).value = fresh
        syncSocksAuthenticator(fresh)
        notifyConfigChanged()
    }

    /**
     * 검색·탐색(InnerTube browse/search/suggestions/next) 요청 전용 OkHttpClient를 생성합니다.
     * 동적 [ProxySelector]를 사용해 앱 재시작 없이 프록시 ON/OFF 및 주소 변경을 즉시 반영합니다.
     */
    fun buildBrowseHttpClient(base: OkHttpClient, context: Context): OkHttpClient {
        val appCtx = context.applicationContext
        val selector = object : ProxySelector() {
            override fun select(uri: URI?): MutableList<Proxy> {
                val cfg = currentConfig(appCtx)
                return mutableListOf(cfg.toJavaProxy())
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                // 연결 실패는 호출부(InnerTube / UI)에서 자연스럽게 에러 처리합니다.
            }
        }
        val httpProxyAuth = Authenticator { _, response ->
            val cfg = currentConfig(appCtx)
            if (!cfg.isActive() || cfg.protocol != ProxyProtocol.HTTP || cfg.trimmedUser.isBlank()) {
                return@Authenticator null
            }
            if (response.request.header("Proxy-Authorization") != null) {
                return@Authenticator null
            }
            val credential = Credentials.basic(cfg.trimmedUser, cfg.password)
            response.request.newBuilder()
                .header("Proxy-Authorization", credential)
                .build()
        }
        val client = base.newBuilder()
            .proxySelector(selector)
            .proxyAuthenticator(httpProxyAuth)
            .build()
        boundClients.add(WeakReference(client))
        return client
    }

    /**
     * `http://`, `socks5://`, `wireguard://`, `wg://` URL 또는 WireGuard/wireproxy 설정 블록,
     * `host:port` / `user:pass@host:port` 문자열을 파싱해 프록시 입력 필드로 변환합니다.
     */
    fun parseProxyInput(
        raw: String,
        fallbackProtocol: ProxyProtocol = ProxyProtocol.HTTP,
    ): ParsedProxyInput? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null

        val looksLikeIni = trimmed.contains('\n') ||
            trimmed.contains('\r') ||
            INI_SECTION_RE.containsMatchIn(trimmed) ||
            INI_KEY_RE.containsMatchIn(trimmed)
        if (looksLikeIni) {
            return parseWireGuardOrWireProxyIni(trimmed)
        }

        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx > 0) {
            val scheme = trimmed.substring(0, schemeIdx).trim().lowercase()
            if (scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
                return parseProxyUri(scheme, trimmed.substring(schemeIdx + 3))
            }
        }

        if (trimmed.any { it.isWhitespace() }) return null
        val atIdx = trimmed.lastIndexOf('@')
        val (userInfo, hostPort) = if (atIdx >= 0) {
            trimmed.substring(0, atIdx) to trimmed.substring(atIdx + 1)
        } else {
            "" to trimmed
        }
        val (host, port) = parseHostAndPort(hostPort, defaultPort = null) ?: return null
        val (username, password) = parseUserInfo(userInfo)
        return ParsedProxyInput(
            protocol = fallbackProtocol,
            host = host,
            port = port,
            username = username,
            password = password,
            kind = ParsedProxyKind.DIRECT_PROXY,
        )
    }

    private fun parseProxyUri(scheme: String, restRaw: String): ParsedProxyInput? {
        val kind: ParsedProxyKind
        val protocol: ProxyProtocol
        val defaultPort: Int
        when (scheme) {
            "http", "https" -> {
                kind = ParsedProxyKind.DIRECT_PROXY
                protocol = ProxyProtocol.HTTP
                defaultPort = 8080
            }
            "socks", "socks5", "socks5h", "socks4" -> {
                kind = ParsedProxyKind.DIRECT_PROXY
                protocol = ProxyProtocol.SOCKS5
                defaultPort = 1080
            }
            "wireguard", "wg" -> {
                kind = ParsedProxyKind.WIREGUARD_PROFILE
                protocol = ProxyProtocol.SOCKS5
                defaultPort = 51820
            }
            else -> return null
        }

        val hashIdx = restRaw.indexOf('#')
        val fragment = if (hashIdx >= 0) percentDecode(restRaw.substring(hashIdx + 1)).trim() else ""
        val beforeHash = if (hashIdx >= 0) restRaw.substring(0, hashIdx) else restRaw
        val beforeQuery = beforeHash.substringBefore('?')

        val atIdx = beforeQuery.lastIndexOf('@')
        val userInfo: String
        val authorityAndPath: String
        if (atIdx >= 0) {
            userInfo = beforeQuery.substring(0, atIdx)
            authorityAndPath = beforeQuery.substring(atIdx + 1)
        } else {
            userInfo = ""
            authorityAndPath = beforeQuery
        }

        val authority = authorityAndPath.substringBefore('/').trim()
        val (host, port) = parseHostAndPort(authority, defaultPort = defaultPort) ?: return null

        return if (kind == ParsedProxyKind.WIREGUARD_PROFILE) {
            ParsedProxyInput(
                protocol = ProxyProtocol.SOCKS5,
                host = host,
                port = port,
                username = "",
                password = "",
                kind = ParsedProxyKind.WIREGUARD_PROFILE,
                label = fragment,
                note = buildWireGuardNote(label = fragment, endpoint = "$host:$port"),
            )
        } else {
            val (username, password) = parseUserInfo(userInfo)
            ParsedProxyInput(
                protocol = protocol,
                host = host,
                port = port,
                username = username,
                password = password,
                kind = ParsedProxyKind.DIRECT_PROXY,
                label = fragment,
            )
        }
    }

    private fun parseWireGuardOrWireProxyIni(raw: String): ParsedProxyInput? {
        var section = ""
        var bindSection = ""
        var bindAddress: String? = null
        var bindUser = ""
        var bindPass = ""
        var wgEndpoint: String? = null

        for (rawLine in raw.lineSequence()) {
            val noComment = stripIniComment(rawLine).trim()
            if (noComment.isEmpty()) continue
            if (noComment.startsWith("[") && noComment.endsWith("]") && noComment.length >= 3) {
                section = noComment.substring(1, noComment.length - 1).trim().lowercase()
                continue
            }
            val eqIdx = noComment.indexOf('=')
            if (eqIdx <= 0) continue
            val key = noComment.substring(0, eqIdx).trim().lowercase()
            val value = noComment.substring(eqIdx + 1).trim()
            if (value.isEmpty()) continue

            when (section) {
                "socks5", "http" -> when (key) {
                    "bindaddress" -> {
                        if (bindAddress == null) {
                            bindSection = section
                            bindAddress = value
                        }
                    }
                    "username" -> if (bindSection == section || bindAddress == null) bindUser = value
                    "password" -> if (bindSection == section || bindAddress == null) bindPass = value
                }
                else -> if (key == "endpoint" && wgEndpoint == null) {
                    wgEndpoint = value
                }
            }
        }

        val localBind = bindAddress
        if (!localBind.isNullOrBlank()) {
            val proto = if (bindSection == "http") ProxyProtocol.HTTP else ProxyProtocol.SOCKS5
            val normalizedBind = if (localBind.startsWith(":")) "127.0.0.1$localBind" else localBind
            val (host, port) = parseHostAndPort(normalizedBind, defaultPort = proto.defaultPort) ?: return null
            return ParsedProxyInput(
                protocol = proto,
                host = host,
                port = port,
                username = bindUser,
                password = bindPass,
                kind = ParsedProxyKind.DIRECT_PROXY,
                label = if (proto == ProxyProtocol.HTTP) "wireproxy HTTP" else "wireproxy SOCKS5",
            )
        }

        val endpoint = wgEndpoint ?: return null
        val (host, port) = parseHostAndPort(endpoint, defaultPort = 51820) ?: return null
        return ParsedProxyInput(
            protocol = ProxyProtocol.SOCKS5,
            host = host,
            port = port,
            username = "",
            password = "",
            kind = ParsedProxyKind.WIREGUARD_PROFILE,
            label = "WireGuard",
            note = buildWireGuardNote(label = "WireGuard", endpoint = "$host:$port"),
        )
    }

    private fun stripIniComment(line: String): String {
        val hashIdx = line.indexOf('#')
        val semiIdx = line.indexOf(';')
        val cut = when {
            hashIdx >= 0 && semiIdx >= 0 -> minOf(hashIdx, semiIdx)
            hashIdx >= 0 -> hashIdx
            semiIdx >= 0 -> semiIdx
            else -> -1
        }
        return if (cut >= 0) line.substring(0, cut) else line
    }

    private fun parseHostAndPort(authority: String, defaultPort: Int?): Pair<String, Int>? {
        val s = authority.trim()
        if (s.isEmpty()) return null
        val host: String
        val port: Int
        if (s.startsWith("[")) {
            val closeIdx = s.indexOf(']')
            if (closeIdx <= 1) return null
            host = s.substring(1, closeIdx).trim()
            val after = s.substring(closeIdx + 1).trim()
            port = when {
                after.isEmpty() -> defaultPort ?: return null
                after.startsWith(":") -> after.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                else -> return null
            }
        } else {
            val firstColon = s.indexOf(':')
            val lastColon = s.lastIndexOf(':')
            when {
                firstColon < 0 -> {
                    host = s
                    port = defaultPort ?: return null
                }
                firstColon == lastColon -> {
                    host = s.substring(0, firstColon).trim()
                    port = s.substring(firstColon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                }
                else -> {
                    // 콜론이 2개 이상이면 대괄호 없는 IPv6 주소로 간주한다.
                    if (defaultPort == null) return null
                    host = s
                    port = defaultPort
                }
            }
        }
        if (host.isBlank() || host.any { it.isWhitespace() || it == '/' || it == '@' || it == '[' || it == ']' }) {
            return null
        }
        return host to port
    }

    private fun parseUserInfo(rawUserInfo: String): Pair<String, String> {
        if (rawUserInfo.isEmpty()) return "" to ""
        val colonIdx = rawUserInfo.indexOf(':')
        return if (colonIdx >= 0) {
            percentDecode(rawUserInfo.substring(0, colonIdx)) to percentDecode(rawUserInfo.substring(colonIdx + 1))
        } else {
            percentDecode(rawUserInfo) to ""
        }
    }

    private fun percentDecode(input: String): String {
        if (!input.contains('%')) return input
        val bytes = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%' && i + 2 < input.length) {
                val hi = Character.digit(input[i + 1], 16)
                val lo = Character.digit(input[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val chunk = ch.toString().toByteArray(Charsets.UTF_8)
            bytes.write(chunk)
            i++
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun buildWireGuardNote(label: String, endpoint: String): String {
        val header = if (label.isNotBlank()) "$label ($endpoint)" else endpoint
        return trBi(
            "WireGuard 프로필 [$header]을 인식했습니다. 내장 프록시는 HTTP/SOCKS5만 직접 연결하므로, WireProxy·WARP·NekoBox·v2rayNG 등의 로컬 SOCKS5 주소(예: 127.0.0.1:1080)를 사용하거나 아래 버튼으로 바로 적용하세요.",
            "Recognized WireGuard profile [$header]. Built-in proxy supports HTTP/SOCKS5 directly, so use a local SOCKS5 bridge (WireProxy, WARP, NekoBox, v2rayNG, e.g. 127.0.0.1:1080) or tap below to apply it.",
        )
    }

    private val INI_SECTION_RE = Regex("^\\s*\\[(?:Interface|Peer|Socks5|http)]\\s*$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val INI_KEY_RE = Regex("^\\s*(?:Endpoint|BindAddress)\\s*=", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    /**
     * 입력된 후보 프록시 설정으로 실제 YouTube Music 엔드포인트(`generate_204`) 연결 테스트를 수행합니다.
     * 프록시를 켜지 않은 상태에서도 저장 전/후에 바로 테스트할 수 있습니다.
     */
    suspend fun testConnection(
        config: ProxyConfig,
        baseClient: OkHttpClient? = null,
    ): ProxyTestResult = withContext(Dispatchers.IO) {
        if (!config.isAddressValid()) {
            return@withContext ProxyTestResult.Failure(
                trBi("호스트 주소와 포트(1~65535)를 올바르게 입력해 주세요.", "Please enter a valid host address and port (1–65535)."),
            )
        }
        val proxy = config.toJavaProxy(forceEnable = true)
        val registeredSocksTest = config.protocol == ProxyProtocol.SOCKS5 && config.trimmedUser.isNotBlank()
        if (registeredSocksTest) {
            synchronized(socksTestLock) {
                activeSocksTestConfigs.add(config)
            }
            ensureSocksAuthenticatorInstalled()
        }
        var ownedClient: OkHttpClient? = null
        try {
            val builder = (baseClient?.newBuilder() ?: OkHttpClient.Builder())
                .proxy(proxy)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .writeTimeout(8, TimeUnit.SECONDS)
                .followRedirects(false)
            if (config.protocol == ProxyProtocol.HTTP && config.trimmedUser.isNotBlank()) {
                builder.proxyAuthenticator { _, response ->
                    if (response.request.header("Proxy-Authorization") != null) null
                    else response.request.newBuilder()
                        .header("Proxy-Authorization", Credentials.basic(config.trimmedUser, config.password))
                        .build()
                }
            }
            val client = builder.build().also { if (baseClient == null) ownedClient = it }
            val req = Request.Builder()
                .url(TEST_URL)
                .get()
                .header("User-Agent", TEST_USER_AGENT)
                .build()
            val startNs = System.nanoTime()
            val code = suspendCancellableCoroutine { cont ->
                val call = client.newCall(req)
                cont.invokeOnCancellation { runCatching { call.cancel() } }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { res ->
                            if (cont.isActive) cont.resume(res.code)
                        }
                    }
                })
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            when {
                code in 200..399 -> ProxyTestResult.Success(
                    latencyMs = elapsedMs,
                    statusCode = code,
                    message = trBi("연결 성공 · %dms (HTTP %d)", "Connected · %dms (HTTP %d)", elapsedMs, code),
                )
                code == 407 -> ProxyTestResult.Failure(
                    trBi(
                        "프록시 인증 실패 (HTTP 407) — 사용자 이름과 비밀번호를 확인해 주세요.",
                        "Proxy authentication failed (HTTP 407) — check username and password.",
                    ),
                )
                else -> ProxyTestResult.Failure(
                    trBi(
                        "프록시 응답 오류 (HTTP %d) — 서버 설정을 확인해 주세요.",
                        "Proxy response error (HTTP %d) — check server settings.",
                        code,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            ProxyTestResult.Failure(
                trBi(
                    "연결 시간 초과 — 주소·포트 또는 HTTP/SOCKS5 프로토콜을 확인해 주세요.",
                    "Connection timed out — check host, port, or HTTP/SOCKS5 protocol.",
                ),
            )
        } catch (e: UnknownHostException) {
            ProxyTestResult.Failure(
                trBi("프록시 서버 주소를 찾을 수 없어요 — 호스트 이름을 확인해 주세요.", "Proxy host not found — please check the hostname."),
            )
        } catch (e: ConnectException) {
            ProxyTestResult.Failure(
                trBi(
                    "프록시 서버에 연결할 수 없어요 — VPN/프록시 실행 상태와 포트를 확인해 주세요.",
                    "Could not connect to proxy — check if your VPN/proxy is running and the port is open.",
                ),
            )
        } catch (e: IOException) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            ProxyTestResult.Failure(trBi("연결 실패: %s", "Connection failed: %s", detail))
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            ProxyTestResult.Failure(trBi("테스트 오류: %s", "Test error: %s", detail))
        } finally {
            if (registeredSocksTest) {
                synchronized(socksTestLock) {
                    activeSocksTestConfigs.remove(config)
                }
            }
            ownedClient?.let { client ->
                runCatching { client.dispatcher.executorService.shutdown() }
                runCatching { client.connectionPool.evictAll() }
            }
        }
    }

    private val socksTestLock = Any()
    private val activeSocksTestConfigs = mutableListOf<ProxyConfig>()

    internal fun matchesProxyEndpoint(
        config: ProxyConfig,
        requestingHost: String?,
        requestingSiteHostAddress: String?,
        requestingPort: Int,
    ): Boolean {
        if (config.protocol != ProxyProtocol.SOCKS5 || config.trimmedUser.isBlank()) return false
        if (requestingPort != config.port) return false
        val targetHost = config.trimmedHost.lowercase()
        val reqHost = requestingHost?.trim()?.trim('[', ']')?.lowercase().orEmpty()
        val siteAddr = requestingSiteHostAddress?.trim()?.trim('[', ']')?.lowercase().orEmpty()
        return (reqHost.isNotEmpty() && reqHost == targetHost) ||
            (siteAddr.isNotEmpty() && siteAddr == targetHost)
    }

    internal fun resolveSocksAuthentication(
        requestingProtocol: String?,
        requestingHost: String?,
        requestingSiteHostAddress: String?,
        requestingPort: Int,
        testConfigs: List<ProxyConfig>,
        activeConfig: ProxyConfig?,
    ): PasswordAuthentication? {
        if (!requestingProtocol.orEmpty().startsWith("SOCKS", ignoreCase = true)) return null
        val matchedTest = testConfigs.lastOrNull { cfg ->
            matchesProxyEndpoint(cfg, requestingHost, requestingSiteHostAddress, requestingPort)
        }
        if (matchedTest != null) {
            return PasswordAuthentication(matchedTest.trimmedUser, matchedTest.password.toCharArray())
        }
        val live = activeConfig?.takeIf { it.isActive() } ?: return null
        if (matchesProxyEndpoint(live, requestingHost, requestingSiteHostAddress, requestingPort)) {
            return PasswordAuthentication(live.trimmedUser, live.password.toCharArray())
        }
        return null
    }

    private fun syncSocksAuthenticator(config: ProxyConfig) {
        if (config.isActive() && config.protocol == ProxyProtocol.SOCKS5 && config.trimmedUser.isNotBlank()) {
            ensureSocksAuthenticatorInstalled()
        }
    }

    private fun ensureSocksAuthenticatorInstalled() {
        if (socksAuthInstalled) return
        synchronized(this) {
            if (socksAuthInstalled) return
            java.net.Authenticator.setDefault(object : java.net.Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? {
                    val tests = synchronized(socksTestLock) { activeSocksTestConfigs.toList() }
                    return resolveSocksAuthentication(
                        requestingProtocol = requestingProtocol,
                        requestingHost = requestingHost,
                        requestingSiteHostAddress = requestingSite?.hostAddress,
                        requestingPort = requestingPort,
                        testConfigs = tests,
                        activeConfig = _flow?.value,
                    )
                }
            })
            socksAuthInstalled = true
        }
    }

    /**
     * InnerTube 엔드포인트 중 검색·탐색 계열인지 판별합니다.
     * 오디오/영상 스트림(`player`) 및 계정 변경 요청은 프록시 대상에서 제외됩니다.
     */
    fun isBrowseOrSearchEndpoint(endpoint: String): Boolean {
        val clean = endpoint.trim().lowercase()
        return clean == "browse" ||
            clean == "search" ||
            clean == "next" ||
            clean == "music/get_search_suggestions"
    }
}
