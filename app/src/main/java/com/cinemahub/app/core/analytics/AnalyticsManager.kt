package com.cinemahub.app.core.analytics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import com.cinemahub.app.BuildConfig
import com.cinemahub.app.core.updater.AppUpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Pengelola telemetri analitik pengguna yang aman, ramah privasi, dan mendukung deteksi real-time.
 *
 * Jaminan:
 * - Menggunakan Anonymous UUID v4 murni.
 * - Tanpa izin berbahaya (Kontak, SMS, Lokasi, Kamera).
 * - Multi-Endpoint Failover: Otomatis mencoba IP Wi-Fi (192.168.18.149), emulator (10.0.2.2), dan localhost (127.0.0.1).
 * - Real-time Heartbeat: Melaporkan status pengguna online setiap 30 detik saat aplikasi aktif atau sedang menonton film.
 */
object AnalyticsManager {

    private const val TAG = "AnalyticsManager"
    private const val PREFS_NAME = "cinemahub_anonymous_analytics"
    private const val KEY_ANONYMOUS_ID = "anonymous_install_id"
    private const val KEY_PENDING_EVENTS = "pending_events_queue"
    private const val KEY_WORKING_BASE_URL = "working_backend_base_url"
    private const val MAX_QUEUE_SIZE = 100

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var isInitialized = false

    private lateinit var prefs: SharedPreferences
    private lateinit var anonymousId: String
    private var appVersion: String = BuildConfig.VERSION_NAME
    private var appVersionCode: Int = BuildConfig.VERSION_CODE

    private var currentSessionId: String? = null
    private var sessionStartTime: Long = 0L
    private var currentActivityState: String = "Aplikasi Dibuka"
    private var heartbeatJob: Job? = null

    // Daftar kandidat URL backend untuk failover otomatis
    private val candidateUrls: List<String> by lazy {
        val list = mutableListOf<String>()
        val defaultFromConfig = BuildConfig.BACKEND_URL.trimEnd('/')
        list.add(defaultFromConfig)

        // IP Wi-Fi lokal dev
        if (!list.contains("http://192.168.18.154:3000")) {
            list.add("http://192.168.18.154:3000")
        }
        if (!list.contains("http://192.168.18.149:3000")) {
            list.add("http://192.168.18.149:3000")
        }
        // Emulator Android Studio
        if (!list.contains("http://10.0.2.2:3000")) {
            list.add("http://10.0.2.2:3000")
        }
        // Reverse port forward via adb
        if (!list.contains("http://127.0.0.1:3000")) {
            list.add("http://127.0.0.1:3000")
        }
        list
    }

    private var activeBaseUrl: String? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    fun init(context: Context) {
        if (isInitialized) return
        val appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // 1. Ambil atau buat Anonymous UUID v4 acak
        var id = prefs.getString(KEY_ANONYMOUS_ID, null)
        if (id.isNullOrBlank()) {
            id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_ANONYMOUS_ID, id).apply()
        }
        anonymousId = id

        // 2. Baca versi aplikasi langsung dari PackageInfo / BuildConfig
        val updateMgr = AppUpdateManager(appContext)
        val detectedVer = updateMgr.getLocalVersionName()
        appVersion = if (detectedVer.isNotBlank() && detectedVer != "1.0.0") detectedVer else BuildConfig.VERSION_NAME
        appVersionCode = BuildConfig.VERSION_CODE

        // 3. Baca URL kerja terakhir jika ada
        activeBaseUrl = prefs.getString(KEY_WORKING_BASE_URL, null) ?: candidateUrls.firstOrNull()

        isInitialized = true

