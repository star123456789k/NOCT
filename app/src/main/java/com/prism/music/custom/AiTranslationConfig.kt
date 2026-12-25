package com.prism.music.custom

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.prism.music.trBi
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class TranslationEngine {
    GOOGLE,
    AI;

    val label: String
        get() = when (this) {
            GOOGLE -> trBi("Google 번역", "Google Translate")
            AI -> trBi("AI 번역", "AI Translate")
        }
}

enum class AiProvider {
    OPENAI,
    GEMINI;

    val label: String
        get() = when (this) {
            OPENAI -> trBi("OpenAI 호환", "OpenAI-Compatible")
            GEMINI -> "Google Gemini"
        }
}

/**
 * 다중 프로바이더 슬롯에서 지원하는 AI 공급자 유형.
 */
enum class AiProviderType {
    GEMINI,
    OPENAI_COMPATIBLE;

    val isGemini: Boolean
        get() = this == GEMINI

    val label: String
        get() = when (this) {
            GEMINI -> "Google Gemini"
            OPENAI_COMPATIBLE -> trBi("OpenAI 호환", "OpenAI-Compatible")
        }
}

/**
 * 확장 가능한 다중 AI 프로바이더 슬롯 정의.
 * API 키는 이 데이터 클래스에 저장하지 않으며, 반드시 [AiSecretStore] (`star_ai_secrets_prefs`)에 분리 저장합니다.
 */
data class AiProviderSlot(
    val id: String,
    val label: String,
    val providerType: AiProviderType,
    val enabled: Boolean = true,
    val endpoint: String,
    val tier1Model: String,
    val tier2Model: String,
    val fallbackModels: List<String> = emptyList(),
) {
    companion object {
        const val SLOT_ID_GEMINI = "slot_gemini"
        const val SLOT_ID_OPENAI = "slot_openai"
        internal const val LEGACY_SLOT_ID_GROQ = "slot_groq"
        internal const val LEGACY_SLOT_ID_OPENROUTER = "slot_openrouter"

        private const val LEGACY_GROQ_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
        private const val LEGACY_OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"

        const val DEFAULT_GEMINI_TIER1_MODEL = "gemini-2.5-flash-lite"
        const val DEFAULT_GEMINI_TIER2_MODEL = "gemini-2.5-flash"
        const val DEFAULT_GEMINI_GEMMA_FALLBACK = "gemma-3-27b-it"

        const val DEFAULT_OPENAI_TIER1_MODEL = AiConfig.DEFAULT_OPENAI_MODEL
        const val DEFAULT_OPENAI_TIER2_MODEL = AiConfig.DEFAULT_OPENAI_MODEL

        fun defaultSlots(): List<AiProviderSlot> = listOf(
            AiProviderSlot(
                id = SLOT_ID_GEMINI,
                label = "Google Gemini",
                providerType = AiProviderType.GEMINI,
                enabled = true,
                endpoint = AiConfig.DEFAULT_GEMINI_ENDPOINT,
                tier1Model = DEFAULT_GEMINI_TIER1_MODEL,
                tier2Model = DEFAULT_GEMINI_TIER2_MODEL,
                fallbackModels = listOf(DEFAULT_GEMINI_TIER2_MODEL, DEFAULT_GEMINI_GEMMA_FALLBACK),
            ),
            AiProviderSlot(
                id = SLOT_ID_OPENAI,
                label = "OpenAI-Compatible",
                providerType = AiProviderType.OPENAI_COMPATIBLE,
                enabled = true,
                endpoint = AiConfig.DEFAULT_OPENAI_ENDPOINT,
                tier1Model = DEFAULT_OPENAI_TIER1_MODEL,
                tier2Model = DEFAULT_OPENAI_TIER2_MODEL,
                fallbackModels = emptyList(),
            ),
        )

        internal fun isLegacyDefaultEndpoint(endpoint: String): Boolean {
            val clean = endpoint.trim().trimEnd('/')
            return clean.equals(LEGACY_GROQ_ENDPOINT, ignoreCase = true) ||
                clean.equals(LEGACY_OPENROUTER_ENDPOINT, ignoreCase = true) ||
                clean.equals(AiConfig.DEFAULT_OPENAI_ENDPOINT, ignoreCase = true)
        }
    }
}

/**
 * 작업 티어 및 언어 특성에 따른 우선 프로바이더 라우팅 정책.
 */
data class AiRoutingPolicy(
    val tier1PreferredSlotId: String = AiProviderSlot.SLOT_ID_GEMINI,
    val tier2PreferredSlotId: String = AiProviderSlot.SLOT_ID_GEMINI,
    val japaneseLyricsPreferredSlotId: String = AiProviderSlot.SLOT_ID_GEMINI,
)

