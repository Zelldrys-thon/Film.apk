package com.cinemahub.app.core.updater

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.cinemahub.app.core.session.UpdatePreferences
import com.cinemahub.app.databinding.DialogGithubConfigBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object GitHubConfigDialog {

    fun show(
        activity: Activity,
        preferences: UpdatePreferences,
        updateManager: AppUpdateManager,
        coroutineScope: CoroutineScope
    ) {
        val binding = DialogGithubConfigBinding.inflate(LayoutInflater.from(activity))
        val dialog = AlertDialog.Builder(activity)
            .setView(binding.root)
            .setCancelable(true)
            .create()

        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        binding.etGithubRepo.setText(preferences.getGitHubRepo())
        binding.etGithubPat.setText(preferences.getGitHubToken())

        binding.btnCancelConfig.setOnClickListener {
            dialog.dismiss()
        }

        binding.btnCheckUpdateNow.setOnClickListener {
            val repo = binding.etGithubRepo.text?.toString().orEmpty().trim()
            val token = binding.etGithubPat.text?.toString().orEmpty().trim()

            if (repo.isBlank()) {
                Toast.makeText(activity, "Repositori tidak boleh kosong", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            preferences.setGitHubRepo(repo)
            preferences.setGitHubToken(token)

            binding.pbCheckingUpdate.visibility = View.VISIBLE
            binding.btnCheckUpdateNow.isEnabled = false

            coroutineScope.launch {
                val result = updateManager.checkForUpdates(repo = repo, token = token)

                withContext(Dispatchers.Main) {
                    binding.pbCheckingUpdate.visibility = View.GONE
                    binding.btnCheckUpdateNow.isEnabled = true

                    when (result) {
                        is UpdateCheckResult.UpdateAvailable -> {
                            dialog.dismiss()
                            UpdatePromptDialog.show(
                                activity = activity,
                                updateInfo = result.info,
                                token = token,
                                updateManager = updateManager,
                                coroutineScope = coroutineScope
                            )
                        }
                        is UpdateCheckResult.UpToDate -> {
                            Toast.makeText(
                                activity,
                                "Aplikasi sudah dalam versi terbaru (v${result.currentVersion}) 👍",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        is UpdateCheckResult.Error -> {
                            Toast.makeText(
                                activity,
                                result.message,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
        }

        dialog.show()
    }
}
