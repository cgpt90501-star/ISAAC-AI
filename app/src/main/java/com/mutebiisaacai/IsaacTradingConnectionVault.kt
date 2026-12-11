package com.mutebi.isaacai

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Stores only the read-only DEMO bridge endpoint and token using Android Keystore-backed encryption. */
internal object IsaacTradingConnectionVault {
    private const val FILE = "isaac_trading_connection_vault"
    private const val URL = "bridge_url"
    private const val TOKEN = "bridge_read_token"

    private fun preferences(context: Context) =
        EncryptedSharedPreferences.create(
            context,
            FILE,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

    fun save(context: Context, url: String, token: String): Boolean {
        if (!TradingFeedValidation.isValidBridgeConfiguration(url, token)) return false
        return preferences(context).edit()
            .putString(URL, url.trim().trimEnd('/'))
            .putString(TOKEN, token.trim())
            .commit()
    }

    fun load(context: Context): Pair<String, String>? {
        val prefs = preferences(context)
        val url = prefs.getString(URL, null) ?: return null
        val token = prefs.getString(TOKEN, null) ?: return null
        if (!TradingFeedValidation.isValidBridgeConfiguration(url, token)) return null
        return url to token
    }

    fun clear(context: Context) {
        preferences(context).edit().clear().commit()
    }
}
