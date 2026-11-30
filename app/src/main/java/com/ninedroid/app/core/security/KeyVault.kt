package com.ninedroid.app.core.security

import com.ninedroid.app.core.text.Clean
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Penyimpanan API Key terenkripsi (AES-256 GCM) dengan master key di Android Keystore.
 * Database Room hanya menyimpan versi ter-mask; nilai asli hanya ada di vault ini.
 */
class KeyVault(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createPrefs()

    private fun createPrefs(): SharedPreferences {
        return try {
            buildEncrypted()
        } catch (e: Exception) {
            // Keystore rusak / data korup setelah restore: reset vault agar app tetap jalan.
            Log.e(TAG, "Vault korup, melakukan reset", e)
            appContext.deleteSharedPreferences(FILE_NAME)
            buildEncrypted()
        }
    }

    private fun buildEncrypted(): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appContext,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun put(keyId: String, secret: String) {
        prefs.edit().putString(PREFIX + keyId, secret.trim()).apply()
    }

    /** Secret API key: dibersihkan dari karakter tak terlihat hasil copy-paste. */
    fun putSecret(keyId: String, secret: String) {
        put(keyId, Clean.secret(secret))
    }

    fun get(keyId: String): String? = prefs.getString(PREFIX + keyId, null)

    fun has(keyId: String): Boolean = prefs.contains(PREFIX + keyId)

    fun remove(keyId: String) {
        prefs.edit().remove(PREFIX + keyId).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val TAG = "KeyVault"
        private const val FILE_NAME = "ninedroid_key_vault"
        private const val PREFIX = "key_"

        fun mask(secret: String): String {
            val s = secret.trim()
            if (s.length <= 8) return "•".repeat(s.length.coerceAtLeast(4))
            return s.take(4) + "••••" + s.takeLast(4)
        }
    }
}
