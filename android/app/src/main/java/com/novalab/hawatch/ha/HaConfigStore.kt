package com.novalab.hawatch.ha

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores Home Assistant configuration securely without deprecated EncryptedSharedPreferences.
 * - Long-Lived Access Token is encrypted with an Android Keystore AES-256-GCM key.
 * - IV is persisted alongside ciphertext (Base64 encoded).
 * - Decrypt failures fail closed (return empty string + signal flag) without crashing.
 */
class HaConfigStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    @Volatile
    var lastDecryptFailed: Boolean = false
        private set

    fun getBaseUrl(): String = prefs.getString(KEY_BASE_URL, "")?.trim().orEmpty()

    fun setBaseUrl(url: String) {
        prefs.edit().putString(KEY_BASE_URL, url.trim().trimEnd('/')).apply()
    }

    fun getToken(): String {
        val encB64 = prefs.getString(KEY_TOKEN_CT, null)
        val ivB64 = prefs.getString(KEY_TOKEN_IV, null)
        if (encB64.isNullOrBlank() || ivB64.isNullOrBlank()) {
            lastDecryptFailed = false
            return ""
        }
        return try {
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ct = Base64.decode(encB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = cipher.doFinal(ct)
            lastDecryptFailed = false
            String(plain, Charsets.UTF_8)
        } catch (_: Exception) {
            // Key invalidated (e.g. lock-screen reset / backup restore) or corrupt blob.
            // Fail closed and never crash the app.
            lastDecryptFailed = true
            ""
        }
    }

    fun setToken(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            clearToken()
            return true
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_TOKEN_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_TOKEN_CT, Base64.encodeToString(ct, Base64.NO_WRAP))
                .apply()
            lastDecryptFailed = false
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearToken() {
        prefs.edit()
            .remove(KEY_TOKEN_IV)
            .remove(KEY_TOKEN_CT)
            .apply()
        lastDecryptFailed = false
    }

    fun hasToken(): Boolean = !prefs.getString(KEY_TOKEN_CT, null).isNullOrBlank()

    fun getAllowPrivateHttp(): Boolean = prefs.getBoolean(KEY_ALLOW_PRIVATE_HTTP, false)

    fun setAllowPrivateHttp(allowed: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_PRIVATE_HTTP, allowed).apply()
    }

    fun getForegroundServiceEnabled(): Boolean = prefs.getBoolean(KEY_FGS_ENABLED, false)

    fun setForegroundServiceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FGS_ENABLED, enabled).apply()
    }

    fun getAllowedEntities(): List<AllowedEntity> {
        val raw = prefs.getString(KEY_ALLOWED_ENTITIES, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<AllowedEntity>>() {}.type
            val list: List<AllowedEntity>? = gson.fromJson(raw, type)
            list.orEmpty().filter {
                it.entityId.contains('.') && it.domain in HaProtocol.SUPPORTED_DOMAINS
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setAllowedEntities(entities: List<AllowedEntity>) {
        val sanitized = entities
            .map {
                AllowedEntity(
                    entityId = it.entityId.trim(),
                    label = it.label.trim().take(24).ifEmpty { it.entityId },
                    kindOverride = if (it.kindOverride.equals("purifier", ignoreCase = true)) "purifier" else "",
                    room = it.room.trim().take(18),
                    pm25SensorId = it.pm25SensorId.trim().takeIf { s -> s.startsWith("sensor.") }.orEmpty()
                )
            }
            .filter { it.entityId.contains('.') && it.domain in HaProtocol.SUPPORTED_DOMAINS }
            .distinctBy { it.entityId }
        prefs.edit().putString(KEY_ALLOWED_ENTITIES, gson.toJson(sanitized)).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(spec)
        return kg.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "ha_watch_config"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "ha_watch_token_aes_gcm_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        private const val KEY_BASE_URL = "ha_base_url"
        private const val KEY_TOKEN_IV = "ha_token_iv"
        private const val KEY_TOKEN_CT = "ha_token_ct"
        private const val KEY_ALLOW_PRIVATE_HTTP = "allow_private_http"
        private const val KEY_FGS_ENABLED = "fgs_enabled"
        private const val KEY_ALLOWED_ENTITIES = "allowed_entities_json"
    }
}
