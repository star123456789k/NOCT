package com.prism.music.ui.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prism.music.R
import com.prism.music.isKoreanLocale
import com.prism.music.playback.NerdStats
import com.prism.music.tr
import com.prism.music.trBi
import com.prism.music.ui.theme.MonoStyle
import com.prism.music.ui.theme.obsidian.ObsidianColors
import com.prism.music.ui.theme.obsidian.ObsidianFonts
import com.prism.music.ui.theme.obsidian.ObsidianTheme
import com.prism.music.ui.theme.obsidian.ObsidianTypography
import java.util.Locale
import kotlin.math.sqrt

/**
 * NOCT v3.0 오디오 시그널 경로 무결성 상태.
 */
internal enum class SignalPathIntegrity {
    BIT_PERFECT,
    OFFLOAD,
    DIRECT,
    RESAMPLED,
    UNKNOWN,
}

/**
 * 시그널 무결성 상태 배지 모델 (헤더 우측 1-라인 극세사 상태 표시).
 */
internal data class SignalPathBadge(
    val integrity: SignalPathIntegrity,
    val label: String,
    val detail: String?,
)

private val LOSSLESS_CODEC_TOKENS = listOf("flac", "alac", "raw", "pcm", "wav", "aiff", "dsd")

internal fun isLosslessCodec(codec: String): Boolean {
    if (codec.isBlank()) return false
    val lower = codec.lowercase(Locale.ROOT)
    return LOSSLESS_CODEC_TOKENS.any { lower.contains(it) }
}

internal fun shortSampleRateKHz(hz: Int): String {
    if (hz <= 0) return ""
    return if (hz % 1000 == 0) "${hz / 1000}k" else "%.1fk".format(Locale.US, hz / 1000f)
}

/**
 * 입력 샘플링 레이트, 출력 샘플링 레이트, 오프로드, 무손실/비트 심도를 종합해
 * 실시간 오디오 시그널 경로 무결성([SignalPathIntegrity])을 판별합니다.
 */
internal fun resolveSignalPathIntegrity(stats: NerdStats): SignalPathIntegrity = when {
    stats.offload -> SignalPathIntegrity.OFFLOAD
    stats.sampleRate > 0 && stats.outputSampleRate > 0 -> when {
        stats.sampleRate != stats.outputSampleRate -> SignalPathIntegrity.RESAMPLED
        isLosslessCodec(stats.codec) || stats.bitDepth >= 16 -> SignalPathIntegrity.BIT_PERFECT
        else -> SignalPathIntegrity.DIRECT
    }
    else -> SignalPathIntegrity.UNKNOWN
}

internal fun formatSignalPathBadge(
    stats: NerdStats,
    korean: Boolean = true,
): SignalPathBadge {
    val integrity = resolveSignalPathIntegrity(stats)
    return when (integrity) {
        SignalPathIntegrity.BIT_PERFECT -> SignalPathBadge(
            integrity = integrity,
            label = "BIT-PERFECT",
            detail = shortSampleRateKHz(stats.sampleRate).takeIf { it.isNotEmpty() },
        )
        SignalPathIntegrity.OFFLOAD -> SignalPathBadge(
            integrity = integrity,
            label = "OFFLOAD",
            detail = shortSampleRateKHz(stats.outputSampleRate).takeIf { it.isNotEmpty() },
        )
        SignalPathIntegrity.DIRECT -> SignalPathBadge(
            integrity = integrity,
            label = if (korean) "DIRECT · 네이티브" else "DIRECT · NATIVE",
            detail = shortSampleRateKHz(stats.outputSampleRate).takeIf { it.isNotEmpty() },
        )
        SignalPathIntegrity.RESAMPLED -> SignalPathBadge(
            integrity = integrity,
            label = "RESAMPLED",
            detail = "${shortSampleRateKHz(stats.sampleRate)}→${shortSampleRateKHz(stats.outputSampleRate)}",
        )
        SignalPathIntegrity.UNKNOWN -> SignalPathBadge(
            integrity = integrity,
            label = "SIGNAL",
            detail = null,
        )
    }
}

/**
 * 버퍼 길이(ms)를 `0..60초` 범위의 비선형 제곱근 게이지 비율(`0f..1f`)로 매핑합니다.
 * 짧은 버퍼 구간(0~5초)에서도 변화가 민감하게 드러나고 60초 이상에서 1.0f에 포화됩니다.
 */
