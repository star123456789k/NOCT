package com.prism.music.custom

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 공통 AI JSON 방어 파서 (`AiJsonAdapter`).
 *
 * - 파싱 전 마크다운 코드 펜스(```json ... ```)와 앞뒤 잡텍스트(서문/후문)를 제거합니다.
 * - 신형 경량 인덱스 맵 `{"0": "번역"}` 및 독음 포함 맵 `{"0": ["번역", "독음"]}`을 파싱합니다.
 * - 구형/폴백 객체 배열 `[{"id": 0, "t": "번역", "reading_ko": "독음"}]` 및 문자열 배열 `["번역0", ...]`도
 *   안전하게 복구합니다.
 * - `kotlinx.serialization.json`을 1차 엔진으로 사용해 Android 런타임과 순수 JVM 테스트 모두에서 동일하게 동작합니다.
 */
object AiJsonAdapter {

    private val WRAPPER_KEYS = listOf("translations", "lines", "items", "results", "data")

    internal val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * 원시 LLM 응답에서 마크다운 펜스와 앞뒤 잡텍스트를 제거한 JSON 본문을 추출합니다.
     */
    fun cleanRawJson(raw: String): String {
        val unfenced = AiJsonUtils.stripCodeFences(raw).trim()
        if (unfenced.isEmpty()) return ""
        val firstObj = unfenced.indexOf('{')
        val firstArr = unfenced.indexOf('[')
        val preferObj = when {
            firstObj < 0 && firstArr < 0 -> return unfenced
            firstObj < 0 -> false
            firstArr < 0 -> true
            else -> firstObj < firstArr
        }
        val extracted = if (preferObj) {
            AiJsonUtils.extractBalancedJson(unfenced, '{', '}')
        } else {
            AiJsonUtils.extractBalancedJson(unfenced, '[', ']')
        }
        return (extracted ?: unfenced).trim()
    }

    fun parseJsonObject(raw: String): JSONObject? = AiJsonUtils.parseJsonObjectRobust(raw)

    fun parseJsonArray(raw: String): JSONArray? = AiJsonUtils.parseJsonArrayRobust(raw)

    /**
     * 원시 문자열에서 마크다운 펜스·잡텍스트·trailing comma·잘린 JSON을 복구해 [JsonElement]로 파싱합니다.
     */
    fun parseElementRobust(raw: String, preferObject: Boolean? = null): JsonElement? {
        val unfenced = AiJsonUtils.stripCodeFences(raw).trim()
        if (unfenced.isEmpty()) return null

        runCatching { lenientJson.parseToJsonElement(unfenced) }.getOrNull()?.let { return it }

        val firstObj = unfenced.indexOf('{')
        val firstArr = unfenced.indexOf('[')
        val isObj = preferObject ?: when {
            firstObj < 0 && firstArr < 0 -> return null
            firstObj < 0 -> false
            firstArr < 0 -> true
            else -> firstObj < firstArr
        }

        val extracted = if (isObj) {
            AiJsonUtils.extractBalancedJson(unfenced, '{', '}')
        } else {
            AiJsonUtils.extractBalancedJson(unfenced, '[', ']')
        } ?: return null

        runCatching { lenientJson.parseToJsonElement(extracted) }.getOrNull()?.let { return it }

        val noTrailing = AiJsonUtils.removeTrailingCommas(extracted)
        runCatching { lenientJson.parseToJsonElement(noTrailing) }.getOrNull()?.let { return it }

        val repaired = AiJsonUtils.repairTruncatedJson(noTrailing)
        runCatching { lenientJson.parseToJsonElement(repaired) }.getOrNull()?.let { return it }

        var cursor = noTrailing.length
        repeat(6) {
            val cut = maxOf(
                noTrailing.lastIndexOf(',', cursor - 1),
                noTrailing.lastIndexOf('}', cursor - 1),
                noTrailing.lastIndexOf(']', cursor - 1),
            )
            if (cut <= 0) return@repeat
            val candidate = AiJsonUtils.repairTruncatedJson(noTrailing.substring(0, cut + 1))
            runCatching { lenientJson.parseToJsonElement(candidate) }.getOrNull()?.let { return it }
            cursor = cut
        }
        return null
    }

