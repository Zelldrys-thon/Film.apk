package com.cinemahub.app.core.premium

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.cinemahub.app.core.analytics.AnalyticsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Manajer Lisensi & Status Premium CinemaHub Seumur Hidup.
 *
 * Mengelola verifikasi ke server Render, penyimpanan status aman lokal,
 * batasan akun Gratis vs VIP, serta alur klaim kode voucher lisensi.
 */
object PremiumManager {

    private const val TAG = "PremiumManager"
    private const val PREFS_NAME = "cinemahub_premium_prefs"
    private const val KEY_IS_PREMIUM = "key_is_premium"
    private const val KEY_LICENSE_CODE = "key_license_code"
    private const val KEY_ACTIVATED_AT = "key_activated_at"
    private const val KEY_NOTIFICATION_ENABLED = "key_notification_new_releases"

    // Detail Rekening BCA & Konfirmasi WhatsApp
    const val BCA_ACCOUNT_NO = "0462086910"
    const val BCA_ACCOUNT_NAME = "Sri Busono Wati"
    const val PREMIUM_PRICE = "Rp 10.000"
    const val ADMIN_WA_NO = "088216166515"
    const val ADMIN_WA_LINK = "https://wa.me/6288216166515"

    // Batasan Pengguna Gratis
    const val FREE_WATCHLIST_LIMIT = 30
    const val FREE_CONTINUE_WATCHING_LIMIT = 20
    const val FREE_MAX_RESOLUTION_HEIGHT = 720

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: SharedPreferences
    private var isInitialized = false

    private val _isPremiumFlow = MutableStateFlow(false)
    val isPremiumFlow: StateFlow<Boolean> = _isPremiumFlow.asStateFlow()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        if (isInitialized) return
        val appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val cachedStatus = prefs.getBoolean(KEY_IS_PREMIUM, false)
        _isPremiumFlow.value = cachedStatus
        isInitialized = true

        // Sinkronisasi status lisensi dengan backend di latar belakang
        syncWithBackend()
    }

    fun isPremium(context: Context? = null): Boolean {
        if (!isInitialized && context != null) {
            init(context)
        }
        return _isPremiumFlow.value
    }

    fun getLicenseCode(): String? {
        return if (::prefs.isInitialized) prefs.getString(KEY_LICENSE_CODE, null) else null
    }

    fun isNotificationEnabled(): Boolean {
        return if (::prefs.isInitialized) prefs.getBoolean(KEY_NOTIFICATION_ENABLED, true) else true
    }

    fun setNotificationEnabled(enabled: Boolean) {
        if (::prefs.isInitialized) {
            prefs.edit().putBoolean(KEY_NOTIFICATION_ENABLED, enabled).apply()
        }
    }

    /**
     * Set status Premium secara lokal dan persist ke SharedPreferences
     */
    fun setPremium(isPrem: Boolean, licenseCode: String? = null, activatedAt: String? = null) {
        if (!::prefs.isInitialized) return
        prefs.edit().apply {
            putBoolean(KEY_IS_PREMIUM, isPrem)
            if (licenseCode != null) putString(KEY_LICENSE_CODE, licenseCode)
            if (activatedAt != null) putString(KEY_ACTIVATED_AT, activatedAt)
            apply()
        }
        _isPremiumFlow.value = isPrem
    }

    /**
     * Cek keaktifan lisensi perangkat ke backend secara asinkron
     */
    fun syncWithBackend() {
        scope.launch {
            try {
                val deviceId = AnalyticsManager.getAnonymousId()
                if (deviceId.isBlank() || deviceId == "unknown") return@launch

                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val url = "$baseUrl/api/premium/verify"

                val payload = JSONObject().apply {
                    put("device_id", deviceId)
                }

                val body = payload.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder()
                    .url(url)
                    .post(body)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyStr = response.body?.string().orEmpty()
                        val json = JSONObject(bodyStr)
                        val isServerPremium = json.optBoolean("is_premium", false)
                        val code = json.optString("license_code").ifEmpty { null }
                        val activatedAt = json.optString("activated_at").ifEmpty { null }

                        if (isServerPremium) {
                            setPremium(true, code, activatedAt)
                            Log.i(TAG, "Sinkronisasi Premium Berhasil: Status Perangkat AKTIF VIP Seumur Hidup.")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Gagal cek status premium ke server (menggunakan status lokal): ${e.message}")
            }
        }
    }

    /**
     * Klaim / Redeem kode voucher yang diberikan admin
     */
    fun redeemVoucher(
        code: String,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        val cleanCode = code.trim().uppercase()
        if (cleanCode.isBlank()) {
            onResult(false, "Silakan masukkan kode voucher lisensi terlebih dahulu.")
            return
        }

        scope.launch {
            try {
                val deviceId = AnalyticsManager.getAnonymousId()
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val url = "$baseUrl/api/premium/redeem"

                val payload = JSONObject().apply {
                    put("code", cleanCode)
                    put("device_id", deviceId)
                }

                val body = payload.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder()
                    .url(url)
                    .post(body)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val respStr = response.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }

                    if (response.isSuccessful && json.optBoolean("success", false)) {
                        setPremium(true, cleanCode, System.currentTimeMillis().toString())
                        withContext(Dispatchers.Main) {
                            onResult(true, json.optString("message", "Selamat! Akun Anda kini Premium Seumur Hidup."))
                        }
                    } else {
                        val msg = json.optString("message", "Kode voucher tidak valid atau telah digunakan.")
                        withContext(Dispatchers.Main) {
                            onResult(false, msg)
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(false, "Gagal menghubungi server untuk aktivasi: ${e.message}")
                }
            }
        }
    }
}
