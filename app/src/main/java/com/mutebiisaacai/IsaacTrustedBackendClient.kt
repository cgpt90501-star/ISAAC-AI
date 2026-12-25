package com.mutebi.isaacai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Authenticated client for ISAAC-AI's assistant-only Groq proxy. */
class IsaacTrustedBackendClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val bearerToken: String,
    private val http: OkHttpClient = defaultHttpClient()
) {
    private val root: HttpUrl = requireSecureBackendUrl(baseUrl)

    init {
        require(bearerToken.length in 32..512 && bearerToken.none(Char::isWhitespace)) {
            "A valid assistant access token is required."
        }
    }

    suspend fun requestAssistantResponse(
        messages: JSONArray,
        maxTokens: Int = 2048
    ): String = withContext(Dispatchers.IO) {
        require(messages.length() in 1..80) { "Assistant conversation is empty or too long." }
        require(messages.toString().length <= 80000) { "Assistant conversation exceeds the safe request limit." }
        require(maxTokens in 1..4096) { "Assistant response token limit is invalid." }
        val url = root.newBuilder().addPathSegments("v1/assistant/chat").build()
        val payload = JSONObject().put("messages", messages).put("max_tokens", maxTokens)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $bearerToken")
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val message = if (response.code == 401) {
                    "Assistant service rejected authentication (HTTP 401)."
                } else {
                    "Assistant request failed (HTTP ${response.code})."
                }
                throw IOException(message)
            }
            val body = response.body?.string()
                ?: throw IOException("Assistant service returned an empty response.")
            val json = try { JSONObject(body) } catch (_: Exception) {
                throw IOException("Assistant service returned an invalid response.")
            }
            require(json.optString("source") == "ISAAC_TRUSTED_GROQ_PROXY") {
                "Assistant response source could not be verified."
            }
            json.optString("content").trim().takeIf { it.isNotBlank() }
                ?: throw IOException("Assistant returned an empty response.")
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/"

        internal fun requireSecureBackendUrl(value: String): HttpUrl {
            val parsed = value.trim().toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Assistant service URL is invalid.")
            require(parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty()) {
                "Assistant service URL must use HTTPS and contain no credentials."
            }
            require(parsed.query == null && parsed.fragment == null) {
                "Assistant service URL cannot contain query parameters or fragments."
            }
            return parsed.newBuilder().encodedPath(parsed.encodedPath.trimEnd('/') + "/").build()
        }

        private fun defaultHttpClient() = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(100, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }
}