data class AiConfig(
    val provider: AiProvider = AiProvider.GEMINI,
    val endpoint: String = DEFAULT_GEMINI_ENDPOINT,
    val apiKey: String = "",
    val model: String = DEFAULT_GEMINI_MODEL,
    val prompt: String = DEFAULT_PROMPT
) {
    override fun toString(): String =
        "AiConfig(provider=$provider, endpoint=$endpoint, apiKey=${if (apiKey.isNotEmpty()) "[REDACTED]" else ""}, model=$model, promptLength=${prompt.length})"

    companion object {
        const val DEFAULT_OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
        const val DEFAULT_GEMINI_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash-lite"
        const val DEFAULT_PROMPT = """You are an acclaimed song lyric translator and vocal phonetic specialist translating lyrics into {target_lang}.

STYLE & QUALITY GUIDELINES:
1. NATURAL LYRICISM: Translate with emotional resonance, poetic cadence, and singable conciseness. Avoid stiff, literal, or textbook phrasing. Adapt idioms, slang, and metaphors naturally into {target_lang}.
2. SONG-WIDE COHERENCE: Read surrounding lines for full context when a sentence spans multiple lines (enjambment), while keeping each line aligned 1-to-1 with its original timing. Keep a consistent speaker tone/register across the entire song (e.g., consistent intimate plain form or polite form—never switch randomly) and keep recurring hooks/choruses consistent.
3. MULTILINGUAL LINES: In songs mixing languages (e.g., Japanese+English, Korean+English), translate ALL foreign and mixed lines completely and smoothly into {target_lang}. Never leave English or foreign lines copied unchanged (only keep proper nouns/names natural).
4. SUNG PHONETICS (when pronunciation guide is enabled): Write how non-Korean lyrics are actually sung in natural Korean Hangul (use true sung Japanese kanji readings/ateji; never leave romaji or kana). Leave pronunciation empty ("") for lines already in pure Korean.
5. CLEAN OUTPUT: Return only the lyric translation—no translator notes, parenthetical explanations, or extra commentary."""

        internal fun isLegacyDefaultPrompt(prompt: String?): Boolean {
            if (prompt.isNullOrBlank()) return false
            val t = prompt.trim()
            return t.contains("You are a professional music lyric translator") &&
                (t.contains("""[{"id": 0, "t":""") || !t.contains("reading_ko"))
        }
    }
}

/**
 * Android Keystore(AES-256-GCM) 기반 AI API 키 암호화 래퍼.
 * - 기존 평문 저장 키는 최초 읽기 시 자동으로 암호화 마이그레이션됩니다.
 * - Keystore가 없는 로컬 JVM 테스트 환경에서도 안전하게 동작합니다.
 */
