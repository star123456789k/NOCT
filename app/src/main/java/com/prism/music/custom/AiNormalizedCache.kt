package com.prism.music.custom

import android.content.Context
import android.util.Log
import com.prism.music.data.lyrics.LyricsTranslator
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * 정규화된 AI 결과 디스크 캐시 (`AiNormalizedCache`).
 *
 * - 캐시 키: `(videoId, taskType, targetLang, lyricsHash, includeReading, schemaVersion)`
 * - Superset 재사용: `includeReading = true`(`발음+번역`) 캐시가 이미 있으면
 *   일반 `번역`(`includeReading = false`) 모드에서는 API를 재호출하지 않고 번역문만 꺼내 재사용합니다.
 * - 캐시 메타데이터(`modelTier`, `modelName`, `downgraded`, `cachedAt`)를 함께 저장합니다.
 *   · Tier 2 -> Tier 1 강등 해석: 24시간 TTL
 *   · 댓글 요약: 10일 TTL
 */
object AiNormalizedCache {
    private const val TAG = "AiNormalizedCache"
    const val CACHE_DIR_NAME = "ai_normalized_cache"

    const val SCHEMA_VERSION_V1 = 1
    const val DOWNGRADED_ANALYSIS_TTL_MS = 24L * 60L * 60L * 1000L
    const val COMMENT_SUMMARY_TTL_MS = 10L * 24L * 60L * 60L * 1000L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Serializable
    data class CacheKey(
        val videoId: String,
        val taskType: AiTaskType,
        val targetLang: String,
        val lyricsHash: String = "",
        val includeReading: Boolean = false,
        val schemaVersion: Int = SCHEMA_VERSION_V1,
    ) {
        fun canonicalString(): String =
            "${videoId.trim()}|${taskType.name}|${targetLang.trim().lowercase()}|${lyricsHash.trim()}|$includeReading|v$schemaVersion"

        fun fileName(): String {
            val digest = sha256Hex(canonicalString()).take(24)
            val safeTask = taskType.name.lowercase()
            return "${safeTask}_v${schemaVersion}_$digest.json"
        }
    }

    @Serializable
    data class CacheMetadata(
        val modelTier: String,
        val modelName: String,
        val downgraded: Boolean,
        val cachedAt: Long,
    )

    @Serializable
    private data class CacheEnvelope(
        val key: CacheKey,
        val meta: CacheMetadata,
        val payloadJson: String,
    )

    data class CacheEntry(
        val key: CacheKey,
        val payloadJson: String,
        val meta: CacheMetadata,
        val fromSuperset: Boolean = false,
    )

    @Serializable
    private data class LyricsPayload(
        val from: String = "auto",
        val to: String = "ko",
        val refined: Boolean = false,
        val translations: List<String?> = emptyList(),
        val readingsKo: List<String?> = emptyList(),
    )

    fun cacheDir(context: Context): File = File(context.applicationContext.filesDir, CACHE_DIR_NAME)

    fun put(
        context: Context,
        key: CacheKey,
        payloadJson: String,
        meta: CacheMetadata,
    ) {
        put(cacheDir(context), key, payloadJson, meta)
    }

    private const val MAX_CACHE_FILES = 1_200
    private const val MAX_CACHE_BYTES = 16L * 1024L * 1024L
    private val writeCounter = java.util.concurrent.atomic.AtomicInteger(0)

