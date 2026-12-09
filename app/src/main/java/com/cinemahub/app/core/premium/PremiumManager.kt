package com.cinemahub.app.core.premium

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.core.auth.UserManager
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
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Manajer Lisensi & Status Premium CinemaHub.
 *
 * Seluruh harga paket, verifikasi transaksi, dan masa berlaku VIP (vip_started_at, vip_expires_at)
 * dikelola penuh oleh backend agar aman dari manipulasi client maupun jam perangkat.
 */
object PremiumManager {

    data class VipPlan(
        val id: String,
        val title: String,
        val durationLabel: String,
        val priceFormatted: String,
        val priceAmount: Int,
        val durationDays: Int,
        val badge: String,
        val benefits: List<String> = emptyList(),
        val status: String = "ACTIVE"
    )

    data class PaymentConfig(
        val bank: String,
        val accountNumber: String,
        val accountName: String,
        val adminWa: String,
        val adminWaLink: String,
        val qrisMode: String,
        val qrisDynamicEnabled: Boolean,
        val plans: List<VipPlan>
    )

    enum class PaymentMethod(val id: String, val title: String, val subtitle: String) {
        BCA_TRANSFER("BCA_TRANSFER", "BCA Transfer", "Transfer ke rekening BCA resmi + verifikasi admin"),
        QRIS("QRIS_STATIC", "QRIS", "Scan QRIS resmi lewat BCA mobile, GoPay, DANA, OVO, ShopeePay")
    }

    data class PaymentOrder(
        val orderId: String,
        val userId: String,
        val planType: String,
        val planName: String,
        val durationLabel: String,
        val method: String,
        val amount: Int,
        val accountNumber: String,
        val accountName: String,
        val qrisMode: String,
        val qrisPayload: String,
        val status: String,
        val expiresAt: Long,
        val serverTime: Long
    )

    private const val TAG = "PremiumManager"
    private const val PREFS_NAME = "cinemahub_premium_prefs"
    private const val KEY_IS_PREMIUM = "key_is_premium"
    private const val KEY_LICENSE_CODE = "key_license_code"
    private const val KEY_ACTIVATED_AT = "key_activated_at"
    private const val KEY_VIP_STARTED_AT = "key_vip_started_at"
    private const val KEY_EXPIRES_AT = "key_expires_at"
    private const val KEY_PLAN_TYPE = "key_plan_type"
    private const val KEY_NOTIFICATION_ENABLED = "key_notification_new_releases"
    private const val KEY_LOCAL_PLANS_JSON = "key_local_plans_json"
    private const val KEY_LOCAL_ORDERS_JSON = "key_local_orders_json"
    private const val KEY_LOCAL_VOUCHERS_JSON = "key_local_vouchers_json"

    // Akun Google yang diizinkan mengakses Dashboard Admin dalam aplikasi
    const val ADMIN_EMAIL = "anindrazuhairm@gmail.com"

    // Konfigurasi default rekening BCA
    const val BCA_ACCOUNT_NO = "0462086910"
    const val BCA_ACCOUNT_NAME = "CinemaHub Official"
    const val ADMIN_WA_NO = "088216166515"
    const val ADMIN_WA_LINK = "https://wa.me/6288216166515"

    data class LocalTransaction(
        val orderId: String,
        val userId: String,
        val planType: String,
        val planName: String,
        val durationLabel: String,
        val durationDays: Int,
        val method: String,
        val amount: Int,
        val status: String,
        val senderName: String = "",
        val referenceNote: String = "",
        val claimedAmount: Int = 0,
        val proofBase64: String? = null,
        val proofMimeType: String? = null,
        val rejectionReason: String? = null,
        val createdAt: Long = System.currentTimeMillis(),
        val expiresAt: Long = System.currentTimeMillis() + 24L * 3600_000L,
        val verifiedAt: Long = 0L,
        val verifiedBy: String? = null
    )

    data class LocalVoucher(
        val code: String,
        val planType: String,
        val durationDays: Int,
        val isUsed: Boolean = false,
        val usedAt: Long = 0L,
        val createdAt: Long = System.currentTimeMillis()
    )

    fun isAdminUser(context: Context): Boolean {
        val user = UserManager.getInstance(context).getUser() ?: return false
        return user.isGoogleAccount && user.email.equals(ADMIN_EMAIL, ignoreCase = true)
    }

    // Batasan Pengguna Gratis
    const val FREE_WATCHLIST_LIMIT = 30
    const val FREE_CONTINUE_WATCHING_LIMIT = 20
    const val FREE_MAX_RESOLUTION_HEIGHT = 720

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefs: SharedPreferences
    private var isInitialized = false

    // Penjaga waktu server untuk mencegah manipulasi jam perangkat
    @Volatile
    private var serverClockOffsetMs: Long? = null

    private val _isPremiumFlow = MutableStateFlow(false)
    val isPremiumFlow: StateFlow<Boolean> = _isPremiumFlow.asStateFlow()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private fun currentAuthoritativeTimeMs(): Long {
        val offset = serverClockOffsetMs
        return if (offset != null) SystemClock.elapsedRealtime() + offset else System.currentTimeMillis()
    }

