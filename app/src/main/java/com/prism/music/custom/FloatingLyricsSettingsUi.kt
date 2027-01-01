package com.prism.music.custom

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import com.prism.music.ui.theme.PrismIcons
import com.prism.music.ui.theme.obsidian.obsidianSpecularStroke
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.trBi
import com.prism.music.ui.components.rememberResumeCount
import com.prism.music.ui.lockscreen.LockScreenGate
import com.prism.music.ui.screens.settings.SliderRow
import com.prism.music.ui.screens.settings.SwitchRow
import kotlin.math.roundToInt

private val NoctCardSurface = Color(0xFF141417)
private val NoctControlTrack = Color(0xFF1E1E24)
private val NoctTextMuted = Color(0xFFA0A0AC)

/**
 * NOCT 시스템 전역 플로팅 가사 설정 UI (옵시디언 아키텍처).
 *
 * - 레거시 박스 색상·글자 테두리·버튼 표시·분위기 이펙트/링·오디오 파형 설정을 전부 제거했습니다.
 * - `[옵티컬 필 | 시네마 HUD]` 모드 전환, 좌측 앵커(`앨범 아트 | 3줄 이퀄라이저`), 번역, 글자 크기,
 *   터치 투과 잠금/해제, 필수 동작 옵션과 흰/어두운 앱 대비 실시간 미리보기만 깔끔하게 제공합니다.
 */
object FloatingLyricsSettingsUi {

