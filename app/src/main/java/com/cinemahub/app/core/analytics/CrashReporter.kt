package com.cinemahub.app.core.analytics

import android.util.Log

/**
 * Perekam crash/uncaught exceptions anonim yang aman tanpa membocorkan data sensitif.
 */
object CrashReporter {

    private const val TAG = "CrashReporter"
    private var originalHandler: Thread.UncaughtExceptionHandler? = null
    private var isInstalled = false

    fun init() {
        if (isInstalled) return
        originalHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                Log.e(TAG, "Uncaught exception terdeteksi di thread [${thread.name}]: ${throwable.message}")
                AnalyticsManager.trackCrash(throwable)
            } catch (e: Exception) {
                Log.e(TAG, "Gagal mencatat uncaught exception: ${e.message}")
            } finally {
                // Teruskan ke default handler Android bawaan agar perilaku OS tetap berjalan normal
                originalHandler?.uncaughtException(thread, throwable)
            }
        }

        isInstalled = true
    }
}
