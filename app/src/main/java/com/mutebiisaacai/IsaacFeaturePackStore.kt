package com.mutebi.isaacai

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.jar.JarFile

internal data class IsaacFeaturePackInfo(
    val version: Int,
    val featureNames: List<String>,
    val assistantInstructions: String
)

/**
 * Stores replaceable, declarative feature guidance. Packs contain data only:
 * no downloaded Kotlin, DEX, native libraries, JavaScript or executable code.
 * The JAR must be signed by the same certificate as this installed app.
 */
internal object IsaacFeaturePackStore {
    private const val PREFS = "isaac_feature_pack"
    private const val JSON_KEY = "active_pack_json"
    private const val VERSION_KEY = "active_pack_version"
    private const val ENTRY_NAME = "feature-pack.json"
    private const val MAX_PACK_BYTES = 256 * 1024

    fun currentInfo(context: Context): IsaacFeaturePackInfo? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(JSON_KEY, null) ?: return null
        return runCatching { parsePack(raw, installedVersionCode(context)) }.getOrNull()
    }

    fun currentVersion(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(VERSION_KEY, 0)

    fun assistantInstructions(context: Context): String =
        currentInfo(context)?.assistantInstructions.orEmpty()

    fun applySignedPack(context: Context, file: File, expectedVersion: Int? = null): IsaacFeaturePackInfo {
        require(file.isFile && file.length() in 1..MAX_PACK_BYTES.toLong()) {
            "Feature pack is missing or exceeds the allowed size."
        }
        val installedCertificates = installedSigningCertificates(context)
        require(installedCertificates.isNotEmpty()) {
            "The installed app signing certificate could not be read."
        }

        val jar = JarFile(file, true)
        val raw: ByteArray
        val signers: List<X509Certificate>
        try {
            val entry = jar.getJarEntry(ENTRY_NAME)
                ?: throw IllegalArgumentException("The signed feature pack has no feature-pack.json entry.")
            val output = ByteArrayOutputStream()
            jar.getInputStream(entry).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    require(output.size() <= MAX_PACK_BYTES) { "Feature pack content is too large." }
                }
            }
            raw = output.toByteArray()
            signers = entry.certificates?.mapNotNull { it as? X509Certificate }.orEmpty()
        } finally {
            jar.close()
        }

        require(signers.isNotEmpty()) { "Feature pack signature is missing or invalid." }
        val trusted = signers.any { candidate ->
            installedCertificates.any { installed ->
                MessageDigest.isEqual(candidate.encoded, installed.encoded)
            }
        }
        require(trusted) { "Feature pack was not signed by the installed ISAAC app publisher." }

        val pack = parsePack(raw.toString(Charsets.UTF_8), installedVersionCode(context))
        expectedVersion?.let { expected ->
            require(pack.version == expected) { "Downloaded feature pack version does not match its release metadata." }
        }
        val previousVersion = currentVersion(context)
        require(pack.version > previousVersion) {
            if (pack.version == previousVersion) "These feature updates are already installed."
            else "This feature pack is older than the installed feature pack; rollback was blocked."
        }

        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(JSON_KEY, raw.toString(Charsets.UTF_8))
            .putInt(VERSION_KEY, pack.version)
            .commit()
        check(saved) { "The new feature pack could not be saved. The previous pack remains active." }
        return pack
    }

    private fun parsePack(raw: String, appVersionCode: Int): IsaacFeaturePackInfo {
        val json = JSONObject(raw)
        require(json.optInt("schemaVersion", -1) == 1) { "Unsupported feature pack format." }
        val version = json.optInt("version", 0)
        require(version > 0) { "Feature pack version is invalid." }
        require(json.optInt("minAppVersionCode", Int.MAX_VALUE) <= appVersionCode) {
            "This feature pack needs a newer ISAAC app version."
        }
        val features = json.optJSONArray("features")
            ?: throw IllegalArgumentException("Feature pack has no feature list.")
        require(features.length() in 1..40) { "Feature pack feature list is invalid." }

        val names = mutableListOf<String>()
        val instructions = mutableListOf<String>()
        for (index in 0 until features.length()) {
            val feature = features.optJSONObject(index) ?: continue
            val id = feature.optString("id")
            require(id.matches(Regex("[a-z0-9_-]{2,48}"))) { "Feature pack contains an invalid feature ID." }
            val title = feature.optString("title").trim()
            require(title.isNotBlank() && title.length <= 80) { "Feature pack contains an invalid feature title." }
            if (feature.optBoolean("enabled", false)) {
                names += title
                val text = feature.optString("assistantInstructions").trim()
                require(text.length <= 4000) { "Feature instructions exceed the allowed size." }
                if (text.isNotBlank()) instructions += "FEATURE: $title\n$text"
            }
        }
        require(names.isNotEmpty()) { "Feature pack does not enable any features." }
        val combined = instructions.joinToString("\n\n").take(12000)
        return IsaacFeaturePackInfo(version, names, combined)
    }

    private fun installedVersionCode(context: Context): Int {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else info.versionCode
    }

    private fun installedSigningCertificates(context: Context): List<X509Certificate> {
        val packageInfo = if (Build.VERSION.SDK_INT >= 28) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            packageInfo.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures?.toList().orEmpty()
        }
        val factory = CertificateFactory.getInstance("X.509")
        return signatures.mapNotNull { signature ->
            runCatching {
                factory.generateCertificate(ByteArrayInputStream(signature.toByteArray())) as X509Certificate
            }.getOrNull()
        }
    }
}