    @Composable
    fun FloatingLyricsSection() {
        val context = LocalContext.current
        val config = FloatingLyricsSettings.rememberConfig()
        val resumed = rememberResumeCount()
        val hasPermission = remember(resumed, config.enabled) {
            FloatingLyricsSettings.canDrawOverlays(context)
        }
        LaunchedEffect(hasPermission, config.enabled) {
            if (config.enabled && hasPermission) {
                FloatingLyricsSettings.notifyPermissionChanged()
            }
        }

        SwitchRow(
            title = trBi("NOCT 플로팅 가사", "NOCT floating lyrics"),
            checked = config.enabled,
            value = when {
                !config.enabled -> null
                !hasPermission -> trBi("다른 앱 위 표시 권한 필요", "Overlay permission needed")
                config.touchThrough -> trBi("터치 잠금 · %s", "Locked · %s", config.mode.label)
                else -> config.mode.label
            },
            info = trBi(
                "다른 앱 위에 슬림한 NOCT 옵티컬 필 또는 테두리 없는 시네마 자막 HUD로 실시간 가사를 띄웁니다",
                "Overlays live lyrics above other apps as a slim NOCT Optical Pill or borderless Cinema HUD",
            ),
            onChange = { enabled ->
                FloatingLyricsSettings.update(context) {
                    it.copy(
                        enabled = enabled,
                        touchThrough = if (!enabled) false else it.touchThrough,
                    )
                }
                if (enabled && !FloatingLyricsSettings.canDrawOverlays(context) && !LockScreenGate.mayBeRestricted) {
                    LockScreenGate.openPermissionPage(context)
                }
            },
        )

        AnimatedVisibility(
            visible = config.enabled,
            enter = fadeIn(tween(200)) + expandVertically(),
            exit = fadeOut(tween(160)) + shrinkVertically(),
        ) {
            val cardShape = RoundedCornerShape(6.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .drawWithCache {
                        val rPx = 6.dp.toPx()
                        val strokePx = 0.75.dp.toPx()
                        val catchlight = buildTopEllipticalCatchlight(size.width, size.height, 0.20f, 0.03f)
                        onDrawBehind {
                            drawRoundRect(
                                color = NoctCardSurface,
                                cornerRadius = CornerRadius(rPx, rPx),
                            )
                            drawRoundRect(
                                brush = catchlight,
                                topLeft = Offset(strokePx * 0.5f, strokePx * 0.5f),
                                size = Size(
                                    (size.width - strokePx).coerceAtLeast(1f),
                                    (size.height - strokePx).coerceAtLeast(1f),
                                ),
                                cornerRadius = CornerRadius(rPx, rPx),
                                style = Stroke(width = strokePx),
                            )
                        }
                    }
                    .clip(cardShape)
                    .padding(vertical = 14.dp)
                    .testTag("floating_lyrics_settings_card"),
            ) {
                // 권한 미허용 시 안내 배너
                if (!hasPermission) {
                    PermissionRequiredBanner(
                        onGrantClick = { LockScreenGate.openPermissionPage(context) },
                        onOpenAppInfoClick = { LockScreenGate.openAppInfo(context) },
                    )
                    Spacer(Modifier.height(12.dp))
                }

                // 흰 앱 / 어두운 앱 대비 실시간 미리보기 스테이지
                NoctFloatingPreviewStage(
                    config = config,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                )

                Spacer(Modifier.height(14.dp))

                // 1. 시그니처 모드 선택: [ 옵티컬 필 | 시네마 HUD ]
                ObsidianSegmentSection(
                    label = trBi("표시 스타일", "Display style"),
                    caption = if (config.mode == FloatingLyricsMode.OPTICAL_PILL) {
                        trBi(
                            "가사 길이에 따라 부드럽게 변하는 24dp 리퀴드 옵티컬 캡슐 · 간주 시 미니 알약 자동 축소",
                            "24dp liquid optical pill adapting to lyric width · auto-collapses during instrumentals",
                        )
                    } else {
                        trBi(
                            "캡슐·외곽선 없이 영화 자막처럼 순수 글자와 소프트 다크 헤일로만 띄우는 미니멀 HUD",
                            "Borderless cinema subtitles backed solely by a wide soft dark halo with zero stroke",
                        )
                    },
                    leftTitle = FloatingLyricsMode.OPTICAL_PILL.label,
                    leftIcon = PrismIcons.Carousel,
                    leftSelected = config.mode == FloatingLyricsMode.OPTICAL_PILL,
                    leftTag = "floating_mode_optical_pill",
                    onLeftClick = {
                        FloatingLyricsSettings.update(context) { it.copy(mode = FloatingLyricsMode.OPTICAL_PILL) }
                    },
                    rightTitle = FloatingLyricsMode.CINEMA_HUD.label,
                    rightIcon = PrismIcons.Lyrics,
                    rightSelected = config.mode == FloatingLyricsMode.CINEMA_HUD,
                    rightTag = "floating_mode_cinema_hud",
                    onRightClick = {
                        FloatingLyricsSettings.update(context) { it.copy(mode = FloatingLyricsMode.CINEMA_HUD) }
                    },
                )

                // 2. 좌측 26dp 앵커 선택 (옵티컬 필 전용): [ 앨범 아트 | 3줄 이퀄라이저 ]
                AnimatedVisibility(visible = config.mode == FloatingLyricsMode.OPTICAL_PILL) {
                    Column {
                        Spacer(Modifier.height(14.dp))
                        ObsidianSegmentSection(
                            label = trBi("좌측 미니 표시", "Left pill anchor"),
                            caption = trBi(
                                "옵티컬 필 좌측 26dp 영역을 둥근 앨범 커버 또는 실버 3줄 이퀄라이저로 선택합니다",
                                "Choose a rounded album cover or 3-bar silver equalizer on the left of the pill",
                            ),
                            leftTitle = FloatingLeftAccessory.ALBUM_ART.label,
                            leftIcon = PrismIcons.Album,
                            leftSelected = config.leftAccessory == FloatingLeftAccessory.ALBUM_ART,
                            leftTag = "floating_left_album_art",
                            onLeftClick = {
                                FloatingLyricsSettings.update(context) {
                                    it.copy(leftAccessory = FloatingLeftAccessory.ALBUM_ART)
                                }
                            },
                            rightTitle = FloatingLeftAccessory.EQUALIZER.label,
                            rightIcon = PrismIcons.Equalizer,
                            rightSelected = config.leftAccessory == FloatingLeftAccessory.EQUALIZER,
                            rightTag = "floating_left_equalizer",
                            onRightClick = {
                                FloatingLyricsSettings.update(context) {
                                    it.copy(leftAccessory = FloatingLeftAccessory.EQUALIZER)
                                }
                            },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // 3. 번역 가사 표시
                SwitchRow(
                    title = trBi("번역 가사 표시", "Show translated lyrics"),
                    checked = config.showTranslation,
                    info = trBi(
                        "원문 가사 바로 아래에 번역 가사를 함께 표시합니다 (긴 문장 자동 줄바꿈)",
                        "Displays translated lyrics beneath the original with automatic multi-line wrapping",
                    ),
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(showTranslation = on) }
                    },
                )

                // 4. 글자 크기
                SliderRow(
                    title = trBi("글자 크기", "Text size"),
                    value = config.fontScale,
                    range = FloatingLyricsConfig.FONT_SCALE_RANGE,
                    valueText = { "${(it * 100).roundToInt()}%" },
                    info = trBi(
                        "플로팅 가사의 원문·번역 글자 크기를 균형 있게 조절합니다",
                        "Scales original and translated floating lyric typography proportionally",
                    ),
                    onSave = { scale ->
                        FloatingLyricsSettings.update(context) { it.copy(fontScale = scale) }
                    },
                )

                // 5. 터치 투과 잠금 / 해제
                SwitchRow(
                    title = if (config.touchThrough) {
                        trBi("터치 투과 잠금됨 (탭해서 해제)", "Touch-through locked (tap to unlock)")
                    } else {
                        trBi("터치 투과 잠금", "Touch-through lock")
                    },
                    checked = config.touchThrough,
                    value = if (config.touchThrough) trBi("잠금 활성", "Active") else null,
                    info = trBi(
                        "잠그면 자물쇠 아이콘 없이 질감만 살짝 슬림·투명해지며 아래 앱 터치가 통과됩니다. 상단 알림바·퀵타일·미디어 알림·이 설정에서 언제든 해제할 수 있습니다",
                        "Passes touches through with a subtly slimmer, translucent finish and no lock icon. Unlock anytime from the notification bar, Quick Settings tile, media card, or here",
                    ),
                    onChange = { locked ->
                        FloatingLyricsSettings.update(context) { it.copy(touchThrough = locked) }
                    },
                )

                // 6. 필수 동작 설정
                SwitchRow(
                    title = trBi("${com.prism.music.Strings.brand.label} 앱 안에서도 표시", "Also show inside ${com.prism.music.Strings.brand.label}"),
                    checked = config.showInApp,
                    info = trBi(
                        "끄면 다른 앱을 쓸 때만 표시됩니다. 켜면 지금 이 화면에서도 바로 띄워 드래그·도킹을 테스트할 수 있습니다",
                        "Off shows only over other apps. Turn on to test dragging and punch-hole docking right here",
                    ),
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(showInApp = on) }
                    },
                )

                SwitchRow(
                    title = trBi("일시정지 시 자동 숨김", "Auto-hide when paused"),
                    checked = config.hideWhenPaused,
                    info = trBi(
                        "음악이 멈추면 3초 뒤 플로팅 가사를 조용히 숨깁니다",
                        "Quietly hides floating lyrics 3 seconds after playback pauses",
                    ),
                    onChange = { on ->
                        FloatingLyricsSettings.update(context) { it.copy(hideWhenPaused = on) }
                    },
                )

                SwitchRow(
                    title = trBi("미디어 알림창 빠른 버튼", "Quick button in media notification"),
                    checked = config.showMediaButton,
                    info = trBi(
                        "미디어 재생 알림 카드에서 플로팅 가사를 바로 켜고 끄거나 터치 잠금을 해제합니다",
                        "Toggle floating lyrics or unlock touch-through directly from the media notification",
                    ),
                    onChange = { show ->
                        FloatingLyricsSettings.update(context) { it.copy(showMediaButton = show) }
                    },
                )

                SwitchRow(
                    title = trBi("상단 알림바 별도 제어 알림", "Notification bar quick control"),
                    checked = config.showNotificationControl,
                    info = trBi(
                        "상단 알림바에 조용한 제어 알림을 띄워 빠르게 켜고 끌 수 있습니다 (터치 잠금 시에는 해제용 알림이 자동 표시됩니다)",
                        "Shows a silent notification control for quick toggling (unlock notification appears automatically when locked)",
                    ),
                    onChange = { show ->
                        FloatingLyricsSettings.update(context) { it.copy(showNotificationControl = show) }
                    },
                )

                // 하단 유틸리티 액션 (펀치홀 도킹 복귀 + 기본값 복원)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!config.dockedTop) {
                        TextButton(
                            onClick = {
                                FloatingLyricsSettings.update(context) { it.copy(dockedTop = true) }
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("floating_reset_dock_button"),
                        ) {
                            Icon(
                                imageVector = PrismIcons.Pin,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = trBi("상단 펀치홀로 도킹", "Snap to top punch-hole"),
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    TextButton(
                        onClick = { FloatingLyricsSettings.resetAppearance(context) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("floating_reset_defaults_button"),
                    ) {
                        Text(
                            text = trBi("기본값 복원", "Reset defaults"),
                            color = NoctTextMuted,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PermissionRequiredBanner(
        onGrantClick: () -> Unit,
        onOpenAppInfoClick: () -> Unit,
    ) {
        val bannerShape = RoundedCornerShape(6.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .clip(bannerShape)
                .background(com.prism.music.ui.theme.obsidian.ObsidianColors.SurfaceLevel1)
                .obsidianSpecularStroke(bannerShape, com.prism.music.ui.theme.obsidian.ObsidianStrokeTier.Level1)
                .padding(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.prism.music.ui.theme.obsidian.ObsidianMicroLedDot(
                    color = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticWarning,
                )
                Text(
                    text = trBi("'다른 앱 위에 표시' 권한이 필요합니다", "'Display over other apps' permission required"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = com.prism.music.ui.theme.obsidian.ObsidianColors.SemanticWarning,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (LockScreenGate.mayBeRestricted) {
                    trBi(
                        "Android 13 이상에서는 설치된 APK에 권한이 잠겨 있을 수 있습니다. [앱 정보] → 우측 상단 ⋮ → '제한된 설정 허용' 후 권한을 켜주세요.",
                        "On Android 13+, sideloaded APKs may restrict this permission. Open App info → top-right ⋮ → 'Allow restricted settings', then enable it.",
                    )
                } else {
                    trBi(
                        "아래 버튼을 눌러 ${com.prism.music.Strings.brand.label}의 '다른 앱 위에 표시' 권한을 허용해 주세요.",
                        "Tap below to allow 'Display over other apps' for ${com.prism.music.Strings.brand.label}.",
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFD0D0DC),
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onGrantClick,
                    shape = RoundedCornerShape(4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("floating_grant_permission_button"),
                ) {
                    Text(
                        text = trBi("권한 허용하기", "Grant permission"),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (LockScreenGate.mayBeRestricted) {
                    OutlinedButton(
                        onClick = onOpenAppInfoClick,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("floating_open_app_info_button"),
                    ) {
                        Text(
                            text = trBi("앱 정보", "App info"),
                            color = Color.White,
                            fontSize = 12.5.sp,
                        )
                    }
                }
            }
        }
    }

    /**
     * 흰색 앱(카톡·웹)과 어두운 앱(영상·게임)을 좌우 분할로 깔아두어,
     * 옵티컬 필과 시네마 HUD가 두 환경 모두에서 얼마나 깔끔하게 읽히는지 즉시 검증하는 실시간 미리보기.
     */
    @Composable
    private fun NoctFloatingPreviewStage(
        config: FloatingLyricsConfig,
        modifier: Modifier = Modifier,
    ) {
        var previewInstrumental by remember { mutableStateOf(false) }

        Column(
            modifier = modifier
                .clip(RoundedCornerShape(6.dp))
                .border(0.75.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(6.dp))
                .background(Color(0xFF0A0A0E)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp),
            ) {
                // Split backdrop: Left = pure white app (KakaoTalk/Web), Right = dark cinema/game app
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(Color(0xFFF3F4F7)),
                    ) {
                        Text(
                            text = trBi("밝은 앱", "Light app"),
                            color = Color(0xFF8A8E99),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 10.dp, bottom = 8.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(Color(0xFF0E1016)),
                    ) {
                        Text(
                            text = trBi("어두운 앱", "Dark app"),
                            color = Color(0xFF6B7080),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 10.dp, bottom = 8.dp),
                        )
                    }
                }

                // Simulated top status bar & camera punch-hole
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "9:41",
                        color = Color(0xFF1A1C22),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color.Black),
                    )
                    Text(
                        text = "5G 100%",
                        color = Color(0xFFD0D4DE),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                // Live actual overlay composable centered directly beneath the punch-hole
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (config.mode) {
                        FloatingLyricsMode.OPTICAL_PILL -> {
                            OpticalLyricsPillSurface(
                                config = config,
                                lyricText = "Underneath the midnight silver sky",
                                transText = trBi("한밤중 은빛 하늘 아래에서", "Underneath the silver night"),
                                isInstrumental = previewInstrumental,
                                karaokeProgress = 0.62f,
                                songProgress = 0.48f,
                                artwork = null,
                                isPlaying = true,
                                useNativeBlurSurface = false,
                                isDockedCompact = config.dockedTop,
                                maxPillWidth = 312.dp,
                            )
                        }
                        FloatingLyricsMode.CINEMA_HUD -> {
                            CinemaFloatingSubtitleHud(
                                config = config,
                                lyricText = "Underneath the midnight silver sky",
                                transText = trBi("한밤중 은빛 하늘 아래에서", "Underneath the silver night"),
                                isInstrumental = false,
                                karaokeProgress = 0.62f,
                                hudExpanded = false,
                                maxWidth = 320.dp,
                            )
                        }
                    }
                }
            }

            // Bottom preview bar: gesture hint + instrumental collapse toggle (48dp touch target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF101014))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (config.touchThrough) PrismIcons.Lock else PrismIcons.Touch,
                        contentDescription = null,
                        tint = NoctTextMuted,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = if (config.touchThrough) {
                            trBi("터치 잠금 상태 · 질감 70% 슬림화", "Touch-through active · 70% slim finish")
                        } else {
                            trBi("1회 탭: 3초 HUD · 상단 드래그: 펀치홀 도킹", "1-tap: 3s HUD · Drag top: punch-hole snap")
                        },
                        color = NoctTextMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (config.mode == FloatingLyricsMode.OPTICAL_PILL) {
                    TextButton(
                        onClick = { previewInstrumental = !previewInstrumental },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("floating_preview_instrumental_toggle"),
                    ) {
                        Text(
                            text = if (previewInstrumental) {
                                trBi("가사 보기", "Show lyric")
                            } else {
                                trBi("간주 축소", "Instrumental")
                            },
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }

    @Composable
    private fun ObsidianSegmentSection(
        label: String,
        caption: String,
        leftTitle: String,
        leftIcon: ImageVector,
        leftSelected: Boolean,
        leftTag: String,
        onLeftClick: () -> Unit,
        rightTitle: String,
        rightIcon: ImageVector,
        rightSelected: Boolean,
        rightTag: String,
        onRightClick: () -> Unit,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
        ) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(NoctControlTrack)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ObsidianSegmentChip(
                    title = leftTitle,
                    icon = leftIcon,
                    selected = leftSelected,
                    tag = leftTag,
                    onClick = onLeftClick,
                    modifier = Modifier.weight(1f),
                )
                ObsidianSegmentChip(
                    title = rightTitle,
                    icon = rightIcon,
                    selected = rightSelected,
                    tag = rightTag,
                    onClick = onRightClick,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = caption,
                color = NoctTextMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
    }

    @Composable
    private fun ObsidianSegmentChip(
        title: String,
        icon: ImageVector,
        selected: Boolean,
        tag: String,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val bg by animateColorAsState(
            targetValue = if (selected) Color.White else Color.Transparent,
            animationSpec = tween(180),
            label = "segment_bg",
        )
        val fg by animateColorAsState(
            targetValue = if (selected) Color.Black else Color(0xFFD0D0DC),
            animationSpec = tween(180),
            label = "segment_fg",
        )
        val interactionSource = remember { MutableInteractionSource() }
        Row(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(bg)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = if (selected) Color.Black else Color.White),
                    role = Role.Tab,
                    onClick = onClick,
                )
                .padding(horizontal = 10.dp)
                .testTag(tag),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                color = fg,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
