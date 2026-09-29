package com.cinemahub.app.core.auth

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

data class GoogleUserProfile(
    val id: String,
    val displayName: String,
    val email: String,
    val photoUrl: String? = null,
    val isGoogleAccount: Boolean = true
)

class UserManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        private const val PREF_NAME = "cinemahub_user_prefs"
        private const val KEY_USER_PROFILE = "key_user_profile"

        @Volatile
        private var instance: UserManager? = null

        fun getInstance(context: Context): UserManager {
            return instance ?: synchronized(this) {
                instance ?: UserManager(context.applicationContext).also { instance = it }
            }
        }
    }

    fun saveUser(profile: GoogleUserProfile) {
        val json = gson.toJson(profile)
        prefs.edit().putString(KEY_USER_PROFILE, json).apply()
    }

    fun getUser(): GoogleUserProfile? {
        val json = prefs.getString(KEY_USER_PROFILE, null) ?: return null
        return try {
            gson.fromJson(json, GoogleUserProfile::class.java)
        } catch (_: Exception) {
            null
        }
    }

    fun isLoggedIn(): Boolean {
        return getUser() != null
    }

    fun logout() {
        prefs.edit().remove(KEY_USER_PROFILE).apply()
    }

    /**
     * Profil tamu / default jika pengguna belum menghubungkan akun Google
     */
    fun createGuestUser(): GoogleUserProfile {
        val guest = GoogleUserProfile(
            id = "guest_${System.currentTimeMillis() % 10000}",
            displayName = "Penggemar Bioskop",
            email = "tamu@cinemahub.local",
            photoUrl = null,
            isGoogleAccount = false
        )
        saveUser(guest)
        return guest
    }
}
