package com.dangvpn.app.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dangvpn.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest

data class UpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val minRequiredVersionCode: Int,
    val forceUpdateWhenOnline: Boolean,
    val changelog: String,
    val apkUrl: String,
    val expectedSha256: String,
    val sizeBytes: Long,
    val fallbackUrl: String
) {
    val isMandatory: Boolean
        get() = AppUpdateManager.evaluatePolicy(this, BuildConfig.VERSION_CODE).isMandatory
}

data class UpdatePolicyDecision(
    val hasUpdate: Boolean,
    val belowMinRequired: Boolean,
    val isMandatory: Boolean
)

sealed interface CheckResult {
    data object Offline : CheckResult
    data object UpToDate : CheckResult
    data class Available(val release: UpdateRelease, val policy: UpdatePolicyDecision) : CheckResult
    data class Error(val message: String) : CheckResult
}

/**
 * Self-hosted GitHub Releases OTA updater (mirrors Auralis mobile update flow):
 * 1. Primary manifest: raw.githubusercontent.com/trandang2507/DangVPN/main/version.json
 * 2. Mirror manifest:  cdn.jsdelivr.net/gh/trandang2507/DangVPN@main/version.json
 * 3. API fallback:     api.github.com/repos/trandang2507/DangVPN/releases/latest
 */
object AppUpdateManager {

    private const val REPO = "trandang2507/DangVPN"
    private const val RAW_MANIFEST_URL = "https://raw.githubusercontent.com/$REPO/main/version.json"
    private const val JSDELIVR_MANIFEST_URL = "https://cdn.jsdelivr.net/gh/$REPO@main/version.json"
    private const val GITHUB_API_LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    fun evaluatePolicy(
        release: UpdateRelease,
        currentVersionCode: Int = BuildConfig.VERSION_CODE
    ): UpdatePolicyDecision {
        val hasUpdate = release.versionCode > currentVersionCode && release.apkUrl.isNotBlank()
        val belowMin = release.minRequiredVersionCode > 0 && currentVersionCode < release.minRequiredVersionCode
        val isMandatory = hasUpdate && (release.forceUpdateWhenOnline || belowMin)
        return UpdatePolicyDecision(
            hasUpdate = hasUpdate,
            belowMinRequired = belowMin,
            isMandatory = isMandatory
        )
    }

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun checkForUpdate(
        context: Context,
        proxyHttpPort: Int? = null
    ): CheckResult = withContext(Dispatchers.IO) {
        if (proxyHttpPort == null && !isOnline(context)) return@withContext CheckResult.Offline

        // Try active path first (through VPN HTTP proxy when connected, else direct).
        // If VPN proxy is momentarily warming up or switching, fall back once to direct.
        val release = fetchReleaseAcrossTiers(proxyHttpPort)
            ?: (if (proxyHttpPort != null && isOnline(context)) fetchReleaseAcrossTiers(null) else null)
            ?: return@withContext CheckResult.Error("Không thể kiểm tra bản cập nhật từ GitHub")

        val policy = evaluatePolicy(release, BuildConfig.VERSION_CODE)
        if (policy.hasUpdate) {
            CheckResult.Available(release, policy)
        } else {
            CheckResult.UpToDate
        }
    }