internal object AiSecretCipher {
    private const val TAG = "AiSecretCipher"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "prism_ai_api_key_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val PREFIX = "enc_v1:"
    private const val PORTABLE_PREFIX = "pbkdf2_v1:"
    private const val PORTABLE_KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PORTABLE_SALT_BYTES = 16
    private const val PORTABLE_IV_BYTES = 12
    private const val PORTABLE_ITERATIONS = 120_000
    private const val PORTABLE_KEY_BITS = 256
    internal const val MIN_PASSPHRASE_LENGTH = 6

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        keyGen.generateKey()
    }.onFailure { e ->
        Log.w(TAG, "AndroidKeyStore unavailable, falling back: ${e.message}")
    }.getOrNull()

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    fun encryptOrNull(plainText: String): String? {
        if (plainText.isBlank()) return ""
        val key = getOrCreateKey() ?: return null
        return runCatching { encryptWithKey(plainText, key) }
            .onFailure { Log.w(TAG, "API key encryption failed: ${it.message}") }
            .getOrNull()
    }

    fun encrypt(plainText: String): String = encryptOrNull(plainText) ?: plainText

    fun decrypt(stored: String): String {
        if (stored.isBlank()) return ""
        if (!isEncrypted(stored)) return stored
        val key = getOrCreateKey() ?: return ""
        return runCatching { decryptWithKey(stored, key) }
            .onFailure { Log.w(TAG, "API key decryption failed: ${it.message}") }
            .getOrNull()
            .orEmpty()
    }

    internal fun encryptWithKey(plainText: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(1 + iv.size + cipherBytes.size)
        payload[0] = iv.size.toByte()
        System.arraycopy(iv, 0, payload, 1, iv.size)
        System.arraycopy(cipherBytes, 0, payload, 1 + iv.size, cipherBytes.size)
        return PREFIX + Base64.getEncoder().encodeToString(payload)
    }

    internal fun decryptWithKey(stored: String, key: SecretKey): String? {
        if (!isEncrypted(stored)) return stored
        val encoded = stored.removePrefix(PREFIX)
        val payload = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        if (payload.size < 2) return null
        val ivLen = payload[0].toInt() and 0xFF
        if (ivLen < 8 || payload.size <= 1 + ivLen) return null
        val iv = payload.copyOfRange(1, 1 + ivLen)
        val cipherBytes = payload.copyOfRange(1 + ivLen, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, Charsets.UTF_8)
    }

    /**
     * 기기 독립적(이식 가능) 백업용 비밀번호 기반 AES-256-GCM 암호화.
     * AndroidKeyStore에 종속되지 않으므로 다른 기기나 재설치 후에도 동일 비밀번호로 복호화할 수 있습니다.
     */
    fun encryptPortable(plainText: String, passphrase: String): String {
        require(passphrase.length >= MIN_PASSPHRASE_LENGTH) {
            "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }
        val random = SecureRandom()
        val salt = ByteArray(PORTABLE_SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(PORTABLE_IV_BYTES).also { random.nextBytes(it) }
        val rawKey = derivePortableKey(passphrase, salt)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val payload = ByteArray(2 + salt.size + iv.size + cipherBytes.size)
            payload[0] = salt.size.toByte()
            System.arraycopy(salt, 0, payload, 1, salt.size)
            val ivOffset = 1 + salt.size
            payload[ivOffset] = iv.size.toByte()
            System.arraycopy(iv, 0, payload, ivOffset + 1, iv.size)
            System.arraycopy(cipherBytes, 0, payload, ivOffset + 1 + iv.size, cipherBytes.size)
            PORTABLE_PREFIX + Base64.getEncoder().encodeToString(payload)
        } finally {
            Arrays.fill(rawKey, 0.toByte())
        }
    }

    /**
     * [encryptPortable]로 암호화된 백업 문자열을 비밀번호로 복호화합니다.
     * 비밀번호가 다르거나 데이터가 손상된 경우 `null`을 반환합니다.
     */
    fun decryptPortable(stored: String, passphrase: String): String? {
        if (!stored.startsWith(PORTABLE_PREFIX) || passphrase.isEmpty()) return null
        val payload = runCatching { Base64.getDecoder().decode(stored.removePrefix(PORTABLE_PREFIX)) }.getOrNull()
            ?: return null
        if (payload.size < 4) return null
        val saltLen = payload[0].toInt() and 0xFF
        if (saltLen < 8 || payload.size <= 2 + saltLen) return null
        val salt = payload.copyOfRange(1, 1 + saltLen)
        val ivOffset = 1 + saltLen
        val ivLen = payload[ivOffset].toInt() and 0xFF
        if (ivLen < 8 || payload.size <= ivOffset + 1 + ivLen) return null
        val iv = payload.copyOfRange(ivOffset + 1, ivOffset + 1 + ivLen)
        val cipherBytes = payload.copyOfRange(ivOffset + 1 + ivLen, payload.size)
        val rawKey = runCatching { derivePortableKey(passphrase, salt) }.getOrNull() ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(cipherBytes)
            String(plainBytes, Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        } finally {
            Arrays.fill(rawKey, 0.toByte())
        }
    }

    private fun derivePortableKey(passphrase: String, salt: ByteArray): ByteArray {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, PORTABLE_ITERATIONS, PORTABLE_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(PORTABLE_KDF_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            Arrays.fill(chars, '\u0000')
        }
    }

    /** 테스트용 임의 256-bit AES 키 생성기 */
    internal fun generateTestKey(): SecretKey {
        val keyGen = KeyGenerator.getInstance("AES")
        keyGen.init(256, SecureRandom())
        return keyGen.generateKey()
    }
}

object AiTranslationConfigStore {
    private const val TAG = "AiTranslationConfig"
    internal const val PREFS_NAME = "star_ai_translation_prefs"
    private const val KEY_ENGINE = "translation_engine"
    private const val KEY_PROVIDER = "ai_provider"
    private const val KEY_ENDPOINT = "ai_endpoint"
    private const val KEY_API_KEY = "ai_api_key"
    private const val KEY_MODEL = "ai_model"
    private const val KEY_PROMPT = "ai_prompt"
    private const val KEY_SLOTS_JSON = "ai_provider_slots_v1"
    private const val KEY_ROUTING_POLICY_JSON = "ai_routing_policy_v1"

