package com.mutebi.isaacai

import android.content.Context
import org.json.JSONObject

/**
 * Shared, sanitized diagnostic snapshot for ISAAC's on-device Smart App Data layer.
 * Only the diagnostic report and its verification status are stored; credentials
 * and authorization headers are never written here.
 */
object IsaacSmartAppDataDiagnostics {
    private const val PREFERENCES = "isaac_smart_app_data"
    private const val KEY_REPORT = "exness_diagnostics_latest"
    private const val KEY_VERIFIED = "exness_diagnostics_demo_verified"
    private const val KEY_UPDATED_AT = "exness_diagnostics_updated_at"

    fun publish(context: Context, report: JSONObject, demoVerified: Boolean) {
        val safeReport = JSONObject(report.toString())
        safeReport.remove("credentials")
        safeReport.remove("private_key")
        safeReport.remove("api_key")
        val saved = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_REPORT, safeReport.toString())
            .putBoolean(KEY_VERIFIED, demoVerified)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .commit()
        check(saved) { "Unable to save diagnostic results for Smart App Data." }
    }

    /** Returns the latest report as read-only context for on-device Smart App Data. */
    fun readForSmartAppData(context: Context): JSONObject? {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val raw = preferences.getString(KEY_REPORT, null) ?: return null
        return try {
            JSONObject(raw).put(
                "smart_app_data_context",
                JSONObject()
                    .put("demo_verified", preferences.getBoolean(KEY_VERIFIED, false))
                    .put("updated_at_epoch_ms", preferences.getLong(KEY_UPDATED_AT, 0L))
                    .put("orders_enabled", false)
            )
        } catch (_: Exception) {
            null
        }
    }
}
