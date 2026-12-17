/*
 * security focused update
 */
package com.mrrwhoo1.multidl

import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val releaseNotes: String
)

object UpdateChecker {

    private const val VERSION_URL =
    "https://raw.githubusercontent.com/mrrwhoo1/MultiDL/main/version.json"

    private const val SIGNATURE_URL =
    "https://raw.githubusercontent.com/mrrwhoo1/MultiDL/main/version.json.sig.b64"

    private const val MAX_RESPONSE_BYTES = 16 * 1024
    private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
    private const val CACHE_PREFS = "multidl_update_cache"
    private const val CACHE_KEY_PREFIX = "update_check_"

    private const val PUBLIC_KEY_BASE64 =
    "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEA0ryb+9eOp4u0XDXj2FsQH+1+518Vlm5jSSXcNTpY6nW9d8eL3Nqe13zwjn+fjg1c8XcDvwRJFkltWiqf78nUdsOrrTUi2b42NflcgRxgHhqt+ZheTgzpUc4DCVMplZyguPgGqK5Bhh0S1rSl4tzdIdgdkn8KeQakA2Q/RUo3e7a50XbBuCrHtL0nyWe2DmeYxkZR0Ds1XuVMgiwOTppRHpAfnl+BWWm/eig8w6vWQEguzpgKSTwUtRF1OKV11W/VMlNgUoSxWPW4pNrbNeBn1Zoezz8aaHdItrg6lTku46r31x5GQNJsXiWJZ0AHPOIN6Lj2v4pclC6iO9sSXa+D8dEjE7UTqFtElW437XQzx++sLkGcL99I7saSjXEx/VqXmy+cr9SN1iIQ/bDLcgDoUdMCNnfq15OOjE6TprzNbMFbpUdL+UhLq7/BTiS93Vc+w+cskrUSljXhs4ckp+JeWGVCnBa+wgtNuMxwFrUQDB0dDnHCs8So3DkXqDjLnQ/3AgMBAAE="

    @Volatile private var memoryCacheVersionCode: Int = -1
    @Volatile private var memoryCacheAt: Long = 0L
    @Volatile private var memoryCacheResult: UpdateInfo? = null
    @Volatile private var memoryCacheHadResult: Boolean = false

    /**
     * Cached update check. Avoids a network request on every app start.
     * Cache is keyed by currentVersionCode and expires after 6 hours.
     * Signature verification and URL allowlists remain enforced on real network fetches.
     */
    @Synchronized
    fun checkForUpdate(context: android.content.Context, currentVersionCode: Int): UpdateInfo? {
        val now = System.currentTimeMillis()

        if (memoryCacheVersionCode == currentVersionCode && (now - memoryCacheAt) < CACHE_TTL_MS) {
            return memoryCacheResult
        }

        val prefs = context.getSharedPreferences(CACHE_PREFS, android.content.Context.MODE_PRIVATE)
        val key = "$CACHE_KEY_PREFIX$currentVersionCode"
        val cached = prefs.getString(key, null)
        if (!cached.isNullOrBlank()) {
            try {
                val obj = JSONObject(cached)
                val checkedAt = obj.optLong("checkedAt", 0L)
                if (checkedAt > 0L && (now - checkedAt) < CACHE_TTL_MS) {
                    val result = if (obj.optBoolean("hasUpdate", false)) {
                        UpdateInfo(
                            versionCode = obj.optInt("versionCode", 0),
                            versionName = obj.optString("versionName", ""),
                            downloadUrl = obj.optString("downloadUrl", ""),
                            releaseNotes = obj.optString("releaseNotes", "")
                        ).takeIf { it.versionCode > currentVersionCode && it.downloadUrl.isNotBlank() && it.versionName.isNotBlank() }
                    } else {
                        null
                    }
                    memoryCacheVersionCode = currentVersionCode
                    memoryCacheAt = checkedAt
                    memoryCacheResult = result
                    memoryCacheHadResult = true
                    return result
                }
            } catch (_: Exception) {
                // Bad cache entry: ignore and refetch.
            }
        }

        val fresh = fetchVerifiedUpdate(currentVersionCode)
        memoryCacheVersionCode = currentVersionCode
        memoryCacheAt = now
        memoryCacheResult = fresh
        memoryCacheHadResult = true

        try {
            val toStore = JSONObject().apply {
                put("checkedAt", now)
                put("hasUpdate", fresh != null)
                if (fresh != null) {
                    put("versionCode", fresh.versionCode)
                    put("versionName", fresh.versionName)
                    put("downloadUrl", fresh.downloadUrl)
                    put("releaseNotes", fresh.releaseNotes)
                }
            }
            prefs.edit().putString(key, toStore.toString()).apply()
        } catch (_: Exception) {
            // Cache write failure is non-fatal.
        }

        return fresh
    }