    val engineFlow = MutableStateFlow(TranslationEngine.GOOGLE)
    val configFlow = MutableStateFlow(AiConfig())
    val slotsFlow = MutableStateFlow(AiProviderSlot.defaultSlots())
    val routingPolicyFlow = MutableStateFlow(AiRoutingPolicy())

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        try {
            val appCtx = context.applicationContext
            val prefs = runCatching {
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }.onFailure {
                Log.w(TAG, "SharedPreferences init failed: ${it.message}")
            }.getOrNull()

            val engineName = prefs?.getString(KEY_ENGINE, TranslationEngine.GOOGLE.name)
            val engine = try {
                TranslationEngine.valueOf(engineName ?: TranslationEngine.GOOGLE.name)
            } catch (_: Exception) {
                TranslationEngine.GOOGLE
            }
            engineFlow.value = engine

            val providerName = prefs?.getString(KEY_PROVIDER, AiProvider.GEMINI.name)
            val provider = try {
                AiProvider.valueOf(providerName ?: AiProvider.GEMINI.name)
            } catch (_: Exception) {
                AiProvider.GEMINI
            }
            val defaultEndpoint = if (provider == AiProvider.OPENAI) {
                AiConfig.DEFAULT_OPENAI_ENDPOINT
            } else {
                AiConfig.DEFAULT_GEMINI_ENDPOINT
            }
            val defaultModel = if (provider == AiProvider.OPENAI) {
                AiConfig.DEFAULT_OPENAI_MODEL
            } else {
                AiConfig.DEFAULT_GEMINI_MODEL
            }

            val savedEndpoint = prefs?.getString(KEY_ENDPOINT, null)
            val endpoint = if (savedEndpoint.isNullOrBlank() ||
                (provider == AiProvider.GEMINI && (!savedEndpoint.contains("{model}") && !savedEndpoint.contains(":generateContent")))
            ) {
                defaultEndpoint
            } else {
                savedEndpoint
            }

            val savedModel = prefs?.getString(KEY_MODEL, null)
            val model = if (savedModel.isNullOrBlank()) {
                defaultModel
            } else {
                savedModel
            }

            val savedPrompt = prefs?.getString(KEY_PROMPT, null)
            val upgradedLegacyPrompt = AiConfig.isLegacyDefaultPrompt(savedPrompt)
            val prompt = if (savedPrompt.isNullOrBlank() || upgradedLegacyPrompt) {
                AiConfig.DEFAULT_PROMPT
            } else {
                savedPrompt
            }
            if (upgradedLegacyPrompt) {
                runCatching { prefs?.edit()?.putString(KEY_PROMPT, AiConfig.DEFAULT_PROMPT)?.apply() }
            }

            val rawSlotsJson = prefs?.getString(KEY_SLOTS_JSON, null)
            val hasStoredSlots = !rawSlotsJson.isNullOrBlank()
            val loadedSlots = parseSlotsJson(rawSlotsJson)
            val rawPolicy = parseRoutingPolicyJson(prefs?.getString(KEY_ROUTING_POLICY_JSON, null))

            val (consolidatedSlots, migratedLegacySourceId) = consolidateLegacySlots(
                slots = loadedSlots,
                hasKey = { slotId -> AiSecretStore.hasApiKey(appCtx, slotId) },
                preferredSlotId = rawPolicy.tier1PreferredSlotId,
            )
            val migratedLegacyOpenAiKey = if (
                migratedLegacySourceId != null &&
                !AiSecretStore.hasApiKey(appCtx, AiProviderSlot.SLOT_ID_OPENAI)
            ) {
                val oldKey = AiSecretStore.getApiKey(appCtx, migratedLegacySourceId)
                if (oldKey.isNotBlank()) {
                    AiSecretStore.setApiKey(appCtx, AiProviderSlot.SLOT_ID_OPENAI, oldKey)
                    true
                } else {
                    false
                }
            } else {
                AiSecretStore.hasApiKey(appCtx, AiProviderSlot.SLOT_ID_OPENAI)
            }

            val legacyPrimarySlotId = if (!hasStoredSlots && provider == AiProvider.OPENAI) {
                AiProviderSlot.SLOT_ID_OPENAI
            } else {
                AiProviderSlot.SLOT_ID_GEMINI
            }

            // 기존 단일 ai_api_key -> star_ai_secrets_prefs 해당 슬롯 자동 마이그레이션 (try-catch 방어)
            val migratedPrimaryKey = AiSecretStore.migrateLegacyKeyIfNeeded(
                context = appCtx,
                legacyPrefs = prefs,
                primarySlotId = legacyPrimarySlotId,
            )

            // 레거시 단일 설정이 아직 슬롯 JSON에 반영되지 않았다면 해당 프로바이더 슬롯에 동기화
            val syncedSlots = if (!hasStoredSlots && consolidatedSlots.size >= 2) {
                if (provider == AiProvider.OPENAI) {
                    val oai = consolidatedSlots.first { it.id == AiProviderSlot.SLOT_ID_OPENAI }.copy(
                        providerType = AiProviderType.OPENAI_COMPATIBLE,
                        endpoint = endpoint,
                        tier1Model = model,
                        tier2Model = model,
                        fallbackModels = emptyList(),
                    )
                    listOf(consolidatedSlots.first { it.id == AiProviderSlot.SLOT_ID_GEMINI }, oai)
                } else {
                    val gem = consolidatedSlots.first { it.id == AiProviderSlot.SLOT_ID_GEMINI }.copy(
                        providerType = AiProviderType.GEMINI,
                        endpoint = endpoint,
                        tier1Model = model,
                        tier2Model = AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL,
                    )
                    listOf(gem, consolidatedSlots.first { it.id == AiProviderSlot.SLOT_ID_OPENAI })
                }
            } else {
                consolidatedSlots
            }
            slotsFlow.value = syncedSlots

            val policy = normalizeRoutingPolicy(
                policy = rawPolicy,
                hasOpenAiKey = migratedLegacyOpenAiKey,
            )
            routingPolicyFlow.value = policy

            if (hasStoredSlots && (syncedSlots != loadedSlots || policy != rawPolicy)) {
                runCatching {
                    prefs?.edit()
                        ?.putString(KEY_SLOTS_JSON, serializeSlotsJson(syncedSlots))
                        ?.putString(KEY_ROUTING_POLICY_JSON, serializeRoutingPolicyJson(policy))
                        ?.apply()
                }
            }

            val primarySlot = syncedSlots.firstOrNull { it.id == legacyPrimarySlotId } ?: syncedSlots.firstOrNull()
            val effectiveKey = migratedPrimaryKey.ifBlank {
                primarySlot?.let { AiSecretStore.getApiKey(appCtx, it.id) }.orEmpty()
            }
            configFlow.value = AiConfig(
                provider = if (primarySlot?.providerType?.isGemini == false) AiProvider.OPENAI else provider,
                endpoint = primarySlot?.endpoint?.ifBlank { endpoint } ?: endpoint,
                apiKey = effectiveKey,
                model = primarySlot?.tier1Model?.ifBlank { model } ?: model,
                prompt = prompt,
            )
            initialized = true
        } catch (e: Throwable) {
            Log.w(TAG, "AiTranslationConfigStore.init recovered from error: ${e.message}")
            initialized = true
        }
    }

    fun setEngine(context: Context, engine: TranslationEngine) {
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_ENGINE, engine.name).apply()
        }
        engineFlow.value = engine
    }

    /**
     * 기존 단일 설정 UI 호환 저장 메서드.
     * - API 키는 [AiSecretStore] (`star_ai_secrets_prefs`)에만 저장하고 일반 prefs에는 남기지 않습니다.
     * - 1순위 슬롯 설정도 함께 갱신하며 해당 슬롯의 오류/스킵/쿨다운 상태를 즉시 초기화합니다.
     */
    fun saveConfig(context: Context, config: AiConfig) {
        val appCtx = context.applicationContext
        if (!initialized) init(appCtx)
        val currentSlots = slotsFlow.value.ifEmpty { AiProviderSlot.defaultSlots() }
        val targetSlotId = if (config.provider == AiProvider.GEMINI) {
            AiProviderSlot.SLOT_ID_GEMINI
        } else {
            AiProviderSlot.SLOT_ID_OPENAI
        }
        val existingTarget = currentSlots.firstOrNull { it.id == targetSlotId }
            ?: AiProviderSlot.defaultSlots().first { it.id == targetSlotId }
        val updatedTarget = existingTarget.copy(
            providerType = if (config.provider == AiProvider.GEMINI) {
                AiProviderType.GEMINI
            } else {
                AiProviderType.OPENAI_COMPATIBLE
            },
            endpoint = config.endpoint,
            tier1Model = config.model,
            tier2Model = if (config.provider == AiProvider.GEMINI) {
                existingTarget.tier2Model.ifBlank { AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL }
            } else {
                config.model
            },
            fallbackModels = if (config.provider == AiProvider.GEMINI) {
                existingTarget.fallbackModels
            } else {
                emptyList()
            },
        )
        val updatedSlots = if (currentSlots.any { it.id == targetSlotId }) {
            currentSlots.map { if (it.id == targetSlotId) updatedTarget else it }
        } else {
            currentSlots + updatedTarget
        }

        AiSecretStore.setApiKey(appCtx, updatedTarget.id, config.apiKey)
        runCatching {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_PROVIDER, config.provider.name)
                .putString(KEY_ENDPOINT, config.endpoint)
                .remove(KEY_API_KEY)
                .putString(KEY_MODEL, config.model)
                .putString(KEY_PROMPT, config.prompt)
                .putString(KEY_SLOTS_JSON, serializeSlotsJson(updatedSlots))
                .apply()
        }
        slotsFlow.value = updatedSlots
        configFlow.value = config
        // 슬롯 설정(키/URL/모델명) 저장 시 해당 슬롯의 KEY_ERROR·404 스킵·쿨다운 상태 즉시 초기화
        AiGateway.resetSlotHealth(updatedTarget.id)
    }

    /**
     * 커스텀 가사 번역 프롬프트만 경량 저장합니다.
     * 입력 도중 매 글자마다 API 키 재암호화나 1순위 슬롯 헬스 초기화를 유발하지 않도록 분리합니다.
     */
    fun saveCustomPrompt(context: Context, prompt: String) {
        val appCtx = context.applicationContext
        if (!initialized) init(appCtx)
        runCatching {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_PROMPT, prompt).apply()
        }
        configFlow.value = configFlow.value.copy(prompt = prompt)
    }

    fun getSlots(context: Context): List<AiProviderSlot> {
        if (!initialized) init(context)
        return slotsFlow.value
    }

    fun saveSlot(context: Context, slot: AiProviderSlot, apiKey: String? = null) {
        val appCtx = context.applicationContext
        if (!initialized) init(appCtx)
        val existing = slotsFlow.value.ifEmpty { AiProviderSlot.defaultSlots() }
        val idx = existing.indexOfFirst { it.id == slot.id }
        val updated = if (idx >= 0) {
            existing.toMutableList().apply { this[idx] = slot }
        } else {
            existing + slot
        }
        if (apiKey != null) {
            AiSecretStore.setApiKey(appCtx, slot.id, apiKey)
        }
        persistSlots(appCtx, updated)
        if (updated.firstOrNull()?.id == slot.id) {
            syncLegacyConfigFlowFromPrimary(appCtx, slot)
        }
        AiGateway.resetSlotHealth(slot.id)
    }

    fun saveSlots(context: Context, slots: List<AiProviderSlot>, apiKeysBySlotId: Map<String, String> = emptyMap()) {
        val appCtx = context.applicationContext
        if (!initialized) init(appCtx)
        val sanitized = slots.ifEmpty { AiProviderSlot.defaultSlots() }
        apiKeysBySlotId.forEach { (slotId, key) ->
            AiSecretStore.setApiKey(appCtx, slotId, key)
        }
        persistSlots(appCtx, sanitized)
        sanitized.firstOrNull()?.let { syncLegacyConfigFlowFromPrimary(appCtx, it) }
        sanitized.forEach { AiGateway.resetSlotHealth(it.id) }
    }

    fun getRoutingPolicy(context: Context): AiRoutingPolicy {
        if (!initialized) init(context)
        return routingPolicyFlow.value
    }

    fun saveRoutingPolicy(context: Context, policy: AiRoutingPolicy) {
        val appCtx = context.applicationContext
        if (!initialized) init(appCtx)
        runCatching {
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_ROUTING_POLICY_JSON, serializeRoutingPolicyJson(policy)).apply()
        }
        routingPolicyFlow.value = policy
    }

    fun getSlotApiKey(context: Context, slotId: String): String {
        if (!initialized) init(context)
        return AiSecretStore.getApiKey(context.applicationContext, slotId)
    }

    fun hasAnyConfiguredAiKey(context: Context): Boolean {
        if (!initialized) init(context)
        val appCtx = context.applicationContext
        val currentSlots = slotsFlow.value
        if (currentSlots.isEmpty()) {
            return configFlow.value.apiKey.isNotBlank()
        }
        return currentSlots.any { slot ->
            slot.enabled && AiSecretStore.hasApiKey(appCtx, slot.id)
        }
    }

    fun isAiLyricsTranslationActive(context: Context): Boolean {
        if (!initialized) init(context)
        return engineFlow.value == TranslationEngine.AI && hasAnyConfiguredAiKey(context)
    }

    fun getEngine(context: Context): TranslationEngine {
        if (!initialized) init(context)
        return engineFlow.value
    }

    fun getConfig(context: Context): AiConfig {
        if (!initialized) init(context)
        return configFlow.value
    }

    private fun persistSlots(context: Context, slots: List<AiProviderSlot>) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SLOTS_JSON, serializeSlotsJson(slots)).apply()
        }
        slotsFlow.value = slots
    }

    private fun syncLegacyConfigFlowFromPrimary(context: Context, primary: AiProviderSlot) {
        val current = configFlow.value
        val provider = if (primary.providerType.isGemini) AiProvider.GEMINI else AiProvider.OPENAI
        val key = AiSecretStore.getApiKey(context, primary.id)
        configFlow.value = current.copy(
            provider = provider,
            endpoint = primary.endpoint,
            apiKey = key,
            model = primary.tier1Model,
        )
    }

    /**
     * Consolidates legacy 3-slot setups (`slot_gemini`, `slot_groq`, `slot_openrouter`) into the
     * simplified 2-slot model (`slot_gemini`, `slot_openai`) while preserving user keys and custom endpoints.
     * Returns `(consolidatedSlots, legacySecretSourceSlotIdToCopyFromOrNull)`.
     */
    internal fun consolidateLegacySlots(
        slots: List<AiProviderSlot>,
        hasKey: (String) -> Boolean,
        preferredSlotId: String = "",
    ): Pair<List<AiProviderSlot>, String?> {
        val defaults = AiProviderSlot.defaultSlots()
        val defaultGemini = defaults[0]
        val defaultOpenAi = defaults[1]

        val hasLegacySlot = slots.any {
            it.id == AiProviderSlot.LEGACY_SLOT_ID_GROQ || it.id == AiProviderSlot.LEGACY_SLOT_ID_OPENROUTER
        }
        val existingGemini = slots.firstOrNull { it.id == AiProviderSlot.SLOT_ID_GEMINI }
        val existingOpenAi = slots.firstOrNull { it.id == AiProviderSlot.SLOT_ID_OPENAI }

        if (!hasLegacySlot && existingGemini != null && existingOpenAi != null && slots.size == 2) {
            val normalizedOpenAi = existingOpenAi.copy(
                label = "OpenAI-Compatible",
                providerType = AiProviderType.OPENAI_COMPATIBLE,
                fallbackModels = emptyList(),
            )
            return listOf(existingGemini, normalizedOpenAi) to null
        }

        val resolvedGemini = existingGemini?.copy(
            label = "Google Gemini",
            providerType = AiProviderType.GEMINI,
        ) ?: defaultGemini

        if (existingOpenAi != null) {
            val normalizedOpenAi = existingOpenAi.copy(
                label = "OpenAI-Compatible",
                providerType = AiProviderType.OPENAI_COMPATIBLE,
                fallbackModels = emptyList(),
            )
            return listOf(resolvedGemini, normalizedOpenAi) to null
        }

        val legacyCandidates = listOfNotNull(
            slots.firstOrNull { it.id == AiProviderSlot.LEGACY_SLOT_ID_GROQ },
            slots.firstOrNull { it.id == AiProviderSlot.LEGACY_SLOT_ID_OPENROUTER },
        ) + slots.filter {
            it.id != AiProviderSlot.SLOT_ID_GEMINI &&
                it.id != AiProviderSlot.LEGACY_SLOT_ID_GROQ &&
                it.id != AiProviderSlot.LEGACY_SLOT_ID_OPENROUTER
        }

        val chosen = legacyCandidates.firstOrNull { it.id == preferredSlotId && hasKey(it.id) }
            ?: legacyCandidates.firstOrNull { hasKey(it.id) }
            ?: legacyCandidates.firstOrNull { !AiProviderSlot.isLegacyDefaultEndpoint(it.endpoint) }

        if (chosen != null) {
            val migratedSlot = AiProviderSlot(
                id = AiProviderSlot.SLOT_ID_OPENAI,
                label = "OpenAI-Compatible",
                providerType = AiProviderType.OPENAI_COMPATIBLE,
                enabled = chosen.enabled,
                endpoint = chosen.endpoint.trim().ifBlank { AiConfig.DEFAULT_OPENAI_ENDPOINT },
                tier1Model = chosen.tier1Model.trim().ifBlank { AiConfig.DEFAULT_OPENAI_MODEL },
                tier2Model = chosen.tier2Model.trim().ifBlank { AiConfig.DEFAULT_OPENAI_MODEL },
                fallbackModels = emptyList(),
            )
            val sourceKeyId = chosen.id.takeIf { hasKey(it) }
            return listOf(resolvedGemini, migratedSlot) to sourceKeyId
        }

        return listOf(resolvedGemini, defaultOpenAi) to null
    }

    internal fun normalizeRoutingPolicy(
        policy: AiRoutingPolicy,
        hasOpenAiKey: Boolean,
    ): AiRoutingPolicy {
        fun remap(slotId: String): String = when (slotId) {
            AiProviderSlot.SLOT_ID_GEMINI,
            AiProviderSlot.SLOT_ID_OPENAI,
            -> slotId
            AiProviderSlot.LEGACY_SLOT_ID_GROQ,
            AiProviderSlot.LEGACY_SLOT_ID_OPENROUTER,
            -> if (hasOpenAiKey) AiProviderSlot.SLOT_ID_OPENAI else AiProviderSlot.SLOT_ID_GEMINI
            else -> AiProviderSlot.SLOT_ID_GEMINI
        }
        return AiRoutingPolicy(
            tier1PreferredSlotId = remap(policy.tier1PreferredSlotId),
            tier2PreferredSlotId = remap(policy.tier2PreferredSlotId),
            japaneseLyricsPreferredSlotId = remap(policy.japaneseLyricsPreferredSlotId),
        )
    }

    internal fun serializeSlotsJson(slots: List<AiProviderSlot>): String {
        val arr = kotlinx.serialization.json.buildJsonArray {
            for (slot in slots) {
                add(
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(slot.id))
                        put("label", kotlinx.serialization.json.JsonPrimitive(slot.label))
                        put("providerType", kotlinx.serialization.json.JsonPrimitive(slot.providerType.name))
                        put("enabled", kotlinx.serialization.json.JsonPrimitive(slot.enabled))
                        put("endpoint", kotlinx.serialization.json.JsonPrimitive(slot.endpoint))
                        put("tier1Model", kotlinx.serialization.json.JsonPrimitive(slot.tier1Model))
                        put("tier2Model", kotlinx.serialization.json.JsonPrimitive(slot.tier2Model))
                        put(
                            "fallbackModels",
                            kotlinx.serialization.json.buildJsonArray {
                                slot.fallbackModels.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                            },
                        )
                    },
                )
            }
        }
        return arr.toString()
    }

    internal fun parseSlotsJson(raw: String?): List<AiProviderSlot> {
        if (raw.isNullOrBlank()) return AiProviderSlot.defaultSlots()
        return runCatching {
            val arr = AiJsonAdapter.lenientJson.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonArray
                ?: return@runCatching AiProviderSlot.defaultSlots()
            val result = ArrayList<AiProviderSlot>(arr.size)
            for (elem in arr) {
                val obj = elem as? kotlinx.serialization.json.JsonObject ?: continue
                val id = (obj["id"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                if (id.isBlank()) continue
                val providerType = when (
                    (obj["providerType"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.uppercase()
                ) {
                    "GEMINI" -> AiProviderType.GEMINI
                    "GROQ", "OPENROUTER", "OPENAI_COMPATIBLE" -> AiProviderType.OPENAI_COMPATIBLE
                    else -> if (id == AiProviderSlot.SLOT_ID_GEMINI) AiProviderType.GEMINI else AiProviderType.OPENAI_COMPATIBLE
                }
                val defaultEp = if (providerType.isGemini) AiConfig.DEFAULT_GEMINI_ENDPOINT else AiConfig.DEFAULT_OPENAI_ENDPOINT
                val defaultT1 = if (providerType.isGemini) AiProviderSlot.DEFAULT_GEMINI_TIER1_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
                val defaultT2 = if (providerType.isGemini) AiProviderSlot.DEFAULT_GEMINI_TIER2_MODEL else AiConfig.DEFAULT_OPENAI_MODEL
                val fbArr = obj["fallbackModels"] as? kotlinx.serialization.json.JsonArray
                val fallbacks = if (providerType.isGemini) {
                    buildList {
                        fbArr?.forEach { fb ->
                            val m = (fb as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
                            if (m.isNotBlank()) add(m)
                        }
                    }
                } else {
                    emptyList()
                }
                val enabled = (obj["enabled"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "false"
                result.add(
                    AiProviderSlot(
                        id = id,
                        label = if (providerType.isGemini) "Google Gemini" else "OpenAI-Compatible",
                        providerType = providerType,
                        enabled = enabled,
                        endpoint = (obj["endpoint"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                            ?.takeIf { it.isNotBlank() } ?: defaultEp,
                        tier1Model = (obj["tier1Model"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                            ?.takeIf { it.isNotBlank() } ?: defaultT1,
                        tier2Model = (obj["tier2Model"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                            ?.takeIf { it.isNotBlank() } ?: defaultT2,
                        fallbackModels = fallbacks,
                    ),
                )
            }
            result.ifEmpty { AiProviderSlot.defaultSlots() }
        }.getOrElse { AiProviderSlot.defaultSlots() }
    }

    internal fun serializeRoutingPolicyJson(policy: AiRoutingPolicy): String =
        kotlinx.serialization.json.buildJsonObject {
            put("tier1PreferredSlotId", kotlinx.serialization.json.JsonPrimitive(policy.tier1PreferredSlotId))
            put("tier2PreferredSlotId", kotlinx.serialization.json.JsonPrimitive(policy.tier2PreferredSlotId))
            put("japaneseLyricsPreferredSlotId", kotlinx.serialization.json.JsonPrimitive(policy.japaneseLyricsPreferredSlotId))
        }.toString()

    internal fun parseRoutingPolicyJson(raw: String?): AiRoutingPolicy {
        if (raw.isNullOrBlank()) return AiRoutingPolicy()
        return runCatching {
            val obj = AiJsonAdapter.lenientJson.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                ?: return@runCatching AiRoutingPolicy()
            AiRoutingPolicy(
                tier1PreferredSlotId = (obj["tier1PreferredSlotId"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: AiProviderSlot.SLOT_ID_GEMINI,
                tier2PreferredSlotId = (obj["tier2PreferredSlotId"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: AiProviderSlot.SLOT_ID_GEMINI,
                japaneseLyricsPreferredSlotId = (obj["japaneseLyricsPreferredSlotId"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: AiProviderSlot.SLOT_ID_GEMINI,
            )
        }.getOrElse { AiRoutingPolicy() }
    }
}
