package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.prism.music.ui.theme.PrismIcons
import androidx.compose.material3.Button
import com.prism.music.ui.theme.obsidian.NoctLoadingRing
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.prism.music.ui.components.PrismTextField
import com.prism.music.ui.components.PrismSwitch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.trBi
import com.prism.music.ui.screens.settings.ChoiceRow
import com.prism.music.ui.theme.LocalAppSettings
import com.prism.music.ui.theme.LocalContainer
import com.prism.music.ui.theme.LocalIsDark
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object AiTranslationSettingsUi {

    private enum class SlotVisualState {
        HEALTHY,
        COOLDOWN,
        KEY_ERROR,
        UNCONFIGURED,
    }

    private val StatusHealthyGreen = Color(0xFF22C55E)
    private val StatusCooldownAmber = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticWarning
    private val StatusErrorRed = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticError
    private val StatusUnconfiguredGray = Color(0xFF94A3B8)

    @Composable
    fun AiTranslationSection() {
        val context = LocalContext.current
        val container = LocalContainer.current
        val scope = rememberCoroutineScope()

        remember(context) { AiTranslationConfigStore.init(context) }
        val engine by AiTranslationConfigStore.engineFlow.collectAsState()
        val config by AiTranslationConfigStore.configFlow.collectAsState()
        val slots by AiTranslationConfigStore.slotsFlow.collectAsState()
        val policy by AiTranslationConfigStore.routingPolicyFlow.collectAsState()
        val healthMap by AiCircuitBreaker.healthFlow.collectAsState()
        val secretsVersion by AiSecretStore.secretsVersionFlow.collectAsState()

        // 키 저장 시 대시보드 미설정/정상 상태 즉시 갱신용 버전 카운터
        var secretRevision by remember { mutableIntStateOf(0) }
        val effectiveSecretRevision = secretRevision + secretsVersion
        var expandedSlotId by remember { mutableStateOf<String?>(null) }
        var promptExpanded by remember { mutableStateOf(false) }

        // 쿨다운 남은 초 1초 단위 실시간 갱신
        var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val anyCooling = remember(slots, healthMap, nowMs) {
            slots.any { slot ->
                val h = healthMap[slot.id]
                h != null && h.status == AiSlotStatus.COOLDOWN && h.cooldownUntilMs > nowMs
            }
        }
        LaunchedEffect(anyCooling) {
            if (!anyCooling) return@LaunchedEffect
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }

        // 1. 가사 번역 엔진 선택 (Google 번역 / AI 번역)
        ChoiceRow(
            title = trBi("번역 엔진", "Translation engine"),
            options = TranslationEngine.entries,
            selected = engine,
            label = { it.label },
            info = if (engine == TranslationEngine.AI) {
                trBi("다중 AI 슬롯(Gemini · OpenAI 호환)과 자동 Failover로 가사를 번역합니다", "Translates lyrics via 2-slot AI (Gemini · OpenAI-Compatible) with automatic failover")
            } else {
                trBi("가사는 무료 Google 번역을 사용합니다 (아래 AI 슬롯은 심층 해석·댓글 요약·무드 분석에 공용 사용)", "Uses free Google Translate for lyrics (AI slots below also power song analysis, summaries & moods)")
            },
            onSelect = { AiTranslationConfigStore.setEngine(context, it) },
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 2. 상단 AI 상태 대시보드 카드
            val slotHasKeyMap = remember(slots, effectiveSecretRevision) {
                slots.associate { it.id to AiSecretStore.hasApiKey(context, it.id) }
            }
            AiStatusDashboardCard(
                slots = slots,
                healthMap = healthMap,
                nowMs = nowMs,
                hasKey = { slotId -> slotHasKeyMap[slotId] == true },
                anyCooling = anyCooling,
                onClearAllCooldowns = {
                    slots.forEach { slot ->
                        val h = healthMap[slot.id]
                        if (h != null && h.status == AiSlotStatus.COOLDOWN) {
                            AiCircuitBreaker.clearCooldown(slot.id)
                        }
                    }
                    nowMs = System.currentTimeMillis()
                },
                onClearSlotCooldown = { slotId ->
                    AiCircuitBreaker.clearCooldown(slotId)
                    nowMs = System.currentTimeMillis()
                },
            )

            // 3. 다중 프로바이더 슬롯 카드 (1순위 Google Gemini / 2순위 OpenAI 호환)
            slots.forEachIndexed { index, slot ->
                val health = healthMap[slot.id] ?: AiSlotHealth(slotId = slot.id)
                val storedKey = remember(slot.id, effectiveSecretRevision) {
                    AiTranslationConfigStore.getSlotApiKey(context, slot.id)
                }
                AiProviderSlotCard(
                    rank = index + 1,
                    slot = slot,
                    storedApiKey = storedKey,
                    health = health,
                    nowMs = nowMs,
                    isGoogleLyricsEngine = engine == TranslationEngine.GOOGLE,
                    expanded = expandedSlotId == slot.id,
                    onToggleExpand = {
                        expandedSlotId = if (expandedSlotId == slot.id) null else slot.id
                    },
                    onToggleEnabled = { enabled ->
                        AiTranslationConfigStore.saveSlot(context, slot.copy(enabled = enabled))
                        secretRevision++
                    },
                    onSave = { updatedSlot, updatedKey ->
                        AiTranslationConfigStore.saveSlot(context, updatedSlot, updatedKey)
                        secretRevision++
                    },
                    onProbe = { draftSlot, draftKey ->
                        AiGateway.probeSlotConnection(
                            context = context,
                            http = container.http,
                            slot = draftSlot,
                            apiKeyOverride = draftKey,
                        )
                    },
                )
            }

            // 4. 작업·언어별 우선 슬롯 선택 칩
            AiRoutingPolicyCard(
                slots = slots,
                policy = policy,
                onUpdatePolicy = { updated ->
                    AiTranslationConfigStore.saveRoutingPolicy(context, updated)
                },
            )

            // 5. 고급: AI 가사 번역 커스텀 프롬프트 (AI 번역 선택 시 접이식)
            if (engine == TranslationEngine.AI) {
                AiCustomPromptCard(
                    prompt = config.prompt,
                    expanded = promptExpanded,
                    onToggleExpand = { promptExpanded = !promptExpanded },
                    onPromptChange = { newPrompt ->
                        AiTranslationConfigStore.saveCustomPrompt(context, newPrompt)
                    },
                    onResetDefault = {
                        AiTranslationConfigStore.saveCustomPrompt(context, AiConfig.DEFAULT_PROMPT)
                    },
                )
            }
        }
    }

    @Composable
    private fun glassCardModifier(shape: RoundedCornerShape, accentBorder: Boolean = false): Modifier {
        val scheme = MaterialTheme.colorScheme
        return Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainerHigh)
            .border(
                width = 0.75.dp,
                color = if (accentBorder) scheme.primary.copy(alpha = 0.38f) else scheme.outlineVariant.copy(alpha = 0.55f),
                shape = shape,
            )
    }

    private fun resolveVisualState(
        slot: AiProviderSlot,
        hasKey: Boolean,
        health: AiSlotHealth,
        nowMs: Long,
    ): SlotVisualState {
        if (!slot.enabled || !hasKey) return SlotVisualState.UNCONFIGURED
        return when (health.status) {
            AiSlotStatus.KEY_ERROR -> SlotVisualState.KEY_ERROR
            AiSlotStatus.COOLDOWN -> if (health.cooldownUntilMs > nowMs) SlotVisualState.COOLDOWN else SlotVisualState.HEALTHY
            AiSlotStatus.HALF_OPEN -> if (health.cooldownUntilMs > nowMs) SlotVisualState.COOLDOWN else SlotVisualState.HEALTHY
            AiSlotStatus.HEALTHY -> SlotVisualState.HEALTHY
        }
    }

    private fun dotColorFor(state: SlotVisualState): Color = when (state) {
        SlotVisualState.HEALTHY -> StatusHealthyGreen
        SlotVisualState.COOLDOWN -> StatusCooldownAmber
        SlotVisualState.KEY_ERROR -> StatusErrorRed
        SlotVisualState.UNCONFIGURED -> StatusUnconfiguredGray
    }

    private fun formatRemainingCooldown(remainingSec: Long): String {
        val sec = remainingSec.coerceAtLeast(1L)
        val min = sec / 60L
        val rem = sec % 60L
        return if (min > 0L) {
            trBi("%d분 %d초", "%dm %ds", min, rem)
        } else {
            trBi("%d초", "%ds", sec)
        }
    }

    @Composable
    private fun AiStatusDashboardCard(
        slots: List<AiProviderSlot>,
        healthMap: Map<String, AiSlotHealth>,
        nowMs: Long,
        hasKey: (String) -> Boolean,
        anyCooling: Boolean,
        onClearAllCooldowns: () -> Unit,
        onClearSlotCooldown: (String) -> Unit,
    ) {
        val shape = RoundedCornerShape(6.dp)
        val todayKey = remember(nowMs / 60_000L) { AiGateway.currentDayKey(nowMs) }
        val totalTodayCalls = slots.sumOf { slot ->
            healthMap[slot.id]?.effectiveTodayCallCount(todayKey) ?: 0
        }

        Column(
            modifier = glassCardModifier(shape, accentBorder = true)
                .padding(14.dp)
                .testTag("ai_status_dashboard_card"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = trBi("AI 게이트웨이 상태", "AI Gateway Status"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = trBi("오늘 총 %d회 호출", "%d calls today", totalTodayCalls),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FilledTonalButton(
                    onClick = onClearAllCooldowns,
                    enabled = anyCooling,
                    shape = RoundedCornerShape(4.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("ai_dashboard_clear_cooldown_button"),
                ) {
                    Icon(
                        imageVector = PrismIcons.Refresh,
                        contentDescription = trBi("쿨다운 해제", "Clear cooldown"),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = trBi("쿨다운 해제", "Clear cooldown"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            HorizontalDivider(thickness = 0.75.dp, color = Color.White.copy(alpha = 0.05f))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                slots.forEachIndexed { idx, slot ->
                    val health = healthMap[slot.id] ?: AiSlotHealth(slotId = slot.id)
                    val configured = hasKey(slot.id)
                    val visual = resolveVisualState(slot, configured, health, nowMs)
                    val remainingSec = ((health.cooldownUntilMs - nowMs + 999L) / 1000L).coerceAtLeast(0L)
                    val slotTodayCalls = health.effectiveTodayCallCount(todayKey)

                    val statusText = when (visual) {
                        SlotVisualState.HEALTHY -> {
                            val latency = health.lastLatencyMs
                            if (latency != null) {
                                trBi("정상 · %dms", "Healthy · %dms", latency)
                            } else {
                                trBi("정상", "Healthy")
                            }
                        }
                        SlotVisualState.COOLDOWN -> {
                            val latencySuffix = health.lastLatencyMs?.let { " · ${it}ms" }.orEmpty()
                            trBi("쿨다운 · %s", "Cooldown · %s", formatRemainingCooldown(remainingSec)) + latencySuffix
                        }
                        SlotVisualState.KEY_ERROR -> {
                            val detail = health.lastError?.trim()?.takeIf { it.isNotEmpty() }
                            if (detail != null) {
                                "${trBi("키 오류", "Key error")} · $detail"
                            } else {
                                trBi("키 오류", "Key error")
                            }
                        }
                        SlotVisualState.UNCONFIGURED -> {
                            if (!slot.enabled && configured) trBi("비활성", "Disabled")
                            else trBi("미설정", "Not set")
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("ai_dashboard_slot_row_${slot.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dotColorFor(visual)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${idx + 1}. ${slotDisplayTitle(slot)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = when (visual) {
                                    SlotVisualState.KEY_ERROR -> MaterialTheme.colorScheme.error
                                    SlotVisualState.COOLDOWN -> StatusCooldownAmber
                                    SlotVisualState.HEALTHY -> MaterialTheme.colorScheme.onSurfaceVariant
                                    SlotVisualState.UNCONFIGURED -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                },
                                maxLines = if (visual == SlotVisualState.KEY_ERROR) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (visual == SlotVisualState.COOLDOWN) {
                            TextButton(
                                onClick = { onClearSlotCooldown(slot.id) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("ai_dashboard_clear_slot_${slot.id}"),
                            ) {
                                Text(
                                    text = trBi("해제", "Reset"),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = trBi("오늘 %d회", "%d today", slotTodayCalls),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun slotDisplayTitle(slot: AiProviderSlot): String = when {
        slot.id == AiProviderSlot.SLOT_ID_GEMINI || slot.providerType.isGemini -> "Google Gemini"
        else -> trBi("OpenAI 호환", "OpenAI-Compatible")
    }

    private fun defaultEndpointForSlot(slot: AiProviderSlot): String = when (slot.providerType) {
        AiProviderType.GEMINI -> AiConfig.DEFAULT_GEMINI_ENDPOINT
        AiProviderType.OPENAI_COMPATIBLE -> AiConfig.DEFAULT_OPENAI_ENDPOINT
    }

    private fun defaultTier1ModelForSlot(slot: AiProviderSlot): String = when (slot.providerType) {
        AiProviderType.GEMINI -> AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL
        AiProviderType.OPENAI_COMPATIBLE -> AiConfig.DEFAULT_OPENAI_MODEL
    }

    private fun defaultTier2ModelForSlot(slot: AiProviderSlot): String = when (slot.providerType) {
        AiProviderType.GEMINI -> AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL
        AiProviderType.OPENAI_COMPATIBLE -> AiConfig.DEFAULT_OPENAI_MODEL
    }

    @Composable
    private fun AiProviderSlotCard(
        rank: Int,
        slot: AiProviderSlot,
        storedApiKey: String,
        health: AiSlotHealth,
        nowMs: Long,
        isGoogleLyricsEngine: Boolean,
        expanded: Boolean,
        onToggleExpand: () -> Unit,
        onToggleEnabled: (Boolean) -> Unit,
        onSave: (AiProviderSlot, String) -> Unit,
        onProbe: suspend (AiProviderSlot, String) -> AiConnectionProbeResult,
    ) {
        val scope = rememberCoroutineScope()
        val shape = RoundedCornerShape(6.dp)
        val hasKey = storedApiKey.isNotBlank()
        val visual = resolveVisualState(slot, hasKey, health, nowMs)

        var draftKey by remember(slot.id, storedApiKey) { mutableStateOf(storedApiKey) }
        var draftEndpoint by remember(slot.id, slot.endpoint) { mutableStateOf(slot.endpoint) }
        var draftTier1 by remember(slot.id, slot.tier1Model) { mutableStateOf(slot.tier1Model) }
        var draftTier2 by remember(slot.id, slot.tier2Model) { mutableStateOf(slot.tier2Model) }
        var keyVisible by remember(slot.id) { mutableStateOf(false) }

        var probing by remember(slot.id) { mutableStateOf(false) }
        var statusFeedback by remember(slot.id) { mutableStateOf<Pair<Boolean, String>?>(null) }

        Column(
            modifier = glassCardModifier(shape, accentBorder = expanded)
                .testTag("ai_slot_card_${slot.id}"),
        ) {
            // 슬롯 헤더 행 (최소 56dp 터치 영역)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button, onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("ai_slot_header_${slot.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = trBi("%d순위", "#%d", rank),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColorFor(visual)),
                        )
                        Text(
                            text = slotDisplayTitle(slot),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (hasKey) {
                            "${slot.tier1Model} / ${slot.tier2Model}"
                        } else {
                            trBi("탭하여 API 키와 모델을 설정하세요", "Tap to configure API key and models")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                PrismSwitch(
                    checked = slot.enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("ai_slot_enabled_${slot.id}"),
                )

                Icon(
                    imageVector = if (expanded) PrismIcons.ChevronUp else PrismIcons.ChevronDown,
                    contentDescription = if (expanded) trBi("접기", "Collapse") else trBi("펼치기", "Expand"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }

            // 확장 편집 영역 (AnimatedVisibility)
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(thickness = 0.75.dp, color = Color.White.copy(alpha = 0.05f))

                    // API Key (마스킹 + 보기/숨김 48dp 터치 타깃)
                    PrismTextField(
                        value = draftKey,
                        onValueChange = { draftKey = it },
                        label = { Text(trBi("API 키 (분리 암호화 저장)", "API Key (stored separately)")) },
                        placeholder = {
                            Text(
                                when (slot.providerType) {
                                    AiProviderType.GEMINI -> "AIzaSy..."
                                    AiProviderType.OPENAI_COMPATIBLE -> "sk-..."
                                },
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { keyVisible = !keyVisible },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("ai_slot_key_toggle_${slot.id}"),
                            ) {
                                Icon(
                                    imageVector = if (keyVisible) PrismIcons.Hidden else PrismIcons.Visible,
                                    contentDescription = if (keyVisible) trBi("API 키 숨기기", "Hide API key") else trBi("API 키 보기", "Show API key"),
                                )
                            }
                        },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_slot_key_input_${slot.id}"),
                    )

                    // Endpoint URL
                    val defaultUrl = defaultEndpointForSlot(slot)
                    PrismTextField(
                        value = draftEndpoint,
                        onValueChange = { draftEndpoint = it },
                        label = { Text(trBi("엔드포인트 URL", "Endpoint URL")) },
                        placeholder = { Text(defaultUrl) },
                        singleLine = true,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_slot_endpoint_input_${slot.id}"),
                    )
                    if (draftEndpoint.trim() != defaultUrl) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = { draftEndpoint = defaultUrl },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(trBi("기본 URL 복원", "Reset default URL"), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    // Tier 1 / Tier 2 모델 입력
                    PrismTextField(
                        value = draftTier1,
                        onValueChange = { draftTier1 = it },
                        label = { Text(trBi("Tier 1 모델 (번역 · 요약 · 무드)", "Tier 1 Model (Translate · Summary · Mood)")) },
                        placeholder = { Text(defaultTier1ModelForSlot(slot)) },
                        singleLine = true,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_slot_tier1_input_${slot.id}"),
                    )

                    PrismTextField(
                        value = draftTier2,
                        onValueChange = { draftTier2 = it },
                        label = { Text(trBi("Tier 2 모델 (심층 해석 · 문학 개선)", "Tier 2 Model (Deep Analysis · Refine)")) },
                        placeholder = { Text(defaultTier2ModelForSlot(slot)) },
                        singleLine = true,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai_slot_tier2_input_${slot.id}"),
                    )

                    val normalizedEndpoint = draftEndpoint.trim().ifBlank { defaultUrl }
                    val normalizedTier1 = draftTier1.trim().ifBlank { defaultTier1ModelForSlot(slot) }
                    val normalizedTier2 = draftTier2.trim().ifBlank { defaultTier2ModelForSlot(slot) }
                    val hasUnsavedChanges = draftKey.trim() != storedApiKey.trim() ||
                        normalizedEndpoint != slot.endpoint ||
                        normalizedTier1 != slot.tier1Model ||
                        normalizedTier2 != slot.tier2Model

                    // 저장 & 무소모 연결 테스트 버튼 행 (모두 >= 48dp 터치 영역)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                val trimmedKey = AiGateway.sanitizeApiKey(draftKey, stripBearerPrefix = !slot.providerType.isGemini)
                                val updatedFallbacks = if (
                                    slot.providerType.isGemini &&
                                    normalizedEndpoint.contains("googleapis.com", ignoreCase = true) &&
                                    !normalizedEndpoint.contains("/openai", ignoreCase = true)
                                ) {
                                    slot.fallbackModels
                                } else {
                                    emptyList()
                                }
                                val updated = slot.copy(
                                    endpoint = normalizedEndpoint,
                                    tier1Model = normalizedTier1,
                                    tier2Model = normalizedTier2,
                                    fallbackModels = updatedFallbacks,
                                )
                                onSave(updated, trimmedKey)
                                val engineHint = if (trimmedKey.isNotEmpty() && isGoogleLyricsEngine) {
                                    trBi(" · 가사 번역에도 쓰려면 위에서 'AI 번역'을 선택하세요", " · Select 'AI Translate' above to use for lyrics")
                                } else {
                                    ""
                                }
                                statusFeedback = true to (trBi("저장 완료 · 슬롯 상태 초기화됨", "Saved · slot health reset") + engineHint)
                            },
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("ai_slot_save_button_${slot.id}"),
                        ) {
                            Icon(
                                imageVector = PrismIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (hasUnsavedChanges) trBi("저장*", "Save*") else trBi("저장", "Save"),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val trimmedKey = AiGateway.sanitizeApiKey(draftKey, stripBearerPrefix = !slot.providerType.isGemini)
                                if (trimmedKey.isEmpty()) {
                                    statusFeedback = false to trBi("API 키를 먼저 입력해 주세요.", "Enter an API key first.")
                                    return@OutlinedButton
                                }
                                probing = true
                                statusFeedback = null
                                val probeFallbacks = if (
                                    slot.providerType.isGemini &&
                                    normalizedEndpoint.contains("googleapis.com", ignoreCase = true) &&
                                    !normalizedEndpoint.contains("/openai", ignoreCase = true)
                                ) {
                                    slot.fallbackModels
                                } else {
                                    emptyList()
                                }
                                val probeSlot = slot.copy(
                                    enabled = if (!hasKey && !slot.enabled) true else slot.enabled,
                                    endpoint = normalizedEndpoint,
                                    tier1Model = normalizedTier1,
                                    tier2Model = normalizedTier2,
                                    fallbackModels = probeFallbacks,
                                )
                                val shouldAutoSave = hasUnsavedChanges || (!hasKey && !slot.enabled)
                                scope.launch {
                                    val res = onProbe(probeSlot, trimmedKey)
                                    probing = false
                                    if (res.success && shouldAutoSave) {
                                        onSave(probeSlot, trimmedKey)
                                    }
                                    val extra = buildString {
                                        if (res.usedFallbackPost) append(trBi(" (초단문 폴백)", " (1-token fallback)"))
                                        if (res.success && shouldAutoSave) {
                                            append(trBi(" · 자동 저장됨", " · Auto-saved"))
                                            if (isGoogleLyricsEngine) {
                                                append(trBi(" (가사 적용은 위 'AI 번역' 선택)", " (select 'AI Translate' above for lyrics)"))
                                            }
                                        }
                                    }
                                    statusFeedback = res.success to (res.message + extra)
                                }
                            },
                            enabled = !probing && draftKey.isNotBlank(),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier
                                .weight(1.25f)
                                .heightIn(min = 48.dp)
                                .testTag("ai_slot_probe_button_${slot.id}"),
                        ) {
                            if (probing) {
                                NoctLoadingRing(
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(trBi("확인 중...", "Testing..."), maxLines = 1)
                            } else {
                                Icon(
                                    imageVector = PrismIcons.Sync,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = trBi("무소모 연결 테스트", "Zero-cost Test"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    statusFeedback?.let { (ok, message) ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) StatusHealthyGreen else MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun AiRoutingPolicyCard(
        slots: List<AiProviderSlot>,
        policy: AiRoutingPolicy,
        onUpdatePolicy: (AiRoutingPolicy) -> Unit,
    ) {
        val shape = RoundedCornerShape(6.dp)
        Column(
            modifier = glassCardModifier(shape)
                .padding(14.dp)
                .testTag("ai_routing_policy_card"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = PrismIcons.Customize,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = trBi("작업 · 언어별 우선 슬롯", "Preferred Slot by Task & Language"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            RoutingSlotChipGroup(
                title = trBi("번역 · 요약 · 무드 (Tier 1)", "Translate · Summary · Mood (Tier 1)"),
                categoryKey = "tier1",
                slots = slots,
                selectedSlotId = policy.tier1PreferredSlotId,
                onSelect = { slotId -> onUpdatePolicy(policy.copy(tier1PreferredSlotId = slotId)) },
            )

            RoutingSlotChipGroup(
                title = trBi("심층 해석 · 문학 개선 (Tier 2)", "Deep Analysis · Literary Refine (Tier 2)"),
                categoryKey = "tier2",
                slots = slots,
                selectedSlotId = policy.tier2PreferredSlotId,
                onSelect = { slotId -> onUpdatePolicy(policy.copy(tier2PreferredSlotId = slotId)) },
            )

            RoutingSlotChipGroup(
                title = trBi("일본어 가사 우선 슬롯", "Japanese Lyrics Priority"),
                categoryKey = "ja_lyrics",
                slots = slots,
                selectedSlotId = policy.japaneseLyricsPreferredSlotId,
                onSelect = { slotId -> onUpdatePolicy(policy.copy(japaneseLyricsPreferredSlotId = slotId)) },
            )
        }
    }

    @Composable
    private fun RoutingSlotChipGroup(
        title: String,
        categoryKey: String,
        slots: List<AiProviderSlot>,
        selectedSlotId: String,
        onSelect: (String) -> Unit,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                slots.forEach { slot ->
                    val selected = slot.id == selectedSlotId
                    val shortLabel = when {
                        slot.id == AiProviderSlot.SLOT_ID_GEMINI || slot.providerType.isGemini -> "Gemini"
                        else -> trBi("OpenAI 호환", "OpenAI-Compat")
                    }
                    FilterChip(
                        selected = selected,
                        onClick = { onSelect(slot.id) },
                        shape = RoundedCornerShape(4.dp),
                        label = {
                            Text(
                                text = shortLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("ai_route_${categoryKey}_${slot.id}"),
                    )
                }
            }
        }
    }

    @Composable
    private fun AiCustomPromptCard(
        prompt: String,
        expanded: Boolean,
        onToggleExpand: () -> Unit,
        onPromptChange: (String) -> Unit,
        onResetDefault: () -> Unit,
    ) {
        val shape = RoundedCornerShape(6.dp)
        Column(modifier = glassCardModifier(shape)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(role = Role.Button, onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("ai_custom_prompt_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = trBi("고급: 가사 번역 커스텀 프롬프트", "Advanced: Custom Lyrics Prompt"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Icon(
                    imageVector = if (expanded) PrismIcons.ChevronUp else PrismIcons.ChevronDown,
                    contentDescription = if (expanded) trBi("접기", "Collapse") else trBi("펼치기", "Expand"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrismTextField(
                        value = prompt,
                        onValueChange = onPromptChange,
                        label = { Text(trBi("커스텀 번역 스타일 프롬프트 ({target_lang} 치환)", "Custom translation style prompt ({target_lang} placeholder)")) },
                        minLines = 4,
                        maxLines = 8,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = onResetDefault,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(trBi("기본 프롬프트로 복원", "Reset to default prompt"))
                        }
                    }
                }
            }
        }
    }
}
