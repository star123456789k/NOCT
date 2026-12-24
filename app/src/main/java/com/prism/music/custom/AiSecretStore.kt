package com.prism.music.custom

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * AI API 키만 일반 설정과 완전히 분리하여 암호화 저장하는 전용 저장소 (`star_ai_secrets_prefs`).
 *
 * - 백업/공유 설정 파일과 물리적으로 분리되어 API 키 유출을 방지합니다.
 * - 기존 단일 `ai_api_key` 사용자는 최초 실행 시 1순위 슬롯으로 자동 마이그레이션됩니다.
 * - Keystore 또는 SharedPreferences 초기화 예외가 발생해도 메모리 폴백으로 안전하게 동작하며 앱이 종료되지 않습니다.
 */
object AiSecretStore {
    private const val TAG = "AiSecretStore"
    internal const val SECRETS_PREFS_NAME = "star_ai_secrets_prefs"
    private const val KEY_SLOT_PREFIX = "slot_api_key_"
    private const val KEY_LEGACY_MIGRATED = "legacy_single_key_migrated_v1"
    internal const val LEGACY_API_KEY_FIELD = "ai_api_key"

    /** Keystore / SharedPreferences 장애 시에도 동작을 유지하는 인메모리 캐시 */
    private val memoryCache = ConcurrentHashMap<String, String>()

    /** 슬롯별 API 키 추가·수정·삭제 시 UI와 번역 트리거를 즉시 갱신하기 위한 반응형 버전 카운터 */
    private val _secretsVersionFlow = MutableStateFlow(0)
    val secretsVersionFlow: StateFlow<Int> = _secretsVersionFlow.asStateFlow()

    /** Android Keystore 장애로 디스크 평문 저장을 차단하고 메모리 전용 폴백 중인지 여부 */
    private val _keystoreFallbackActive = MutableStateFlow(false)
    val keystoreFallbackActive: StateFlow<Boolean> = _keystoreFallbackActive.asStateFlow()

    internal fun isRealAndroidDevice(): Boolean = runCatching {
        val fp = android.os.Build.FINGERPRINT
        !fp.isNullOrBlank() && fp != "robolectric"
    }.getOrDefault(false)

    internal fun setKeystoreFallbackForTest(active: Boolean) {
        _keystoreFallbackActive.value = active
    }

    internal interface KeyValueBackend {
        fun getString(key: String): String?
        fun getBoolean(key: String, defaultValue: Boolean): Boolean
        fun putString(key: String, value: String)
        fun putBoolean(key: String, value: Boolean)
        fun remove(key: String)
    }

    private class SharedPrefsBackend(private val prefs: SharedPreferences) : KeyValueBackend {
        override fun getString(key: String): String? = runCatching { prefs.getString(key, null) }.getOrNull()
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            runCatching { prefs.getBoolean(key, defaultValue) }.getOrDefault(defaultValue)
        override fun putString(key: String, value: String) {
            runCatching { prefs.edit().putString(key, value).apply() }
        }
        override fun putBoolean(key: String, value: Boolean) {
            runCatching { prefs.edit().putBoolean(key, value).apply() }
        }
        override fun remove(key: String) {
            runCatching { prefs.edit().remove(key).apply() }
        }
    }

    private fun openSecretsBackend(context: Context): KeyValueBackend? = try {
        val prefs = context.applicationContext.getSharedPreferences(SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
        SharedPrefsBackend(prefs)
    } catch (e: Throwable) {
        Log.w(TAG, "Failed to open $SECRETS_PREFS_NAME, using memory fallback: ${e.message}")
        null
    }

    fun getApiKey(context: Context, slotId: String): String {
        if (slotId.isBlank()) return ""
        memoryCache[slotId]?.let { return it }
        val backend = openSecretsBackend(context) ?: return ""
        val key = readKeyFromBackend(backend, slotId)
        memoryCache[slotId] = key
        return key
    }

    fun setApiKey(context: Context, slotId: String, apiKey: String) {
        if (slotId.isBlank()) return
        val trimmed = apiKey.trim()
        memoryCache[slotId] = trimmed
        val backend = openSecretsBackend(context)
        if (backend != null) {
            writeKeyToBackend(backend, slotId, trimmed)
        }
        _secretsVersionFlow.update { it + 1 }
    }

    fun hasApiKey(context: Context, slotId: String): Boolean = getApiKey(context, slotId).isNotBlank()

    fun clearApiKey(context: Context, slotId: String) {
        setApiKey(context, slotId, "")
    }

    fun clearMemoryCache() {
        memoryCache.clear()
        _secretsVersionFlow.update { it + 1 }
    }

    private val PORTABLE_SECRETS_MAP = MapSerializer(String.serializer(), String.serializer())

    /**
     * 현재 기기에 저장된 모든 AI API 키 및 프록시 비밀값을 복호화해 맵(`slotId -> plainSecret`)으로 추출합니다.
     * 반드시 사용자 비밀번호로 재암호화([serializePortableSecrets])하는 백업 경로에서만 사용합니다.
     */
    fun exportAllSecrets(context: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
            prefs.all.forEach { (k, v) ->
                if (k.startsWith(KEY_SLOT_PREFIX) && v is String && v.isNotBlank()) {
                    val slotId = k.removePrefix(KEY_SLOT_PREFIX)
                    val plain = runCatching { AiSecretCipher.decrypt(v) }.getOrDefault("").trim()
                    if (slotId.isNotBlank() && plain.isNotBlank()) {
                        out[slotId] = plain
                    }
                }
            }
        }
        memoryCache.forEach { (slotId, value) ->
            if (slotId.isNotBlank() && value.isNotBlank() && slotId !in out) {
                out[slotId] = value
            }
        }
        return out
    }

