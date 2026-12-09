package com.cinemahub.app.core.wishlist

import android.content.Context
import android.content.SharedPreferences
import com.cinemahub.app.core.auth.UserManager
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.data.model.Movie
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Pengelola Koleksi Pribadi Pengguna (My List, Favorites, Watch Later, Recently Watched)
 * yang terisolasi per akun pengguna sehingga data tidak tertukar antar pengguna.
 */
class WishlistManager(context: Context) {

    enum class CollectionCategory(val keySuffix: String, val label: String) {
        MY_LIST("my_list", "My List"),
        FAVORITES("favorites", "Favorites"),
        WATCH_LATER("watch_later", "Watch Later"),
        RECENTLY_WATCHED("recently_watched", "Recently Watched")
    }

    enum class ToggleResult {
        ADDED,
        REMOVED,
        LIMIT_REACHED
    }

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        private const val PREF_NAME = "cinemahub_wishlist_prefs"
        private const val LEGACY_KEY_WISHLIST = "key_wishlist_movies"

        @Volatile
        private var instance: WishlistManager? = null

        fun getInstance(context: Context): WishlistManager {
            return instance ?: synchronized(this) {
                instance ?: WishlistManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private fun currentUserScope(): String {
        val uid = try {
            UserManager.getInstance(appContext).getUser()?.id?.trim()
        } catch (_: Exception) {
            null
        }
        return if (!uid.isNullOrBlank()) uid else "guest"
    }

    private fun storageKey(category: CollectionCategory): String {
        return "collection_${currentUserScope()}_${category.keySuffix}"
    }

    @Synchronized
    fun getCollection(category: CollectionCategory): List<Movie> {
        val key = storageKey(category)
        var json = prefs.getString(key, null)

        // Migrasi halus dari key lama untuk My List
        if (json == null && category == CollectionCategory.MY_LIST) {
            val legacy = prefs.getString(LEGACY_KEY_WISHLIST, null)
            if (!legacy.isNullOrBlank()) {
                prefs.edit().putString(key, legacy).apply()
                json = legacy
            }
        }

        if (json.isNullOrBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<Movie>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun isInCollection(movieId: String, category: CollectionCategory): Boolean {
        return getCollection(category).any { it.id == movieId }
    }

    @Synchronized
    fun addToCollection(movie: Movie, category: CollectionCategory) {
        val list = getCollection(category).toMutableList()
        list.removeAll { it.id == movie.id }
        list.add(0, movie)
        val maxRecent = if (category == CollectionCategory.RECENTLY_WATCHED) 30 else Int.MAX_VALUE
        val trimmed = if (list.size > maxRecent) list.take(maxRecent) else list
        prefs.edit().putString(storageKey(category), gson.toJson(trimmed)).apply()
    }

    @Synchronized
    fun toggleCollection(movie: Movie, category: CollectionCategory): ToggleResult {
        val currentList = getCollection(category).toMutableList()
        val index = currentList.indexOfFirst { it.id == movie.id }

        if (index >= 0) {
            currentList.removeAt(index)
            prefs.edit().putString(storageKey(category), gson.toJson(currentList)).apply()
            return ToggleResult.REMOVED
        } else {
            val isPrem = PremiumManager.isPremium(appContext)
            if (category == CollectionCategory.MY_LIST &&
                !isPrem &&
                currentList.size >= PremiumManager.FREE_WATCHLIST_LIMIT
            ) {
                return ToggleResult.LIMIT_REACHED
            }
            currentList.add(0, movie)
            prefs.edit().putString(storageKey(category), gson.toJson(currentList)).apply()
            return ToggleResult.ADDED
        }
    }

    @Synchronized
    fun removeFromCollection(movieId: String, category: CollectionCategory) {
        val currentList = getCollection(category).toMutableList()
        if (currentList.removeAll { it.id == movieId }) {
            prefs.edit().putString(storageKey(category), gson.toJson(currentList)).apply()
        }
    }

    // Backwards-compatible Wishlist helpers (My List)
    @Synchronized
    fun getWishlist(): List<Movie> = getCollection(CollectionCategory.MY_LIST)

    @Synchronized
    fun isWishlisted(movieId: String): Boolean = isInCollection(movieId, CollectionCategory.MY_LIST)

    @Synchronized
    fun toggleWishlistWithStatus(movie: Movie): ToggleResult =
        toggleCollection(movie, CollectionCategory.MY_LIST)

    @Synchronized
    fun toggleWishlist(movie: Movie): Boolean =
        toggleWishlistWithStatus(movie) == ToggleResult.ADDED

    @Synchronized
    fun removeFromWishlist(movieId: String) =
        removeFromCollection(movieId, CollectionCategory.MY_LIST)
}