    private fun fetchReleaseAcrossTiers(proxyHttpPort: Int?): UpdateRelease? {
        return fetchFromManifest(RAW_MANIFEST_URL, proxyHttpPort)
            ?: fetchFromManifest(JSDELIVR_MANIFEST_URL, proxyHttpPort)
            ?: fetchFromGithubReleasesApi(proxyHttpPort)
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        release: UpdateRelease,
        proxyHttpPort: Int? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean older cached APKs
            dir.listFiles()?.forEach { if (it.name.endsWith(".apk")) it.delete() }

            val target = File(dir, "DangVPN-v${release.versionName}.apk")
            val tmp = File(dir, "DangVPN-v${release.versionName}.apk.part")

            val conn = openConnection(release.apkUrl, proxyHttpPort, readTimeoutMs = 30_000)
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.disconnect()
                return@withContext Result.failure(RuntimeException("Tải APK thất bại (HTTP $code)"))
            }

            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.sizeBytes
            var downloaded = 0L
            var lastPercent = -1

            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    var n: Int
                    while (input.read(buf).also { n = it } > 0) {
                        output.write(buf, 0, n)
                        downloaded += n
                        val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                        if (pct != lastPercent) {
                            lastPercent = pct
                            onProgress(downloaded, total, pct)
                        }
                    }
                }
            }
            conn.disconnect()

            if (release.expectedSha256.isNotBlank()) {
                val actual = sha256File(tmp)
                if (!actual.equals(release.expectedSha256.trim(), ignoreCase = true)) {
                    tmp.delete()
                    return@withContext Result.failure(RuntimeException("Sai mã kiểm tra SHA-256, đã hủy cài đặt"))
                }
            }

            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                return@withContext Result.failure(RuntimeException("Không thể lưu tệp APK cập nhật"))
            }
            Result.success(target)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else true
    }

    fun buildInstallPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildInstallApkIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun fetchFromManifest(url: String, proxyHttpPort: Int?): UpdateRelease? {
        return try {
            val conn = openConnection("$url?t=${System.currentTimeMillis()}", proxyHttpPort, readTimeoutMs = 10_000)
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            val j = JSONObject(body)
            val vCode = j.optInt("latestVersionCode", 0)
            val vName = j.optString("latestVersionName", "")
            val apkUrl = j.optString("apkUrl", "")
            if (vCode <= 0 || vName.isBlank() || apkUrl.isBlank()) return null
            UpdateRelease(
                versionCode = vCode,
                versionName = vName,
                minRequiredVersionCode = j.optInt("minRequiredVersionCode", 0),
                forceUpdateWhenOnline = j.optBoolean("forceUpdateWhenOnline", false),
                changelog = j.optString("changelog", ""),
                apkUrl = apkUrl,
                expectedSha256 = j.optString("sha256", ""),
                sizeBytes = j.optLong("sizeBytes", 0L),
                fallbackUrl = j.optString("fallbackUrl", "https://github.com/$REPO/releases/latest")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromGithubReleasesApi(proxyHttpPort: Int?): UpdateRelease? {
        return try {
            val conn = openConnection(GITHUB_API_LATEST_URL, proxyHttpPort, readTimeoutMs = 10_000)
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            val j = JSONObject(body)
            val tag = j.optString("tag_name", "").removePrefix("v").trim()
            val vCode = parseSemverToCode(tag)
            val assets = j.optJSONArray("assets") ?: return null
            var apkUrl = ""
            var size = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url", "")
                    size = a.optLong("size", 0L)
                    break
                }
            }
            if (vCode <= 0 || apkUrl.isBlank()) return null
            UpdateRelease(
                versionCode = vCode,
                versionName = tag,
                minRequiredVersionCode = 0,
                forceUpdateWhenOnline = false,
                changelog = j.optString("body", ""),
                apkUrl = apkUrl,
                expectedSha256 = "",
                sizeBytes = size,
                fallbackUrl = j.optString("html_url", "https://github.com/$REPO/releases/latest")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSemverToCode(ver: String): Int {
        val parts = ver.split(".").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 100 + parts[1] * 10 + parts[2]
            2 -> parts[0] * 100 + parts[1] * 10
            1 -> parts[0] * 100
            else -> 0
        }
    }

    private fun openConnection(urlStr: String, proxyHttpPort: Int?, readTimeoutMs: Int): HttpURLConnection {
        val url = URL(urlStr)
        val conn = (if (proxyHttpPort != null) {
            url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyHttpPort)))
        } else {
            url.openConnection()
        }) as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = true
        conn.useCaches = false
        conn.setRequestProperty("Cache-Control", "no-cache")
        conn.setRequestProperty("User-Agent", "DangVPN/${BuildConfig.VERSION_NAME}")
        return conn
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } > 0) {
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
