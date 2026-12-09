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

    /**
     * Mengecek apakah ada pembaruan rilis terbaru dari repositori GitHub publik.
     * @param repo Format "owner/repo", contoh: "Zelldrys-thon/Film.apk"
     */
    suspend fun checkForUpdates(
        repo: String
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanRepo = repo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
        if (cleanRepo.isBlank() || !cleanRepo.contains("/")) {
            return@withContext UpdateCheckResult.Error("Format repositori tidak valid. Gunakan format 'username/repo'.")
        }

        val url = "https://api.github.com/repos/$cleanRepo/releases/latest"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Film-Android-Updater")
            .build()

        try {
            val response = okHttpClient.newCall(request).execute()
            val code = response.code
            val bodyString = response.body?.string() ?: ""

            when (code) {
                401, 403 -> {
                    UpdateCheckResult.Error(
                        "Akses ke GitHub API ditolak (HTTP $code). Coba beberapa saat lagi."
                    )
                }
                404 -> {
                    UpdateCheckResult.Error(
                        "Repositori atau Rilis belum ditemukan di GitHub (HTTP 404).\nPastikan repositori '$cleanRepo' bersifat publik dan memiliki rilis di menu Releases."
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
                                isPrivateRepo = false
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
     * Mengunduh file APK langsung dari GitHub Releases publik.
     */
    suspend fun downloadApk(
        updateInfo: AppUpdateInfo,
        onProgress: (bytesRead: Long, totalBytes: Long, percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val downloadDir = prepareUpdateDirectory()
        val destinationFile = File(downloadDir, "Film_v${updateInfo.newVersion}.apk")
        if (destinationFile.exists()) {
            destinationFile.delete()
        }

        val downloadRequest = Request.Builder()
            .url(updateInfo.browserDownloadUrl)
            .header("User-Agent", "Film-Android-Updater")
            .build()

        val response = okHttpClient.newCall(downloadRequest).execute()
        if (!response.isSuccessful) {
            throw IOException("Gagal mengunduh APK (HTTP ${response.code}): ${response.message}")
        }

        val responseBody = response.body ?: throw IOException("Respons unduhan kosong.")
        val totalBytes = if (responseBody.contentLength() > 0) responseBody.contentLength() else updateInfo.downloadSize

        responseBody.byteStream().use { inputStream ->
            FileOutputStream(destinationFile).use { outputStream ->
                val buffer = ByteArray(8192)
                var bytesRead: Int
                var accumulated = 0L

                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                    accumulated += bytesRead
                    val percent = if (totalBytes > 0) ((accumulated * 100) / totalBytes).toInt().coerceIn(0, 100) else -1
                    onProgress(accumulated, totalBytes, percent)
                }
                outputStream.flush()
            }
        }

        destinationFile
    }

    private fun prepareUpdateDirectory(): File {
        val candidates = listOfNotNull(
            File(context.cacheDir, "updates"),
            File(context.filesDir, "updates"),
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        )
        for (dir in candidates) {
            if ((dir.exists() || dir.mkdirs()) && dir.canWrite()) {
                dir.listFiles()?.filter { it.name.endsWith(".apk", ignoreCase = true) }?.forEach {
                    runCatching { it.delete() }
                }
                return dir
            }
        }
        return context.cacheDir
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
