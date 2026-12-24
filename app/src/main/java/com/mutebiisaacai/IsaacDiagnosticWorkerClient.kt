package com.mutebi.isaacai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit

private fun createDiagnosticHttpClient(): OkHttpClient =
    OkHttpClient.Builder()
        // Ignore a stale Android/global HTTP proxy (e.g. a private 10.x.x.x:8080 host).
        // These HTTPS clients must connect directly to the configured Cloudflare Worker.
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

/**
 * Client for the isolated ISAAC Exness Diagnostic Worker.
 * It performs GET requests only: /health and authenticated /diagnose.
 * It verifies the unified System Connector and performs authenticated read-only diagnostics.
 */
class IsaacDiagnosticWorkerClient(
    baseUrl: String = DEFAULT_BASE_URL,
    private val bearerToken: String? = null,
    private val http: OkHttpClient = createDiagnosticHttpClient()
) {
    private val root: HttpUrl = requireSecureDiagnosticUrl(baseUrl)

    suspend fun checkHealth(): WorkerHealth = withContext(Dispatchers.IO) {
        val json = get("health", authenticated = false)
        val valid = isVerifiedDiagnosticsHealth(json)
        WorkerHealth(
            reachable = true,
            identityVerified = valid,
            message = if (valid) "The single ISAAC System Connector is reachable and DEMO-gated."
            else "A server responded, but its identity or safety mode did not match."
        )
    }

    suspend fun diagnose(): JSONObject = withContext(Dispatchers.IO) {
        val token = bearerToken?.takeIf(::isValidToken)
            ?: throw IllegalArgumentException("Generate and save the Worker access token first.")
        get("diagnose", authenticated = true, token = token)
    }

    private fun get(path: String, authenticated: Boolean, token: String? = null): JSONObject {
        val url = root.newBuilder().addPathSegments(path).build()
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
        if (authenticated) builder.header("Authorization", "Bearer " + (token ?: ""))
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(
                    if (response.code == 401) "System Connector rejected the access token (HTTP 401). Check ISAAC_DIAGNOSTIC_TOKEN on isaac-exness-diagnostics."
                    else "System Connector request failed (HTTP ${response.code})."
                )
            }
            val body = response.body?.string()
                ?: throw IOException("System Connector returned an empty response.")
            return try {
                JSONObject(body)
            } catch (_: Exception) {
                throw IOException("System Connector returned an invalid JSON response.")
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL =
            "https://isaac-exness-diagnostics.mutebiisaac333.workers.dev/"
        private const val EXPECTED_WORKER = "isaac-exness-diagnostics"

        internal fun requireSecureDiagnosticUrl(value: String): HttpUrl {
            val parsed = value.trim().toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Diagnostic Worker URL is invalid.")
            require(parsed.isHttps && parsed.username.isEmpty() && parsed.password.isEmpty()) {
                "Diagnostic Worker URL must use HTTPS and contain no credentials."
            }
            require(parsed.query == null && parsed.fragment == null) {
                "Diagnostic Worker URL cannot contain query parameters or fragments."
            }
            require(parsed.encodedPath == "/" || parsed.encodedPath.isEmpty()) {
                "Diagnostic Worker URL must be the Worker origin only."
            }
            return parsed.newBuilder().encodedPath("/").build()
        }

        internal fun isValidToken(token: String): Boolean =
            token.length in 32..512 && token.none(Char::isWhitespace)

        internal fun isVerifiedDiagnosticsHealth(json: JSONObject): Boolean =
            json.optString("worker") == EXPECTED_WORKER &&
                json.optString("mode") == "SYSTEM_CONNECTOR_DEMO" &&
                json.optBoolean("production_worker_modified", false) &&
                json.optString("status") == "configured" &&
                json.optBoolean("journal_ready", false) &&
                json.optBoolean("demo_execution_authorized", false) &&
                json.optString("health_schema") == "demo-auth-v1"

        internal fun isVerifiedDemoReport(report: JSONObject): Boolean {
            val stages = report.optJSONObject("stages") ?: return false
            return report.optString("overall") == "ALL_READ_ONLY_CHECKS_PASSED" &&
                report.optBoolean("orders_enabled", true).not() &&
                report.optBoolean("credentials_returned", true).not() &&
                stages.optBoolean("account_id_match_on_account", false) &&
                stages.optBoolean("demo_account_confirmed", false)
        }
    }

}

data class WorkerHealth(
    val reachable: Boolean,
    val identityVerified: Boolean,
    val message: String
)
