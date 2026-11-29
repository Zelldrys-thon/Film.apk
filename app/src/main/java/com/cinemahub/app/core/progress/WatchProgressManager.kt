package com.cinemahub.app.core.progress

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class WatchProgress(
    val movieId: String,
    val title: String,
    val posterUrl: String,
    val backdropUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastWatchedTimestamp: Long = System.currentTimeMillis()
) {
    val progressPercent: Int
        get() = if (durationMs > 0) ((positionMs * 100) / durationMs).toInt().coerceIn(1, 100) else 0

    val remainingMinutes: Long
        get() = if (durationMs > positionMs) ((durationMs - positionMs) / 60000).coerceAtLeast(1) else 0
}

object WatchProgressManager {

    private const val PREFS_NAME = "cinemahub_watch_progress_prefs"
    private const val KEY_PROGRESS_LIST = "key_watch_progress_list"

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun saveProgress(
        context: Context,
        movieId: String,
        title: String,
        posterUrl: String,
        backdropUrl: String,
        positionMs: Long,
        durationMs: Long
    ) {
        if (movieId.isBlank() || positionMs < 2000) return

        val currentList = getAllProgress(context).toMutableList()
        // Hapus item lama jika ada
        currentList.removeAll { it.movieId == movieId }

        val percent = if (durationMs > 0) (positionMs * 100 / durationMs).toInt() else 0
        // Jika film sudah selesai (>= 92%), tidak perlu dimasukkan ke daftar lanjut menonton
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
            lastWatchedTimestamp = System.currentTimeMillis()
        )

        currentList.add(0, newProgress)
        // Batasi 20 item untuk pengguna gratis, tanpa batas (unlimited) untuk member Premium
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(context)
        val limit = if (isPrem) Int.MAX_VALUE else com.cinemahub.app.core.premium.PremiumManager.FREE_CONTINUE_WATCHING_LIMIT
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
        val jsonStr = getPrefs(context).getString(KEY_PROGRESS_LIST, null) ?: return emptyList()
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
                        lastWatchedTimestamp = obj.optLong("timestamp", System.currentTimeMillis())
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
            }
            jsonArray.put(obj)
        }
        getPrefs(context).edit().putString(KEY_PROGRESS_LIST, jsonArray.toString()).apply()
    }
}