internal fun computeBufferGaugeFraction(bufferMs: Long): Float {
    if (bufferMs <= 0L) return 0f
    return sqrt((bufferMs.toDouble() / 60_000.0).coerceIn(0.0, 1.0)).toFloat()
}

/**
 * 라우드니스(LUFS / dB)를 `-24..0` 범위의 정규화 게이지 비율(`0f..1f`)로 매핑합니다.
 * `-14 LUFS` 표준 레퍼런스는 `0.4167f` 위치에 놓입니다.
 */
internal fun computeLoudnessGaugeFraction(loudnessDb: Float): Float =
    ((loudnessDb + 24f) / 24f).coerceIn(0f, 1f)

/**
 * 정규화 게인 오프셋(dB)을 `-12..+12 dB -> 0f..1f` (`0 dB = 0.5f`) 범위로 매핑합니다.
 */
internal fun computeGainOffsetFraction(gainDb: Float): Float =
    ((gainDb + 12f) / 24f).coerceIn(0f, 1f)

/**
 * 안드로이드 디코더 이름(`c2.android.opus.decoder` 등)을 시그널 체인 노드용 짧은 태그로 축약합니다.
 */
internal fun shortenDecoderName(decoder: String, fallbackCodec: String): String {
    val raw = decoder.trim()
    if (raw.isEmpty()) return fallbackCodec.ifBlank { "—" }
    val cleaned = raw
        .removePrefix("c2.android.")
        .removePrefix("c2.google.")
        .removePrefix("c2.qti.")
        .removePrefix("c2.exynos.")
        .removePrefix("c2.mtk.")
        .removePrefix("OMX.google.")
        .removePrefix("OMX.qcom.")
        .removePrefix("OMX.Exynos.")
        .removeSuffix(".decoder")
        .removeSuffix(".audio")
    val prefix = when {
        raw.startsWith("c2.", ignoreCase = true) -> "c2."
        raw.startsWith("OMX.", ignoreCase = true) -> "OMX."
        else -> ""
    }
    val candidate = (prefix + cleaned).trim('.')
    return candidate.ifBlank { raw }.take(14)
}

internal fun shortenSourceLabel(source: String): String = when {
    source.equals("Downloaded", ignoreCase = true) -> "LOCAL"
    source.equals("Cached", ignoreCase = true) -> "CACHE"
    source.equals("Streaming", ignoreCase = true) -> "STREAM"
    source.isBlank() || source == "—" -> "—"
    else -> source.take(10).uppercase(Locale.ROOT)
}

internal fun shortenOutputEncoding(encoding: String, offload: Boolean): String {
    val raw = encoding.trim()
    if (offload) return "OFFLOAD"
    if (raw.isEmpty()) return "PCM"
    return when {
        raw.contains("FLOAT", ignoreCase = true) -> "PCM 32F"
        raw.contains("24", ignoreCase = true) -> "PCM 24B"
        raw.contains("32", ignoreCase = true) -> "PCM 32B"
        raw.contains("16", ignoreCase = true) -> "PCM 16B"
        else -> raw.take(10).uppercase(Locale.ROOT)
    }
}

private val ConsolePlatinum = Color(0xFFDCE3EC)
private val ConsoleAmber = Color(0xFFD49A5A)
private val ConsoleHairline = Color.White.copy(alpha = 0.12f)
private val ConsoleHairlineSoft = Color.White.copy(alpha = 0.07f)

/**
 * NOCT v3.0 고유 오디오 시그널 체인 계기판 (`Stats for Nerds` / 전문가용 통계).
 * - 회색 사각 카드(`StatTile`)를 전면 폐기하고 `0.5.dp` 극세사 헤어라인, 대형 `Geist Mono` 스펙,
 *   4단계 오디오 시그널 체인(`SOURCE → DECODER → OUTPUT → DEVICE`), 실시간 버퍼/라우드니스 마이크로 게이지,
 *   3개 그룹별 텔레메트리 테이블로 구성됩니다.
 */
