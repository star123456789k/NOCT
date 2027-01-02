package com.prism.music.custom

import android.util.Log
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Tier 0 (무료 Google 번역) 전용 어댑터.
 *
 * - 개별 댓글 단건 번역, 다건 댓글 배치(12개), 단순 곡명 1차 번역은 AI 쿼터를 소모하지 않고
 *   무료 Google 번역 엔드포인트로 처리합니다.
 * - 다건 댓글(기본 12개 배치)은 기존에 구현된 Google `dict` 엔드포인트
 *   (`clients5.google.com/translate_a/t?client=dict-chrome-ex`, 개별 `q` 필드 분리 전송)를 최우선으로 사용해
 *   댓글 간 텍스트 병합/혼선을 원천 차단합니다.
 * - `dict` 실패 시 `gtx` 폴백에서 공백 허용 구분자 정규식을 적용하며, 개수 불일치 시
 *   배치를 절반으로 재귀 분할(최소 단건까지)하여 누락/밀림 없이 복구합니다.
 */
object Tier0GoogleTranslator {
    private const val TAG = "Tier0GoogleTranslator"
    const val DEFAULT_COMMENT_BATCH_SIZE = 12

    private const val DICT_BASE_URL = "https://clients5.google.com/translate_a/t"
    private const val GTX_BASE_URL = "https://translate.googleapis.com/translate_a/single"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private const val DELIM_PREFIX = "<<<PRISM_C_"
    private const val DELIM_SUFFIX = ">>>"

    /**
     * `gtx` 번역 중 구분자 앞뒤 또는 내부에 공백/줄바꿈이 삽입되어도 안전하게 인식하는 공백 허용 정규식.
     */
    internal val LOOSE_DELIM_REGEX = Regex(
        pattern = "\\s*<\\s*<\\s*<\\s*PRISM\\s*_\\s*C\\s*_\\s*(\\d+)\\s*>\\s*>\\s*>\\s*",
        option = RegexOption.IGNORE_CASE,
    )

    internal class TransportAbortException(
        val statusCode: Int?,
        message: String,
        cause: Throwable? = null,
    ) : IOException(message, cause)

    private val clientCache = java.util.WeakHashMap<OkHttpClient, OkHttpClient>()

    private fun derivedClient(http: OkHttpClient): OkHttpClient = synchronized(clientCache) {
        clientCache.getOrPut(http) {
            http.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
        }
    }

    internal interface Backend {
        @Throws(IOException::class)
        fun requestDict(texts: List<String>, targetLang: String): List<String>?

        @Throws(IOException::class)
        fun requestGtx(text: String, targetLang: String): String?
    }

