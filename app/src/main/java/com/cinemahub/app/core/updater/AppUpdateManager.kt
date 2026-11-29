package com.cinemahub.app.core.updater

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.cinemahub.app.BuildConfig
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

class AppUpdateManager(private val context: Context) {

    private val gson = Gson()

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // Client with redirect disabled specifically for handling GitHub Asset -> S3 redirects without sending auth header to S3
    private val redirectHandlingClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * Mengecek apakah ada pembaruan rilis terbaru dari repositori GitHub.
     * @param repo Format "owner/repo", contoh: "Zelldrys-thon/Film.apk"
     * @param token Personal Access Token (PAT) untuk repositori Private
     */
    suspend fun checkForUpdates(
        repo: String,
        token: String = ""
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanRepo = repo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
        if (cleanRepo.isBlank() || !cleanRepo.contains("/")) {
            return@withContext UpdateCheckResult.Error("Format repositori tidak valid. Gunakan format 'username/repo'.")
        }

        val url = "https://api.github.com/repos/$cleanRepo/releases/latest"
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Film-Android-Updater")

        if (token.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${token.trim()}")
        }

        try {
            val response = okHttpClient.newCall(requestBuilder.build()).execute()
            val code = response.code
            val bodyString = response.body?.string() ?: ""

            when (code) {
                401, 403 -> {
                    UpdateCheckResult.Error(
                        "Autentikasi gagal (HTTP $code). Pastikan GitHub Personal Access Token (PAT) Anda valid dan memiliki izin akses 'repo' ke repositori Private."
                    )
                }
                404 -> {
                    UpdateCheckResult.Error(
                        "Repositori atau Rilis belum ditemukan di GitHub (HTTP 404).\nPastikan repositori '$cleanRepo' sudah memiliki rilis di menu Releases, dan GitHub PAT sudah diisi jika repo bersifat Private."
                    )
                }
                in 200..299 -> {
                    val release = gson.fromJson(bodyString, GitHubReleaseDto::class.java)
                    val apkAsset = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
                        ?: return@withContext UpdateCheckResult.Error(
                            "Rilis '${release.tagName}' ditemukan di repositori, tetapi belum ada file APK (.apk) yang dilampirkan pada aset rilis."
                        )

                    val currentVersion = getLocalVersionName()
                    val cleanCurrentVersion = extractSemanticVersion(currentVersion)
                    val rawTag = release.tagName.ifBlank { release.name.orEmpty() }
                    val newVersion = extractSemanticVersion(rawTag)

                    if (isVersionNewer(newVersion, cleanCurrentVersion)) {
                        UpdateCheckResult.UpdateAvailable(
                            AppUpdateInfo(
                                currentVersion = cleanCurrentVersion,
                                newVersion = newVersion,
                                releaseTitle = release.name ?: "Pembaruan Film APK v$newVersion",
                                releaseNotes = release.body ?: "Pembaruan versi terbaru bioskop & streaming.",
                                downloadSize = apkAsset.size,
                                assetId = apkAsset.id,
                                assetApiUrl = apkAsset.url,
                                browserDownloadUrl = apkAsset.browserDownloadUrl,
                                isPrivateRepo = token.isNotBlank()
                            )
                        )
                    } else {
                        UpdateCheckResult.UpToDate(cleanCurrentVersion)
                    }
                }
                else -> {
                    UpdateCheckResult.Error("Gagal memeriksa pembaruan (HTTP $code): ${response.message}")
                }
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("Koneksi ke GitHub gagal: ${e.localizedMessage ?: "Terjadi kesalahan jaringan"}")
        }
    }

    /**
     * Mengunduh file APK dari GitHub Releases secara aman (mendukung repositori Private dengan S3 redirect).
     */
    suspend fun downloadApk(
        updateInfo: AppUpdateInfo,
        token: String = "",
        onProgress: (bytesRead: Long, totalBytes: Long, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val downloadDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
        val destinationFile = File(downloadDir, "Film_v${updateInfo.newVersion}.apk")

        // Jika rilis berasal dari repositori Private dengan token, gunakan GitHub Asset API untuk mendapatkan file
        val targetUrl: String
        val useTokenAuth: Boolean

        if (token.isNotBlank() && updateInfo.assetApiUrl.isNotBlank()) {
            val assetRequest = Request.Builder()
                .url(updateInfo.assetApiUrl)
                .header("Authorization", "Bearer ${token.trim()}")
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "Film-Android-Updater")
                .build()

            val redirectResponse = redirectHandlingClient.newCall(assetRequest).execute()
            if (redirectResponse.code in listOf(301, 302, 307, 308)) {
                targetUrl = redirectResponse.header("Location") ?: updateInfo.browserDownloadUrl
                useTokenAuth = false // URL Amazon S3 tidak boleh dikirimi header Authorization GitHub
            } else if (redirectResponse.isSuccessful) {
                targetUrl = updateInfo.assetApiUrl
                useTokenAuth = true
            } else {
                targetUrl = updateInfo.browserDownloadUrl
                useTokenAuth = false
            }
        } else {
            targetUrl = updateInfo.browserDownloadUrl
            useTokenAuth = false
        }

        val downloadRequestBuilder = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", "Film-Android-Updater")

        if (useTokenAuth && token.isNotBlank()) {
            downloadRequestBuilder.header("Authorization", "Bearer ${token.trim()}")
            downloadRequestBuilder.header("Accept", "application/octet-stream")
        }

        val response = okHttpClient.newCall(downloadRequestBuilder.build()).execute()
        if (!response.isSuccessful) {
            throw IOException("Gagal mengunduh APK (HTTP ${response.code}): ${response.message}")
        }

        val responseBody = response.body ?: throw IOException("Respons unduhan kosong.")
        val totalBytes = if (responseBody.contentLength() > 0) responseBody.contentLength() else updateInfo.downloadSize

        val inputStream = responseBody.byteStream()
        val outputStream = FileOutputStream(destinationFile)
        val buffer = ByteArray(8192)
        var bytesRead: Int
        var accumulated = 0L

        try {
            while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                outputStream.write(buffer, 0, bytesRead)
                accumulated += bytesRead
                val percent = if (totalBytes > 0) ((accumulated * 100) / totalBytes).toInt().coerceIn(0, 100) else -1
                onProgress(accumulated, totalBytes, percent)
            }
            outputStream.flush()
        } finally {
            outputStream.close()
            inputStream.close()
        }

        destinationFile
    }