    /**
     * 이식 가능한 백업에서 복호화된 비밀값 맵을 현재 기기의 AndroidKeyStore 키로 재암호화해 저장합니다.
     * [commitSync]가 true이면 재시작 직전 유실되지 않도록 디스크에 즉시 동기 기록(`commit()`)합니다.
     */
    fun importAllSecrets(
        context: Context,
        secrets: Map<String, String>,
        commitSync: Boolean = false,
    ) {
        if (secrets.isEmpty()) return
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences(SECRETS_PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
        val editor = prefs?.edit()
        val requireEncrypted = isRealAndroidDevice()
        var wroteAny = false
        var fallbackTriggered = false
        secrets.forEach { (slotId, rawValue) ->
            val cleanSlot = slotId.trim()
            val cleanVal = rawValue.trim()
            if (cleanSlot.isNotBlank() && cleanVal.isNotBlank()) {
                memoryCache[cleanSlot] = cleanVal
                val encrypted = runCatching { AiSecretCipher.encrypt(cleanVal) }.getOrDefault(cleanVal)
                if (requireEncrypted && !AiSecretCipher.isEncrypted(encrypted)) {
                    fallbackTriggered = true
                    Log.w(TAG, "Skipping plaintext disk write for slot=$cleanSlot (AndroidKeyStore unavailable)")
                } else {
                    editor?.putString(KEY_SLOT_PREFIX + cleanSlot, encrypted)
                    wroteAny = true
                }
            }
        }
        if (fallbackTriggered) {
            _keystoreFallbackActive.value = true
        } else if (wroteAny) {
            _keystoreFallbackActive.value = false
        }
        if (editor != null && wroteAny) {
            if (commitSync) editor.commit() else editor.apply()
        }
        _secretsVersionFlow.update { it + 1 }
    }

    internal fun serializePortableSecrets(secrets: Map<String, String>, passphrase: String): String {
        val json = Json.encodeToString(PORTABLE_SECRETS_MAP, secrets)
        return AiSecretCipher.encryptPortable(json, passphrase)
    }

    internal fun deserializePortableSecrets(encryptedBlob: String, passphrase: String): Map<String, String>? {
        val plainJson = AiSecretCipher.decryptPortable(encryptedBlob, passphrase) ?: return null
        return runCatching { Json.decodeFromString(PORTABLE_SECRETS_MAP, plainJson) }.getOrNull()
    }

    /**
     * 기존 `star_ai_translation_prefs`의 단일 `ai_api_key`를 1순위 슬롯([primarySlotId])으로 자동 마이그레이션합니다.
     * - Keystore / Prefs 예외가 발생해도 크래시 없이 안전하게 처리됩니다.
     */
    fun migrateLegacyKeyIfNeeded(
        context: Context,
        legacyPrefs: SharedPreferences?,
        primarySlotId: String,
    ): String {
        val secretsBackend = openSecretsBackend(context)
        val legacyBackend = legacyPrefs?.let { SharedPrefsBackend(it) }
        val resolved = migrateLegacyKeyInternal(
            secretsBackend = secretsBackend,
            legacyBackend = legacyBackend,
            primarySlotId = primarySlotId,
            encryptFn = { AiSecretCipher.encrypt(it) },
            decryptFn = { AiSecretCipher.decrypt(it) },
            isEncryptedFn = { AiSecretCipher.isEncrypted(it) },
        )
        if (resolved.isNotBlank()) {
            memoryCache[primarySlotId] = resolved
        }
        return resolved
    }

    internal fun migrateLegacyKeyInternal(
        secretsBackend: KeyValueBackend?,
        legacyBackend: KeyValueBackend?,
        primarySlotId: String,
        encryptFn: (String) -> String = { AiSecretCipher.encrypt(it) },
        decryptFn: (String) -> String = { AiSecretCipher.decrypt(it) },
        isEncryptedFn: (String) -> Boolean = { AiSecretCipher.isEncrypted(it) },
        requireEncryptedOnDisk: Boolean = isRealAndroidDevice(),
    ): String {
        return try {
            val existingSecretRaw = secretsBackend?.getString(KEY_SLOT_PREFIX + primarySlotId).orEmpty()
            val existingDecrypted = if (existingSecretRaw.isNotBlank()) {
                runCatching { decryptFn(existingSecretRaw) }.getOrDefault("")
            } else {
                ""
            }
            if (existingDecrypted.isNotBlank()) {
                // 이미 새 저장소에 평문으로 남아있다면 암호화 업그레이드
                if (!isEncryptedFn(existingSecretRaw) && secretsBackend != null) {
                    val upgraded = runCatching { encryptFn(existingDecrypted) }.getOrDefault(existingDecrypted)
                    if (isEncryptedFn(upgraded)) {
                        secretsBackend.putString(KEY_SLOT_PREFIX + primarySlotId, upgraded)
                    }
                }
                secretsBackend?.putBoolean(KEY_LEGACY_MIGRATED, true)
                return existingDecrypted
            }

            val alreadyMigrated = secretsBackend?.getBoolean(KEY_LEGACY_MIGRATED, false) == true
            val legacyRaw = legacyBackend?.getString(LEGACY_API_KEY_FIELD).orEmpty()
            if (legacyRaw.isBlank()) {
                if (!alreadyMigrated) secretsBackend?.putBoolean(KEY_LEGACY_MIGRATED, true)
                return ""
            }

            val decryptedLegacy = runCatching { decryptFn(legacyRaw) }.getOrDefault("").trim()
            if (decryptedLegacy.isNotBlank() && secretsBackend != null) {
                val encrypted = runCatching { encryptFn(decryptedLegacy) }.getOrDefault(decryptedLegacy)
                if (requireEncryptedOnDisk && !isEncryptedFn(encrypted)) {
                    _keystoreFallbackActive.value = true
                    Log.w(TAG, "Keeping migrated key in memory only (AndroidKeyStore unavailable)")
                } else {
                    _keystoreFallbackActive.value = false
                    secretsBackend.putString(KEY_SLOT_PREFIX + primarySlotId, encrypted)
                    secretsBackend.putBoolean(KEY_LEGACY_MIGRATED, true)
                    // 레거시 prefs의 평문/암호문 키 제거하여 분리 저장 보장
                    legacyBackend?.remove(LEGACY_API_KEY_FIELD)
                }
            }
            decryptedLegacy
        } catch (e: Throwable) {
            Log.w(TAG, "Legacy AI key migration failed safely: ${e.message}")
            ""
        }
    }

    internal fun readKeyFromBackend(
        backend: KeyValueBackend,
        slotId: String,
        decryptFn: (String) -> String = { AiSecretCipher.decrypt(it) },
        encryptFn: (String) -> String = { AiSecretCipher.encrypt(it) },
        isEncryptedFn: (String) -> Boolean = { AiSecretCipher.isEncrypted(it) },
    ): String {
        return try {
            val raw = backend.getString(KEY_SLOT_PREFIX + slotId).orEmpty()
            if (raw.isBlank()) return ""
            val decrypted = runCatching { decryptFn(raw) }.getOrDefault("").trim()
            if (decrypted.isNotBlank() && !isEncryptedFn(raw)) {
                val encrypted = runCatching { encryptFn(decrypted) }.getOrDefault(decrypted)
                if (isEncryptedFn(encrypted)) {
                    backend.putString(KEY_SLOT_PREFIX + slotId, encrypted)
                }
            }
            decrypted
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to read API key for slot=$slotId: ${e.message}")
            ""
        }
    }

    internal fun writeKeyToBackend(
        backend: KeyValueBackend,
        slotId: String,
        plainKey: String,
        encryptFn: (String) -> String = { AiSecretCipher.encrypt(it) },
        isEncryptedFn: (String) -> Boolean = { AiSecretCipher.isEncrypted(it) },
        requireEncryptedOnDisk: Boolean = isRealAndroidDevice(),
    ) {
        try {
            if (plainKey.isBlank()) {
                backend.remove(KEY_SLOT_PREFIX + slotId)
            } else {
                val encrypted = runCatching { encryptFn(plainKey) }.getOrDefault(plainKey)
                if (requireEncryptedOnDisk && !isEncryptedFn(encrypted)) {
                    _keystoreFallbackActive.value = true
                    Log.w(TAG, "Refusing to persist unencrypted API key for slot=$slotId; keeping in memory only")
                    return
                }
                _keystoreFallbackActive.value = false
                backend.putString(KEY_SLOT_PREFIX + slotId, encrypted)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to write API key for slot=$slotId: ${e.message}")
        }
    }
}
