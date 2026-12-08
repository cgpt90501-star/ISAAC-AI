package com.mutebi.isaacai

import android.content.Context
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Creates and refreshes a Firebase anonymous session through the public
 * Identity Toolkit REST API. The Firebase web API key is a project identifier,
 * not the Groq secret. The short-lived ID token is used to authenticate the
 * callable Cloud Function.
 */
object FirebaseAnonymousSession {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    fun getIdToken(context: Context): String {
        val apiKey = context.getString(R.string.google_api_key)
        val prefs = context.getSharedPreferences("isaac_firebase_session", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val cached = prefs.getString("id_token", null).orEmpty()
        val expiresAt = prefs.getLong("expires_at", 0L)
        if (cached.isNotBlank() && expiresAt > now + 60_000L) return cached

        val refreshToken = prefs.getString("refresh_token", null).orEmpty()
        if (refreshToken.isNotBlank()) {
            try {
                return refreshIdToken(apiKey, refreshToken, prefs)
            } catch (_: Exception) {
                // A revoked or expired anonymous session is recreated below.
            }
        }
        return createAnonymousSession(apiKey, prefs)
    }

    private fun createAnonymousSession(apiKey: String, prefs: android.content.SharedPreferences): String {
        val payload = JSONObject().put("returnSecureToken", true).toString()
        val request = Request.Builder()
            .url("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$apiKey")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val response = client.newCall(request).execute()
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            val message = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
            throw IllegalStateException(message ?: "Firebase anonymous sign-in failed (HTTP ${response.code}).")
        }
        val json = JSONObject(body)
        return saveTokens(
            prefs,
            json.getString("idToken"),
            json.getString("refreshToken"),
            json.optString("expiresIn", "3600")
        )
    }

    private fun refreshIdToken(
        apiKey: String,
        refreshToken: String,
        prefs: android.content.SharedPreferences
    ): String {
        val payload = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .build()
        val request = Request.Builder()
            .url("https://securetoken.googleapis.com/v1/token?key=$apiKey")
            .post(payload)
            .build()
        val response = client.newCall(request).execute()
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            throw IllegalStateException("Firebase token refresh failed (HTTP ${response.code}).")
        }
        val json = JSONObject(body)
        return saveTokens(
            prefs,
            json.getString("id_token"),
            json.optString("refresh_token", refreshToken),
            json.optString("expires_in", "3600")
        )
    }

    private fun saveTokens(
        prefs: android.content.SharedPreferences,
        idToken: String,
        refreshToken: String,
        expiresIn: String
    ): String {
        val lifetime = expiresIn.toLongOrNull()?.coerceIn(60L, 7200L) ?: 3600L
        prefs.edit()
            .putString("id_token", idToken)
            .putString("refresh_token", refreshToken)
            .putLong("expires_at", System.currentTimeMillis() + lifetime * 1000L)
            .apply()
        return idToken
    }
}
