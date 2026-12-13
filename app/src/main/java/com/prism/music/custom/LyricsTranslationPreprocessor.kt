package com.prism.music.custom

import java.security.MessageDigest

/**
 * AI 가사 번역 전처리기.
 *
 * 1. 곡 전체 한글 비율로 스킵하지 않고 **라인 단위**로 외국어 포함 여부를 판별합니다.
 *    외국어 줄이 0개일 때만 API 호출을 생략하며, 한/영 혼합 줄은 줄 전체를 번역 대상에 포함합니다.
 * 2. 중복 후렴구는 최초 등장 순서를 유지하는 [LinkedHashSet] 기반으로 압축
 *    (정규화 키: `trim()` + 연속 공백 1칸)하여 고유 줄만 정수 인덱스 ID로 전송하고,
 *    응답을 원본 타임라인 인덱스에 정확히 복원합니다.
 * 3. `reading_ko`(발음/독음) 요청 조건은 가사 표시 모드가 [LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION]이면서
 *    한국어 타깃(`ko`)이고, 비라틴 외국어 문자(일본어·중국어·키릴 등)가 포함된 곡일 때만 활성화합니다.
 */
object LyricsTranslationPreprocessor {

    private val WHITESPACE_REGEX = Regex("\\s+")

    data class UniqueLyricEntry(
        val id: Int,
        val text: String,
        val normalizedKey: String,
        val originalIndices: List<Int>,
    )

    data class PreparedLyricsBatch(
        val originalCount: Int,
        val uniqueLines: List<UniqueLyricEntry>,
        val includeReading: Boolean,
        val isJapanese: Boolean,
        val hasNonLatinForeign: Boolean,
        val lyricsHash: String,
    ) {
        val skipApi: Boolean get() = uniqueLines.isEmpty()
    }

    /**
     * 중복 후렴구 비교용 정규화 키: 앞뒤 공백 제거 + 연속 공백 1칸 축약.
     */
    fun normalizeDedupKey(line: String): String =
        line.trim().replace(WHITESPACE_REGEX, " ")

    /**
     * 라인 단위로 타깃 언어 기준 번역이 필요한 외국어 문자가 포함되어 있는지 판별합니다.
     * - 순수 추임새/기호/공백 줄은 번역 대상에서 제외합니다.
     * - 한/영 혼합 줄("너와 걷던 Midnight sky")은 외국어(Latin)가 포함되므로 `true`를 반환하며 줄 전체를 전송합니다.
     */
    fun lineContainsForeignText(line: String, targetLang: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return false
        if (AiLyricsTranslator.isPureVocalizationOrSymbol(trimmed)) return false

        val lang = targetLang.lowercase()
        return when {
            lang.startsWith("ko") -> {
                var hasForeignLetter = false
                for (ch in trimmed) {
                    if (isForeignLetterForKorean(ch)) {
                        hasForeignLetter = true
                        break
                    }
                }
                hasForeignLetter
            }
            lang.startsWith("en") -> {
                var hasNonLatinLetter = false
                for (ch in trimmed) {
                    if (ch.isLetter() && !isLatinLetter(ch)) {
                        hasNonLatinLetter = true
                        break
                    }
                }
                hasNonLatinLetter
            }
            lang.startsWith("ja") -> {
                var hasNonJapaneseLetter = false
                for (ch in trimmed) {
                    if (ch.isLetter() && !isJapaneseScriptChar(ch)) {
                        hasNonJapaneseLetter = true
                        break
                    }
                }
                hasNonJapaneseLetter
            }
            lang.startsWith("zh") -> {
                var hasNonCjkLetter = false
                for (ch in trimmed) {
                    if (ch.isLetter() && !isCjkIdeograph(ch)) {
                        hasNonCjkLetter = true
                        break
                    }
                }
                hasNonCjkLetter
            }
            else -> trimmed.any { it.isLetter() }
        }
    }

    /**
     * 외국어 줄이 0개일 때만 API 호출을 생략해야 합니다.
     */
    fun shouldSkipTranslation(lines: List<String>, targetLang: String): Boolean =
        lines.none { lineContainsForeignText(it, targetLang) }

