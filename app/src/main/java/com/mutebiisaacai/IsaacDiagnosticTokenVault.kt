package com.mutebi.isaacai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores only the diagnostic bearer token in this app's own Android Keystore. */
class IsaacDiagnosticTokenVault(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES, Context.MODE_PRIVATE
    )

    @Synchronized
    fun generateAndSaveToken(): String {
        check(read() == null) {
            "A diagnostic token is already saved. Use the explicit Save action only when intentionally rotating it."
        }
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val token = Base64.encodeToString(
            bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        save(token)
        return token
    }

    @Synchronized
    fun save(token: String) {
        require(isValidToken(token)) { "A valid diagnostic token is required." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + encrypted
        check(preferences.edit().putString(
            ENCRYPTED_TOKEN, Base64.encodeToString(payload, Base64.NO_WRAP)
        ).commit()) { "Unable to securely save the diagnostic token." }
    }

    @Synchronized
    fun read(): String? {
        val encoded = preferences.getString(ENCRYPTED_TOKEN, null) ?: return null
        return try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            if (payload.size <= IV_BYTES + TAG_BYTES) return clearAndNull()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, getExistingKey(),
                GCMParameterSpec(TAG_BITS, payload.copyOfRange(0, IV_BYTES))
            )
            cipher.updateAAD(AAD)
            val token = cipher.doFinal(payload.copyOfRange(IV_BYTES, payload.size))
                .toString(Charsets.UTF_8)
            if (isValidToken(token)) token else clearAndNull()
        } catch (_: Exception) {
            clearAndNull()
        }
    }

    @Synchronized
    fun hasToken(): Boolean = read() != null

    private fun clearAndNull(): String? {
        preferences.edit().remove(ENCRYPTED_TOKEN).commit()
        return null
    }

    private fun getOrCreateKey(): SecretKey {
        val store = loadKeyStore()
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun getExistingKey(): SecretKey =
        (loadKeyStore().getKey(KEY_ALIAS, null) as? SecretKey)
            ?: throw IllegalStateException("Diagnostic encryption key is unavailable.")

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "isaac_exness_diagnostic_token_v1"
        private const val PREFERENCES = "isaac_exness_diagnostic_secure_store"
        private const val ENCRYPTED_TOKEN = "encrypted_diagnostic_token"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val TAG_BYTES = TAG_BITS / 8
        private val AAD = "ISAAC Exness Diagnostic bearer token v1".toByteArray(Charsets.UTF_8)

        internal fun isValidToken(token: String): Boolean =
            token.length in 32..512 && token.none(Char::isWhitespace)
    }
}
