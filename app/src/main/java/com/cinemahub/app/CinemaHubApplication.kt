package com.cinemahub.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.core.analytics.CrashReporter

class CinemaHubApplication : Application(), ImageLoaderFactory {

    private var activeActivityCount = 0

    override fun onCreate() {
        super.onCreate()

        // 1. Inisialisasi Analytics Manager, Crash Reporter, dan Sistem Premium
        AnalyticsManager.init(this)
        CrashReporter.init()
        com.cinemahub.app.core.premium.PremiumManager.init(this)
        com.cinemahub.app.core.premium.NewReleaseNotificationManager.initChannel(this)

        // 2. Daftarkan callback daur hidup Activity untuk pelacakan otomatis sesi dan layar
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityStarted(activity: Activity) {
                if (activeActivityCount == 0) {
                    AnalyticsManager.startSession()
                }
                activeActivityCount++
            }

            override fun onActivityResumed(activity: Activity) {
                val screenName = activity.javaClass.simpleName
                AnalyticsManager.trackScreen(screenName)
            }

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                activeActivityCount = (activeActivityCount - 1).coerceAtLeast(0)
                if (activeActivityCount == 0) {
                    AnalyticsManager.endSession()
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /**
     * Konfigurasi Coil ImageLoader global dengan memory & disk cache agresif
     * agar poster & backdrop film tampil tajam dan lancar tanpa lag saat scrolling.
     */
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("cinema_image_cache"))
                    .maxSizeBytes(100L * 1024L * 1024L) // 100 MB disk cache
                    .build()
            }
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .respectCacheHeaders(false)
            .crossfade(220)
            .build()
    }
}
