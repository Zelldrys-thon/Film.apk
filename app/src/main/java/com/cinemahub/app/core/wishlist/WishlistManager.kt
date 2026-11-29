package com.cinemahub.app.core.wishlist

import android.content.Context
import android.content.SharedPreferences
import com.cinemahub.app.data.model.Movie
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class WishlistManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        private const val PREF_NAME = "cinemahub_wishlist_prefs"
        private const val KEY_WISHLIST = "key_wishlist_movies"

        @Volatile
        private var instance: WishlistManager? = null

        fun getInstance(context: Context): WishlistManager {
            return instance ?: synchronized(this) {
                instance ?: WishlistManager(context.applicationContext).also { instance = it }
            }
        }
    }

    @Synchronized
    fun getWishlist(): List<Movie> {
        val json = prefs.getString(KEY_WISHLIST, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<Movie>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun isWishlisted(movieId: String): Boolean {
        return getWishlist().any { it.id == movieId }
    }

    enum class ToggleResult {
        ADDED,
        REMOVED,
        LIMIT_REACHED
    }

    @Synchronized
    fun toggleWishlistWithStatus(movie: Movie): ToggleResult {
        val currentList = getWishlist().toMutableList()
        val index = currentList.indexOfFirst { it.id == movie.id }

        if (index >= 0) {
            currentList.removeAt(index)
            val json = gson.toJson(currentList)
            prefs.edit().putString(KEY_WISHLIST, json).apply()
            return ToggleResult.REMOVED
        } else {
            val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium()
            if (!isPrem && currentList.size >= com.cinemahub.app.core.premium.PremiumManager.FREE_WATCHLIST_LIMIT) {
                return ToggleResult.LIMIT_REACHED
            }
            currentList.add(0, movie)
            val json = gson.toJson(currentList)
            prefs.edit().putString(KEY_WISHLIST, json).apply()
            return ToggleResult.ADDED
        }
    }

    @Synchronized
    fun toggleWishlist(movie: Movie): Boolean {
        return toggleWishlistWithStatus(movie) == ToggleResult.ADDED
    }

    @Synchronized
    fun removeFromWishlist(movieId: String) {
        val currentList = getWishlist().toMutableList()
        val changed = currentList.removeAll { it.id == movieId }
        if (changed) {
            val json = gson.toJson(currentList)
            prefs.edit().putString(KEY_WISHLIST, json).apply()
        }
    }
}
