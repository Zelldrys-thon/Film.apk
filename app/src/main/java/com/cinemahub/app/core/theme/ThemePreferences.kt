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
            AppThemeOption("navy", "Cinematic Navy (Default)", "#38BDF8", Color.parseColor("#38BDF8")),
            AppThemeOption("cyan", "Deep Ocean", "#00E5FF", Color.parseColor("#00E5FF")),
            AppThemeOption("red", "Classic Cinema Red", "#E50914", Color.parseColor("#E50914")),
            AppThemeOption("purple", "Mysterious Indigo", "#818CF8", Color.parseColor("#818CF8")),
            AppThemeOption("gold", "Golden Noir", "#FFD700", Color.parseColor("#FFD700"))
        )
    }

    fun getSelectedTheme(): AppThemeOption {
        val id = prefs.getString(KEY_THEME_ID, "navy") ?: "navy"
        return THEMES.find { it.id == id } ?: THEMES.first()
    }

    fun setSelectedTheme(id: String) {
        prefs.edit().putString(KEY_THEME_ID, id).apply()
    }
}
