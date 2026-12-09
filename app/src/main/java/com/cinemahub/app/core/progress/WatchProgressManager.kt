package com.cinemahub.app.core.progress

import android.content.Context
import android.content.SharedPreferences
import com.cinemahub.app.core.auth.UserManager
import com.cinemahub.app.core.premium.PremiumManager
import org.json.JSONArray
import org.json.JSONObject

data class WatchProgress(
    val movieId: String,
    val title: String,
    val posterUrl: String,
    val backdropUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastWatchedTimestamp: Long = System.currentTimeMillis(),
    val detailPath: String = "",
    val season: Int = 0,
    val episode: Int = 0
) {
    val progressPercent: Int
        get() = if (durationMs > 0) ((positionMs * 100) / durationMs).toInt().coerceIn(1, 100) else 0

    val remainingMinutes: Long
        get() = if (durationMs > positionMs) ((durationMs - positionMs) / 60000).coerceAtLeast(1) else 0
}

/**
 * Smart Continue Watching Manager yang terisolasi per akun pengguna.
 */
object WatchProgressManager {

    private const val PREFS_NAME = "cinemahub_watch_progress_prefs"
    private const val LEGACY_KEY_PROGRESS_LIST = "key_watch_progress_list"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun storageKey(context: Context): String {
        val uid = try {
            UserManager.getInstance(context.applicationContext).getUser()?.id?.trim()
        } catch (_: Exception) {
            null
        }
        val scope = if (!uid.isNullOrBlank()) uid else "guest"
        return "watch_progress_$scope"
    }

    @Synchronized
    fun saveProgress(
        context: Context,
        movieId: String,
        title: String,
        posterUrl: String,
        backdropUrl: String,
        positionMs: Long,
        durationMs: Long,
        detailPath: String = "",
        season: Int = 0,
        episode: Int = 0
    ) {
        if (movieId.isBlank() || positionMs < 2000) return

        val currentList = getAllProgress(context).toMutableList()
        currentList.removeAll { it.movieId == movieId }

        val percent = if (durationMs > 0) (positionMs * 100 / durationMs).toInt() else 0
        if (percent >= 92) {
            saveAll(context, currentList)
            return
        }

        val newProgress = WatchProgress(
            movieId = movieId,
            title = title,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            positionMs = positionMs,
            durationMs = durationMs,
            lastWatchedTimestamp = System.currentTimeMillis(),
            detailPath = detailPath,
            season = season,
            episode = episode
        )

        currentList.add(0, newProgress)
        val isPrem = PremiumManager.isPremium(context)
        val limit = if (isPrem) Int.MAX_VALUE else PremiumManager.FREE_CONTINUE_WATCHING_LIMIT
        val trimmed = if (currentList.size > limit) currentList.take(limit) else currentList
        saveAll(context, trimmed)
    }

    @Synchronized
    fun removeProgress(context: Context, movieId: String) {
        val currentList = getAllProgress(context).toMutableList()
        val changed = currentList.removeAll { it.movieId == movieId }
        if (changed) {
            saveAll(context, currentList)
        }
    }

    @Synchronized
    fun getProgress(context: Context, movieId: String): WatchProgress? {
        return getAllProgress(context).find { it.movieId == movieId }
    }

    @Synchronized
    fun getAllProgress(context: Context): List<WatchProgress> {
        val prefs = getPrefs(context)
        val key = storageKey(context)
        var jsonStr = prefs.getString(key, null)

        // Migrasi halus dari key lama
        if (jsonStr == null) {
            val legacy = prefs.getString(LEGACY_KEY_PROGRESS_LIST, null)
            if (!legacy.isNullOrBlank()) {
                prefs.edit().putString(key, legacy).apply()
                jsonStr = legacy
            }
        }

        if (jsonStr.isNullOrBlank()) return emptyList()
        val list = mutableListOf<WatchProgress>()
        try {
            val jsonArray = JSONArray(jsonStr)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                list.add(
                    WatchProgress(
                        movieId = obj.getString("movieId"),
                        title = obj.getString("title"),
                        posterUrl = obj.optString("posterUrl", ""),
                        backdropUrl = obj.optString("backdropUrl", ""),
                        positionMs = obj.getLong("positionMs"),
                        durationMs = obj.getLong("durationMs"),
                        lastWatchedTimestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        detailPath = obj.optString("detailPath", ""),
                        season = obj.optInt("season", 0),
                        episode = obj.optInt("episode", 0)
                    )
                )
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return list.sortedByDescending { it.lastWatchedTimestamp }
    }

    private fun saveAll(context: Context, list: List<WatchProgress>) {
        val jsonArray = JSONArray()
        for (item in list) {
            val obj = JSONObject().apply {
                put("movieId", item.movieId)
                put("title", item.title)
                put("posterUrl", item.posterUrl)
                put("backdropUrl", item.backdropUrl)
                put("positionMs", item.positionMs)
                put("durationMs", item.durationMs)
                put("timestamp", item.lastWatchedTimestamp)
                put("detailPath", item.detailPath)
                put("season", item.season)
                put("episode", item.episode)
            }
            jsonArray.put(obj)
        }
        getPrefs(context).edit().putString(storageKey(context), jsonArray.toString()).apply()
    }
}
