package com.cinemahub.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.cinemahub.app.BuildConfig
import com.cinemahub.app.core.session.UpdatePreferences
import com.cinemahub.app.core.theme.ThemePreferences
import com.cinemahub.app.core.updater.AppUpdateManager
import com.cinemahub.app.core.updater.GitHubConfigDialog
import com.cinemahub.app.core.updater.UpdateCheckResult
import com.cinemahub.app.core.updater.UpdatePromptDialog
import com.cinemahub.app.databinding.ActivitySettingsBinding
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val themePrefs by lazy { ThemePreferences(this) }
    private val updatePrefs by lazy { UpdatePreferences(this) }
    private val updateManager by lazy { AppUpdateManager(this) }

    companion object {
        const val DEVELOPER_PHONE = "088216166515"
        const val DEVELOPER_EMAIL = "maxzelldrys@gmail.com"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        setupListeners()
    }

    private fun setupUI() {
        val currentTheme = themePrefs.getSelectedTheme()
        binding.tvCurrentThemeDesc.text = "Tema Aktif: ${currentTheme.name}"
        binding.tvAppVersionCode.text = "Versi ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) • Native ExoPlayer"
    }

    private fun setupListeners() {
        binding.btnSettingsBack.setOnClickListener {
            finish()
        }

        // 1. Theme Selection
        binding.btnThemeRed.setOnClickListener { selectTheme("red", "Cinematic Red") }
        binding.btnThemeCyan.setOnClickListener { selectTheme("cyan", "Neon Cyan") }
        binding.btnThemeGreen.setOnClickListener { selectTheme("green", "Emerald Green") }
        binding.btnThemePurple.setOnClickListener { selectTheme("purple", "Cyberpunk Purple") }
        binding.btnThemeGold.setOnClickListener { selectTheme("gold", "Golden Luxury") }

        // 2. Developer Contacts
        binding.rowContactWhatsapp.setOnClickListener {
            openWhatsAppOrPhone(DEVELOPER_PHONE)
        }

        binding.rowContactEmail.setOnClickListener {
            openEmailClient(DEVELOPER_EMAIL)
        }

        // 3. GitHub Update
        binding.btnCheckAppUpdate.setOnClickListener {
            checkGitHubUpdate()
        }

        binding.btnConfigGitHubRepo.setOnClickListener {
            GitHubConfigDialog.show(
                activity = this,
                preferences = updatePrefs,
                updateManager = updateManager,
                coroutineScope = lifecycleScope
            )
        }
    }

    private fun selectTheme(themeId: String, themeName: String) {
        themePrefs.setSelectedTheme(themeId)
        binding.tvCurrentThemeDesc.text = "Tema Aktif: $themeName"
        Toast.makeText(this, "Tema diubah ke: $themeName", Toast.LENGTH_SHORT).show()
    }

    private fun openWhatsAppOrPhone(phoneNumber: String) {
        val cleanNumber = phoneNumber.replace("+", "").replace("-", "").trim()
        val waNumber = if (cleanNumber.startsWith("0")) "62" + cleanNumber.substring(1) else cleanNumber
        val waUri = Uri.parse("https://wa.me/$waNumber?text=Halo%20Developer%20CinemaHub")

        val intent = Intent(Intent.ACTION_VIEW, waUri)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            // Fallback to phone dialer
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phoneNumber"))
            try {
                startActivity(dialIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "Nomor: $phoneNumber", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openEmailClient(email: String) {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:$email")
            putExtra(Intent.EXTRA_SUBJECT, "CinemaHub APK - Pertanyaan & Masukan")
        }
        try {
            startActivity(Intent.createChooser(intent, "Kirim Email ke Developer"))
        } catch (_: Exception) {
            Toast.makeText(this, "Email: $email", Toast.LENGTH_LONG).show()
        }
    }

    private fun checkGitHubUpdate() {
        val repo = updatePrefs.getGitHubRepo()
        val token = updatePrefs.getGitHubToken()

        Toast.makeText(this, "Memeriksa rilis terbaru di GitHub...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val result = updateManager.checkForUpdates(repo = repo, token = token)
            updatePrefs.setLastUpdateCheckTimestamp(System.currentTimeMillis())

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    UpdatePromptDialog.show(
                        activity = this@SettingsActivity,
                        updateInfo = result.info,
                        token = token,
                        updateManager = updateManager,
                        coroutineScope = lifecycleScope
                    )
                }
                is UpdateCheckResult.UpToDate -> {
                    Toast.makeText(this@SettingsActivity, "Aplikasi sudah versi paling baru (v${result.currentVersion})", Toast.LENGTH_LONG).show()
                }
                is UpdateCheckResult.Error -> {
                    Toast.makeText(this@SettingsActivity, "Gagal cek update: ${result.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
