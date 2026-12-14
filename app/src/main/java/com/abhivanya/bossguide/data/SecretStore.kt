package com.abhivanya.bossguide.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Passwords and tokens, encrypted with an AES-256-GCM key that never leaves the Android
 * Keystore. The ciphertext lives in SQLite; a copied database is useless without the phone.
 */
class SecretStore(private val store: Store) {

    private val key: SecretKey by lazy { loadOrCreateKey() }

    suspend fun get(name: String): String? = withContext(Dispatchers.IO) {
        store.rawDb().rawQuery("SELECT iv, cipher FROM secrets WHERE key = ?", arrayOf(name)).use { c ->
            if (!c.moveToFirst()) return@use null
            runCatching { decrypt(c.getBlob(0), c.getBlob(1)) }.getOrNull()
        }
    }

    suspend fun has(name: String): Boolean = !get(name).isNullOrEmpty()

    suspend fun put(name: String, value: String?) = withContext(Dispatchers.IO) {
        val db = store.rawDb()
        if (value.isNullOrEmpty()) {
            db.delete("secrets", "key = ?", arrayOf(name))
            return@withContext
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        db.insertWithOnConflict("secrets", null, ContentValues().apply {
            put("key", name)
            put("iv", cipher.iv)
            put("cipher", encrypted)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun decrypt(iv: ByteArray, data: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        private const val ALIAS = "bossguide_secrets_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        const val GOOGLE_REFRESH = "google_refresh"
        const val SMTP_PASSWORD = "smtp_password"
        const val RESEND_KEY = "resend_key"
        const val SCRIPT_SECRET = "script_secret"
        const val AI_KEY = "ai_key"
    }
}