@Composable
internal fun NoctSignalChainConsole(
    stats: NerdStats,
    streamNote: String?,
    undecodedNote: String?,
    modifier: Modifier = Modifier,
) {
    val korean = isKoreanLocale()
    val badge = formatSignalPathBadge(stats, korean = korean)
    val integrityColor = when (badge.integrity) {
        SignalPathIntegrity.BIT_PERFECT -> ObsidianColors.PureWhite
        SignalPathIntegrity.RESAMPLED -> ConsoleAmber
        SignalPathIntegrity.DIRECT, SignalPathIntegrity.OFFLOAD -> ConsolePlatinum
        SignalPathIntegrity.UNKNOWN -> Color.White.copy(alpha = 0.45f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("nerd_stats_console"),
    ) {
        // 1. 헤더 행: 좌측 마이크로 아이브로우 + 우측 시그널 무결성 극세사 상태 배지
        val titleText = tr(R.string.stats_for_nerds)
        val pureTitle = ObsidianTypography.isPureTechnicalMonoText(titleText)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (pureTitle) titleText.uppercase() else titleText,
                color = ObsidianColors.TechnicalMicroInk,
                style = ObsidianTheme.typography.microStyleFor(titleText),
                maxLines = 1,
            )
            if (stats.codec.isNotBlank() || stats.streamBitrateKbps > 0) {
                Row(
                    modifier = Modifier
                        .testTag("nerd_stats_integrity_badge")
                        .clip(RoundedCornerShape(100.dp))
                        .border(
                            width = 0.6.dp,
                            color = integrityColor.copy(alpha = if (badge.integrity == SignalPathIntegrity.RESAMPLED) 0.55f else 0.26f),
                            shape = RoundedCornerShape(100.dp),
                        )
                        .background(integrityColor.copy(alpha = 0.06f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(integrityColor),
                    )
                    Text(
                        text = listOfNotNull(badge.label, badge.detail).joinToString(" · "),
                        style = ObsidianTheme.typography.technicalMicro.copy(
                            fontSize = 9.5.sp,
                            letterSpacing = 0.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = integrityColor.copy(alpha = 0.94f),
                        maxLines = 1,
                    )
                }
            }
        }

        // 저장본 포맷 / 디코딩 불가 스트림 대체 안내 (박스 없이 좌측 1.5.dp 헤어라인 강조)
        if (!streamNote.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            NoctConsoleNoteRow(text = streamNote)
        }
        if (!undecodedNote.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            NoctConsoleNoteRow(text = undecodedNote, accent = ConsoleAmber)
        }

        // 아직 디코딩 전인 경우
        if (stats.codec.isBlank() && stats.streamBitrateKbps <= 0) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = tr(R.string.play_the_song_to_see_its),
                color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodyMedium,
            )
            return
        }

        Spacer(Modifier.height(14.dp))

        // 2. 대형 모노 스펙 헤더 (OPUS / FLAC 24-BIT + 48 kHz · 255 kbps)
        val codecHero = codecName(stats.codec).uppercase(Locale.ROOT)
        val heroPrimaryMeta = listOfNotNull(
            stats.sampleRate.takeIf { it > 0 }?.let { sampleRateText(it) },
            stats.streamBitrateKbps.takeIf { it > 0 }?.let { "${it} kbps" },
        ).joinToString(" · ")
        val heroSecondaryMeta = listOfNotNull(
            stats.channels.takeIf { it > 0 }?.let { "${it}CH" },
            stats.itag.takeIf { it > 0 }?.let { "ITAG ${it}" },
            stats.contentLength.takeIf { it > 0L }?.let { "%.2f MB".format(Locale.US, it / 1_048_576f) },
        ).joinToString(" · ")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("nerd_stats_hero_spec"),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    text = codecHero,
                    style = ObsidianTheme.typography.timeDisplay.copy(
                        fontFamily = ObsidianFonts.TechnicalMono,
                        fontSize = 28.sp,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.6).sp,
                    ),
                    color = ObsidianColors.PureWhite,
                    maxLines = 1,
                )
                if (stats.bitDepth > 0) {
                    Text(
                        text = "${stats.bitDepth}-BIT",
                        style = ObsidianTheme.typography.technicalMicro.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.6.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = ConsolePlatinum.copy(alpha = 0.82f),
                        modifier = Modifier.padding(bottom = 4.dp),
                        maxLines = 1,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                if (heroPrimaryMeta.isNotEmpty()) {
                    Text(
                        text = heroPrimaryMeta,
                        style = ObsidianTheme.typography.timeDisplay.copy(
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = Color.White.copy(alpha = 0.94f),
                        maxLines = 1,
                    )
                }
                if (heroSecondaryMeta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = heroSecondaryMeta,
                        style = ObsidianTheme.typography.technicalMicro.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.4.sp,
                        ),
                        color = ObsidianColors.TechnicalMicroInk,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        NoctConsoleHairline()
        Spacer(Modifier.height(14.dp))

        // 3. 4단계 시각 오디오 시그널 체인 (SOURCE → DECODER → OUTPUT → DEVICE)
        NoctSignalChainDiagram(
            stats = stats,
            integrity = badge.integrity,
            integrityColor = integrityColor,
        )

        Spacer(Modifier.height(14.dp))
        NoctConsoleHairline()
        Spacer(Modifier.height(14.dp))

        // 4. 실시간 버퍼 · 음압 마이크로 계기판
        NoctLiveTelemetryMeters(stats = stats, korean = korean)

        Spacer(Modifier.height(14.dp))
        NoctConsoleHairline()
        Spacer(Modifier.height(12.dp))

        // 5. 3개 그룹별 극세사 헤어라인 텔레메트리 테이블 (모든 기존 항목 100% 보존)
        val resolvedMime = resolveAudioMimeType(
            itag = stats.itag,
            rawMime = stats.container,
            hasVideoTrack = stats.videoResolution.isNotBlank(),
        )
        val streamRows = listOf(
            tr(R.string.video_id) to stats.videoId,
            tr(R.string.source) to stats.source,
            tr(R.string.stream) to listOfNotNull(
                stats.itag.takeIf { it > 0 }?.let { tr(R.string.itag, it) },
                resolvedMime.takeIf { it.isNotBlank() },
                stats.client.takeIf { it.isNotBlank() }?.let { tr(R.string.client, it) },
            ).joinToString(" · "),
            tr(R.string.bitrate) to formatStatsBitrateLine(stats.streamBitrateKbps, stats.contentLength),
        )
        val engineRows = listOf(
            tr(R.string.codec) to listOfNotNull(
                stats.codec.takeIf { it.isNotBlank() },
                stats.decoder.takeIf { it.isNotBlank() },
            ).joinToString(" · "),
            tr(R.string.format) to tr(R.string.hz_ch, stats.sampleRate, stats.channels),
            tr(R.string.output) to listOfNotNull(
                tr(R.string.hz, stats.outputEncoding, stats.outputSampleRate).takeIf { it.isNotBlank() },
                if (stats.offload) tr(R.string.offload).trim().removePrefix("·").trim() else null,
            ).joinToString(" · "),
            tr(R.string.device) to stats.outputDevice,
            tr(R.string.effects) to stats.effects,
        )
        val diagnosticRows = buildList {
            add(
                tr(R.string.loudness) to (stats.loudnessDb?.let {
                    formatStatsLoudnessLine(it.toFloat(), stats.loudnessMeasured, stats.normalizationGainDb, korean = korean)
                } ?: "—"),
            )
            add(
                tr(R.string.buffer) to formatStatsBufferLine(stats.bufferMs, stats.bandwidthKbps, korean = korean),
            )
            add(
                tr(R.string.session) to tr(R.string.underruns, stats.audioSessionId, stats.underruns),
            )
            if (stats.videoResolution.isNotBlank()) {
                add(
                    tr(R.string.video) to tr(R.string.dropped, stats.videoResolution, stats.videoCodec, stats.droppedFrames),
                )
            }
        }

        NoctTelemetrySection(header = "STREAM", rows = streamRows)
        Spacer(Modifier.height(12.dp))
        NoctTelemetrySection(header = "AUDIO ENGINE", rows = engineRows)
        Spacer(Modifier.height(12.dp))
        NoctTelemetrySection(header = "DIAGNOSTICS", rows = diagnosticRows)
    }
}

@Composable
private fun NoctConsoleNoteRow(
    text: String,
    accent: Color = Color.White.copy(alpha = 0.48f),
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(1.5.dp)
                .height(16.dp)
                .background(accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.84f),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun NoctConsoleHairline(
    color: Color = ConsoleHairline,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(color),
    )
}

@Composable
private fun NoctSignalChainDiagram(
    stats: NerdStats,
    integrity: SignalPathIntegrity,
    integrityColor: Color,
) {
    val isResampled = integrity == SignalPathIntegrity.RESAMPLED
    val rateFlowLabel = when {
        stats.sampleRate > 0 && stats.outputSampleRate > 0 -> {
            val inK = shortSampleRateKHz(stats.sampleRate)
            val outK = shortSampleRateKHz(stats.outputSampleRate)
            if (isResampled) "$inK → $outK RESAMPLED" else "$inK → $outK NATIVE"
        }
        stats.sampleRate > 0 -> shortSampleRateKHz(stats.sampleRate)
        else -> "—"
    }

    val stage1Primary = shortenSourceLabel(stats.source)
    val stage1Sub = stats.client.ifBlank {
        stats.itag.takeIf { it > 0 }?.let { "#$it" } ?: "—"
    }
    val stage2Primary = shortenDecoderName(stats.decoder, codecName(stats.codec))
    val stage2Sub = stats.sampleRate.takeIf { it > 0 }?.let { sampleRateText(it) } ?: "—"
    val stage3Primary = shortenOutputEncoding(stats.outputEncoding, stats.offload)
    val stage3Sub = stats.outputSampleRate.takeIf { it > 0 }?.let { sampleRateText(it) } ?: "—"
    val stage4Primary = stats.outputDevice.ifBlank { "—" }
    val stage4Sub = stats.effects.takeIf { it.isNotBlank() && !it.equals("None", true) && !it.equals("없음", true) }
        ?: if (stats.offload) "HW OFFLOAD" else "DIRECT"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nerd_stats_signal_chain"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "SIGNAL PATH",
                style = ObsidianTheme.typography.technicalMicro.copy(
                    fontSize = 9.5.sp,
                    letterSpacing = 1.2.sp,
                ),
                color = ObsidianColors.TechnicalMicroInk,
            )
            Text(
                text = rateFlowLabel,
                style = ObsidianTheme.typography.technicalMicro.copy(
                    fontSize = 9.5.sp,
                    letterSpacing = 0.4.sp,
                    fontWeight = if (isResampled) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = if (isResampled) ConsoleAmber else Color.White.copy(alpha = 0.62f),
                maxLines = 1,
            )
        }

        Spacer(Modifier.height(10.dp))

        // 4-노드 수평 연결선 + 정밀 도트 레일
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp),
        ) {
            val cy = size.height * 0.5f
            val centers = floatArrayOf(
                size.width * 0.125f,
                size.width * 0.375f,
                size.width * 0.625f,
                size.width * 0.875f,
            )
            val railStroke = 0.75.dp.toPx()
            val dotRadius = 2.6.dp.toPx()
            val arrowHalf = 2.5.dp.toPx()
            for (i in 0 until 3) {
                val x0 = centers[i] + dotRadius + 3.dp.toPx()
                val x1 = centers[i + 1] - dotRadius - 3.dp.toPx()
                if (x1 > x0) {
                    val segColor = if (i == 1 && isResampled) ConsoleAmber.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.22f)
                    drawLine(
                        color = segColor,
                        start = Offset(x0, cy),
                        end = Offset(x1, cy),
                        strokeWidth = railStroke,
                    )
                    val mx = (x0 + x1) * 0.5f
                    drawLine(
                        color = segColor.copy(alpha = (segColor.alpha * 1.8f).coerceAtMost(0.85f)),
                        start = Offset(mx - arrowHalf * 0.6f, cy - arrowHalf),
                        end = Offset(mx + arrowHalf * 0.6f, cy),
                        strokeWidth = railStroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = segColor.copy(alpha = (segColor.alpha * 1.8f).coerceAtMost(0.85f)),
                        start = Offset(mx + arrowHalf * 0.6f, cy),
                        end = Offset(mx - arrowHalf * 0.6f, cy + arrowHalf),
                        strokeWidth = railStroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
            for (i in centers.indices) {
                val nodeColor = when {
                    i == 2 && isResampled -> ConsoleAmber
                    i == 3 -> integrityColor
                    else -> Color.White.copy(alpha = 0.88f)
                }
                drawCircle(
                    color = nodeColor,
                    radius = dotRadius,
                    center = Offset(centers[i], cy),
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SignalStageColumn(
                eyebrow = "SOURCE",
                primary = stage1Primary,
                secondary = stage1Sub,
                modifier = Modifier.weight(1f),
            )
            SignalStageColumn(
                eyebrow = "DECODER",
                primary = stage2Primary,
                secondary = stage2Sub,
                modifier = Modifier.weight(1f),
            )
            SignalStageColumn(
                eyebrow = "OUTPUT",
                primary = stage3Primary,
                secondary = stage3Sub,
                highlightColor = if (isResampled) ConsoleAmber else null,
                modifier = Modifier.weight(1f),
            )
            SignalStageColumn(
                eyebrow = "DEVICE",
                primary = stage4Primary,
                secondary = stage4Sub,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SignalStageColumn(
    eyebrow: String,
    primary: String,
    secondary: String,
    modifier: Modifier = Modifier,
    highlightColor: Color? = null,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = eyebrow,
            style = ObsidianTheme.typography.technicalMicro.copy(
                fontSize = 8.sp,
                letterSpacing = 0.7.sp,
            ),
            color = Color.White.copy(alpha = 0.36f),
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = primary,
            style = MonoStyle.copy(
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = highlightColor ?: Color.White.copy(alpha = 0.92f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            text = secondary,
            style = ObsidianTheme.typography.technicalMicro.copy(
                fontSize = 9.sp,
                lineHeight = 12.sp,
            ),
            color = highlightColor?.copy(alpha = 0.78f) ?: Color.White.copy(alpha = 0.48f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun NoctLiveTelemetryMeters(
    stats: NerdStats,
    korean: Boolean,
) {
    val bufferFrac by animateFloatAsState(
        targetValue = computeBufferGaugeFraction(stats.bufferMs),
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "nerd_stats_buffer_gauge",
    )
    val loudnessRaw = stats.loudnessDb?.toFloat()
    val loudnessFrac by animateFloatAsState(
        targetValue = loudnessRaw?.let { computeLoudnessGaugeFraction(it) } ?: 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "nerd_stats_loudness_gauge",
    )
    val hasUnderruns = stats.underruns > 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nerd_stats_live_meters"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 실시간 버퍼 & 대역폭 마이크로 바
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "BUFFER",
                    style = ObsidianTheme.typography.technicalMicro.copy(
                        fontSize = 9.5.sp,
                        letterSpacing = 1.1.sp,
                    ),
                    color = ObsidianColors.TechnicalMicroInk,
                )
                Text(
                    text = formatStatsBufferLine(stats.bufferMs, stats.bandwidthKbps, korean = korean),
                    style = ObsidianTheme.typography.timeCompact.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color.White.copy(alpha = 0.90f),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            ) {
                val barH = 2.dp.toPx()
                val topY = (size.height - barH) * 0.5f
                // 베이스 트랙
                drawRect(
                    color = Color.White.copy(alpha = 0.12f),
                    topLeft = Offset(0f, topY),
                    size = Size(size.width, barH),
                )
                // 활성 버퍼 Fill
                val fillW = (size.width * bufferFrac).coerceIn(0f, size.width)
                if (fillW > 0.5f) {
                    drawRect(
                        color = if (hasUnderruns) ConsoleAmber else ObsidianColors.PureWhite.copy(alpha = 0.88f),
                        topLeft = Offset(0f, topY),
                        size = Size(fillW, barH),
                    )
                }
                // 5s / 15s / 30s 미세 눈금 틱 (제곱근 스케일)
                val tickPositions = floatArrayOf(0.289f, 0.5f, 0.707f)
                val tickW = 0.75.dp.toPx()
                for (p in tickPositions) {
                    val x = size.width * p
                    drawLine(
                        color = Color.White.copy(alpha = 0.24f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = tickW,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "SESSION #${stats.audioSessionId}",
                    style = ObsidianTheme.typography.technicalMicro.copy(fontSize = 9.sp),
                    color = Color.White.copy(alpha = 0.38f),
                )
                Text(
                    text = if (hasUnderruns) {
                        trBi("언더런 ${stats.underruns}회", "${stats.underruns} UNDERRUNS")
                    } else {
                        "0 UNDERRUNS"
                    },
                    style = ObsidianTheme.typography.technicalMicro.copy(
                        fontSize = 9.sp,
                        fontWeight = if (hasUnderruns) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (hasUnderruns) ConsoleAmber else Color.White.copy(alpha = 0.44f),
                )
            }
        }

        // 2) 실시간 음압(LUFS) & 정규화 게인 오프셋 게이지
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "LOUDNESS",
                    style = ObsidianTheme.typography.technicalMicro.copy(
                        fontSize = 9.5.sp,
                        letterSpacing = 1.1.sp,
                    ),
                    color = ObsidianColors.TechnicalMicroInk,
                )
                Text(
                    text = loudnessRaw?.let {
                        formatStatsLoudnessLine(it, stats.loudnessMeasured, stats.normalizationGainDb, korean = korean)
                    } ?: "—",
                    style = ObsidianTheme.typography.timeCompact.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = if (loudnessRaw != null) Color.White.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.38f),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(6.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
            ) {
                val barH = 2.dp.toPx()
                val topY = (size.height - barH) * 0.5f
                drawRect(
                    color = Color.White.copy(alpha = 0.12f),
                    topLeft = Offset(0f, topY),
                    size = Size(size.width, barH),
                )
                if (loudnessRaw != null) {
                    val fillW = (size.width * loudnessFrac).coerceIn(0f, size.width)
                    if (fillW > 0.5f) {
                        drawRect(
                            color = ConsolePlatinum.copy(alpha = 0.82f),
                            topLeft = Offset(0f, topY),
                            size = Size(fillW, barH),
                        )
                    }
                    // 정규화 게인 오프셋 미세 지시점 (-12..+12 dB -> 중심에서 좌/우)
                    if (stats.normalizationGainDb != 0f) {
                        val gainX = size.width * computeGainOffsetFraction(stats.normalizationGainDb)
                        val gainColor = if (stats.normalizationGainDb > 0f) ConsolePlatinum else ConsoleAmber
                        drawCircle(
                            color = gainColor,
                            radius = 2.2.dp.toPx(),
                            center = Offset(gainX, size.height * 0.5f),
                        )
                    }
                }
                // -14 LUFS 표준 레퍼런스 눈금선
                val ref14X = size.width * computeLoudnessGaugeFraction(-14f)
                drawLine(
                    color = Color.White.copy(alpha = 0.48f),
                    start = Offset(ref14X, 0f),
                    end = Offset(ref14X, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "-24",
                    style = ObsidianTheme.typography.technicalMicro.copy(fontSize = 8.5.sp),
                    color = Color.White.copy(alpha = 0.34f),
                )
                Text(
                    text = "-14 REF",
                    style = ObsidianTheme.typography.technicalMicro.copy(fontSize = 8.5.sp),
                    color = Color.White.copy(alpha = 0.42f),
                )
                Text(
                    text = "0 dB",
                    style = ObsidianTheme.typography.technicalMicro.copy(fontSize = 8.5.sp),
                    color = Color.White.copy(alpha = 0.34f),
                )
            }
        }
    }
}

@Composable
private fun NoctTelemetrySection(
    header: String,
    rows: List<Pair<String, String>>,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = header,
            style = ObsidianTheme.typography.technicalMicro.copy(
                fontSize = 9.5.sp,
                letterSpacing = 1.4.sp,
            ),
            color = Color.White.copy(alpha = 0.42f),
            modifier = Modifier.padding(bottom = 4.dp),
        )
        rows.forEachIndexed { idx, (k, v) ->
            if (idx > 0) {
                NoctConsoleHairline(color = ConsoleHairlineSoft)
            }
            val pureKey = ObsidianTypography.isPureTechnicalMonoText(k)
            val valText = v.ifBlank { "—" }
            val pureVal = ObsidianTypography.isPureTechnicalMonoText(valText)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (pureKey) k.uppercase() else k,
                    style = ObsidianTheme.typography.microStyleFor(k),
                    color = ObsidianColors.TechnicalMicroInk,
                    modifier = Modifier.width(92.dp),
                    maxLines = 1,
                )
                Text(
                    text = valText,
                    style = if (pureVal) MonoStyle else MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.90f),
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