    fun put(
        rootDir: File,
        key: CacheKey,
        payloadJson: String,
        meta: CacheMetadata,
    ) {
        runCatching {
            if (!rootDir.exists()) rootDir.mkdirs()
            val envelope = CacheEnvelope(key = key, meta = meta, payloadJson = payloadJson)
            val encoded = json.encodeToString(envelope)
            val target = File(rootDir, key.fileName())
            CustomDiskIo.writeTextAtomic(target, encoded)
            if ((writeCounter.incrementAndGet() and 0x1F) == 0) {
                CustomDiskIo.pruneCacheDirectory(rootDir, MAX_CACHE_FILES, MAX_CACHE_BYTES)
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to write normalized cache (${key.taskType}): ${e.message}")
        }
    }

    fun get(
        context: Context,
        key: CacheKey,
        ttlMs: Long? = null,
        downgradedTtlMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): CacheEntry? = get(cacheDir(context), key, ttlMs, downgradedTtlMs, nowMs)

    fun get(
        rootDir: File,
        key: CacheKey,
        ttlMs: Long? = null,
        downgradedTtlMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): CacheEntry? {
        val file = File(rootDir, key.fileName())
        if (!file.exists()) return null
        return runCatching {
            val envelope = json.decodeFromString<CacheEnvelope>(file.readText(Charsets.UTF_8))
            val meta = envelope.meta
            val effectiveTtl = when {
                meta.downgraded && downgradedTtlMs != null -> downgradedTtlMs
                ttlMs != null -> ttlMs
                else -> null
            }
            if (effectiveTtl != null && meta.cachedAt > 0L && (nowMs - meta.cachedAt) > effectiveTtl) {
                return@runCatching null
            }
            runCatching { file.setLastModified(nowMs) }
            CacheEntry(
                key = envelope.key,
                payloadJson = envelope.payloadJson,
                meta = meta,
                fromSuperset = false,
            )
        }.onFailure { e ->
            Log.w(TAG, "Failed to read normalized cache (${key.fileName()}): ${e.message}")
        }.getOrNull()
    }

    /**
     * 가사 번역 정규화 캐시 조회 + Superset 재사용.
     * - `includeReading == false` 요청 시 정확한 키가 없으면 `includeReading = true` 캐시를 조회하여
     *   독음만 제거한 번역문 결과를 즉시 반환합니다 (불필요한 API 재호출 차단).
     */
    fun getLyricsTranslationWithSuperset(
        context: Context,
        key: CacheKey,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<LyricsTranslator.Translation, CacheEntry>? =
        getLyricsTranslationWithSuperset(cacheDir(context), key, nowMs)

    fun getLyricsTranslationWithSuperset(
        rootDir: File,
        key: CacheKey,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<LyricsTranslator.Translation, CacheEntry>? {
        val exact = get(rootDir, key, nowMs = nowMs)
        if (exact != null) {
            val parsed = decodeLyricsPayload(exact.payloadJson, stripReadings = !key.includeReading)
            if (parsed != null) return parsed to exact
        }

        // Superset 재사용: 일반 번역 모드(includeReading=false)가 발음+번역(includeReading=true) 캐시를 재사용
        if (!key.includeReading) {
            val supersetKey = key.copy(includeReading = true)
            val superset = get(rootDir, supersetKey, nowMs = nowMs)
            if (superset != null) {
                val parsed = decodeLyricsPayload(superset.payloadJson, stripReadings = true)
                if (parsed != null) {
                    return parsed to superset.copy(fromSuperset = true)
                }
            }
        }
        return null
    }

    fun isLyricsRefined(
        context: Context,
        key: CacheKey,
    ): Boolean = isLyricsRefined(cacheDir(context), key)

    fun isLyricsRefined(
        rootDir: File,
        key: CacheKey,
    ): Boolean {
        val entry = get(rootDir, key)
            ?: (if (!key.includeReading) get(rootDir, key.copy(includeReading = true)) else null)
            ?: return false
        return runCatching {
            json.decodeFromString<LyricsPayload>(entry.payloadJson).refined
        }.getOrDefault(false)
    }

    fun hasVideoTask(
        context: Context,
        videoId: String,
        taskType: AiTaskType,
        targetLang: String? = null,
    ): Boolean = hasVideoTask(cacheDir(context), videoId, taskType, targetLang)

    fun hasVideoTask(
        rootDir: File,
        videoId: String,
        taskType: AiTaskType,
        targetLang: String? = null,
    ): Boolean {
        if (!rootDir.exists()) return false
        val prefix = "${taskType.name.lowercase()}_"
        val wantLang = targetLang?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return runCatching {
            rootDir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
                ?.any { file ->
                    runCatching {
                        val env = json.decodeFromString<CacheEnvelope>(file.readText(Charsets.UTF_8))
                        env.key.videoId == videoId &&
                            (wantLang == null || env.key.targetLang.trim().lowercase() == wantLang)
                    }.getOrDefault(false)
                } == true
        }.getOrDefault(false)
    }

    fun hasRefinedLyrics(
        context: Context,
        videoId: String,
        targetLang: String,
    ): Boolean = hasRefinedLyrics(cacheDir(context), videoId, targetLang)

    fun hasRefinedLyrics(
        rootDir: File,
        videoId: String,
        targetLang: String,
    ): Boolean {
        if (!rootDir.exists()) return false
        val prefix = "${AiTaskType.LYRICS_TRANSLATE.name.lowercase()}_"
        val wantLang = targetLang.trim().lowercase()
        return runCatching {
            rootDir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
                ?.any { file ->
                    runCatching {
                        val env = json.decodeFromString<CacheEnvelope>(file.readText(Charsets.UTF_8))
                        env.key.videoId == videoId &&
                            env.key.targetLang.trim().lowercase() == wantLang &&
                            json.decodeFromString<LyricsPayload>(env.payloadJson).refined
                    }.getOrDefault(false)
                } == true
        }.getOrDefault(false)
    }

    fun putLyricsTranslation(
        context: Context,
        key: CacheKey,
        translation: LyricsTranslator.Translation,
        refined: Boolean,
        meta: CacheMetadata,
    ) {
        putLyricsTranslation(cacheDir(context), key, translation, refined, meta)
    }

    fun putLyricsTranslation(
        rootDir: File,
        key: CacheKey,
        translation: LyricsTranslator.Translation,
        refined: Boolean,
        meta: CacheMetadata,
    ) {
        val payload = LyricsPayload(
            from = translation.from ?: "auto",
            to = translation.to,
            refined = refined,
            translations = translation.translations,
            readingsKo = translation.readings,
        )
        put(rootDir, key, json.encodeToString(payload), meta)
    }

    fun invalidateVideoTask(
        context: Context,
        videoId: String,
        taskType: AiTaskType,
    ) {
        invalidateVideoTask(cacheDir(context), videoId, taskType)
    }

    fun invalidateVideoTask(
        rootDir: File,
        videoId: String,
        taskType: AiTaskType,
    ) {
        if (!rootDir.exists()) return
        val prefix = "${taskType.name.lowercase()}_"
        runCatching {
            rootDir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".json") }
                ?.forEach { file ->
                    val matches = runCatching {
                        val env = json.decodeFromString<CacheEnvelope>(file.readText(Charsets.UTF_8))
                        env.key.videoId == videoId
                    }.getOrDefault(false)
                    if (matches) file.delete()
                }
        }
    }

    internal fun decodeLyricsPayload(
        payloadJson: String,
        stripReadings: Boolean,
    ): LyricsTranslator.Translation? = runCatching {
        val payload = json.decodeFromString<LyricsPayload>(payloadJson)
        if (payload.translations.isEmpty()) return@runCatching null
        val readings = if (stripReadings) {
            emptyList()
        } else {
            payload.readingsKo.map { it?.trim()?.takeIf { s -> s.isNotBlank() } }
        }
        LyricsTranslator.Translation(
            from = payload.from,
            to = payload.to,
            translations = payload.translations,
            readings = readings,
        )
    }.getOrNull()

    internal fun sha256Hex(input: String): String = runCatching {
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }.getOrElse {
        input.hashCode().toUInt().toString(16)
    }
}