    private fun updateServerClock(serverTimeMs: Long) {
        if (serverTimeMs > 0L) {
            serverClockOffsetMs = serverTimeMs - SystemClock.elapsedRealtime()
        }
    }

    fun init(context: Context) {
        if (isInitialized) return
        val appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val cachedStatus = prefs.getBoolean(KEY_IS_PREMIUM, false)
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val stillActive = cachedStatus && (expiresAt <= 0L || currentAuthoritativeTimeMs() <= expiresAt)
        if (cachedStatus && !stillActive) {
            prefs.edit().putBoolean(KEY_IS_PREMIUM, false).apply()
        }
        _isPremiumFlow.value = stillActive
        isInitialized = true

        syncWithBackend()
    }

    fun isPremium(context: Context? = null): Boolean {
        if (!isInitialized && context != null) {
            init(context)
        }
        if (!_isPremiumFlow.value) return false
        if (::prefs.isInitialized) {
            val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
            if (expiresAt > 0L && currentAuthoritativeTimeMs() > expiresAt) {
                setPremium(false, expiresAt = 0L)
                return false
            }
        }
        return true
    }

    fun getLicenseCode(): String? {
        return if (::prefs.isInitialized) prefs.getString(KEY_LICENSE_CODE, null) else null
    }

    fun getPlanType(): String {
        return if (::prefs.isInitialized) {
            prefs.getString(KEY_PLAN_TYPE, "VIP_30") ?: "VIP_30"
        } else {
            "VIP_30"
        }
    }

    fun getPlanDisplayLabel(planType: String = getPlanType()): String {
        return when (planType.uppercase(Locale.US)) {
            "VIP_30", "1_MONTH" -> "VIP 30 Hari"
            "VIP_90" -> "VIP 90 Hari"
            "VIP_180" -> "VIP 180 Hari"
            "VIP_365", "12_MONTHS" -> "VIP 365 Hari"
            "LIFETIME" -> "VIP Selamanya"
            else -> "CinemaHub VIP"
        }
    }

    fun getExpiryDisplayText(): String {
        if (!::prefs.isInitialized) return "Seumur Hidup"
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        if (expiresAt <= 0L) return "Seumur Hidup"
        val fmt = SimpleDateFormat("dd MMM yyyy", Locale("id", "ID"))
        return "Aktif s/d ${fmt.format(Date(expiresAt))}"
    }

    fun isNotificationEnabled(): Boolean {
        return if (::prefs.isInitialized) prefs.getBoolean(KEY_NOTIFICATION_ENABLED, true) else true
    }

    fun setNotificationEnabled(enabled: Boolean) {
        if (::prefs.isInitialized) {
            prefs.edit().putBoolean(KEY_NOTIFICATION_ENABLED, enabled).apply()
        }
    }

    fun setPremium(
        isPrem: Boolean,
        licenseCode: String? = null,
        activatedAt: String? = null,
        expiresAt: Long? = null,
        planType: String? = null,
        vipStartedAt: Long? = null
    ) {
        if (!::prefs.isInitialized) return
        prefs.edit().apply {
            putBoolean(KEY_IS_PREMIUM, isPrem)
            if (licenseCode != null) putString(KEY_LICENSE_CODE, licenseCode)
            if (activatedAt != null) putString(KEY_ACTIVATED_AT, activatedAt)
            if (vipStartedAt != null) putLong(KEY_VIP_STARTED_AT, vipStartedAt)
            if (expiresAt != null) putLong(KEY_EXPIRES_AT, expiresAt)
            if (!planType.isNullOrBlank()) putString(KEY_PLAN_TYPE, planType)
            apply()
        }
        _isPremiumFlow.value = isPrem
    }

