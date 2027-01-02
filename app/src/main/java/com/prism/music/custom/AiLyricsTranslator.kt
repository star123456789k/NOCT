package com.prism.music.custom

import android.content.Context
import com.prism.music.data.lyrics.LyricsTranslator
import com.prism.music.trBi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

object AiLyricsTranslator {

    private const val UNIQUE_CHUNK_SIZE = 55
    private const val MAX_CONCURRENT_CHUNKS = 2
    private const val CACHE_VERSION = "v3"

    private val memCache = object : LinkedHashMap<String, LyricsTranslator.Translation>(40, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsTranslator.Translation>?) = size > 64
    }

    private val latinWordRegex = Regex("[a-zA-Z]{2,}")
    private val whitespaceCollapseRegex = Regex("\\s+")
    private val nonLexicalVocalizations = setOf(
        "oh", "ooh", "oooh", "ooo", "ah", "aah", "aaah", "aaa", "eh", "uh", "uuh",
        "um", "umm", "hm", "hmm", "hmmm", "mm", "mmm", "mmmm",
        "la", "na", "da", "woah", "whoa",
    )

    internal data class UniqueLyricGroup(
        val text: String,
        val indices: List<Int>,
    )

    data class TranslatedLineEntry(
        val translation: String,
        val readingKo: String? = null,
    )

    private val legacyIndex = ConcurrentHashMap<String, Boolean>()
    private val legacyIndexBuilt = java.util.concurrent.atomic.AtomicBoolean(false)
    private val legacyIndexBuilding = java.util.concurrent.atomic.AtomicBoolean(false)
    private val legacyIndexExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "ai-lyrics-cache-index").apply { isDaemon = true }
    }

    /** Test hook to simulate main-thread detection deterministically in JVM unit tests. */
    @Volatile
    internal var mainThreadDetectorOverride: (() -> Boolean)? = null

    internal fun isMainThread(): Boolean {
        mainThreadDetectorOverride?.let { return it() }
        return runCatching {
            val looper = android.os.Looper.getMainLooper()
            looper != null && looper.thread === Thread.currentThread()
        }.getOrDefault(false)
    }

    private fun ensureLegacyIndexAsync(appCtx: Context) {
        if (legacyIndexBuilt.get() || !legacyIndexBuilding.compareAndSet(false, true)) return
        legacyIndexExecutor.execute {
            runCatching {
                val dir = File(appCtx.filesDir, "ai_lyrics_cache")
                if (dir.exists()) {
                    dir.listFiles()?.forEach { f ->
                        if (f.isFile && f.name.endsWith(".json")) {
                            // Filename shape: v3_<md5(songId)>_<lang>_<promptHash>.json
                            val parts = f.name.removeSuffix(".json").split('_')
                            if (parts.size >= 3) {
                                legacyIndex["${parts[1]}_${parts[2]}"] = true
                            }
                        }
                    }
                }
            }
            legacyIndexBuilt.set(true)
            legacyIndexBuilding.set(false)
        }
    }

    fun clearMemoryCache() {
        synchronized(memCache) { memCache.clear() }
    }

    internal fun resetLegacyIndexForTest() {
        legacyIndex.clear()
        legacyIndexBuilt.set(false)
        legacyIndexBuilding.set(false)
    }

    fun hasCached(
        context: Context,
        songId: String,
        targetLang: String,
        config: AiConfig,
        lines: List<String>? = null,
    ): Boolean {
        val appCtx = context.applicationContext
        val legacyKey = legacyCacheKey(songId, targetLang, config)
        synchronized(memCache) {
            if (memCache.containsKey(legacyKey)) return true
        }
        val indexKey = "${md5(songId)}_${targetLang}"
        if (legacyIndex[indexKey] == true) return true
        if (isMainThread()) {
            // Never perform File.listFiles() or disk JSON parsing on the UI thread (caused 60-150ms stalls).
            ensureLegacyIndexAsync(appCtx)
            return false
        }
        if (lines != null) {
            val hash = LyricsTranslationPreprocessor.computeLyricsHash(lines)
            val normKey = AiNormalizedCache.CacheKey(
                videoId = songId,
                taskType = AiTaskType.LYRICS_TRANSLATE,
                targetLang = targetLang,
                lyricsHash = hash,
                includeReading = false,
            )
            if (AiNormalizedCache.getLyricsTranslationWithSuperset(appCtx, normKey) != null) return true
        } else if (AiNormalizedCache.hasVideoTask(appCtx, songId, AiTaskType.LYRICS_TRANSLATE, targetLang)) {
            return true
        }
        if (loadFromLegacyCache(appCtx, legacyKey) != null) {
            legacyIndex[indexKey] = true
            return true
        }
        val found = findLegacyCacheForSong(appCtx, songId, targetLang) != null
        if (found) legacyIndex[indexKey] = true
        return found
    }

    /** 해당 곡의 캐시가 AI 문학·음악적 번역 개선을 완료한 상태인지 확인합니다. */
    fun isRefinedCached(
        context: Context,
        songId: String,
        targetLang: String,
        config: AiConfig,
        lines: List<String>? = null,
    ): Boolean {
        val appCtx = context.applicationContext
        if (isMainThread()) {
            ensureLegacyIndexAsync(appCtx)
            return false
        }
        if (lines != null) {
            val hash = LyricsTranslationPreprocessor.computeLyricsHash(lines)
            val normKey = AiNormalizedCache.CacheKey(
                videoId = songId,
                taskType = AiTaskType.LYRICS_TRANSLATE,
                targetLang = targetLang,
                lyricsHash = hash,
                includeReading = false,
            )
            if (AiNormalizedCache.isLyricsRefined(appCtx, normKey)) return true
        } else if (AiNormalizedCache.hasRefinedLyrics(appCtx, songId, targetLang)) {
            return true
        }
        val key = legacyCacheKey(songId, targetLang, config)
        val file = getLegacyCacheFile(appCtx, key)
        if (!file.exists()) return false
        return runCatching {
            JSONObject(file.readText(Charsets.UTF_8)).optBoolean("refined", false)
        }.getOrDefault(false)
    }

    /** 특정 곡의 AI 가사 번역 메모리·정규화 캐시·레거시 디스크 캐시를 삭제해 강제 재번역을 유도합니다. */
    fun clearCacheForSong(context: Context, songId: String) {
        val appCtx = context.applicationContext
        AiNormalizedCache.invalidateVideoTask(appCtx, songId, AiTaskType.LYRICS_TRANSLATE)
        AiNormalizedCache.invalidateVideoTask(appCtx, songId, AiTaskType.LYRICS_REFINE)

        val safeSongId = md5(songId)
        val marker = "_${safeSongId}_"
        legacyIndex.keys.filter { it.startsWith("${safeSongId}_") }.forEach { legacyIndex.remove(it) }
        synchronized(memCache) {
            val keysToRemove = memCache.keys.filter { it.contains(marker) || it.startsWith("$songId|") }
            keysToRemove.forEach { memCache.remove(it) }
        }
        runCatching {
            val dir = legacyCacheDir(appCtx)
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.contains(marker)) {
                    file.delete()
                }
            }
        }
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun legacyCacheDir(context: Context): File =
        File(context.applicationContext.filesDir, "ai_lyrics_cache").apply { mkdirs() }

    private fun legacyCacheKey(songId: String, targetLang: String, config: AiConfig): String {
        val promptHash = md5("${CACHE_VERSION}_${config.prompt}_${config.model}_${config.provider.name}_${config.endpoint}")
        val safeSongId = md5(songId)
        return "${CACHE_VERSION}_${safeSongId}_${targetLang}_${promptHash}"
    }

    private fun getLegacyCacheFile(context: Context, key: String): File =
        File(legacyCacheDir(context), "$key.json")

    @Serializable
    private data class CachedAiTranslationPayload(
        val from: String? = "auto",
        val to: String = "",
        val refined: Boolean = false,
        val translations: List<String?> = emptyList(),
        @SerialName("readings_ko") val readingsKo: List<String?> = emptyList(),
    )

    private val cacheJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    internal fun parseCachedTranslationJson(text: String): LyricsTranslator.Translation? {
        return runCatching {
            val payload = cacheJson.decodeFromString<CachedAiTranslationPayload>(text)
            val list = payload.translations.map { it?.takeIf { s -> s.isNotBlank() } }
            if (list.none { it != null }) return@runCatching null
            val readings = payload.readingsKo.map { raw ->
                raw?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            }
            LyricsTranslator.Translation(payload.from ?: "auto", payload.to, list, readings)
        }.getOrNull()
    }

    internal fun serializeCachedTranslationJson(
        translation: LyricsTranslator.Translation,
        refined: Boolean = false,
    ): String {
        val payload = CachedAiTranslationPayload(
            from = translation.from ?: "auto",
            to = translation.to,
            refined = refined,
            translations = translation.translations,
            readingsKo = translation.readings.map { it?.takeIf { s -> s.isNotBlank() } },
        )
        return cacheJson.encodeToString(payload)
    }

    private fun loadFromLegacyCache(context: Context, key: String): LyricsTranslator.Translation? {
        synchronized(memCache) {
            memCache[key]?.let { return it }
        }
        val file = getLegacyCacheFile(context, key)
        if (!file.exists()) return null
        return runCatching {
            val translation = parseCachedTranslationJson(file.readText(Charsets.UTF_8)) ?: return@runCatching null
            synchronized(memCache) { memCache[key] = translation }
            translation
        }.getOrNull()
    }

    /**
     * 신형 정규화 캐시 미스 시 기존 v2/v3 레거시 디스크 캐시를 1회 폴백 조회합니다.
     */
    internal fun findLegacyCacheForSong(
        context: Context,
        songId: String,
        targetLang: String,
        expectedLineCount: Int? = null,
        requireReading: Boolean = false,
    ): LyricsTranslator.Translation? {
        val dir = legacyCacheDir(context)
        if (!dir.exists()) return null
        val safeSongId = md5(songId)
        val langPrefix = "_${safeSongId}_${targetLang}_"
        val candidates = dir.listFiles { f ->
            f.isFile && f.name.endsWith(".json") &&
                (f.name.startsWith("v3$langPrefix") || f.name.startsWith("v2$langPrefix"))
        }?.sortedByDescending { it.lastModified() } ?: return null

        for (file in candidates) {
            val parsed = runCatching { parseCachedTranslationJson(file.readText(Charsets.UTF_8)) }.getOrNull()
                ?: continue
            if (expectedLineCount != null && parsed.translations.size != expectedLineCount) continue
            if (requireReading && !parsed.hasReadings) continue
            return if (!requireReading && parsed.hasReadings) {
                LyricsTranslator.Translation(parsed.from, parsed.to, parsed.translations, emptyList())
            } else {
                parsed
            }
        }
        return null
    }

    private val legacyWriteCounter = java.util.concurrent.atomic.AtomicInteger(0)

    private fun saveToLegacyCache(
        context: Context,
        key: String,
        translation: LyricsTranslator.Translation,
        refined: Boolean = false,
    ) {
        synchronized(memCache) { memCache[key] = translation }
        val parts = key.split('_')
        if (parts.size >= 3) {
            legacyIndex["${parts[1]}_${parts[2]}"] = true
        }
        runCatching {
            val serialized = serializeCachedTranslationJson(translation, refined)
            val file = getLegacyCacheFile(context, key)
            CustomDiskIo.writeTextAtomic(file, serialized)
            if ((legacyWriteCounter.incrementAndGet() and 0x1F) == 0) {
                file.parentFile?.let { dir ->
                    CustomDiskIo.pruneCacheDirectory(dir, maxFiles = 500, maxTotalBytes = 12L * 1024L * 1024L)
                }
            }
        }
    }

    fun getReadableLang(tag: String): String = when (tag.lowercase().substringBefore('-')) {
        "ko" -> "Korean (한국어)"
        "en" -> "English"
        "ja" -> "Japanese (日本語)"
        "zh" -> "Chinese (中文)"
        "es" -> "Spanish"
        "fr" -> "French"
        "de" -> "German"
        "pt" -> "Portuguese"
        "ru" -> "Russian"
        else -> tag
    }

    private fun containsHangul(text: String): Boolean =
        text.any { it in '\uAC00'..'\uD7A3' || it in '\u3131'..'\u318E' }

    private fun containsKana(text: String): Boolean =
        text.any { it in '\u3040'..'\u30FF' }

    private fun containsHanzi(text: String): Boolean =
        text.any { it in '\u4E00'..'\u9FFF' }

    private fun containsCyrillic(text: String): Boolean =
        text.any { it in '\u0400'..'\u04FF' }

    internal fun isPureKoreanLine(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (!containsHangul(trimmed)) return false
        val hasForeign = trimmed.any { ch ->
            ch in 'a'..'z' || ch in 'A'..'Z' ||
                ch in '\u3040'..'\u30FF' ||
                ch in '\u4E00'..'\u9FFF' ||
                ch in '\u0400'..'\u04FF' ||
                (ch.isLetter() && ch !in '\uAC00'..'\uD7A3' && ch !in '\u3131'..'\u318E')
        }
        return !hasForeign
    }

    internal fun sanitizeReadingKo(origLine: String, rawReading: String?): String? {
        val cleaned = rawReading?.trim() ?: return null
        if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true)) return null
        if (isPureKoreanLine(origLine)) return null
        if (cleaned.equals(origLine.trim(), ignoreCase = true)) return null
        return cleaned
    }

    internal fun isPureVocalizationOrSymbol(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        val hasLetter = trimmed.any { it.isLetter() }
        if (!hasLetter) return true
        if (trimmed.any { it.code > 127 && it.isLetter() }) return false
        val tokens = trimmed.lowercase()
            .replace(Regex("[^a-z]+"), " ")
            .trim()
            .split(' ')
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        return tokens.all { it in nonLexicalVocalizations }
    }

    internal fun deduplicateWantedLines(wantedEntries: List<Pair<Int, String>>): List<UniqueLyricGroup> {
        val grouped = LinkedHashMap<String, Pair<String, MutableList<Int>>>()
        for ((origIndex, rawText) in wantedEntries) {
            if (isPureVocalizationOrSymbol(rawText)) continue
            val normKey = rawText.trim().replace(whitespaceCollapseRegex, " ").lowercase()
            val entry = grouped[normKey]
            if (entry != null) {
                entry.second.add(origIndex)
            } else {
                grouped[normKey] = rawText to mutableListOf(origIndex)
            }
        }
        return grouped.values.map { (text, indices) -> UniqueLyricGroup(text, indices) }
    }

    internal fun needsTargetRepair(orig: String, trans: String?, targetLang: String): Boolean {
        if (isPureVocalizationOrSymbol(orig)) return false

        val targetCode = targetLang.lowercase().substringBefore('-')
        val hasLatin = latinWordRegex.containsMatchIn(orig)
        val hasHangul = containsHangul(orig)
        val hasKana = containsKana(orig)
        val hasHanzi = containsHanzi(orig)
        val hasCyrillic = containsCyrillic(orig)

        if (trans.isNullOrBlank()) {
            if (targetCode == "ko" && hasHangul && !hasLatin && !hasKana && !hasHanzi && !hasCyrillic) return false
            if (targetCode == "en" && hasLatin && !hasHangul && !hasKana && !hasHanzi && !hasCyrillic) return false
            return true
        }

        val sameAsOrig = trans.trim().equals(orig.trim(), ignoreCase = true)

        return when (targetCode) {
            "ko" -> {
                if (hasHangul && !hasLatin && !hasKana && !hasHanzi && !hasCyrillic) {
                    false
                } else if (sameAsOrig && (hasLatin || hasKana || hasHanzi || hasCyrillic)) {
                    true
                } else if (!containsHangul(trans) &&
                    (latinWordRegex.containsMatchIn(trans) || containsKana(trans) || containsCyrillic(trans))
                ) {
                    true
                } else {
                    false
                }
            }
            "en" -> {
                val hasNonLatin = hasHangul || hasKana || hasHanzi || hasCyrillic
                if (!hasNonLatin) false
                else sameAsOrig || !latinWordRegex.containsMatchIn(trans)
            }
            "ja" -> {
                val hasForeign = hasLatin || hasHangul || hasCyrillic
                if (!hasForeign || hasKana) false
                else sameAsOrig || (!containsKana(trans) && !containsHanzi(trans) && latinWordRegex.containsMatchIn(trans))
            }
            else -> hasLatin && sameAsOrig
        }
    }

    /**
     * 공용 [AiGateway] + [LyricsTranslationPreprocessor] + [AiNormalizedCache] 기반 가사 번역.
     * - 외국어 줄이 0개일 때만 API 호출 생략 (한/영 혼합 줄은 전체 줄 번역)
     * - 중복 후렴 `LinkedHashSet` 압축 + 정수 인덱스 맵 `{"0":"번역"}` 또는 `{"0":["번역","독음"]}`
     * - `발음+번역` + 한국어 + 비라틴 외국어 곡일 때만 `reading_ko` 요청 (Superset 캐시 재사용 지원)
     * - 미니 가사·전체 가사·플로팅 가사의 동시 요청을 `AiGateway.coalesce`로 원자적 1회 병합
     */
    suspend fun translate(
        context: Context,
        http: OkHttpClient,
        songId: String,
        lines: List<String>,
        targetLang: String,
        config: AiConfig,
        displayMode: LyricsDisplayMode = CustomSettings.getLyricsDisplayMode(context),
        includeReadingOverride: Boolean? = null,
    ): LyricsTranslator.Translation {
        val appCtx = context.applicationContext
        val prepared = LyricsTranslationPreprocessor.prepare(
            lines = lines,
            targetLang = targetLang,
            displayMode = displayMode,
            includeReadingOverride = includeReadingOverride,
        )

        // 외국어 줄이 0개일 때만 API 호출 생략
        if (prepared.skipApi) {
            return LyricsTranslator.Translation(targetLang, targetLang, List(lines.size) { null })
        }

        val cacheKey = AiNormalizedCache.CacheKey(
            videoId = songId,
            taskType = AiTaskType.LYRICS_TRANSLATE,
            targetLang = targetLang,
            lyricsHash = prepared.lyricsHash,
            includeReading = prepared.includeReading,
        )
        val memKey = cacheKey.canonicalString()

        // 1) 메모리 캐시 / 정규화 디스크 캐시 (Superset 재사용 포함)
        synchronized(memCache) { memCache[memKey] }?.let { return it }
        AiNormalizedCache.getLyricsTranslationWithSuperset(appCtx, cacheKey)?.let { (cached, _) ->
            synchronized(memCache) { memCache[memKey] = cached }
            return cached
        }

        // 2) 신형 캐시 미스 시 기존 v2/v3 레거시 디스크 캐시 1회 폴백 조회
        findLegacyCacheForSong(
            context = appCtx,
            songId = songId,
            targetLang = targetLang,
            expectedLineCount = lines.size,
            requireReading = prepared.includeReading,
        )?.let { legacy ->
            synchronized(memCache) { memCache[memKey] = legacy }
            return legacy
        }

        // 3) UI 독립 applicationScope 기반 원자적 In-Flight 병합 (미니·전체·플로팅 가사 동시 호출 1회 통합)
        val dedupKey = "lyrics_translate|${cacheKey.canonicalString()}"
        return AiGateway.coalesce(dedupKey) {
            // 병합 진입 직후 캐시 재확인
            AiNormalizedCache.getLyricsTranslationWithSuperset(appCtx, cacheKey)?.let { (cached, _) ->
                synchronized(memCache) { memCache[memKey] = cached }
                return@coalesce cached
            }

            val parsedMap = ConcurrentHashMap<Int, TranslatedLineEntry>()
            val chunks = prepared.uniqueLines.chunked(UNIQUE_CHUNK_SIZE)
            var lastMeta: AiGatewayResponse? = null

            if (chunks.size == 1) {
                lastMeta = translateUniqueChunk(
                    context = appCtx,
                    http = http,
                    chunk = chunks[0],
                    targetLang = targetLang,
                    includeReading = prepared.includeReading,
                    isJapanese = prepared.isJapanese,
                    customPrompt = config.prompt,
                    outMap = parsedMap,
                )
            } else {
                val semaphore = Semaphore(MAX_CONCURRENT_CHUNKS)
                val responses = coroutineScope {
                    chunks.map { chunk ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                translateUniqueChunk(
                                    context = appCtx,
                                    http = http,
                                    chunk = chunk,
                                    targetLang = targetLang,
                                    includeReading = prepared.includeReading,
                                    isJapanese = prepared.isJapanese,
                                    customPrompt = config.prompt,
                                    outMap = parsedMap,
                                )
                            }
                        }
                    }.awaitAll()
                }
                lastMeta = responses.lastOrNull()
            }

            // 다국어 미번역 누수 라인만 고유 단위로 2차 집중 보완
            val repairEntries = prepared.uniqueLines.filter { entry ->
                needsTargetRepair(entry.text, parsedMap[entry.id]?.translation, targetLang)
            }
            if (repairEntries.isNotEmpty() && repairEntries.size <= UNIQUE_CHUNK_SIZE) {
                runCatching {
                    val repairInput = buildJsonObject {
                        repairEntries.forEachIndexed { localId, entry ->
                            put(localId.toString(), entry.text)
                        }
                    }.toString()
                    val langName = getReadableLang(targetLang)
                    val repairSystem = buildCompactLyricsSystemPrompt(
                        langName = langName,
                        includeReading = prepared.includeReading,
                        isRepair = true,
                        customPrompt = config.prompt,
                    )
                    val repairResp = AiGateway.generate(
                        context = appCtx,
                        http = http,
                        request = AiGatewayRequest(
                            taskType = AiTaskType.LYRICS_TRANSLATE,
                            systemPrompt = repairSystem,
                            userPrompt = repairInput,
                            expectJsonObject = true,
                            responseMimeType = "application/json",
                            temperature = 0.2,
                            maxOutputTokens = 4096,
                            tierOverride = AiTier.TIER_1,
                            preferJapaneseGemini = prepared.isJapanese,
                        ),
                    )
                    val repaired = AiJsonAdapter.parseIndexedTranslations(repairResp.text, repairEntries.size)
                    repairEntries.forEachIndexed { localId, entry ->
                        val item = repaired[localId]
                        if (item != null && item.translation.isNotBlank()) {
                            val prevReading = parsedMap[entry.id]?.readingKo
                            parsedMap[entry.id] = TranslatedLineEntry(
                                translation = item.translation,
                                readingKo = if (prepared.includeReading) {
                                    sanitizeReadingKo(entry.text, item.readingKo) ?: prevReading
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }.onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }

            val (fullTranslations, fullReadings) = LyricsTranslationPreprocessor.expandToTimeline(
                batch = prepared,
                parsed = parsedMap,
                originalLines = lines,
            )

            val translatableCount = prepared.uniqueLines.sumOf { it.originalIndices.size }
            val validCount = fullTranslations.count { !it.isNullOrBlank() }
            if (validCount == 0 || (translatableCount >= 4 && validCount * 2 < translatableCount)) {
                throw IOException(
                    trBi(
                        "AI 번역 응답 매핑 실패 (번역된 줄: %d/%d)",
                        "Failed to map AI translation response (translated lines: %d/%d)",
                        validCount,
                        translatableCount,
                    ),
                )
            }

            val result = LyricsTranslator.Translation("auto", targetLang, fullTranslations, fullReadings)
            val cacheMeta = AiNormalizedCache.CacheMetadata(
                modelTier = (lastMeta?.actualTier ?: AiTier.TIER_1).name,
                modelName = lastMeta?.modelName.orEmpty(),
                downgraded = lastMeta?.downgraded ?: false,
                cachedAt = System.currentTimeMillis(),
            )
            AiNormalizedCache.putLyricsTranslation(appCtx, cacheKey, result, refined = false, meta = cacheMeta)
            synchronized(memCache) { memCache[memKey] = result }
            result
        }
    }

    private suspend fun translateUniqueChunk(
        context: Context,
        http: OkHttpClient,
        chunk: List<LyricsTranslationPreprocessor.UniqueLyricEntry>,
        targetLang: String,
        includeReading: Boolean,
        isJapanese: Boolean,
        customPrompt: String = "",
        outMap: ConcurrentHashMap<Int, TranslatedLineEntry>,
    ): AiGatewayResponse {
        val inputJson = buildJsonObject {
            chunk.forEachIndexed { localId, entry ->
                put(localId.toString(), entry.text)
            }
        }.toString()

        val systemPrompt = buildCompactLyricsSystemPrompt(
            langName = getReadableLang(targetLang),
            includeReading = includeReading,
            isRepair = false,
            customPrompt = customPrompt,
        )

        val response = AiGateway.generate(
            context = context,
            http = http,
            request = AiGatewayRequest(
                taskType = AiTaskType.LYRICS_TRANSLATE,
                systemPrompt = systemPrompt,
                userPrompt = "Input JSON (${chunk.size} lines):\n$inputJson",
                expectJsonObject = true,
                responseMimeType = "application/json",
                temperature = 0.25,
                maxOutputTokens = 8192,
                tierOverride = AiTier.TIER_1,
                preferJapaneseGemini = isJapanese,
            ),
        )

        val parsed = AiJsonAdapter.parseIndexedTranslations(response.text, chunk.size)
        chunk.forEachIndexed { localId, entry ->
            val resolved = parsed[localId]
            if (resolved != null && resolved.translation.isNotBlank()) {
                outMap[entry.id] = TranslatedLineEntry(
                    translation = resolved.translation,
                    readingKo = if (includeReading) sanitizeReadingKo(entry.text, resolved.readingKo) else null,
                )
            }
        }
        return response
    }

    internal fun buildCompactLyricsSystemPrompt(
        langName: String,
        includeReading: Boolean,
        isRepair: Boolean,
        customPrompt: String = "",
    ): String {
        val repairHeader = if (isRepair) {
            "IMPORTANT: Every input line contains untranslated foreign text. Translate ALL of them completely into natural $langName; NEVER copy foreign text unchanged.\n"
        } else {
            ""
        }
        val customGuidance = customPrompt.trim()
            .takeIf { it.isNotEmpty() && it != AiConfig.DEFAULT_PROMPT.trim() && !AiConfig.isLegacyDefaultPrompt(it) }
            ?.replace("{target_lang}", langName)
            ?.let { "\nUSER STYLE INSTRUCTIONS (follow tone/nuance while strictly obeying the JSON output format below):\n$it\n" }
            .orEmpty()
        return if (includeReading) {
            """You are an acclaimed song lyric translator and vocal phonetic specialist.
${repairHeader}Translate every numbered input line into natural, emotionally resonant $langName AND provide natural Korean Hangul pronunciation (reading_ko) of how non-Korean lyrics are actually sung.${customGuidance}
RULES:
1. NATURAL LYRICISM: Write poetic, singable, concise lines—avoid stiff literal phrasing, translator notes, or parenthetical explanations. Adapt idioms and slang naturally into $langName.
2. CONTEXT & CONSISTENCY: Use surrounding lines for context when a sentence spans multiple lines (enjambment), while keeping each key strictly 1-to-1 aligned. Keep a consistent speaker tone/register throughout the song and keep recurring hooks/choruses consistent.
3. MULTILINGUAL LINES: Translate mixed-language and foreign lines completely into $langName (only keep proper nouns/names natural).
4. SUNG PHONETICS (reading_ko): Transcribe how non-Korean lyrics are actually sung in natural Korean Hangul (use true sung Japanese kanji readings/ateji; never leave romaji or kana). Set reading_ko to "" for lines already in pure Korean.
5. STRICT 1-TO-1 KEYS: Keep exact integer string keys ("0", "1", ...). Never skip, add, or merge lines.
6. Output ONLY a JSON object mapping each key to a 2-element array ["translation", "reading_ko"]:
{"0": ["번역문", "한글 발음"], "1": ["번역문", ""]}
No markdown fences, no commentary."""
        } else {
            """You are an acclaimed song lyric translator.
${repairHeader}Translate every numbered input line into natural, emotionally resonant $langName.${customGuidance}
RULES:
1. NATURAL LYRICISM: Write poetic, singable, concise lines—avoid stiff literal phrasing, translator notes, or parenthetical explanations. Adapt idioms and slang naturally into $langName.
2. CONTEXT & CONSISTENCY: Use surrounding lines for context when a sentence spans multiple lines (enjambment), while keeping each key strictly 1-to-1 aligned. Keep a consistent speaker tone/register throughout the song and keep recurring hooks/choruses consistent.
3. MULTILINGUAL LINES: Translate mixed-language and foreign lines completely into $langName (only keep proper nouns/names natural).
4. STRICT 1-TO-1 KEYS: Keep exact integer string keys ("0", "1", ...). Never skip, add, or merge lines.
5. Output ONLY a JSON object mapping each key directly to its translated string:
{"0": "번역문", "1": "번역문"}
No markdown fences, no commentary."""
        }
    }

    /**
     * AI 가사 번역 문학적·음악적 개선 (Tier 2, 45초 타임아웃).
     */
    suspend fun refineLyrics(
        context: Context,
        http: OkHttpClient,
        songId: String,
        songTitle: String,
        artistName: String,
        lines: List<String>,
        targetLang: String,
        config: AiConfig,
        displayMode: LyricsDisplayMode = CustomSettings.getLyricsDisplayMode(context),
    ): LyricsTranslator.Translation {
        val appCtx = context.applicationContext
        val prepared = LyricsTranslationPreprocessor.prepare(
            lines = lines,
            targetLang = targetLang,
            displayMode = displayMode,
        )
        if (prepared.skipApi) {
            return LyricsTranslator.Translation(targetLang, targetLang, List(lines.size) { null })
        }

        val cacheKey = AiNormalizedCache.CacheKey(
            videoId = songId,
            taskType = AiTaskType.LYRICS_TRANSLATE,
            targetLang = targetLang,
            lyricsHash = prepared.lyricsHash,
            includeReading = prepared.includeReading,
        )

        return AiGateway.coalesce("lyrics_refine|${cacheKey.canonicalString()}") {
            val existing = AiNormalizedCache.getLyricsTranslationWithSuperset(appCtx, cacheKey)?.first
                ?: findLegacyCacheForSong(appCtx, songId, targetLang, lines.size, prepared.includeReading)
            val existingDraft = existing?.translations
            val existingReadings = existing?.readings

            val langName = getReadableLang(targetLang)
            val songMeta = buildString {
                if (songTitle.isNotBlank()) append("Song Title: $songTitle")
                if (artistName.isNotBlank()) {
                    if (isNotEmpty()) append(" | ")
                    append("Artist: $artistName")
                }
            }

            val outputSchemaHint = if (prepared.includeReading) {
                """Return ONLY a JSON object mapping each string index to ["refined translation", "Korean Hangul pronunciation"]: {"0": ["...", "..."]}"""
            } else {
                """Return ONLY a JSON object mapping each string index directly to the refined translation string: {"0": "..."}"""
            }

            val refineSystemPrompt = """You are an acclaimed lyricist, literary translator, and music director translating song lyrics into $langName.
${if (songMeta.isNotBlank()) "Song Context: $songMeta\n" else ""}Elevate the translation for musical rhythm, poetic depth, chorus consistency, and emotional resonance while preserving the original meaning.
Translate ALL foreign/mixed-language lines completely into natural $langName.
$outputSchemaHint
Do NOT include explanations or markdown fences."""

            val chunkSize = if (prepared.uniqueLines.size <= 70) prepared.uniqueLines.size else 50
            val chunks = prepared.uniqueLines.chunked(chunkSize)
            val uniqueRefinedMap = ConcurrentHashMap<Int, TranslatedLineEntry>()
            val semaphore = Semaphore(MAX_CONCURRENT_CHUNKS)
            var lastResp: AiGatewayResponse? = null

            val responses = coroutineScope {
                chunks.map { chunk ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val inputJson = buildJsonObject {
                                chunk.forEachIndexed { localId, entry ->
                                    val draft = entry.originalIndices
                                        .firstNotNullOfOrNull { idx -> existingDraft?.getOrNull(idx)?.trim()?.takeIf { it.isNotBlank() } }
                                    if (draft != null) {
                                        put(localId.toString(), "${entry.text} || draft: $draft")
                                    } else {
                                        put(localId.toString(), entry.text)
                                    }
                                }
                            }.toString()

                            val resp = AiGateway.generate(
                                context = appCtx,
                                http = http,
                                request = AiGatewayRequest(
                                    taskType = AiTaskType.LYRICS_REFINE,
                                    systemPrompt = refineSystemPrompt,
                                    userPrompt = "Refine ALL ${chunk.size} unique lines:\n$inputJson",
                                    expectJsonObject = true,
                                    responseMimeType = "application/json",
                                    temperature = 0.55,
                                    maxOutputTokens = 8192,
                                    tierOverride = AiTier.TIER_2,
                                    preferJapaneseGemini = prepared.isJapanese,
                                ),
                            )
                            val parsed = AiJsonAdapter.parseIndexedTranslations(resp.text, chunk.size)
                            chunk.forEachIndexed { localId, entry ->
                                val item = parsed[localId]
                                if (item != null && item.translation.isNotBlank()) {
                                    val fallbackReading = entry.originalIndices.firstNotNullOfOrNull { idx ->
                                        sanitizeReadingKo(entry.text, existingReadings?.getOrNull(idx))
                                    }
                                    uniqueRefinedMap[entry.id] = TranslatedLineEntry(
                                        translation = item.translation,
                                        readingKo = if (prepared.includeReading) {
                                            sanitizeReadingKo(entry.text, item.readingKo) ?: fallbackReading
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                            resp
                        }
                    }
                }.awaitAll()
            }
            lastResp = responses.lastOrNull()

            // 누락 항목은 기존 초안 폴백으로 보존
            prepared.uniqueLines.forEach { entry ->
                if (uniqueRefinedMap[entry.id] == null) {
                    val draft = entry.originalIndices.firstNotNullOfOrNull { idx ->
                        existingDraft?.getOrNull(idx)?.takeIf { it.isNotBlank() }
                    }
                    val reading = entry.originalIndices.firstNotNullOfOrNull { idx ->
                        sanitizeReadingKo(entry.text, existingReadings?.getOrNull(idx))
                    }
                    if (!draft.isNullOrBlank()) {
                        uniqueRefinedMap[entry.id] = TranslatedLineEntry(
                            translation = draft,
                            readingKo = if (prepared.includeReading) reading else null,
                        )
                    }
                }
            }

            val (fullTranslations, fullReadings) = LyricsTranslationPreprocessor.expandToTimeline(
                batch = prepared,
                parsed = uniqueRefinedMap,
                originalLines = lines,
            )

            val translatableCount = prepared.uniqueLines.sumOf { it.originalIndices.size }
            val validCount = fullTranslations.count { !it.isNullOrBlank() }
            if (validCount == 0 || (translatableCount >= 4 && validCount * 2 < translatableCount)) {
                throw IOException(
                    trBi(
                        "AI 번역 개선 응답 매핑 실패 (개선된 줄: %d/%d)",
                        "Failed to map AI refinement response (refined lines: %d/%d)",
                        validCount,
                        translatableCount,
                    ),
                )
            }

            val result = LyricsTranslator.Translation("auto", targetLang, fullTranslations, fullReadings)
            val cacheMeta = AiNormalizedCache.CacheMetadata(
                modelTier = (lastResp?.actualTier ?: AiTier.TIER_2).name,
                modelName = lastResp?.modelName.orEmpty(),
                downgraded = lastResp?.downgraded ?: false,
                cachedAt = System.currentTimeMillis(),
            )
            AiNormalizedCache.putLyricsTranslation(appCtx, cacheKey, result, refined = true, meta = cacheMeta)
            synchronized(memCache) { memCache[cacheKey.canonicalString()] = result }
            saveToLegacyCache(appCtx, legacyCacheKey(songId, targetLang, config), result, refined = true)
            result
        }
    }

    /**
     * 범용 AI 텍스트 생성 요청 — 공용 [AiGateway]로 일원화.
     */
    suspend fun generateText(
        http: OkHttpClient,
        config: AiConfig,
        systemPrompt: String,
        userContent: String,
        temperature: Double = 0.35,
        maxTokens: Int = 2048,
        jsonOutput: Boolean = false,
        thinkingBudget: Int? = null,
        jsonObjectMode: Boolean = false,
        context: Context? = null,
        taskType: AiTaskType = AiTaskType.GENERIC_TEXT,
        tierOverride: AiTier? = null,
        dedupKey: String? = null,
        preferJapaneseGemini: Boolean = false,
    ): String = withContext(Dispatchers.IO) {
        val effectiveTier = tierOverride ?: if (thinkingBudget == 0) AiTier.TIER_1 else taskType.defaultTier
        val request = AiGatewayRequest(
            taskType = taskType,
            systemPrompt = systemPrompt,
            userPrompt = userContent,
            dedupKey = dedupKey,
            expectJsonObject = jsonObjectMode || jsonOutput,
            responseMimeType = if (jsonOutput || jsonObjectMode) "application/json" else null,
            temperature = temperature,
            maxOutputTokens = maxTokens,
            tierOverride = effectiveTier,
            preferJapaneseGemini = preferJapaneseGemini,
        )
        if (context != null) {
            return@withContext AiGateway.generate(context, http, request).text
        }
        val ephemeralSlot = configToEphemeralSlot(config)
        val transport = AiGateway.testTransportOverride ?: AiGateway.okHttpTransport(http)
        AiGateway.execute(
            request = request,
            slots = listOf(ephemeralSlot),
            apiKeysBySlotId = mapOf(ephemeralSlot.id to config.apiKey),
            policy = AiRoutingPolicy(
                tier1PreferredSlotId = ephemeralSlot.id,
                tier2PreferredSlotId = ephemeralSlot.id,
                japaneseLyricsPreferredSlotId = ephemeralSlot.id,
            ),
            transport = transport,
        ).text
    }

    /**
     * 설정 화면에서 API 연결 및 응답 확인 테스트 (Gemini도 URL 쿼리 없이 x-goog-api-key 헤더로만 인증).
     */
    suspend fun testConnection(http: OkHttpClient, config: AiConfig): Result<String> = withContext(Dispatchers.IO) {
        try {
            val raw = generateText(
                http = http,
                config = config,
                systemPrompt = buildCompactLyricsSystemPrompt("Korean (한국어)", includeReading = false, isRepair = false),
                userContent = """{"0": "Hello, music is life"}""",
                temperature = 0.2,
                maxTokens = 256,
                jsonOutput = true,
                thinkingBudget = 0,
                taskType = AiTaskType.LYRICS_TRANSLATE,
                tierOverride = AiTier.TIER_1,
            )
            val parsed = parseTranslatedLines(raw, 1)
            val sample = parsed[0] ?: raw.take(80)
            Result.success(sample)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Gemini API URL 정규화 — 보안 원칙에 따라 URL 쿼리에 `?key=...`를 절대 포함하지 않습니다.
     * 인증은 항상 `x-goog-api-key` HTTP 헤더로만 수행됩니다.
     */
    @Suppress("UNUSED_PARAMETER")
    fun buildGeminiUrl(endpoint: String, model: String, apiKey: String = ""): String =
        AiGateway.buildGeminiEndpointUrl(endpoint, model)

    fun parseTranslatedEntries(rawContent: String, wantedCount: Int): Map<Int, TranslatedLineEntry> =
        AiJsonAdapter.parseIndexedTranslations(rawContent, wantedCount)

    fun parseTranslatedLines(rawContent: String, wantedCount: Int): Map<Int, String> =
        parseTranslatedEntries(rawContent, wantedCount).mapValues { it.value.translation }

    private fun configToEphemeralSlot(config: AiConfig): AiProviderSlot {
        val isGemini = config.provider == AiProvider.GEMINI
        val model = config.model.trim().ifBlank {
            if (isGemini) AiConfig.DEFAULT_GEMINI_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
        }
        return AiProviderSlot(
            id = "ephemeral_${config.provider.name.lowercase()}",
            label = config.provider.label,
            providerType = if (isGemini) AiProviderType.GEMINI else AiProviderType.OPENAI_COMPATIBLE,
            enabled = true,
            endpoint = config.endpoint.trim().ifBlank {
                if (isGemini) AiConfig.DEFAULT_GEMINI_ENDPOINT else AiConfig.DEFAULT_OPENAI_ENDPOINT
            },
            tier1Model = model,
            tier2Model = model,
            fallbackModels = emptyList(),
        )
    }
}
