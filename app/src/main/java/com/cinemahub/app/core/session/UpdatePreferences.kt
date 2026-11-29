package com.cinemahub.app.core.session

import android.content.Context
import android.content.SharedPreferences
import com.cinemahub.app.BuildConfig

class UpdatePreferences(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("film_update_prefs", Context.MODE_PRIVATE)

    fun getGitHubRepo(): String {
        return prefs.getString(KEY_GITHUB_REPO, BuildConfig.GITHUB_REPO) ?: BuildConfig.GITHUB_REPO
    }

    fun setGitHubRepo(repo: String) {
        prefs.edit().putString(KEY_GITHUB_REPO, repo.trim()).apply()
    }

    fun getGitHubToken(): String {
        val savedToken = prefs.getString(KEY_GITHUB_TOKEN, "") ?: ""
        return savedToken.ifBlank { BuildConfig.GITHUB_PAT }
    }

    fun setGitHubToken(token: String) {
        prefs.edit().putString(KEY_GITHUB_TOKEN, token.trim()).apply()
    }

    fun getLastUpdateCheckTimestamp(): Long {
        return prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
    }

    fun setLastUpdateCheckTimestamp(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_CHECK_TIME, timestamp).apply()
    }

    fun getPostponedVersion(): String {
        return prefs.getString(KEY_POSTPONED_VERSION, "") ?: ""
    }

    fun setPostponedVersion(version: String) {
        prefs.edit().putString(KEY_POSTPONED_VERSION, version.trim()).apply()
    }

    companion object {
        private const val KEY_GITHUB_REPO = "key_github_repo"
        private const val KEY_GITHUB_TOKEN = "key_github_token"
        private const val KEY_LAST_CHECK_TIME = "key_last_check_time"
        private const val KEY_POSTPONED_VERSION = "key_postponed_version"
    }
}