    /**
     * 단건 텍스트 번역 (개별 댓글 단건 번역 / 단순 곡명 1차 번역). AI 쿼터 0 소모.
     */
    fun translateSingle(
        http: OkHttpClient,
        text: String,
        targetLang: String,
    ): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val backend = okHttpBackend(http)
        return translateSingleWithBackend(backend, trimmed, targetLang)
    }

    internal fun translateSingleWithBackend(
        backend: Backend,
        text: String,
        targetLang: String,
    ): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || Thread.currentThread().isInterrupted) return null
        runCatching {
            val dict = backend.requestDict(listOf(trimmed), targetLang)
            if (dict != null && dict.size == 1 && dict[0].isNotBlank()) {
                return dict[0].trim()
            }
        }.onFailure {
            Log.d(TAG, "Tier0 dict single failed, falling back to gtx: ${it.message}")
        }
        if (Thread.currentThread().isInterrupted) return null
        return runCatching {
            backend.requestGtx(trimmed, targetLang)?.trim()?.ifBlank { null }
        }.getOrNull()
    }

    /**
     * 다건 댓글 배치 번역 (기본 12개 단위 청크).
     * 1) `dict` 엔드포인트(개별 `q` 필드) 최우선 호출
     * 2) 실패 시 `gtx` + 공백 허용 구분자 정규식 파싱
     * 3) 개수 불일치/파싱 실패 시 청크를 절반으로 재귀 분할 -> 최후 단건 폴백
     */
    fun translateCommentsBatch(
        http: OkHttpClient,
        texts: List<String>,
        targetLang: String,
        batchSize: Int = DEFAULT_COMMENT_BATCH_SIZE,
    ): List<String?> {
        if (texts.isEmpty()) return emptyList()
        val backend = okHttpBackend(http)
        return translateCommentsBatchWithBackend(backend, texts, targetLang, batchSize)
    }

    internal fun translateCommentsBatchWithBackend(
        backend: Backend,
        texts: List<String>,
        targetLang: String,
        batchSize: Int = DEFAULT_COMMENT_BATCH_SIZE,
    ): List<String?> {
        if (texts.isEmpty()) return emptyList()
        val safeBatchSize = batchSize.coerceAtLeast(1)
        val output = MutableList<String?>(texts.size) { null }

        val nonBlankIndices = ArrayList<Int>(texts.size)
        val nonBlankTexts = ArrayList<String>(texts.size)
        texts.forEachIndexed { idx, raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                nonBlankIndices.add(idx)
                nonBlankTexts.add(trimmed)
            }
        }

        var cursor = 0
        while (cursor < nonBlankTexts.size) {
            if (Thread.currentThread().isInterrupted) break
            val end = (cursor + safeBatchSize).coerceAtMost(nonBlankTexts.size)
            val chunk = nonBlankTexts.subList(cursor, end)
            val (translatedChunk, rateLimited) = translateChunkRecursiveInternal(backend, chunk, targetLang)
            for (i in chunk.indices) {
                output[nonBlankIndices[cursor + i]] = translatedChunk.getOrNull(i)
            }
            if (rateLimited) {
                Log.w(TAG, "Aborting remaining Tier0 comment batches due to rate limit / transport abort")
                break
            }
            cursor = end
        }
        return output
    }

    internal fun translateChunkRecursive(
        backend: Backend,
        chunk: List<String>,
        targetLang: String,
    ): List<String?> = translateChunkRecursiveInternal(backend, chunk, targetLang).first

    private fun translateChunkRecursiveInternal(
        backend: Backend,
        chunk: List<String>,
        targetLang: String,
    ): Pair<List<String?>, Boolean> {
        if (chunk.isEmpty()) return emptyList<String?>() to false
        if (Thread.currentThread().isInterrupted) return List(chunk.size) { null } to true
        if (chunk.size == 1) {
            return listOf(translateSingleWithBackend(backend, chunk[0], targetLang)) to false
        }

        var dictTransportError: Throwable? = null
        // 1) 최우선: Google dict 엔드포인트 (개별 q 필드 분리 전송 -> 병합/혼선 원천 방지)
        val dictResult = try {
            backend.requestDict(chunk, targetLang)
        } catch (e: TransportAbortException) {
            dictTransportError = e
            null
        } catch (e: IOException) {
            dictTransportError = e
            null
        }
        if (dictResult != null && dictResult.size == chunk.size) {
            return dictResult.map { it.trim().ifBlank { null } } to false
        }

        if (Thread.currentThread().isInterrupted) return List(chunk.size) { null } to true

        var gtxTransportError: Throwable? = null
        // 2) 폴백: gtx 엔드포인트 + 공백 허용 구분자 정규식
        val gtxJoined = buildDelimitedGtxPayload(chunk)
        val gtxRaw = try {
            backend.requestGtx(gtxJoined, targetLang)
        } catch (e: TransportAbortException) {
            gtxTransportError = e
            null
        } catch (e: IOException) {
            gtxTransportError = e
            null
        }
        if (!gtxRaw.isNullOrBlank()) {
            val split = splitGtxDelimited(gtxRaw, expectedCount = chunk.size)
            if (split != null && split.size == chunk.size) {
                return split to false
            }
        }

        // Both endpoints failed with transport/429/5xx errors: abort recursion to prevent halving storm.
        if (dictTransportError != null && gtxTransportError != null) {
            val isRateLimited = (dictTransportError as? TransportAbortException)?.statusCode == 429 ||
                (gtxTransportError as? TransportAbortException)?.statusCode == 429
            Log.w(TAG, "Aborting Tier0 chunk split after dual transport failure (rateLimited=$isRateLimited)")
            return List(chunk.size) { null } to isRateLimited
        }

        // 3) 개수 불일치 또는 파싱 실패 시 배치를 절반으로 재귀 분할
        val mid = chunk.size / 2
        val (left, leftRateLimited) = translateChunkRecursiveInternal(backend, chunk.subList(0, mid), targetLang)
        if (leftRateLimited) {
            return (left + List(chunk.size - mid) { null }) to true
        }
        val (right, rightRateLimited) = translateChunkRecursiveInternal(backend, chunk.subList(mid, chunk.size), targetLang)
        return (left + right) to rightRateLimited
    }

    internal fun buildDelimitedGtxPayload(chunk: List<String>): String =
        chunk.mapIndexed { idx, text ->
            "${DELIM_PREFIX}${idx}${DELIM_SUFFIX}\n$text"
        }.joinToString("\n")

    /**
     * 공백 허용 구분자 정규식으로 `gtx` 배치 응답을 개별 항목으로 복원합니다.
     * - 구분자 누락/중복/개수 불일치가 감지되면 즉시 `null`을 반환해 절반 재귀 분할을 유도합니다.
     */
    internal fun splitGtxDelimited(rawTranslated: String, expectedCount: Int): List<String?>? {
        if (expectedCount <= 0) return emptyList()
        // Reuse a single java.util.regex.Matcher to avoid O(N * L) ICU native string copies.
        val matches = ArrayList<Triple<Int, Int, Int>>(expectedCount)
        val matcher = LOOSE_DELIM_REGEX.toPattern().matcher(rawTranslated)
        while (matcher.find()) {
            val idx = matcher.group(1)?.toIntOrNull() ?: return null
            matches += Triple(idx, matcher.start(), matcher.end())
        }
        if (matches.size != expectedCount) return null

        val mapped = arrayOfNulls<String>(expectedCount)
        for (i in matches.indices) {
            val (idx, _, contentStart) = matches[i]
            if (idx !in 0 until expectedCount) return null
            if (mapped[idx] != null) return null
            val contentEnd = if (i + 1 < matches.size) matches[i + 1].second else rawTranslated.length
            val segment = rawTranslated.substring(contentStart, contentEnd).trim()
            if (segment.isEmpty()) return null
            mapped[idx] = segment
        }
        if (mapped.any { it == null }) return null
        return mapped.toList()
    }

    /**
     * Google `dict` 응답 파서:
     * - 다건 `q`: `[["번역1", "en"], ["번역2", "ja"]]` 또는 `["번역1", "번역2"]`
     * - 단건 `q`: `[["번역1", "en"]]` 또는 `["번역1"]`
     */
    internal fun parseDictResponse(rawJson: String, expectedCount: Int): List<String>? {
        val arr = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(rawJson) as? kotlinx.serialization.json.JsonArray
        }.getOrNull() ?: return null
        if (arr.size != expectedCount) return null
        val out = ArrayList<String>(expectedCount)
        for (item in arr) {
            val translated = when (item) {
                is kotlinx.serialization.json.JsonPrimitive -> item.content.trim()
                is kotlinx.serialization.json.JsonArray ->
                    (item.getOrNull(0) as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                else -> ""
            }
            if (translated.isEmpty()) return null
            out.add(translated)
        }
        return out
    }

    /**
     * Google `gtx` 응답 파서: `[[["번역조각1","원문1",...],["번역조각2","원문2",...]], ...]`
     */
    internal fun parseGtxResponse(rawJson: String): String? {
        val root = runCatching {
            AiJsonAdapter.lenientJson.parseToJsonElement(rawJson) as? kotlinx.serialization.json.JsonArray
        }.getOrNull() ?: return null
        val sentences = root.getOrNull(0) as? kotlinx.serialization.json.JsonArray ?: return null
        val sb = StringBuilder()
        for (seg in sentences) {
            val piece = (seg as? kotlinx.serialization.json.JsonArray)
                ?.getOrNull(0)
                ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                ?.content
                .orEmpty()
            sb.append(piece)
        }
        return sb.toString().trim().ifEmpty { null }
    }

    private fun okHttpBackend(http: OkHttpClient): Backend {
        val client = derivedClient(http)
        return object : Backend {
            override fun requestDict(texts: List<String>, targetLang: String): List<String>? {
                val tl = URLEncoder.encode(targetLang, "UTF-8")
                val url = "$DICT_BASE_URL?client=dict-chrome-ex&sl=auto&tl=$tl"
                val formBuilder = FormBody.Builder()
                for (t in texts) {
                    formBuilder.add("q", t)
                }
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .post(formBuilder.build())
                    .build()
                client.newCall(req).execute().use { res ->
                    if (res.code == 429 || res.code >= 500) {
                        throw TransportAbortException(res.code, "dict HTTP ${res.code}")
                    }
                    if (!res.isSuccessful) return null
                    val body = res.body?.string().orEmpty()
                    return parseDictResponse(body, expectedCount = texts.size)
                }
            }

            override fun requestGtx(text: String, targetLang: String): String? {
                val tl = URLEncoder.encode(targetLang, "UTF-8")
                val url = "$GTX_BASE_URL?client=gtx&sl=auto&tl=$tl&dt=t"
                val form = FormBody.Builder().add("q", text).build()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .post(form)
                    .build()
                client.newCall(req).execute().use { res ->
                    if (res.code == 429 || res.code >= 500) {
                        throw TransportAbortException(res.code, "gtx HTTP ${res.code}")
                    }
                    if (!res.isSuccessful) return null
                    val body = res.body?.string().orEmpty()
                    return parseGtxResponse(body)
                }
            }
        }
    }
}
