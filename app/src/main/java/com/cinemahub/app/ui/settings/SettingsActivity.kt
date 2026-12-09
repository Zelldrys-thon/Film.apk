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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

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
        val installedVersion = updateManager.getLocalVersionName()
        binding.tvAppVersionCode.text = "Versi $installedVersion (Build ${BuildConfig.VERSION_CODE}) • Native ExoPlayer"
    }

    private fun setupListeners() {
        binding.btnSettingsBack.setOnClickListener {
            finish()
        }

        // 1. Theme Selection
        binding.btnThemeRed.setOnClickListener { selectTheme("navy", "Cinematic Navy (Default)") }
        binding.btnThemeCyan.setOnClickListener { selectTheme("cyan", "Deep Ocean") }
        binding.btnThemeGreen.setOnClickListener { selectTheme("red", "Classic Cinema Red") }
        binding.btnThemePurple.setOnClickListener { selectTheme("purple", "Mysterious Indigo") }
        binding.btnThemeGold.setOnClickListener { selectTheme("gold", "Golden Noir") }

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

        binding.btnDeveloperDashboard.setOnClickListener {
            showDeveloperAuthDialog()
        }

        binding.btnTestBackendConnection.setOnClickListener {
            showServerDiagnosticDialog()
        }
    }

    private fun showServerDiagnosticDialog() {
        val currentUrl = com.cinemahub.app.core.analytics.AnalyticsManager.getActiveBaseUrl()
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 16)
        }

        val tvInfo = android.widget.TextView(this).apply {
            text = "Alamat IP/URL Server Backend saat ini:\n(Pastikan HP & PC di Wi-Fi yang sama, atau gunakan IP laptop)"
            textSize = 13f
            setPadding(0, 0, 0, 16)
        }
        val input = android.widget.EditText(this).apply {
            setText(currentUrl)
            hint = "http://192.168.18.154:3000"
            textSize = 14f
        }
        layout.addView(tvInfo)
        layout.addView(input)

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Koneksi Server Backend")
            .setView(layout)
            .setPositiveButton("Simpan & Tes Koneksi", null)
            .setNegativeButton("Tutup", null)
            .create()

        dialog.setOnShowListener {
            val btnPositive = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            btnPositive.setOnClickListener {
                val newUrl = input.text.toString().trim()
                if (newUrl.isBlank()) {
                    Toast.makeText(this, "URL server tidak boleh kosong", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                btnPositive.isEnabled = false
                btnPositive.text = "Menguji..."

                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val okHttpClient = okhttp3.OkHttpClient.Builder()
                        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                        .build()

                    val target = "${newUrl.trimEnd('/')}/health"
                    var isSuccess = false
                    var errorMsg = ""

                    try {
                        val req = okhttp3.Request.Builder().url(target).get().build()
                        val res = okHttpClient.newCall(req).execute()
                        isSuccess = res.isSuccessful
                        res.close()
                    } catch (e: Exception) {
                        errorMsg = e.message ?: "Koneksi gagal"
                    }

                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        btnPositive.isEnabled = true
                        btnPositive.text = "Simpan & Tes Koneksi"

                        if (isSuccess) {
                            com.cinemahub.app.core.analytics.AnalyticsManager.setWorkingBaseUrl(newUrl)
                            com.cinemahub.app.core.analytics.AnalyticsManager.trackEvent("diagnostic_test", metadata = mapOf("result" to "success"))
                            Toast.makeText(this@SettingsActivity, "✅ Berhasil terhubung ke server! Data user online langsung terkirim.", Toast.LENGTH_LONG).show()
                            dialog.dismiss()
                        } else {
                            androidx.appcompat.app.AlertDialog.Builder(this@SettingsActivity)
                                .setTitle("Gagal Terhubung")
                                .setMessage("Tidak dapat menjangkau $target.\n\nError: $errorMsg\n\nPastikan:\n1. Server backend sedang aktif ('npm start').\n2. HP dan laptop di jaringan Wi-Fi yang sama.\n3. Masukkan IP laptop yang tepat (contoh: http://192.168.18.154:3000).")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showDeveloperAuthDialog() {
        val currentBase = com.cinemahub.app.core.analytics.AnalyticsManager.getActiveBaseUrl().trimEnd('/')
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }

        val tvServerInfo = android.widget.TextView(this).apply {
            text = "Server aktif: $currentBase"
            textSize = 12f
            setPadding(0, 0, 0, 12)
        }
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Masukkan password developer"
        }
        layout.addView(tvServerInfo)
        layout.addView(input)

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Dashboard Developer")
            .setMessage("Masukkan password developer untuk langsung masuk ke panel analitik, Mode Konten, dan lisensi VIP.")
            .setView(layout)
            .setPositiveButton("Buka Dashboard", null)
            .setNeutralButton("Atur URL Server") { _, _ ->
                showServerDiagnosticDialog()
            }
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            val btnOpen = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            btnOpen.setOnClickListener {
                val enteredPassword = input.text.toString().trim()
                if (enteredPassword.isEmpty()) {
                    Toast.makeText(this, "Password tidak boleh kosong", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                btnOpen.isEnabled = false
                btnOpen.text = "Menghubungkan..."

                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val client = okhttp3.OkHttpClient.Builder()
                        .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                        .build()

                    val payload = org.json.JSONObject().apply {
                        put("password", enteredPassword)
                    }.toString()

                    val reqBody = payload.toRequestBody("application/json; charset=utf-8".toMediaType())

                    val loginUrl = "$currentBase/api/developer/login"
                    var token: String? = null
                    var errMessage: String? = null
                    var isNetworkError = false

                    try {
                        val req = okhttp3.Request.Builder()
                            .url(loginUrl)
                            .post(reqBody)
                            .build()
                        client.newCall(req).execute().use { res ->
                            val raw = res.body?.string().orEmpty()
                            val json = try { org.json.JSONObject(raw) } catch (_: Exception) { org.json.JSONObject() }
                            if (res.isSuccessful && json.optBoolean("success", false)) {
                                token = json.optString("token").ifBlank { null }
                            } else {
                                errMessage = json.optString("error").ifBlank { "Password developer salah (HTTP ${res.code})." }
                            }
                        }
                    } catch (e: Exception) {
                        isNetworkError = true
                        errMessage = e.localizedMessage ?: "Tidak dapat menjangkau server."
                    }

                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        btnOpen.isEnabled = true
                        btnOpen.text = "Buka Dashboard"

                        if (!token.isNullOrBlank()) {
                            dialog.dismiss()
                            val dashboardUrl = "$currentBase/developer?token=$token"
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dashboardUrl)))
                            } catch (e: Exception) {
                                Toast.makeText(this@SettingsActivity, "Gagal membuka browser: ${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        } else if (isNetworkError) {
                            androidx.appcompat.app.AlertDialog.Builder(this@SettingsActivity)
                                .setTitle("Server Tidak Dapat Dijangkau")
                                .setMessage("Gagal terhubung ke $currentBase.\n\nDetail: $errMessage\n\nPastikan server backend aktif dan HP berada di Wi-Fi yang sama dengan laptop, atau ubah URL server.")
                                .setPositiveButton("Atur URL Server") { _, _ ->
                                    dialog.dismiss()
                                    showServerDiagnosticDialog()
                                }
                                .setNegativeButton("Tutup", null)
                                .show()
                        } else {
                            Toast.makeText(this@SettingsActivity, errMessage ?: "Login gagal", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.show()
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

        Toast.makeText(this, "Memeriksa rilis terbaru di GitHub...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val result = updateManager.checkForUpdates(repo = repo)
            updatePrefs.setLastUpdateCheckTimestamp(System.currentTimeMillis())

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    UpdatePromptDialog.show(
                        activity = this@SettingsActivity,
                        updateInfo = result.info,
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
