package com.cinemahub.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.cinemahub.app.R
import com.cinemahub.app.core.session.UpdatePreferences
import com.cinemahub.app.core.updater.AppUpdateManager
import com.cinemahub.app.core.updater.UpdateCheckResult
import com.cinemahub.app.core.updater.UpdatePromptDialog
import com.cinemahub.app.databinding.ActivityMainBinding
import com.cinemahub.app.ui.home.HomeFragment
import com.cinemahub.app.ui.profile.ProfileFragment
import com.cinemahub.app.ui.trending.TrendingFragment
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val homeFragment = HomeFragment()
    private val trendingFragment = TrendingFragment()
    private val profileFragment = ProfileFragment()
    private var activeFragment: Fragment = homeFragment

    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(this) }
    val updatePreferences: UpdatePreferences by lazy { UpdatePreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupNavigation(savedInstanceState)
        if (savedInstanceState == null) {
            checkSilentUpdate()
        }
    }

    private fun setupNavigation(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.navHostContainer, profileFragment, "PROFILE")
                .hide(profileFragment)
                .add(R.id.navHostContainer, trendingFragment, "TRENDING")
                .hide(trendingFragment)
                .add(R.id.navHostContainer, homeFragment, "HOME")
                .commit()
        }

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> {
                    switchFragment(homeFragment)
                    true
                }
                R.id.nav_trending -> {
                    switchFragment(trendingFragment)
                    true
                }
                R.id.nav_profile -> {
                    switchFragment(profileFragment)
                    true
                }
                else -> false
            }
        }
    }

    private fun switchFragment(targetFragment: Fragment) {
        if (activeFragment != targetFragment) {
            supportFragmentManager.beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .hide(activeFragment)
                .show(targetFragment)
                .commit()
            activeFragment = targetFragment
            com.cinemahub.app.core.analytics.AnalyticsManager.trackScreen(targetFragment.javaClass.simpleName)
        }
    }

    private fun checkSilentUpdate() {
        val repo = updatePreferences.getGitHubRepo()
        val token = updatePreferences.getGitHubToken()

        lifecycleScope.launch {
            val result = appUpdateManager.checkForUpdates(repo = repo, token = token)
            updatePreferences.setLastUpdateCheckTimestamp(System.currentTimeMillis())

            if (result is UpdateCheckResult.UpdateAvailable) {
                val postponedVersion = updatePreferences.getPostponedVersion()
                if (postponedVersion == result.info.newVersion) {
                    return@launch // Jangan paksa pengguna yang sudah memilih Nanti Saja pada versi ini
                }

                if (!isFinishing && !isDestroyed) {
                    UpdatePromptDialog.show(
                        activity = this@MainActivity,
                        updateInfo = result.info,
                        token = token,
                        updateManager = appUpdateManager,
                        coroutineScope = lifecycleScope
                    )
                }
            }
        }
    }
}
