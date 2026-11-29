package com.cinemahub.app.core.updater

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.cinemahub.app.databinding.DialogAppUpdateBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

object UpdatePromptDialog {

    fun show(
        activity: Activity,
        updateInfo: AppUpdateInfo,
        token: String,
        updateManager: AppUpdateManager,
        coroutineScope: CoroutineScope
    ) {
        val binding = DialogAppUpdateBinding.inflate(LayoutInflater.from(activity))
        val dialog = AlertDialog.Builder(activity)
            .setView(binding.root)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        // Bind update info
        binding.tvUpdateDialogTitle.text = updateInfo.releaseTitle.ifBlank { "Pembaruan Film APK 🎬" }
        val sizeMb = if (updateInfo.downloadSize > 0) {
            String.format(Locale.US, "%.1f MB", updateInfo.downloadSize / (1024.0 * 1024.0))
        } else {
            "Ukuran tidak diketahui"
        }
        binding.tvUpdateVersionComparison.text = "v${updateInfo.currentVersion} → v${updateInfo.newVersion} ($sizeMb)"
        binding.tvReleaseNotes.text = updateInfo.releaseNotes.trim()

        if (updateInfo.isPrivateRepo) {
            binding.tvPrivateRepoNotice.visibility = View.VISIBLE
            binding.tvPrivateRepoNotice.text = "🔒 Repositori Privat: Terautentikasi aman via GitHub PAT."
        } else {
            binding.tvPrivateRepoNotice.visibility = View.GONE
        }

        var downloadJob: Job? = null

        binding.btnUpdateLater.setOnClickListener {
            com.cinemahub.app.core.session.UpdatePreferences(activity).setPostponedVersion(updateInfo.newVersion)
            dialog.dismiss()
        }

        binding.btnUpdateNow.setOnClickListener {
            binding.containerUpdateInfo.visibility = View.GONE
            binding.containerDownloadProgress.visibility = View.VISIBLE
            dialog.setCancelable(false)

            downloadJob = coroutineScope.launch {
                try {
                    val downloadedFile = updateManager.downloadApk(
                        updateInfo = updateInfo,
                        token = token
                    ) { bytesRead, totalBytes, percent ->
                        val readMb = bytesRead / (1024.0 * 1024.0)
                        val totalMb = if (totalBytes > 0) totalBytes / (1024.0 * 1024.0) else 0.0

                        activity.runOnUiThread {
                            if (percent >= 0) {
                                binding.progressDownload.isIndeterminate = false
                                binding.progressDownload.progress = percent
                                binding.tvDownloadPercent.text = "$percent%"
                            } else {
                                binding.progressDownload.isIndeterminate = true
                                binding.tvDownloadPercent.text = "Mengunduh..."
                            }

                            binding.tvDownloadBytes.text = String.format(Locale.US, "%.1f MB / %.1f MB", readMb, totalMb)
                        }
                    }

                    withContext(Dispatchers.Main) {
                        dialog.dismiss()
                        Toast.makeText(activity, "Unduhan APK selesai! Membuka installer...", Toast.LENGTH_SHORT).show()
                        updateManager.promptInstall(activity, downloadedFile)
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        binding.containerDownloadProgress.visibility = View.GONE
                        binding.containerUpdateInfo.visibility = View.VISIBLE
                        dialog.setCancelable(true)
                        Toast.makeText(
                            activity,
                            "Gagal mengunduh: ${e.localizedMessage ?: "Terjadi kesalahan unduhan"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        binding.btnCancelDownload.setOnClickListener {
            downloadJob?.cancel()
            binding.containerDownloadProgress.visibility = View.GONE
            binding.containerUpdateInfo.visibility = View.VISIBLE
            dialog.setCancelable(true)
            Toast.makeText(activity, "Pengunduhan dibatalkan", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }
}