    /**
     * 신형 인덱스 맵(`{"0": "번역"}`, `{"0": ["번역", "독음"]}`)과
     * 기존 배열 응답(`[{"id": 0, "t": "...", "reading_ko": "..."}]`, `["..."]`)을
     * 모두 안전하게 복구해 `Map<Int, AiLyricsTranslator.TranslatedLineEntry>`로 반환합니다.
     */
    fun parseIndexedTranslations(
        raw: String,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        if (raw.isBlank() || expectedCount <= 0) return emptyMap()
        val unfenced = AiJsonUtils.stripCodeFences(raw).trim()
        if (unfenced.isEmpty()) return emptyMap()

        val firstObj = unfenced.indexOf('{')
        val firstArr = unfenced.indexOf('[')
        val tryObjectFirst = firstObj >= 0 && (firstArr < 0 || firstObj < firstArr)

        if (tryObjectFirst) {
            parseFromKxObject(unfenced, expectedCount).takeIf { it.isNotEmpty() }?.let { return it }
            parseFromKxArray(unfenced, expectedCount).takeIf { it.isNotEmpty() }?.let { return it }
        } else {
            parseFromKxArray(unfenced, expectedCount).takeIf { it.isNotEmpty() }?.let { return it }
            parseFromKxObject(unfenced, expectedCount).takeIf { it.isNotEmpty() }?.let { return it }
        }

        // 부분 손상된 객체 배열 정규식 복구
        parsePartialObjectRegex(unfenced, expectedCount).takeIf { it.isNotEmpty() }?.let { return it }

        // 최후 폴백: 번호 매겨진 줄 텍스트 ("0: 번역") 복구
        return parseNumberedLinesFallback(unfenced, expectedCount)
    }

    private fun parseFromKxObject(
        unfenced: String,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        val obj = parseElementRobust(unfenced, preferObject = true) as? JsonObject ?: return emptyMap()

        for (wrapperKey in WRAPPER_KEYS) {
            val child = obj[wrapperKey] ?: continue
            when (child) {
                is JsonObject -> {
                    val mapped = extractIndexMap(child, expectedCount)
                    if (mapped.isNotEmpty()) return mapped
                }
                is JsonArray -> {
                    val mapped = extractFromArray(child, expectedCount)
                    if (mapped.isNotEmpty()) return mapped
                }
                else -> Unit
            }
        }

        val direct = extractIndexMap(obj, expectedCount)
        if (direct.isNotEmpty()) return direct

        // 임의 래퍼 키 내부에 배열이 감싸진 경우
        for (value in obj.values) {
            if (value is JsonArray) {
                val mapped = extractFromArray(value, expectedCount)
                if (mapped.isNotEmpty()) return mapped
            } else if (value is JsonObject) {
                val mapped = extractIndexMap(value, expectedCount)
                if (mapped.isNotEmpty()) return mapped
            }
        }
        return emptyMap()
    }

    private fun parseFromKxArray(
        unfenced: String,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        val arr = parseElementRobust(unfenced, preferObject = false) as? JsonArray ?: return emptyMap()
        return extractFromArray(arr, expectedCount)
    }

    private fun extractIndexMap(
        obj: JsonObject,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        val result = LinkedHashMap<Int, AiLyricsTranslator.TranslatedLineEntry>(expectedCount)
        for ((rawKey, elem) in obj) {
            val idx = rawKey.trim().toIntOrNull() ?: continue
            if (idx !in 0 until expectedCount) continue
            if (elem is JsonNull) continue
            val entry = decodeElement(elem) ?: continue
            result[idx] = entry
        }
        return result
    }

