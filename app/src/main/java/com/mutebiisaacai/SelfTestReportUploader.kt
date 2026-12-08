package com.mutebi.isaacai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal object SelfTestReportUploader {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS).callTimeout(50, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun upload(baseUrl: String, pairingCode: String, report: String): String =
        withContext(Dispatchers.IO) {
            val base = baseUrl.trimEnd('/')
            val start = Request.Builder().url("$base/v1/session/start")
                .header("X-ISAAC-Pairing", pairingCode)
                .post(JSONObject().put("client", "ISAAC Self-Test").toString().toRequestBody(jsonType)).build()
            val startResponse = client.newCall(start).execute()
            val token = startResponse.use {
                val body = it.body?.string().orEmpty()
                if (!it.isSuccessful) throw IllegalStateException("Pairing failed (${it.code}): ${body.take(160)}")
                JSONObject(body).getString("session_token")
            }
            val request = Request.Builder().url("$base/v1/report")
                .header("Authorization", "Bearer $token")
                .post(JSONObject().put("report", report).toString().toRequestBody(jsonType)).build()
            val response = client.newCall(request).execute()
            response.use {
                val body = it.body?.string().orEmpty()
                if (!it.isSuccessful) throw IllegalStateException("GitHub upload failed (${it.code}): ${body.take(220)}")
                val result = JSONObject(body)
                "Uploaded to GitHub: ${result.optString("path", "report file")} on ${result.optString("branch", "report branch")}."
            }
        }
}