        // 4. Catat event app_open dan mulai pengiriman segera
        trackAppOpen()
        startHeartbeatLoop()
    }

    /**
     * Catat saat aplikasi pertama kali dibuka
     */
    fun trackAppOpen() {
        if (!isInitialized) return
        currentActivityState = "Membuka Aplikasi"
        trackEvent(
            eventType = "app_open",
            screenName = "AppLaunch",
            metadata = mapOf("activity_state" to currentActivityState)
        )
    }

    /**
     * Catat awal sesi baru saat masuk foreground
     */
    fun startSession() {
        if (!isInitialized) return
        currentSessionId = UUID.randomUUID().toString()
        sessionStartTime = System.currentTimeMillis()

        trackEvent(
            eventType = "session_start",
            sessionId = currentSessionId,
            metadata = mapOf("activity_state" to currentActivityState)
        )
        startHeartbeatLoop()
    }

    /**
     * Catat akhir sesi saat aplikasi masuk background
     */
    fun endSession() {
        if (!isInitialized || currentSessionId == null) return
        val durationSec = ((System.currentTimeMillis() - sessionStartTime) / 1000).coerceAtLeast(0)

        trackEvent(
            eventType = "session_end",
            sessionId = currentSessionId,
            durationSec = durationSec,
            metadata = mapOf("activity_state" to "Aplikasi Ditutup")
        )

        currentSessionId = null
        sessionStartTime = 0L
        stopHeartbeatLoop()
        flushPendingEvents()
    }

    /**
     * Catat pergantian layar pengguna (Screen View)
     */
    fun trackScreen(screenName: String) {
        if (!isInitialized) return
        currentActivityState = "Navigasi: $screenName"
        trackEvent(
            eventType = "screen_view",
            screenName = screenName,
            sessionId = currentSessionId,
            metadata = mapOf("activity_state" to currentActivityState)
        )
    }

    /**
     * Catat event login pengguna (Google Sign-In atau Guest)
     */
    fun trackLogin(method: String) {
        if (!isInitialized) return
        currentActivityState = "Login via $method"
        trackEvent(
            eventType = "user_login",
            sessionId = currentSessionId,
            metadata = mapOf(
                "login_method" to method,
                "activity_state" to currentActivityState
            )
        )
    }

    /**
     * Catat saat pengguna menonton film di player
     */
    fun trackWatchMovie(movieTitle: String, tmdbId: String? = null) {
        if (!isInitialized) return
        currentActivityState = "Sedang Menonton: $movieTitle"
        trackEvent(
            eventType = "movie_play",
            screenName = "PlayerActivity",
            sessionId = currentSessionId,
            metadata = mapOf(
                "movie_title" to movieTitle,
                "tmdb_id" to (tmdbId ?: ""),
                "activity_state" to currentActivityState
            )
        )
    }

    /**
     * Kirim heartbeat berkala agar status user di dashboard tetap ONLINE (Active Now)
     */
    fun trackHeartbeat(stateDesc: String? = null) {
        if (!isInitialized) return
        if (!stateDesc.isNullOrBlank()) {
            currentActivityState = stateDesc
        }
        trackEvent(
            eventType = "heartbeat",
            sessionId = currentSessionId,
            metadata = mapOf("activity_state" to currentActivityState)
        )
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(30_000) // Heartbeat setiap 30 detik
                if (isInitialized && currentSessionId != null) {
                    trackHeartbeat()
                }
            }
        }
    }

    private fun stopHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    /**
     * Catat crash / uncaught exception tanpa mengumpulkan data pribadi
     */
    fun trackCrash(throwable: Throwable) {
        if (!isInitialized) return

        val exceptionType = throwable.javaClass.simpleName
        val message = (throwable.message ?: "No error message").take(500)
        val stackTrace = Log.getStackTraceString(throwable).take(4000)

        val errorObj = JSONObject().apply {
            put("exceptionType", exceptionType)
            put("message", message)
            put("stackTrace", stackTrace)
        }

        val event = JSONObject().apply {
            put("anonymousId", anonymousId)
            put("eventType", "crash")
            put("appVersion", appVersion)
            put("appVersionCode", appVersionCode)
            put("osVersion", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            put("timestamp", System.currentTimeMillis())
            put("sessionId", currentSessionId)
            put("errorDetails", errorObj)
            put("metadata", JSONObject().apply { put("activity_state", "Aplikasi Crash: $exceptionType") })
        }

        synchronized(this) {
            val queue = getStoredQueue()
            queue.put(event)
            saveStoredQueue(queue)
        }

        flushPendingEvents()
    }

    /**
     * Catat event analitik umum dan kirim segera
     */
    fun trackEvent(
        eventType: String,
        screenName: String? = null,
        sessionId: String? = null,
        durationSec: Long = 0L,
        metadata: Map<String, Any>? = null
    ) {
        if (!isInitialized) return

        scope.launch {
            try {
                val eventObj = JSONObject().apply {
                    put("anonymousId", anonymousId)
                    put("eventType", eventType)
                    put("appVersion", appVersion)
                    put("appVersionCode", appVersionCode)
                    put("osVersion", "Android ${Build.VERSION.RELEASE}")
                    put("timestamp", System.currentTimeMillis())
                    if (!screenName.isNullOrBlank()) put("screenName", screenName)
                    if (!sessionId.isNullOrBlank()) put("sessionId", sessionId)
                    if (durationSec > 0) put("durationSec", durationSec)
                    val metaObj = JSONObject()
                    metaObj.put("activity_state", currentActivityState)
                    metadata?.forEach { (k, v) -> metaObj.put(k, v) }
                    put("metadata", metaObj)
                }

                enqueueEvent(eventObj)
            } catch (e: Exception) {
                Log.w(TAG, "Gagal menyusun event: ${e.message}")
            }
        }
    }

    private fun enqueueEvent(event: JSONObject) {
        synchronized(this) {
            val queue = getStoredQueue()
            if (queue.length() >= MAX_QUEUE_SIZE) {
                val newQueue = JSONArray()
                for (i in 1 until queue.length()) {
                    newQueue.put(queue.get(i))
                }
                newQueue.put(event)
                saveStoredQueue(newQueue)
            } else {
                queue.put(event)
                saveStoredQueue(queue)
            }
        }

        flushPendingEvents()
    }

    fun flushPendingEvents() {
        if (!isInitialized) return

        scope.launch {
            val eventsToSend: JSONArray
            synchronized(this@AnalyticsManager) {
                val queue = getStoredQueue()
                if (queue.length() == 0) return@launch
                eventsToSend = queue
                saveStoredQueue(JSONArray())
            }

            val success = sendEventsWithFailover(eventsToSend)
            if (!success) {
                synchronized(this@AnalyticsManager) {
                    val currentQueue = getStoredQueue()
                    val merged = JSONArray()
                    for (i in 0 until eventsToSend.length()) {
                        merged.put(eventsToSend.get(i))
                    }
                    for (i in 0 until currentQueue.length()) {
                        if (merged.length() < MAX_QUEUE_SIZE) {
                            merged.put(currentQueue.get(i))
                        }
                    }
                    saveStoredQueue(merged)
                }
            }
        }
    }

    /**
     * Kirim data dengan failover otomatis ke kandidat URL backend
     */
    private fun sendEventsWithFailover(events: JSONArray): Boolean {
        val payload = JSONObject().apply {
            put("events", events)
        }.toString()

        val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())

        // 1. Coba aktifkan base URL yang sudah ada terlebih dahulu
        val currentWorking = activeBaseUrl
        if (!currentWorking.isNullOrBlank()) {
            if (trySendToUrl(currentWorking, body)) {
                return true
            }
        }

        // 2. Jika gagal, coba satu per satu kandidat URL (Wi-Fi IP, Emulator, Localhost)
        for (candidate in candidateUrls) {
            if (candidate == currentWorking) continue
            if (trySendToUrl(candidate, body)) {
                activeBaseUrl = candidate
                prefs.edit().putString(KEY_WORKING_BASE_URL, candidate).apply()
                Log.i(TAG, "Berhasil terhubung ke backend analytics di: $candidate")
                return true
            }
        }

        Log.d(TAG, "Semua kandidat backend offline. Event disimpan di antrean lokal.")
        return false
    }

    private fun trySendToUrl(baseUrl: String, body: okhttp3.RequestBody): Boolean {
        return try {
            val cleanUrl = baseUrl.trimEnd('/')
            val targetUrl = "$cleanUrl/api/analytics/events"

            val request = Request.Builder()
                .url(targetUrl)
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun getStoredQueue(): JSONArray {
        val jsonStr = prefs.getString(KEY_PENDING_EVENTS, null) ?: return JSONArray()
        return try {
            JSONArray(jsonStr)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveStoredQueue(queue: JSONArray) {
        prefs.edit().putString(KEY_PENDING_EVENTS, queue.toString()).apply()
    }

    fun getAnonymousId(): String = if (::anonymousId.isInitialized) anonymousId else "unknown"

    fun getActiveBaseUrl(): String {
        return activeBaseUrl ?: candidateUrls.firstOrNull() ?: BuildConfig.BACKEND_URL
    }

    fun setWorkingBaseUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        activeBaseUrl = clean
        if (::prefs.isInitialized) {
            prefs.edit().putString(KEY_WORKING_BASE_URL, clean).apply()
        }
        flushPendingEvents()
    }
}