    /** Backward-compatible wrapper (no persistent cache without context). */
    fun checkForUpdate(currentVersionCode: Int): UpdateInfo? {
        val now = System.currentTimeMillis()
        if (memoryCacheVersionCode == currentVersionCode && memoryCacheHadResult && (now - memoryCacheAt) < CACHE_TTL_MS) {
            return memoryCacheResult
        }
        val fresh = fetchVerifiedUpdate(currentVersionCode)
        memoryCacheVersionCode = currentVersionCode
        memoryCacheAt = now
        memoryCacheResult = fresh
        memoryCacheHadResult = true
        return fresh
    }

    private fun fetchVerifiedUpdate(currentVersionCode: Int): UpdateInfo? {
        return try {
            // Fetch the exact bytes first. Do not parse or re-serialize before verification.
            val metadataBytes = fetchBytes(VERSION_URL)
            val signatureText = fetchBytes(SIGNATURE_URL)
            .toString(Charsets.US_ASCII)
            .trim()

            val signatureBytes = Base64.decode(signatureText, Base64.DEFAULT)

            if (!verifySignature(metadataBytes, signatureBytes)) {
                return null
            }

            // Only trust metadata after its signature has been verified.
            val json = JSONObject(metadataBytes.toString(Charsets.UTF_8))

            val latestVersionCode = json.getInt("versionCode")
            val versionName = json.getString("versionName")
            val downloadUrl = json.getString("downloadUrl")
            // Optional: the website page to send people to. Older versions of the app
            // do not know about this field and simply ignore it.
            val downloadPage = json.optString("downloadPage", "")
            val releaseNotes = json.optString("releaseNotes", "")

            if (latestVersionCode <= currentVersionCode) {
                return null
            }

            if (!isOfficialReleaseUrl(downloadUrl)) {
                return null
            }

            // Prefer the website, but only when it is exactly my own verce; site. Anything else
            // (or no downloadPage at all) falls back to the GitHub release link.
            val linkToOpen = if (downloadPage.isNotBlank() && isOfficialSiteUrl(downloadPage)) {
                downloadPage
            } else {
                downloadUrl
            }

            UpdateInfo(
                versionCode = latestVersionCode,
                versionName = versionName,
                downloadUrl = linkToOpen,
                releaseNotes = releaseNotes
            )
        } catch (_: Exception) {
            // Failed network requests, malformed metadata, and invalid signatures
            // must not prevent the app from working.
            null
        }
    }

    private fun verifySignature(
        metadata: ByteArray,
        signatureBytes: ByteArray
    ): Boolean {
        val keyBytes = Base64.decode(PUBLIC_KEY_BASE64, Base64.DEFAULT)
        val publicKey = KeyFactory.getInstance("RSA")
        .generatePublic(X509EncodedKeySpec(keyBytes))

        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update(metadata)

        return verifier.verify(signatureBytes)
    }

    // Only the MultiDL website is allowed: https, that exact address, no extras.
    // Even though version.json is signed, this keeps the update button from ever
    // opening an unexpected site.
    private fun isOfficialSiteUrl(value: String): Boolean {
        return try {
            val uri = URI(value)

            uri.scheme == "https" &&
            uri.host == "multidl-website.vercel.app" &&
            uri.rawUserInfo == null &&
            uri.port == -1 &&
            uri.rawQuery == null &&
            uri.rawFragment == null &&
            (uri.path == "" || uri.path == "/")
        } catch (_: Exception) {
            false
        }
    }

    private fun isOfficialReleaseUrl(value: String): Boolean {
        val uri = URI(value)

        return uri.scheme == "https" &&
        uri.host == "github.com" &&
        uri.rawUserInfo == null &&
        uri.port == -1 &&
        uri.rawQuery == null &&
        uri.rawFragment == null &&
        uri.path == "/mrrwhoo1/MultiDL/releases/latest"
    }

    private fun fetchBytes(address: String): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection

        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Update metadata unavailable")
            }

            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(4096)
                var total = 0

                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break

                        total += count
                        if (total > MAX_RESPONSE_BYTES) {
                            throw IllegalStateException("Update metadata too large")
                        }

                        output.write(buffer, 0, count)
                }
            }

            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }
}