    /**
     * Meluncurkan installer Android bawaan untuk memasang APK yang baru diunduh.
     */
    fun promptInstall(activity: Activity, apkFile: File) {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            return
        }

        // Periksa izin instalasi dari sumber tidak dikenal pada Android 8.0 (Oreo)+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${activity.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
                return
            }
        }

        val apkUri: Uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        activity.startActivity(installIntent)
    }

    fun getLocalVersionName(): String {
        return try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            packageInfo.versionName?.takeIf { it.isNotBlank() } ?: BuildConfig.VERSION_NAME
        } catch (e: Exception) {
            BuildConfig.VERSION_NAME
        }
    }

    companion object {
        fun extractSemanticVersion(raw: String): String {
            val trimmed = raw.trim()
            val match = Regex("""\d+(?:\.\d+)+""").find(trimmed)
            return match?.value ?: trimmed.removePrefix("v").removePrefix("V").trim()
        }

        fun parseVersionComponents(versionStr: String): List<Int> {
            val clean = extractSemanticVersion(versionStr)
            return clean.split(".")
                .filter { it.isNotEmpty() }
                .mapNotNull { part ->
                    val digits = part.takeWhile { it.isDigit() }
                    digits.toIntOrNull()
                }
        }

        fun isVersionNewer(newVer: String, currentVer: String): Boolean {
            val vNew = parseVersionComponents(newVer)
            val vCur = parseVersionComponents(currentVer)
            val maxLen = maxOf(vNew.size, vCur.size)

            for (i in 0 until maxLen) {
                val pNew = vNew.getOrNull(i) ?: 0
                val pCur = vCur.getOrNull(i) ?: 0
                if (pNew > pCur) return true
                if (pNew < pCur) return false
            }
            return false
        }
    }
}
