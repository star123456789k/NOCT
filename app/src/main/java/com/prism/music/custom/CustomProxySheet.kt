package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.prism.music.ui.components.PrismTextField
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianStrokeTier
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.prism.music.trBi
import com.prism.music.ui.components.PrismSheet
import com.prism.music.ui.theme.LocalContainer
import kotlinx.coroutines.launch

/**
 * 한국 사용자·무료 티어용 내장 검색·탐색 전용 프록시 설정 바텀시트.
 * HTTP / SOCKS5 주소·포트·인증 정보를 직접 입력하고 즉시 연결 테스트를 수행할 수 있습니다.
 */
@Composable
fun CustomProxySheet(
    enableOnSave: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val container = LocalContainer.current
    val clipboard = LocalClipboardManager.current
    val current = CustomProxyManager.rememberProxyConfig()
    val scope = rememberCoroutineScope()

    var quickInput by remember { mutableStateOf("") }
    var parsedInfo by remember { mutableStateOf<CustomProxyManager.ParsedProxyInput?>(null) }
    var protocol by remember(current) { mutableStateOf(current.protocol) }
    var host by remember(current) { mutableStateOf(current.host) }
    var portText by remember(current) { mutableStateOf(current.port.toString()) }
    var username by remember(current) { mutableStateOf(current.username) }
    var password by remember(current) { mutableStateOf(current.password) }
    var showPassword by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<CustomProxyManager.ProxyTestResult?>(null) }

    fun applyParsedInput(parsed: CustomProxyManager.ParsedProxyInput, clearQuickInput: Boolean = false) {
        protocol = parsed.protocol
        host = parsed.host
        portText = parsed.port.toString()
        username = parsed.username
        password = parsed.password
        parsedInfo = parsed
        testResult = null
        if (clearQuickInput) quickInput = ""
    }

    val parsedPort = portText.trim().toIntOrNull() ?: -1
    val candidate = CustomProxyManager.ProxyConfig(
        enabled = if (enableOnSave) true else current.enabled,
        protocol = protocol,
        host = host,
        port = parsedPort.coerceIn(1, 65535),
        username = username,
        password = password,
    )
    val portValid = parsedPort in 1..65535
    val canTestOrSave = host.trim().isNotBlank() && portValid && candidate.isAddressValid()

    val cs = MaterialTheme.colorScheme

    PrismSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = cs.primaryContainer,
                    modifier = Modifier.size(38.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = cs.onPrimaryContainer,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = trBi("검색·탐색 전용 프록시", "Search & browse proxy"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = trBi("검색과 홈·탐색만 경유하고 오디오는 직접 연결돼요", "Routes only search/home/browse while keeping audio streams direct"),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            val infoShape = RoundedCornerShape(6.dp)
            Surface(
                shape = infoShape,
                color = ObsidianColors.SurfaceLevel1,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .obsidianSpecularStroke(infoShape, ObsidianStrokeTier.Level1),
            ) {
                Text(
                    text = trBi(
                        "한국 무료 티어·지역 제한 우회용 기능입니다. http://, socks5://, wireguard://(wg://) 주소 또는 WireGuard/wireproxy 설정 텍스트를 붙여넣으면 자동으로 채워집니다. 음원 스트리밍과 다운로드에는 프록시가 적용되지 않습니다.",
                        "Helps bypass regional/free-tier search restrictions. Paste http://, socks5://, wireguard://(wg://) URLs or WireGuard/wireproxy configs to auto-fill. Audio streaming and downloads always stay direct.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }

            // URL / WireGuard / wireproxy 빠른 붙여넣기 입력창
            PrismTextField(
                value = quickInput,
                onValueChange = { raw ->
                    quickInput = raw
                    CustomProxyManager.parseProxyInput(raw, protocol)?.let { parsed ->
                        applyParsedInput(parsed)
                    }
                },
                label = { Text(trBi("프록시 URL · WireGuard 설정 붙여넣기", "Paste proxy URL or WireGuard config")) },
                placeholder = { Text("socks5://127.0.0.1:1080 · wireguard://... · wg://...") },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = {
                        val candidateText = quickInput.ifBlank {
                            clipboard.getText()?.text.orEmpty()
                        }
                        if (candidateText.isNotBlank()) {
                            quickInput = candidateText
                            val parsed = CustomProxyManager.parseProxyInput(candidateText, protocol)
                            if (parsed != null) {
                                applyParsedInput(parsed)
                            } else {
                                parsedInfo = null
                                testResult = CustomProxyManager.ProxyTestResult.Failure(
                                    trBi(
                                        "인식할 수 없는 프록시 URL 또는 설정 형식입니다.",
                                        "Could not recognize proxy URL or config format.",
                                    ),
                                )
                            }
                        }
                    }) {
                        Text(
                            text = trBi("적용", "Apply"),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_url_input"),
            )

            AnimatedVisibility(visible = parsedInfo != null) {
                val info = parsedInfo
                if (info != null) {
                    val isWg = info.kind == CustomProxyManager.ParsedProxyKind.WIREGUARD_PROFILE
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isWg) cs.tertiaryContainer.copy(alpha = 0.72f) else cs.secondaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("proxy_parsed_notice"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = info.note ?: trBi(
                                    "%s · %s:%d 자동 입력됨",
                                    "Auto-filled %s · %s:%d",
                                    info.protocol.label,
                                    info.host,
                                    info.port,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isWg) cs.onTertiaryContainer else cs.onSecondaryContainer,
                            )
                            if (isWg) {
                                FilledTonalButton(
                                    onClick = {
                                        protocol = CustomProxyManager.ProxyProtocol.SOCKS5
                                        host = "127.0.0.1"
                                        portText = "1080"
                                        username = ""
                                        password = ""
                                        parsedInfo = CustomProxyManager.ParsedProxyInput(
                                            protocol = CustomProxyManager.ProxyProtocol.SOCKS5,
                                            host = "127.0.0.1",
                                            port = 1080,
                                            kind = CustomProxyManager.ParsedProxyKind.DIRECT_PROXY,
                                            note = trBi(
                                                "로컬 WireGuard SOCKS5 브리지(127.0.0.1:1080)가 적용되었습니다. 포트만 다르면 아래에서 수정하세요.",
                                                "Applied local WireGuard SOCKS5 bridge (127.0.0.1:1080). Adjust the port below if yours differs.",
                                            ),
                                        )
                                        testResult = null
                                    },
                                    shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.testTag("proxy_wg_local_socks_btn"),
                                ) {
                                    Text(trBi("로컬 SOCKS5 적용 (127.0.0.1:1080)", "Use local SOCKS5 (127.0.0.1:1080)"))
                                }
                            }
                        }
                    }
                }
            }

            // 프로토콜 선택 (HTTP / SOCKS5)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CustomProxyManager.ProxyProtocol.entries.forEach { proto ->
                    val selected = protocol == proto
                    Surface(
                        onClick = {
                            val oldDefault = protocol.defaultPort.toString()
                            protocol = proto
                            if (portText.isBlank() || portText.trim() == oldDefault) {
                                portText = proto.defaultPort.toString()
                            }
                            testResult = null
                        },
                        shape = RoundedCornerShape(4.dp),
                        color = if (selected) cs.primaryContainer else cs.surfaceContainerHigh,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("proxy_proto_${proto.name.lowercase()}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = proto.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 호스트 + 포트 입력
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrismTextField(
                    value = host,
                    onValueChange = { raw ->
                        val looksStructured = raw.contains("://") ||
                            raw.contains('\n') ||
                            raw.contains('@') ||
                            raw.contains("endpoint", ignoreCase = true) ||
                            (raw.length - host.length >= 4 && raw.contains(':'))
                        val parsed = if (looksStructured) CustomProxyManager.parseProxyInput(raw, protocol) else null
                        if (parsed != null) {
                            applyParsedInput(parsed)
                        } else {
                            host = raw
                            testResult = null
                        }
                    },
                    label = { Text(trBi("프록시 호스트", "Proxy host")) },
                    placeholder = { Text(trBi("예: 127.0.0.1", "e.g. 127.0.0.1")) },
                    singleLine = true,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .weight(1.65f)
                        .testTag("proxy_host_input"),
                )
                PrismTextField(
                    value = portText,
                    onValueChange = { raw ->
                        portText = raw.filter { it.isDigit() }.take(5)
                        testResult = null
                    },
                    label = { Text(trBi("포트", "Port")) },
                    placeholder = { Text(protocol.defaultPort.toString()) },
                    singleLine = true,
                    isError = portText.isNotBlank() && !portValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .testTag("proxy_port_input"),
                )
            }

            // 선택 인증 정보 (아이디 / 비밀번호)
            PrismTextField(
                value = username,
                onValueChange = { username = it; testResult = null },
                label = { Text(trBi("사용자 이름 (선택)", "Username (optional)")) },
                singleLine = true,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_username_input"),
            )

            PrismTextField(
                value = password,
                onValueChange = { password = it; testResult = null },
                label = { Text(trBi("비밀번호 (선택)", "Password (optional)")) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Text(
                            text = if (showPassword) trBi("숨김", "Hide") else trBi("보기", "Show"),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_password_input"),
            )

            // 연결 테스트 결과 배지
            AnimatedVisibility(visible = testResult != null) {
                val res = testResult
                if (res != null) {
                    val isOk = res is CustomProxyManager.ProxyTestResult.Success
                    val containerColor = if (isOk) cs.primaryContainer.copy(alpha = 0.72f) else com.prism.music.ui.theme.obsidian.ObsidianColors.SurfaceLevel2
                    val contentColor = if (isOk) cs.onPrimaryContainer else com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError
                    val text = when (res) {
                        is CustomProxyManager.ProxyTestResult.Success -> res.message
                        is CustomProxyManager.ProxyTestResult.Failure -> res.reason
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = containerColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("proxy_test_result"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (!isOk) {
                                com.prism.music.ui.theme.obsidian.ObsidianMicroLedDot(color = contentColor)
                            }
                            Icon(
                                imageVector = if (isOk) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = contentColor,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // 하단 액션 버튼: 연결 테스트 + 저장
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        if (testing) return@FilledTonalButton
                        testing = true
                        testResult = null
                        scope.launch {
                            testResult = CustomProxyManager.testConnection(
                                candidate.copy(port = parsedPort.coerceAtLeast(0)),
                                baseClient = container.http,
                            )
                            testing = false
                        }
                    },
                    enabled = !testing && host.trim().isNotBlank() && portValid,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("proxy_test_button"),
                ) {
                    if (testing) {
                        com.prism.music.ui.theme.obsidian.NoctLoadingRing(
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(trBi("테스트 중…", "Testing…"))
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(trBi("연결 테스트", "Test connection"))
                    }
                }

                Button(
                    onClick = {
                        val saveEnabled = if (enableOnSave || !current.enabled) true else current.enabled
                        CustomProxyManager.updateConfig(
                            context,
                            candidate.copy(enabled = saveEnabled),
                        )
                        onDismiss()
                    },
                    enabled = canTestOrSave,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("proxy_save_button"),
                ) {
                    Text(if (enableOnSave || !current.enabled) trBi("저장하고 켜기", "Save & enable") else trBi("저장", "Save"))
                }
            }
        }
    }
}