    private fun extractFromArray(
        arr: JsonArray,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        val result = LinkedHashMap<Int, AiLyricsTranslator.TranslatedLineEntry>(expectedCount)
        arr.forEachIndexed { i, item ->
            if (item is JsonNull) return@forEachIndexed
            when (item) {
                is JsonObject -> {
                    val idx = (item["id"] as? JsonPrimitive)?.intOrNull ?: i
                    if (idx !in 0 until expectedCount) return@forEachIndexed
                    val entry = decodeElement(item) ?: return@forEachIndexed
                    result[idx] = entry
                }
                is JsonArray, is JsonPrimitive -> {
                    if (i !in 0 until expectedCount) return@forEachIndexed
                    val entry = decodeElement(item) ?: return@forEachIndexed
                    result[i] = entry
                }
            }
        }
        return result
    }

    private fun decodeElement(elem: JsonElement): AiLyricsTranslator.TranslatedLineEntry? {
        return when (elem) {
            is JsonPrimitive -> {
                if (!elem.isString) return null
                val text = elem.content.trim()
                if (text.isEmpty() || text.equals("null", ignoreCase = true)) {
                    null
                } else {
                    AiLyricsTranslator.TranslatedLineEntry(translation = text, readingKo = null)
                }
            }
            is JsonArray -> {
                val first = (elem.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (first.isEmpty() || first.equals("null", ignoreCase = true)) return null
                val secondRaw = (elem.getOrNull(1) as? JsonPrimitive)
                    ?.takeUnless { elem.getOrNull(1) is JsonNull }
                    ?.contentOrNull
                    ?.trim()
                    .orEmpty()
                val reading = secondRaw.takeUnless {
                    it.isEmpty() || it.equals("null", ignoreCase = true) || it.equals("none", ignoreCase = true)
                }
                AiLyricsTranslator.TranslatedLineEntry(translation = first, readingKo = reading)
            }
            is JsonObject -> {
                val trans = optNonNullString(elem, "t", "trans", "translation", "text") ?: return null
                val reading = optNonNullString(elem, "reading_ko", "readingKo", "pronunciation_ko", "reading")
                AiLyricsTranslator.TranslatedLineEntry(translation = trans, readingKo = reading)
            }
        }
    }

    private fun optNonNullString(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val elem = obj[key] ?: continue
            if (elem is JsonNull) continue
            val value = (elem as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true) && !value.equals("none", ignoreCase = true)) {
                return value
            }
        }
        return null
    }

    private fun parsePartialObjectRegex(
        text: String,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        val result = LinkedHashMap<Int, AiLyricsTranslator.TranslatedLineEntry>()
        val objRegex = Regex("""\{[^{}]*"id"\s*:\s*(\d+)[^{}]*\}""")
        val tRegex = Regex(""""(?:t|trans|translation|text)"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        val rRegex = Regex(""""(?:reading_ko|readingKo|pronunciation_ko|reading)"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        for (m in objRegex.findAll(text)) {
            val id = m.groupValues[1].toIntOrNull() ?: continue
            if (id !in 0 until expectedCount) continue
            val block = m.value
            val t = tRegex.find(block)?.groupValues?.get(1)
                ?.replace("\\\"", "\"")
                ?.replace("\\n", " ")
                ?.trim()
                .orEmpty()
            if (t.isEmpty()) continue
            val r = rRegex.find(block)?.groupValues?.get(1)
                ?.replace("\\\"", "\"")
                ?.replace("\\n", " ")
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            result[id] = AiLyricsTranslator.TranslatedLineEntry(translation = t, readingKo = r)
        }
        return result
    }

    private fun parseNumberedLinesFallback(
        text: String,
        expectedCount: Int,
    ): Map<Int, AiLyricsTranslator.TranslatedLineEntry> {
        val result = LinkedHashMap<Int, AiLyricsTranslator.TranslatedLineEntry>()
        val pattern = Regex("^\"?(\\d+)\"?\\s*[:=]\\s*\"?(.*?)\"?,?$")
        for (rawLine in text.lines()) {
            val match = pattern.find(rawLine.trim()) ?: continue
            val idx = match.groupValues[1].toIntOrNull() ?: continue
            if (idx !in 0 until expectedCount) continue
            val value = match.groupValues[2].trim()
            if (value.isNotEmpty() && !value.startsWith("[") && !value.startsWith("{")) {
                result[idx] = AiLyricsTranslator.TranslatedLineEntry(translation = value, readingKo = null)
            }
        }
        return result
    }
}