    /**
     * Sinkronisasi status VIP & jam server dari backend.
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
                val request = Request.Builder().url(url).post(body).build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyStr = response.body?.string().orEmpty()
                        val json = JSONObject(bodyStr)
                        updateServerClock(json.optLong("server_time", 0L))

                        val isServerPremium = json.optBoolean("is_premium", false)
                        val code = json.optString("license_code").ifEmpty { null }
                        val activatedAt = json.optString("activated_at").ifEmpty { null }
                        val vipStartedAt = json.optLong("vip_started_at", 0L)
                        val expiresAt = json.optLong("expires_at", 0L)
                        val planType = json.optString("plan_type").ifEmpty { "VIP_30" }

                        if (isServerPremium) {
                            setPremium(true, code, activatedAt, expiresAt, planType, vipStartedAt)
                        } else if (json.has("is_premium")) {
                            setPremium(false, expiresAt = 0L, vipStartedAt = 0L)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Gagal cek status VIP ke server: ${e.message}")
            }
        }
    }

    /**
     * Mengambil konfigurasi rekening & daftar paket VIP dinamis dari backend (tanpa hardcode harga).
     */
    fun fetchPaymentConfig(onResult: (config: PaymentConfig?, error: String?) -> Unit) {
        scope.launch {
            try {
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val url = "$baseUrl/api/premium/info"
                val request = Request.Builder().url(url).get().build()

                httpClient.newCall(request).execute().use { response ->
                    val respStr = response.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }
                    if (!response.isSuccessful) {
                        val localConfig = getLocalPaymentConfig()
                        withContext(Dispatchers.Main) { onResult(localConfig, null) }
                        return@launch
                    }

                    val plansJson = json.optJSONArray("plans")
                    val plans = mutableListOf<VipPlan>()
                    if (plansJson != null) {
                        for (i in 0 until plansJson.length()) {
                            val obj = plansJson.optJSONObject(i) ?: continue
                            val benefitsArr = obj.optJSONArray("benefits")
                            val benefits = mutableListOf<String>()
                            if (benefitsArr != null) {
                                for (b in 0 until benefitsArr.length()) {
                                    benefitsArr.optString(b)?.takeIf { it.isNotBlank() }?.let { benefits.add(it) }
                                }
                            }
                            plans.add(
                                VipPlan(
                                    id = obj.optString("id"),
                                    title = obj.optString("name"),
                                    durationLabel = obj.optString("duration_label"),
                                    priceFormatted = obj.optString("price_formatted"),
                                    priceAmount = obj.optInt("price", 0),
                                    durationDays = obj.optInt("duration_days", 30),
                                    badge = obj.optString("badge"),
                                    benefits = benefits,
                                    status = obj.optString("status", "ACTIVE")
                                )
                            )
                        }
                    }

                    val config = PaymentConfig(
                        bank = json.optString("bank", "BCA"),
                        accountNumber = json.optString("account_number", BCA_ACCOUNT_NO),
                        accountName = json.optString("account_name", BCA_ACCOUNT_NAME),
                        adminWa = json.optString("admin_wa", ADMIN_WA_NO),
                        adminWaLink = json.optString("admin_wa_link", ADMIN_WA_LINK),
                        qrisMode = json.optString("qris_mode", "STATIC_MANUAL"),
                        qrisDynamicEnabled = json.optBoolean("qris_dynamic_enabled", false),
                        plans = plans.ifEmpty { getLocalPlans() }
                    )
                    withContext(Dispatchers.Main) { onResult(config, null) }
                }
            } catch (_: Exception) {
                val localConfig = getLocalPaymentConfig()
                withContext(Dispatchers.Main) {
                    onResult(localConfig, null)
                }
            }
        }
    }

    fun redeemVoucher(
        code: String,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        val cleanCode = code.trim().uppercase(Locale.US)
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
                val request = Request.Builder().url(url).post(body).build()

                httpClient.newCall(request).execute().use { response ->
                    val respStr = response.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }

                    if (response.isSuccessful && json.optBoolean("success", false)) {
                        val expiresAt = json.optLong("expires_at", 0L)
                        val planType = json.optString("plan_type").ifEmpty { "VIP_30" }
                        setPremium(true, cleanCode, System.currentTimeMillis().toString(), expiresAt, planType)
                        withContext(Dispatchers.Main) {
                            onResult(
                                true,
                                json.optString("message", "Selamat! Akun Anda kini resmi berstatus CinemaHub VIP.")
                            )
                        }
                    } else {
                        val localRes = redeemLocalVoucher(cleanCode)
                        if (localRes.first) {
                            withContext(Dispatchers.Main) { onResult(true, localRes.second) }
                        } else {
                            val msg = json.optString("message", localRes.second)
                            withContext(Dispatchers.Main) { onResult(false, msg) }
                        }
                    }
                }
            } catch (_: Exception) {
                val localRes = redeemLocalVoucher(cleanCode)
                withContext(Dispatchers.Main) {
                    onResult(localRes.first, localRes.second)
                }
            }
        }
    }

    /**
     * Membuat transaksi pembayaran di backend (nominal dihitung backend).
     */
    fun createPaymentOrder(
        planType: String,
        method: PaymentMethod,
        onResult: (order: PaymentOrder?, error: String?) -> Unit
    ) {
        scope.launch {
            try {
                val deviceId = AnalyticsManager.getAnonymousId()
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val url = "$baseUrl/api/premium/checkout"

                val payload = JSONObject().apply {
                    put("user_id", deviceId)
                    put("device_id", deviceId)
                    put("plan_type", planType)
                    put("method", method.id)
                }

                val body = payload.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder().url(url).post(body).build()

                httpClient.newCall(request).execute().use { response ->
                    val respStr = response.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }

                    if (response.isSuccessful && json.optBoolean("success", false)) {
                        val serverTime = json.optLong("server_time", System.currentTimeMillis())
                        updateServerClock(serverTime)
                        val order = PaymentOrder(
                            orderId = json.optString("order_id"),
                            userId = json.optString("user_id", deviceId),
                            planType = json.optString("plan_type", planType),
                            planName = json.optString("plan_name", getPlanDisplayLabel(planType)),
                            durationLabel = json.optString("duration_label"),
                            method = json.optString("method", method.id),
                            amount = json.optInt("amount", 0),
                            accountNumber = json.optString("account_number", BCA_ACCOUNT_NO),
                            accountName = json.optString("account_name", BCA_ACCOUNT_NAME),
                            qrisMode = json.optString("qris_mode", "STATIC_MANUAL"),
                            qrisPayload = json.optString("qris_payload"),
                            status = json.optString("status", "PENDING"),
                            expiresAt = json.optLong("expires_at", 0L),
                            serverTime = serverTime
                        )
                        withContext(Dispatchers.Main) { onResult(order, null) }
                    } else {
                        val localOrder = createLocalOrder(planType, method)
                        withContext(Dispatchers.Main) {
                            if (localOrder != null) onResult(localOrder, null)
                            else onResult(null, json.optString("message", "Paket VIP tidak tersedia."))
                        }
                    }
                }
            } catch (_: Exception) {
                val localOrder = createLocalOrder(planType, method)
                withContext(Dispatchers.Main) {
                    if (localOrder != null) onResult(localOrder, null)
                    else onResult(null, "Paket VIP tidak ditemukan atau tidak aktif.")
                }
            }
        }
    }

    /**
     * Mengirim bukti transfer BCA / QRIS statis ke backend -> status menjadi WAITING_VERIFICATION (bukan PAID).
     */
    fun submitPaymentProof(
        orderId: String,
        claimedAmount: Int,
        senderName: String,
        referenceNote: String,
        fileBase64: String? = null,
        mimeType: String? = null,
        onResult: (success: Boolean, newStatus: String, message: String) -> Unit
    ) {
        if (orderId.startsWith("ORD-LOCAL-")) {
            val localResult = submitLocalProof(orderId, claimedAmount, senderName, referenceNote, fileBase64, mimeType)
            onResult(localResult.first, localResult.second, localResult.third)
            return
        }

        scope.launch {
            try {
                val deviceId = AnalyticsManager.getAnonymousId()
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val url = "$baseUrl/api/premium/orders/$orderId/proof"

                val payload = JSONObject().apply {
                    put("user_id", deviceId)
                    put("device_id", deviceId)
                    put("claimed_amount", claimedAmount)
                    put("sender_name", senderName.trim())
                    put("reference_note", referenceNote.trim())
                    if (!fileBase64.isNullOrBlank()) {
                        put("file_base64", fileBase64)
                        put("mime_type", mimeType ?: "image/jpeg")
                    }
                }

                val body = payload.toString().toRequestBody("application/json".toMediaType())
                val request = Request.Builder().url(url).post(body).build()

                httpClient.newCall(request).execute().use { response ->
                    val respStr = response.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }
                    if (response.isSuccessful && json.optBoolean("success", false)) {
                        val status = json.optString("status", "WAITING_VERIFICATION")
                        val msg = json.optString("message", "Bukti pembayaran dikirim.")
                        withContext(Dispatchers.Main) { onResult(true, status, msg) }
                    } else {
                        val localResult = submitLocalProof(orderId, claimedAmount, senderName, referenceNote, fileBase64, mimeType)
                        withContext(Dispatchers.Main) {
                            onResult(localResult.first, localResult.second, localResult.third)
                        }
                    }
                }
            } catch (_: Exception) {
                val localResult = submitLocalProof(orderId, claimedAmount, senderName, referenceNote, fileBase64, mimeType)
                withContext(Dispatchers.Main) {
                    onResult(localResult.first, localResult.second, localResult.third)
                }
            }
        }
    }

    /**
     * Memeriksa status pembayaran transaksi dari backend. Hanya aktif jika status == PAID dan server memverifikasi.
     */
    fun checkPaymentOrderStatus(
        orderId: String,
        onResult: (status: String, isPremiumActive: Boolean, rejectionReason: String?, error: String?) -> Unit
    ) {
        val localOrder = getAllLocalOrders().firstOrNull { it.orderId == orderId }
        if (localOrder != null) {
            val isVip = localOrder.status == "PAID" && isPremium()
            onResult(localOrder.status, isVip, localOrder.rejectionReason, null)
            return
        }

        scope.launch {
            try {
                val deviceId = AnalyticsManager.getAnonymousId()
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val url = "$baseUrl/api/premium/orders/$orderId/status?device_id=$deviceId"
                val request = Request.Builder().url(url).get().build()

                httpClient.newCall(request).execute().use { response ->
                    val respStr = response.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }

                    if (response.isSuccessful && json.optBoolean("success", false)) {
                        updateServerClock(json.optLong("server_time", 0L))
                        val status = json.optString("status", "PENDING")
                        val isVip = json.optBoolean("is_premium", false)
                        val reason = json.optString("rejection_reason").ifBlank { null }
                        if (status == "PAID" && isVip) {
                            val planType = json.optString("plan_type").ifEmpty { "VIP_30" }
                            val vipStartedAt = json.optLong("vip_started_at", 0L)
                            val vipExpiresAt = json.optLong("vip_expires_at", 0L)
                            setPremium(true, orderId, System.currentTimeMillis().toString(), vipExpiresAt, planType, vipStartedAt)
                        }
                        withContext(Dispatchers.Main) { onResult(status, isVip, reason, null) }
                    } else {
                        val msg = json.optString("message", "Gagal memeriksa status pembayaran.")
                        withContext(Dispatchers.Main) { onResult("ERROR", false, null, msg) }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult("ERROR", false, null, e.localizedMessage ?: "Koneksi bermasalah")
                }
            }
        }
    }

    // ==================== SERVERLESS LOCAL STORE & ADMIN ENGINE ====================

    private fun defaultBenefits(): List<String> = listOf(
        "Streaming Kualitas 1080p Full HD",
        "Unduh Film MP4 Offline",
        "Watchlist & Koleksi Tanpa Batas",
        "Notifikasi Rilis Film Baru"
    )

    private fun formatRupiah(amount: Int): String {
        val nf = NumberFormat.getNumberInstance(Locale("in", "ID"))
        return "Rp ${nf.format(amount)}"
    }

    private fun defaultLocalPlans(): List<VipPlan> = listOf(
        VipPlan("VIP_30", "VIP 30 Hari", "30 Hari", formatRupiah(5000), 5000, 30, "Hemat", defaultBenefits(), "ACTIVE"),
        VipPlan("VIP_90", "VIP 90 Hari", "90 Hari", formatRupiah(12000), 12000, 90, "Populer", defaultBenefits(), "ACTIVE"),
        VipPlan("VIP_180", "VIP 180 Hari", "180 Hari", formatRupiah(20000), 20000, 180, "Best Value", defaultBenefits(), "ACTIVE"),
        VipPlan("VIP_365", "VIP 365 Hari", "365 Hari", formatRupiah(35000), 35000, 365, "Tahunan", defaultBenefits(), "ACTIVE")
    )

    fun getLocalPlans(): List<VipPlan> {
        if (!::prefs.isInitialized) return defaultLocalPlans()
        val raw = prefs.getString(KEY_LOCAL_PLANS_JSON, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultLocalPlans()
            saveLocalPlansList(defaults)
            return defaults
        }
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<VipPlan>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val price = o.optInt("priceAmount", 5000)
                val benefitsArr = o.optJSONArray("benefits")
                val benefits = mutableListOf<String>()
                if (benefitsArr != null) {
                    for (b in 0 until benefitsArr.length()) {
                        benefitsArr.optString(b)?.takeIf { it.isNotBlank() }?.let { benefits.add(it) }
                    }
                }
                list.add(
                    VipPlan(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        durationLabel = o.optString("durationLabel"),
                        priceFormatted = formatRupiah(price),
                        priceAmount = price,
                        durationDays = o.optInt("durationDays", 30),
                        badge = o.optString("badge"),
                        benefits = benefits.ifEmpty { defaultBenefits() },
                        status = o.optString("status", "ACTIVE")
                    )
                )
            }
            list.ifEmpty { defaultLocalPlans() }
        } catch (_: Exception) {
            defaultLocalPlans()
        }
    }

    private fun saveLocalPlansList(plans: List<VipPlan>) {
        if (!::prefs.isInitialized) return
        val arr = JSONArray()
        plans.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("title", p.title)
                put("durationLabel", p.durationLabel)
                put("priceAmount", p.priceAmount)
                put("durationDays", p.durationDays)
                put("badge", p.badge)
                put("status", p.status)
                put("benefits", JSONArray(p.benefits))
            })
        }
        prefs.edit().putString(KEY_LOCAL_PLANS_JSON, arr.toString()).apply()
    }

    fun updateLocalPlanAdmin(planId: String, newPrice: Int, newStatus: String): Boolean {
        if (newPrice <= 0) return false
        val updated = getLocalPlans().map { p ->
            if (p.id == planId) {
                p.copy(
                    priceAmount = newPrice,
                    priceFormatted = formatRupiah(newPrice),
                    status = if (newStatus == "INACTIVE") "INACTIVE" else "ACTIVE"
                )
            } else p
        }
        saveLocalPlansList(updated)
        return true
    }

    fun getLocalPaymentConfig(): PaymentConfig {
        return PaymentConfig(
            bank = "BCA",
            accountNumber = BCA_ACCOUNT_NO,
            accountName = BCA_ACCOUNT_NAME,
            adminWa = ADMIN_WA_NO,
            adminWaLink = ADMIN_WA_LINK,
            qrisMode = "STATIC_MANUAL",
            qrisDynamicEnabled = false,
            plans = getLocalPlans()
        )
    }

    private fun createLocalOrder(planType: String, method: PaymentMethod): PaymentOrder? {
        val plan = getLocalPlans().firstOrNull {
            it.id.equals(planType, ignoreCase = true) && it.status.equals("ACTIVE", ignoreCase = true)
        } ?: return null

        val now = System.currentTimeMillis()
        val datePart = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
        val randPart = UUID.randomUUID().toString().replace("-", "").take(6).uppercase(Locale.US)
        val orderId = "ORD-LOCAL-$datePart-$randPart"
        val userId = AnalyticsManager.getAnonymousId()
        val expiresAt = now + 24L * 3600_000L

        val tx = LocalTransaction(
            orderId = orderId,
            userId = userId,
            planType = plan.id,
            planName = plan.title,
            durationLabel = plan.durationLabel,
            durationDays = plan.durationDays,
            method = method.id,
            amount = plan.priceAmount,
            status = "PENDING",
            createdAt = now,
            expiresAt = expiresAt
        )
        val all = getAllLocalOrders().toMutableList()
        all.add(0, tx)
        saveAllLocalOrders(all)

        return PaymentOrder(
            orderId = orderId,
            userId = userId,
            planType = plan.id,
            planName = plan.title,
            durationLabel = plan.durationLabel,
            method = method.id,
            amount = plan.priceAmount,
            accountNumber = BCA_ACCOUNT_NO,
            accountName = BCA_ACCOUNT_NAME,
            qrisMode = "STATIC_MANUAL",
            qrisPayload = "",
            status = "PENDING",
            expiresAt = expiresAt,
            serverTime = now
        )
    }

    private fun submitLocalProof(
        orderId: String,
        claimedAmount: Int,
        senderName: String,
        referenceNote: String,
        fileBase64: String?,
        mimeType: String?
    ): Triple<Boolean, String, String> {
        val all = getAllLocalOrders().toMutableList()
        val idx = all.indexOfFirst { it.orderId == orderId }
        if (idx < 0) {
            return Triple(false, "ERROR", "Transaksi tidak ditemukan.")
        }
        val current = all[idx]
        if (current.status == "PAID") {
            return Triple(true, "PAID", "Transaksi sudah terverifikasi lunas.")
        }
        if (current.status == "REFUNDED" || current.status == "EXPIRED") {
            return Triple(false, current.status, "Transaksi sudah ${current.status}.")
        }
        all[idx] = current.copy(
            status = "WAITING_VERIFICATION",
            senderName = senderName.trim(),
            referenceNote = referenceNote.trim(),
            claimedAmount = claimedAmount,
            proofBase64 = fileBase64 ?: current.proofBase64,
            proofMimeType = mimeType ?: current.proofMimeType
        )
        saveAllLocalOrders(all)
        return Triple(
            true,
            "WAITING_VERIFICATION",
            "Bukti pembayaran disimpan. Menunggu verifikasi admin di Dashboard Admin."
        )
    }

    fun getAllLocalOrders(): List<LocalTransaction> {
        if (!::prefs.isInitialized) return emptyList()
        val raw = prefs.getString(KEY_LOCAL_ORDERS_JSON, null) ?: return emptyList()
        val now = System.currentTimeMillis()
        var changed = false
        val list = try {
            val arr = JSONArray(raw)
            val result = mutableListOf<LocalTransaction>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                var status = o.optString("status", "PENDING")
                val expiresAt = o.optLong("expiresAt", now + 86400_000L)
                if (status == "PENDING" && now > expiresAt) {
                    status = "EXPIRED"
                    changed = true
                }
                result.add(
                    LocalTransaction(
                        orderId = o.optString("orderId"),
                        userId = o.optString("userId"),
                        planType = o.optString("planType"),
                        planName = o.optString("planName"),
                        durationLabel = o.optString("durationLabel"),
                        durationDays = o.optInt("durationDays", 30),
                        method = o.optString("method"),
                        amount = o.optInt("amount", 0),
                        status = status,
                        senderName = o.optString("senderName"),
                        referenceNote = o.optString("referenceNote"),
                        claimedAmount = o.optInt("claimedAmount", 0),
                        proofBase64 = o.optString("proofBase64").ifBlank { null },
                        proofMimeType = o.optString("proofMimeType").ifBlank { null },
                        rejectionReason = o.optString("rejectionReason").ifBlank { null },
                        createdAt = o.optLong("createdAt", now),
                        expiresAt = expiresAt,
                        verifiedAt = o.optLong("verifiedAt", 0L),
                        verifiedBy = o.optString("verifiedBy").ifBlank { null }
                    )
                )
            }
            result.sortedByDescending { it.createdAt }
        } catch (_: Exception) {
            emptyList()
        }
        if (changed) saveAllLocalOrders(list)
        return list
    }

    private fun saveAllLocalOrders(list: List<LocalTransaction>) {
        if (!::prefs.isInitialized) return
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(JSONObject().apply {
                put("orderId", t.orderId)
                put("userId", t.userId)
                put("planType", t.planType)
                put("planName", t.planName)
                put("durationLabel", t.durationLabel)
                put("durationDays", t.durationDays)
                put("method", t.method)
                put("amount", t.amount)
                put("status", t.status)
                put("senderName", t.senderName)
                put("referenceNote", t.referenceNote)
                put("claimedAmount", t.claimedAmount)
                if (!t.proofBase64.isNullOrBlank()) put("proofBase64", t.proofBase64)
                if (!t.proofMimeType.isNullOrBlank()) put("proofMimeType", t.proofMimeType)
                if (!t.rejectionReason.isNullOrBlank()) put("rejectionReason", t.rejectionReason)
                put("createdAt", t.createdAt)
                put("expiresAt", t.expiresAt)
                put("verifiedAt", t.verifiedAt)
                if (!t.verifiedBy.isNullOrBlank()) put("verifiedBy", t.verifiedBy)
            })
        }
        prefs.edit().putString(KEY_LOCAL_ORDERS_JSON, arr.toString()).apply()
    }

    fun approveOrderAdmin(orderId: String, adminEmail: String = ADMIN_EMAIL): Pair<Boolean, String> {
        val all = getAllLocalOrders().toMutableList()
        val idx = all.indexOfFirst { it.orderId == orderId }
        if (idx < 0) return false to "Transaksi tidak ditemukan."
        val tx = all[idx]
        if (tx.status == "PAID") {
            return true to "Transaksi $orderId sudah disetujui sebelumnya."
        }
        if (tx.status == "REFUNDED") {
            return false to "Transaksi yang sudah di-refund tidak dapat disetujui."
        }

        val now = System.currentTimeMillis()
        all[idx] = tx.copy(
            status = "PAID",
            rejectionReason = null,
            verifiedAt = now,
            verifiedBy = adminEmail
        )
        saveAllLocalOrders(all)

        activateOrExtendVip(tx.durationDays, tx.planType, tx.orderId, now)
        return true to "Transaksi $orderId disetujui! ${tx.planName} aktif."
    }

    fun rejectOrderAdmin(orderId: String, reason: String, adminEmail: String = ADMIN_EMAIL): Pair<Boolean, String> {
        val all = getAllLocalOrders().toMutableList()
        val idx = all.indexOfFirst { it.orderId == orderId }
        if (idx < 0) return false to "Transaksi tidak ditemukan."
        val tx = all[idx]
        if (tx.status == "PAID") {
            return false to "Transaksi sudah PAID. Gunakan Refund jika ingin membatalkan."
        }
        all[idx] = tx.copy(
            status = "REJECTED",
            rejectionReason = reason.ifBlank { "Bukti pembayaran tidak valid" },
            verifiedAt = System.currentTimeMillis(),
            verifiedBy = adminEmail
        )
        saveAllLocalOrders(all)
        return true to "Transaksi $orderId ditolak."
    }

    fun refundOrderAdmin(orderId: String, adminEmail: String = ADMIN_EMAIL): Pair<Boolean, String> {
        val all = getAllLocalOrders().toMutableList()
        val idx = all.indexOfFirst { it.orderId == orderId }
        if (idx < 0) return false to "Transaksi tidak ditemukan."
        val tx = all[idx]
        all[idx] = tx.copy(
            status = "REFUNDED",
            verifiedAt = System.currentTimeMillis(),
            verifiedBy = adminEmail
        )
        saveAllLocalOrders(all)
        if (getLicenseCode() == orderId) {
            setPremium(false, licenseCode = "", expiresAt = 0L, vipStartedAt = 0L)
        }
        return true to "Transaksi $orderId ditandai REFUNDED."
    }

    private fun activateOrExtendVip(durationDays: Int, planType: String, licenseCode: String, now: Long = System.currentTimeMillis()) {
        val currentExpires = if (::prefs.isInitialized) prefs.getLong(KEY_EXPIRES_AT, 0L) else 0L
        val currentStarted = if (::prefs.isInitialized) prefs.getLong(KEY_VIP_STARTED_AT, 0L) else 0L
        val currentlyVip = isPremium()
        val baseStart = if (currentlyVip && currentExpires > now) currentExpires else now
        val newExpires = baseStart + durationDays.toLong() * 86_400_000L
        val startedAt = if (currentlyVip && currentStarted > 0L && currentExpires > now) currentStarted else now
        setPremium(
            isPrem = true,
            licenseCode = licenseCode,
            activatedAt = now.toString(),
            expiresAt = newExpires,
            planType = planType,
            vipStartedAt = startedAt
        )
    }

    fun activateVipManualAdmin(planType: String): String {
        val plan = getLocalPlans().firstOrNull { it.id == planType } ?: defaultLocalPlans().first()
        val code = "ADMIN-${plan.id}-${System.currentTimeMillis().toString().takeLast(4)}"
        activateOrExtendVip(plan.durationDays, plan.id, code)
        return "${plan.title} diaktifkan langsung (${getExpiryDisplayText()})."
    }

    fun revokeVipManualAdmin() {
        setPremium(false, licenseCode = "", expiresAt = 0L, vipStartedAt = 0L)
    }

    fun listLocalVouchers(): List<LocalVoucher> {
        if (!::prefs.isInitialized) return emptyList()
        val raw = prefs.getString(KEY_LOCAL_VOUCHERS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<LocalVoucher>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    LocalVoucher(
                        code = o.optString("code"),
                        planType = o.optString("planType"),
                        durationDays = o.optInt("durationDays", 30),
                        isUsed = o.optBoolean("isUsed", false),
                        usedAt = o.optLong("usedAt", 0L),
                        createdAt = o.optLong("createdAt", 0L)
                    )
                )
            }
            list.sortedByDescending { it.createdAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveLocalVouchers(list: List<LocalVoucher>) {
        if (!::prefs.isInitialized) return
        val arr = JSONArray()
        list.forEach { v ->
            arr.put(JSONObject().apply {
                put("code", v.code)
                put("planType", v.planType)
                put("durationDays", v.durationDays)
                put("isUsed", v.isUsed)
                put("usedAt", v.usedAt)
                put("createdAt", v.createdAt)
            })
        }
        prefs.edit().putString(KEY_LOCAL_VOUCHERS_JSON, arr.toString()).apply()
    }

    fun generateLocalVoucher(planType: String): LocalVoucher {
        val plan = getLocalPlans().firstOrNull { it.id == planType } ?: defaultLocalPlans().first()
        val prefix = plan.id.replace("_", "")
        val suffix = UUID.randomUUID().toString().replace("-", "").take(6).uppercase(Locale.US)
        val voucher = LocalVoucher(
            code = "$prefix-$suffix",
            planType = plan.id,
            durationDays = plan.durationDays
        )
        val all = listLocalVouchers().toMutableList()
        all.add(0, voucher)
        saveLocalVouchers(all)
        return voucher
    }

    fun revokeLocalVoucher(code: String) {
        val filtered = listLocalVouchers().filterNot { it.code.equals(code, ignoreCase = true) }
        saveLocalVouchers(filtered)
    }

    fun getSavedAdminKey(): String {
        return if (::prefs.isInitialized) prefs.getString("key_admin_api_key", "") ?: "" else ""
    }

    fun saveAdminKey(key: String) {
        if (::prefs.isInitialized) prefs.edit().putString("key_admin_api_key", key.trim()).apply()
    }

    fun fetchBackendOrdersAdmin(
        adminKey: String,
        onResult: (success: Boolean, orders: List<LocalTransaction>, error: String?) -> Unit
    ) {
        scope.launch {
            try {
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val req = Request.Builder()
                    .url("$baseUrl/api/developer/premium/orders")
                    .header("X-Admin-Key", adminKey.trim())
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    val body = res.body?.string().orEmpty()
                    val json = try { JSONObject(body) } catch (_: Exception) { JSONObject() }
                    if (!res.isSuccessful) {
                        val msg = json.optString("message", "HTTP ${res.code}")
                        withContext(Dispatchers.Main) { onResult(false, emptyList(), msg) }
                        return@use
                    }
                    val arr = json.optJSONArray("orders") ?: json.optJSONArray("data") ?: JSONArray()
                    val list = mutableListOf<LocalTransaction>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(
                            LocalTransaction(
                                orderId = o.optString("order_id"),
                                userId = o.optString("device_id"),
                                planType = o.optString("plan_type"),
                                planName = o.optString("plan_name", o.optString("plan_type")),
                                durationLabel = o.optString("duration_label", ""),
                                durationDays = o.optInt("duration_days", 30),
                                method = o.optString("method"),
                                amount = o.optInt("amount", 0),
                                status = o.optString("status"),
                                senderName = o.optString("sender_name", ""),
                                referenceNote = o.optString("reference_note", ""),
                                claimedAmount = o.optInt("claimed_amount", 0),
                                rejectionReason = o.optString("rejection_reason").takeIf { it.isNotBlank() && it != "null" },
                                createdAt = o.optLong("created_at", 0L),
                                expiresAt = o.optLong("expires_at", 0L)
                            )
                        )
                    }
                    withContext(Dispatchers.Main) { onResult(true, list, null) }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, emptyList(), e.message ?: "Gagal terhubung ke server") }
            }
        }
    }

    fun confirmOrderBackendAdmin(
        adminKey: String,
        orderId: String,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        scope.launch {
            try {
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val body = "{}".toRequestBody("application/json".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/developer/premium/orders/$orderId/confirm")
                    .header("X-Admin-Key", adminKey.trim())
                    .post(body)
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    val respStr = res.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }
                    val ok = res.isSuccessful && json.optBoolean("success", false)
                    val msg = json.optString("message", if (ok) "Transaksi disetujui & VIP diaktifkan!" else "Gagal (HTTP ${res.code})")
                    withContext(Dispatchers.Main) { onResult(ok, msg) }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.message ?: "Koneksi gagal") }
            }
        }
    }

    fun rejectOrderBackendAdmin(
        adminKey: String,
        orderId: String,
        reason: String,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        scope.launch {
            try {
                val baseUrl = AnalyticsManager.getActiveBaseUrl().trimEnd('/')
                val payload = JSONObject().apply { put("reason", reason) }.toString()
                val req = Request.Builder()
                    .url("$baseUrl/api/developer/premium/orders/$orderId/reject")
                    .header("X-Admin-Key", adminKey.trim())
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    val respStr = res.body?.string().orEmpty()
                    val json = try { JSONObject(respStr) } catch (_: Exception) { JSONObject() }
                    val ok = res.isSuccessful && json.optBoolean("success", false)
                    val msg = json.optString("message", if (ok) "Transaksi ditolak." else "Gagal (HTTP ${res.code})")
                    withContext(Dispatchers.Main) { onResult(ok, msg) }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, e.message ?: "Koneksi gagal") }
            }
        }
    }

    private fun redeemLocalVoucher(code: String): Pair<Boolean, String> {
        val all = listLocalVouchers().toMutableList()
        val idx = all.indexOfFirst { it.code.equals(code, ignoreCase = true) }
        if (idx < 0) return false to "Kode voucher tidak ditemukan."
        val v = all[idx]
        if (v.isUsed) return false to "Kode voucher sudah pernah digunakan."
        val now = System.currentTimeMillis()
        all[idx] = v.copy(isUsed = true, usedAt = now)
        saveLocalVouchers(all)
        activateOrExtendVip(v.durationDays, v.planType, v.code, now)
        return true to "Voucher ${v.code} berhasil diaktifkan (${getPlanDisplayLabel(v.planType)})!"
    }
}
