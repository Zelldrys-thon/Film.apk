package com.cinemahub.app.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.cinemahub.app.R
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.core.player.PlaybackSessionManager
import com.cinemahub.app.core.session.UpdatePreferences
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.core.updater.AppUpdateManager
import com.cinemahub.app.core.updater.UpdateCheckResult
import com.cinemahub.app.core.updater.UpdatePromptDialog
import com.cinemahub.app.databinding.ActivityMainBinding
import com.cinemahub.app.ui.home.HomeFragment
import com.cinemahub.app.ui.posterlive.PosterLiveFragment
import com.cinemahub.app.ui.profile.ProfileFragment
import com.cinemahub.app.ui.trending.TrendingFragment
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var homeFragment: HomeFragment
    private lateinit var trendingFragment: TrendingFragment
    private lateinit var posterLiveFragment: PosterLiveFragment
    private lateinit var profileFragment: ProfileFragment
    private lateinit var activeFragment: Fragment
    private var activeTabIndex: Int = 0

    companion object {
        private const val TAG_HOME = "HOME"
        private const val TAG_TRENDING = "TRENDING"
        private const val TAG_POSTER_LIVE = "POSTER_LIVE"
        private const val TAG_PROFILE = "PROFILE"
        private const val KEY_ACTIVE_TAB = "active_tab_index"
    }

    val appUpdateManager: AppUpdateManager by lazy { AppUpdateManager(this) }
    val updatePreferences: UpdatePreferences by lazy { UpdatePreferences(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupNavigation(savedInstanceState)
        setupMiniPlayer()

        if (savedInstanceState == null) {
            checkSilentUpdate()
        }
    }

    override fun onResume() {
        super.onResume()
        syncMiniPlayerState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_ACTIVE_TAB, activeTabIndex)
    }

    private fun setupNavigation(savedInstanceState: Bundle?) {
        val fm = supportFragmentManager
        if (savedInstanceState == null) {
            homeFragment = HomeFragment()
            trendingFragment = TrendingFragment()
            posterLiveFragment = PosterLiveFragment()
            profileFragment = ProfileFragment()
            activeTabIndex = 0
            activeFragment = homeFragment

            fm.beginTransaction()
                .add(R.id.navHostContainer, profileFragment, TAG_PROFILE)
                .hide(profileFragment)
                .add(R.id.navHostContainer, posterLiveFragment, TAG_POSTER_LIVE)
                .hide(posterLiveFragment)
                .add(R.id.navHostContainer, trendingFragment, TAG_TRENDING)
                .hide(trendingFragment)
                .add(R.id.navHostContainer, homeFragment, TAG_HOME)
                .commitNowAllowingStateLoss()
        } else {
            homeFragment = (fm.findFragmentByTag(TAG_HOME) as? HomeFragment) ?: HomeFragment()
            trendingFragment = (fm.findFragmentByTag(TAG_TRENDING) as? TrendingFragment) ?: TrendingFragment()
            posterLiveFragment = (fm.findFragmentByTag(TAG_POSTER_LIVE) as? PosterLiveFragment) ?: PosterLiveFragment()
            profileFragment = (fm.findFragmentByTag(TAG_PROFILE) as? ProfileFragment) ?: ProfileFragment()
            activeTabIndex = savedInstanceState.getInt(KEY_ACTIVE_TAB, 0)
            activeFragment = when (activeTabIndex) {
                1 -> trendingFragment
                2 -> posterLiveFragment
                3 -> profileFragment
                else -> homeFragment
            }
        }

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            val targetIndex: Int
            val targetTag: String
            val targetFragment: Fragment? = when (item.itemId) {
                R.id.nav_home -> {
                    targetIndex = 0
                    targetTag = TAG_HOME
                    homeFragment
                }
                R.id.nav_trending -> {
                    targetIndex = 1
                    targetTag = TAG_TRENDING
                    trendingFragment
                }
                R.id.nav_poster_live -> {
                    targetIndex = 2
                    targetTag = TAG_POSTER_LIVE
                    posterLiveFragment
                }
                R.id.nav_profile -> {
                    targetIndex = 3
                    targetTag = TAG_PROFILE
                    profileFragment
                }
                else -> {
                    targetIndex = activeTabIndex
                    targetTag = TAG_HOME
                    null
                }
            }
            if (targetFragment != null) {
                animateBottomNavIcon(item.itemId)
                switchFragment(targetFragment, targetTag, targetIndex)
                true
            } else {
                false
            }
        }
    }

    private fun animateBottomNavIcon(itemId: Int) {
        if (CinemaAnimations.isReducedMotionEnabled(this)) return
        val itemView = binding.bottomNavigation.findViewById<View>(itemId) ?: return
        itemView.animate().cancel()
        itemView.scaleX = 0.90f
        itemView.scaleY = 0.90f
        itemView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(CinemaAnimations.DURATION_COMPONENT)
            .start()
    }

    private fun setupMiniPlayer() {
        CinemaAnimations.attachPressEffect(binding.btnMiniPlayPause, 0.90f)
        CinemaAnimations.attachPressEffect(binding.btnMiniExpand, 0.90f)
        CinemaAnimations.attachPressEffect(binding.btnMiniClose, 0.90f)

        binding.layoutMiniPlayerInfo.setOnClickListener {
            PlaybackSessionManager.restoreToFullscreen(this)
        }
        binding.btnMiniExpand.setOnClickListener {
            PlaybackSessionManager.restoreToFullscreen(this)
        }
        binding.btnMiniPlayPause.setOnClickListener {
            PlaybackSessionManager.togglePlayPause()
        }
        binding.btnMiniClose.setOnClickListener {
            binding.miniPlayerView.player = null
            CinemaAnimations.animateFloatingWindowOut(null, binding.floatingMiniPlayerCard) {
                binding.floatingMiniPlayerCard.visibility = View.GONE
                PlaybackSessionManager.releaseSession()
            }
        }

        lifecycleScope.launch {
            PlaybackSessionManager.isMinimizedFlow.collectLatest {
                syncMiniPlayerState()
            }
        }
        lifecycleScope.launch {
            PlaybackSessionManager.isPlayingFlow.collectLatest { isPlaying ->
                binding.btnMiniPlayPause.setImageResource(
                    if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
                )
            }
        }
    }

    private fun syncMiniPlayerState() {
        val player = PlaybackSessionManager.getPlayer()
        val meta = PlaybackSessionManager.getMeta()
        val shouldShow = PlaybackSessionManager.isMinimizedFlow.value && player != null && meta != null

        if (shouldShow && meta != null) {
            binding.tvMiniPlayerTitle.text = meta.movieTitle
            val q = meta.activeQuality?.quality ?: "MP4"
            binding.tvMiniPlayerSubtitle.text = "Mini Player • $q"
            if (binding.miniPlayerView.player !== player) {
                binding.miniPlayerView.player = player
            }
            binding.btnMiniPlayPause.setImageResource(
                if (player?.isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play
            )
            if (binding.floatingMiniPlayerCard.visibility != View.VISIBLE) {
                binding.floatingMiniPlayerCard.visibility = View.VISIBLE
                CinemaAnimations.animateFloatingWindowIn(null, binding.floatingMiniPlayerCard)
            }
        } else {
            binding.miniPlayerView.player = null
            if (binding.floatingMiniPlayerCard.visibility == View.VISIBLE) {
                binding.floatingMiniPlayerCard.visibility = View.GONE
            }
        }
    }

    private fun switchFragment(targetFragment: Fragment, targetTag: String, targetIndex: Int) {
        if (activeFragment === targetFragment && targetFragment.isVisible) return

        val movingForward = targetIndex >= activeTabIndex
        val enterAnim = if (movingForward) R.anim.slide_in_right else R.anim.slide_in_left
        val exitAnim = if (movingForward) R.anim.slide_out_left else R.anim.slide_out_right

        val tx = supportFragmentManager.beginTransaction()
        if (!CinemaAnimations.isReducedMotionEnabled(this)) {
            tx.setCustomAnimations(enterAnim, exitAnim)
        }
        if (activeFragment.isAdded && activeFragment !== targetFragment) {
            tx.hide(activeFragment)
        }
        if (!targetFragment.isAdded) {
            tx.add(R.id.navHostContainer, targetFragment, targetTag)
        } else {
            tx.show(targetFragment)
        }
        tx.commitAllowingStateLoss()

        activeFragment = targetFragment
        activeTabIndex = targetIndex
        AnalyticsManager.trackScreen(targetFragment.javaClass.simpleName)
    }

    private fun checkSilentUpdate() {
        val repo = updatePreferences.getGitHubRepo()

        lifecycleScope.launch {
            val result = appUpdateManager.checkForUpdates(repo = repo)
            updatePreferences.setLastUpdateCheckTimestamp(System.currentTimeMillis())

            if (result is UpdateCheckResult.UpdateAvailable) {
                val postponedVersion = updatePreferences.getPostponedVersion()
                if (postponedVersion == result.info.newVersion) {
                    return@launch
                }

                if (!isFinishing && !isDestroyed) {
                    UpdatePromptDialog.show(
                        activity = this@MainActivity,
                        updateInfo = result.info,
                        updateManager = appUpdateManager,
                        coroutineScope = lifecycleScope
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.miniPlayerView.player = null
        if (isFinishing) {
            PlaybackSessionManager.releaseSession()
        }
    }
}
