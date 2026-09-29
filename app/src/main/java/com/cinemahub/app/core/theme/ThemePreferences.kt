package com.cinemahub.app.core.theme

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

data class AppThemeOption(
    val id: String,
    val name: String,
    val colorHex: String,
    val colorInt: Int
)

class ThemePreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREF_NAME = "cinemahub_theme_prefs"
        private const val KEY_THEME_ID = "key_theme_id"

        val THEMES = listOf(
            AppThemeOption("red", "Cinematic Red (Default)", "#E50914", Color.parseColor("#E50914")),
            AppThemeOption("cyan", "Neon Cyan", "#00E5FF", Color.parseColor("#00E5FF")),
            AppThemeOption("green", "Emerald Green", "#00E676", Color.parseColor("#00E676")),
            AppThemeOption("purple", "Cyberpunk Purple", "#D500F9", Color.parseColor("#D500F9")),
            AppThemeOption("gold", "Golden Luxury", "#FFD700", Color.parseColor("#FFD700"))
        )
    }

    fun getSelectedTheme(): AppThemeOption {
        val id = prefs.getString(KEY_THEME_ID, "red") ?: "red"
        return THEMES.find { it.id == id } ?: THEMES.first()
    }

    fun setSelectedTheme(id: String) {
        prefs.edit().putString(KEY_THEME_ID, id).apply()
    }
}
