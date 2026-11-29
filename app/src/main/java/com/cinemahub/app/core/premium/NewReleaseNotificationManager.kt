package com.cinemahub.app.core.premium

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.cinemahub.app.R
import com.cinemahub.app.ui.detail.MovieDetailActivity

/**
 * Manajer notifikasi khusus untuk member Premium CinemaHub
 * saat ada rilis film baru atau episode terupdate.
 */
object NewReleaseNotificationManager {

    const val CHANNEL_ID = "channel_cinemahub_new_releases"
    private const val CHANNEL_NAME = "Rilis Film & Episode Baru"
    private const val NOTIFICATION_ID_BASE = 5000

    fun initChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifikasi rilis film dan episode terbaru khusus member Premium CinemaHub"
                enableLights(true)
                lightColor = 0xFF3B82F6.toInt()
                enableVibration(true)
            }
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    /**
     * Tampilkan notifikasi film baru jika pengguna adalah Premium dan mengaktifkan notifikasi
     */
    fun showNewReleaseNotification(
        context: Context,
        movieId: String,
        movieTitle: String,
        releaseMessage: String
    ) {
        // Hanya dikirim jika pengguna berstatus Premium dan mengizinkan notifikasi
        if (!PremiumManager.isPremium(context) || !PremiumManager.isNotificationEnabled()) {
            return
        }

        val intent = Intent(context, MovieDetailActivity::class.java).apply {
            putExtra(MovieDetailActivity.EXTRA_MOVIE_ID, movieId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            movieId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_movie)
            .setContentTitle("🎬 Rilis Baru: $movieTitle")
            .setContentText(releaseMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(releaseMessage))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        try {
            val notificationManager = NotificationManagerCompat.from(context)
            if (notificationManager.areNotificationsEnabled()) {
                val notifId = NOTIFICATION_ID_BASE + (movieId.hashCode() % 1000)
                notificationManager.notify(notifId, builder.build())
            }
        } catch (_: SecurityException) {
            // Izin notifikasi Android 13 belum diberikan
        }
    }
}