    /**
     * 비라틴 외국어 문자(일본어 가나·한자, 중국어 한자, 키릴, 태국어, 아랍어, 그리스어 등)가
     * 번역 대상 줄에 1글자라도 포함되어 있는지 판별합니다.
     * 영어 팝송(순수 라틴 문자)이나 순수 한국어 곡은 `false`를 반환합니다.
     */
    fun hasNonLatinForeignScript(lines: List<String>, targetLang: String): Boolean {
        val isKoTarget = targetLang.lowercase().startsWith("ko")
        for (line in lines) {
            if (!lineContainsForeignText(line, targetLang)) continue
            for (ch in line) {
                if (isNonLatinForeignChar(ch, excludeHangul = isKoTarget)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * 독음(`reading_ko`) 요청 여부 판별:
     * - 가사 표시 모드가 `발음+번역`([LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION])이고
     * - 타깃 언어가 한국어(`ko`)이며
     * - 비라틴 외국어 문자(일본어·중국어 등)가 포함된 곡일 때만 `true`.
     * - 영어 팝송이나 일반 `번역` 모드에서는 `false`를 반환해 토큰 낭비를 막습니다.
     */
    fun shouldRequestReadingKo(
        displayMode: LyricsDisplayMode,
        targetLang: String,
        lines: List<String>,
    ): Boolean {
        if (displayMode != LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION) return false
        if (!targetLang.lowercase().startsWith("ko")) return false
        return hasNonLatinForeignScript(lines, targetLang)
    }

    /**
     * 일본어 가사 여부 감지 (Gemini 우선 라우팅용).
     * 히라가나·가타카나가 1글자 이상 존재하면 일본어 가사로 판별합니다.
     */
    fun detectJapaneseLyrics(lines: List<String>): Boolean {
        for (line in lines) {
            for (ch in line) {
                if (isJapaneseKana(ch)) return true
            }
        }
        return false
    }

    /**
     * 정규화 캐시 키용 안정적인 가사 해시(16-hex SHA-256).
     */
    fun computeLyricsHash(lines: List<String>): String {
        val normalized = lines.joinToString("\n") { normalizeDedupKey(it) }
        return runCatching {
            val bytes = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            bytes.take(8).joinToString("") { "%02x".format(it) }
        }.getOrElse {
            normalized.hashCode().toUInt().toString(16)
        }
    }

    /**
     * 원본 가사 배열을 전처리하여 중복 제거된 고유 줄 배치와 메타데이터를 생성합니다.
     */
    fun prepare(
        lines: List<String>,
        targetLang: String,
        displayMode: LyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
        includeReadingOverride: Boolean? = null,
    ): PreparedLyricsBatch {
        val uniqueOrder = LinkedHashSet<String>()
        val keyToFirstText = HashMap<String, String>()
        val keyToIndices = HashMap<String, MutableList<Int>>()

        lines.forEachIndexed { idx, raw ->
            if (!lineContainsForeignText(raw, targetLang)) return@forEachIndexed
            val normKey = normalizeDedupKey(raw)
            if (normKey.isEmpty()) return@forEachIndexed
            if (uniqueOrder.add(normKey)) {
                keyToFirstText[normKey] = raw.trim()
                keyToIndices[normKey] = mutableListOf(idx)
            } else {
                keyToIndices.getValue(normKey).add(idx)
            }
        }

        val uniqueEntries = uniqueOrder.mapIndexed { id, normKey ->
            UniqueLyricEntry(
                id = id,
                text = keyToFirstText.getValue(normKey),
                normalizedKey = normKey,
                originalIndices = keyToIndices.getValue(normKey).toList(),
            )
        }

        val hasNonLatin = hasNonLatinForeignScript(lines, targetLang)
        val includeReading = includeReadingOverride ?: (
            displayMode == LyricsDisplayMode.PRONUNCIATION_AND_TRANSLATION &&
                targetLang.lowercase().startsWith("ko") &&
                hasNonLatin
            )
        val isJapanese = detectJapaneseLyrics(lines)
        val lyricsHash = computeLyricsHash(lines)

        return PreparedLyricsBatch(
            originalCount = lines.size,
            uniqueLines = uniqueEntries,
            includeReading = includeReading,
            isJapanese = isJapanese,
            hasNonLatinForeign = hasNonLatin,
            lyricsHash = lyricsHash,
        )
    }

    /**
     * 고유 인덱스별 번역/독음 결과를 원본 타임라인 크기의 리스트로 복원합니다 (줄 밀림 방지).
     */
    fun expandToTimeline(
        batch: PreparedLyricsBatch,
        parsed: Map<Int, AiLyricsTranslator.TranslatedLineEntry>,
        originalLines: List<String>,
    ): Pair<List<String?>, List<String?>> {
        val translations = MutableList<String?>(batch.originalCount) { null }
        val readings = MutableList<String?>(batch.originalCount) { null }

        for (entry in batch.uniqueLines) {
            val resolved = parsed[entry.id] ?: continue
            val cleanTranslation = resolved.translation.trim().ifEmpty { null }
            for (origIdx in entry.originalIndices) {
                if (origIdx !in 0 until batch.originalCount) continue
                val origText = originalLines.getOrNull(origIdx).orEmpty()
                if (cleanTranslation != null) {
                    translations[origIdx] = cleanTranslation
                }
                if (batch.includeReading) {
                    readings[origIdx] = AiLyricsTranslator.sanitizeReadingKo(origText, resolved.readingKo)
                }
            }
        }

        val finalReadings = if (batch.includeReading && readings.any { !it.isNullOrBlank() }) {
            readings
        } else {
            emptyList()
        }
        return translations to finalReadings
    }

    private fun isHangulChar(ch: Char): Boolean =
        ch in '\uAC00'..'\uD7A3' || ch in '\u3130'..'\u318F' || ch in '\u1100'..'\u11FF'

    private fun isLatinLetter(ch: Char): Boolean =
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '\u00C0'..'\u024F' || ch in '\u1E00'..'\u1EFF'

    private fun isJapaneseKana(ch: Char): Boolean =
        ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF' || ch in '\uFF66'..'\uFF9F'

    private fun isCjkIdeograph(ch: Char): Boolean =
        ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF'

    private fun isJapaneseScriptChar(ch: Char): Boolean =
        isJapaneseKana(ch) || isCjkIdeograph(ch)

    private fun isForeignLetterForKorean(ch: Char): Boolean {
        if (!ch.isLetter()) return false
        return !isHangulChar(ch)
    }

    private fun isNonLatinForeignChar(ch: Char, excludeHangul: Boolean): Boolean {
        if (!ch.isLetter()) return false
        if (isLatinLetter(ch)) return false
        if (excludeHangul && isHangulChar(ch)) return false
        return true
    }
}
