package com.cinemahub.app.ui.player

import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.core.download.VideoDownloadManager
import com.cinemahub.app.core.player.PlaybackSessionManager
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.core.progress.WatchProgressManager
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.api.OmegaTechConfig
import com.cinemahub.app.data.model.OmegaSubtitleItem
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.SubtitleTrack
import com.cinemahub.app.data.model.VideoQualityStream
import com.cinemahub.app.data.repository.StreamRepository
import com.cinemahub.app.data.repository.SubtitleRepository
import com.cinemahub.app.databinding.ActivityPlayerBinding
import com.cinemahub.app.ui.premium.PremiumBottomSheetFragment
import kotlinx.coroutines.launch
import java.io.File

/**
 * Native Media3 ExoPlayer Activity yang memutar stream MP4 langsung dari
 * proxy.omegatech.app (via api.omegatech.app/api/movie/MovieBox-pro).
 * Tanpa WebView embed, tanpa iklan pop-up, dengan kualitas 360p–1080p dan unduhan langsung.
 */
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MOVIE_TITLE = "extra_movie_title"
        const val EXTRA_STREAM_RESPONSE = "extra_stream_response"
        const val EXTRA_TMDB_ID = "extra_tmdb_id"
        const val EXTRA_DETAIL_PATH = "extra_detail_path"
        const val EXTRA_SEASON = "extra_season"
        const val EXTRA_EPISODE = "extra_episode"
        const val EXTRA_IMDB_ID = "extra_imdb_id"
        const val EXTRA_MOVIE_YEAR = "extra_movie_year"
        const val EXTRA_POSTER_URL = "extra_poster_url"
        const val EXTRA_BACKDROP_URL = "extra_backdrop_url"
        const val EXTRA_START_POSITION_MS = "extra_start_position_ms"
        const val EXTRA_RESTORE_SESSION = "extra_restore_session"
    }

    private lateinit var binding: ActivityPlayerBinding
    private var streamResponse: StreamResponse? = null
    private var activeQuality: VideoQualityStream? = null
    private var activePlaybackUrl: String? = null
    private val triedUrls = mutableSetOf<String>()
    private var hasRetriedFreshFetch: Boolean = false
    private var isMinimizingToMiniPlayer: Boolean = false
    private var exoPlayer: ExoPlayer? = null

    private var movieTitle: String = "Film Bioskop"
    private var subjectId: String? = null
    private var detailPath: String = ""
    private var season: Int = 0
    private var episode: Int = 0
    private var imdbId: String? = null
    private var movieYear: Int? = null
    private var posterUrl: String = ""
    private var backdropUrl: String = ""
    private var startPositionMs: Long = 0L
    private var hasRestoredPosition: Boolean = false

    // Subtitle state (OmegaTech utama, OpenSubtitles cadangan bila OmegaTech kosong)
    private var omegaSubtitles: List<OmegaSubtitleItem> = emptyList()
    private var selectedOmegaSubtitle: OmegaSubtitleItem? = null
    private var fallbackSubtitles: List<SubtitleTrack> = emptyList()
    private var selectedFallbackSubtitle: SubtitleTrack? = null
    private var isFetchingFallbackSubtitles: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        enableImmersiveMode()

        movieTitle = intent.getStringExtra(EXTRA_MOVIE_TITLE) ?: "Film Bioskop"
        subjectId = intent.getStringExtra(EXTRA_TMDB_ID)
        detailPath = intent.getStringExtra(EXTRA_DETAIL_PATH) ?: ""
        season = intent.getIntExtra(EXTRA_SEASON, 0)
        episode = intent.getIntExtra(EXTRA_EPISODE, 0)
        imdbId = intent.getStringExtra(EXTRA_IMDB_ID)
        movieYear = if (intent.hasExtra(EXTRA_MOVIE_YEAR)) intent.getIntExtra(EXTRA_MOVIE_YEAR, 0) else null
        posterUrl = intent.getStringExtra(EXTRA_POSTER_URL) ?: ""
        backdropUrl = intent.getStringExtra(EXTRA_BACKDROP_URL) ?: ""
        startPositionMs = intent.getLongExtra(EXTRA_START_POSITION_MS, 0L)

        if (startPositionMs == 0L && !subjectId.isNullOrBlank()) {
            val saved = WatchProgressManager.getProgress(this, subjectId!!)
            if (saved != null && saved.season == season && saved.episode == episode) {
                startPositionMs = saved.positionMs
            }
        }

        streamResponse = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(EXTRA_STREAM_RESPONSE, StreamResponse::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getSerializableExtra(EXTRA_STREAM_RESPONSE) as? StreamResponse
        }

        if (detailPath.isBlank()) {
            detailPath = streamResponse?.detailPath.orEmpty()
        }

        binding.tvPlayerTitle.text = movieTitle

        val previewImage = backdropUrl.ifBlank { posterUrl }
        if (previewImage.isNotBlank()) {
            binding.ivPlayerLoadingBackdrop.load(previewImage) {
                crossfade(true)
            }
        }

        AnalyticsManager.trackWatchMovie(movieTitle, subjectId)

        setupExoPlayer()
        setupListeners()

        val restoreSession = intent.getBooleanExtra(EXTRA_RESTORE_SESSION, false)
        val restoredMeta = PlaybackSessionManager.getMeta()
        if (restoreSession && PlaybackSessionManager.getPlayer() != null && restoredMeta != null) {
            streamResponse = restoredMeta.streamResponse
            activeQuality = restoredMeta.activeQuality
            activePlaybackUrl = restoredMeta.activePlaybackUrl
            omegaSubtitles = restoredMeta.streamResponse?.subtitles.orEmpty()
            val qLabel = activeQuality?.quality ?: "MP4"
            val sizeInfo = activeQuality?.readableSize?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            binding.tvPlayerServerName.text = "OmegaTech MP4 • $qLabel$sizeInfo"
            binding.btnSelectQuality.text = "$qLabel ▾"
            hideLoadingOverlay()
            return
        }

        val initialStream = streamResponse
        if (initialStream != null && initialStream.hasPlayableStream()) {
            bindStreamResponseAndPlay(initialStream)
        } else if (!subjectId.isNullOrBlank() && detailPath.isNotBlank()) {
            reloadStreamFromOmegaTech(forceRefresh = true)
        } else {
            showErrorState("Sumber video tidak ditemukan untuk tayangan ini.")
        }
    }

    private fun enableImmersiveMode() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        }
    }

    private fun showLoadingOverlay(status: String) {
        binding.tvPlayerLoadingStatus.text = status
        binding.layoutPlayerError.visibility = View.GONE
        if (binding.layoutPlayerLoading.visibility != View.VISIBLE) {
            binding.layoutPlayerLoading.alpha = 0f
            binding.layoutPlayerLoading.visibility = View.VISIBLE
            binding.layoutPlayerLoading.animate()
                .alpha(1f)
                .setDuration(180L)
                .start()
        }
    }

    private fun hideLoadingOverlay() {
        if (binding.layoutPlayerLoading.visibility == View.VISIBLE) {
            binding.layoutPlayerLoading.animate()
                .alpha(0f)
                .setDuration(220L)
                .withEndAction {
                    binding.layoutPlayerLoading.visibility = View.GONE
                }
                .start()
        }
    }

    private fun showErrorState(message: String) {
        hideLoadingOverlay()
        binding.layoutPlayerError.visibility = View.VISIBLE
        binding.tvPlayerErrorDesc.text = message
    }

    @OptIn(UnstableApi::class)
    private fun setupExoPlayer() {
        val restoreSession = intent.getBooleanExtra(EXTRA_RESTORE_SESSION, false)
        val existingPlayer = if (restoreSession) PlaybackSessionManager.getPlayer() else null

        val player = existingPlayer ?: run {
            val httpDataSourceFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(20_000)
                .setReadTimeoutMs(30_000)
                .setUserAgent(OmegaTechConfig.PLAYER_USER_AGENT)
                .setDefaultRequestProperties(
                    mapOf(
                        "Referer" to OmegaTechConfig.CDN_REFERER,
                        "Origin" to OmegaTechConfig.CDN_ORIGIN,
                        "Accept" to "*/*"
                    )
                )

            val mediaSourceFactory = DefaultMediaSourceFactory(this)
                .setDataSourceFactory(DefaultDataSource.Factory(this, httpDataSourceFactory))

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    15_000,
                    50_000,
                    1_500,
                    2_500
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            ExoPlayer.Builder(this)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(loadControl)
                .build()
        }

        binding.exoPlayerView.player = player
        PlaybackSessionManager.attachPlayer(
            player,
            PlaybackSessionManager.SessionMeta(
                movieTitle = movieTitle,
                subjectId = subjectId,
                detailPath = detailPath,
                season = season,
                episode = episode,
                imdbId = imdbId,
                movieYear = movieYear,
                posterUrl = posterUrl,
                backdropUrl = backdropUrl,
                streamResponse = streamResponse,
                activeQuality = activeQuality,
                activePlaybackUrl = activePlaybackUrl
            )
        )

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        val qLabel = activeQuality?.quality ?: "MP4"
                        showLoadingOverlay("Memuat buffer $qLabel...")
                    }
                    Player.STATE_READY -> {
                        hideLoadingOverlay()
                        binding.layoutPlayerError.visibility = View.GONE
                    }
                    Player.STATE_ENDED -> {
                        hideLoadingOverlay()
                        subjectId?.let { id ->
                            WatchProgressManager.removeProgress(this@PlayerActivity, id)
                        }
                    }
                    Player.STATE_IDLE -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (tryNextFallbackSource()) {
                    return
                }
                showErrorState(
                    "Gagal memutar stream (${error.errorCodeName}). Ketuk Muat Ulang atau coba pilih resolusi lebih rendah."
                )
            }
        })

        exoPlayer = player
    }

    /**
     * Fallback otomatis tanpa mengganggu pengguna:
     * 1. Coba kandidat URL lain pada kualitas aktif (misal directUrl -> streamUrl proxy)
     * 2. Coba kualitas resolusi lebih rendah yang diizinkan (misal 720p -> 480p -> 360p)
     * 3. Sekali muat ulang paksa ke OmegaTech API (mengatasi tanda tangan URL cache kadaluarsa)
     */
    private fun tryNextFallbackSource(): Boolean {
        val currentQ = activeQuality
        if (currentQ != null) {
            val nextUrlSameQuality = currentQ.playbackCandidates().firstOrNull { it !in triedUrls }
            if (nextUrlSameQuality != null) {
                showLoadingOverlay("Mencoba jalur cadangan ${currentQ.quality}...")
                playQualityStream(currentQ, preserveCurrentPosition = true, explicitUrl = nextUrlSameQuality)
                return true
            }
        }

        val response = streamResponse
        if (response != null && response.qualities.isNotEmpty()) {
            val isPrem = PremiumManager.isPremium(this)
            val maxRes = if (isPrem) Int.MAX_VALUE else PremiumManager.FREE_MAX_RESOLUTION_HEIGHT
            val allowedQualities = response.qualities
                .sortedByDescending { it.resolution }
                .filter { it.resolution <= maxRes }
                .ifEmpty { listOf(response.qualities.minBy { it.resolution }) }

            for (candidateQ in allowedQualities) {
                val untriedUrl = candidateQ.playbackCandidates().firstOrNull { it !in triedUrls }
                if (untriedUrl != null) {
                    showLoadingOverlay("Beralih otomatis ke ${candidateQ.quality}...")
                    playQualityStream(candidateQ, preserveCurrentPosition = true, explicitUrl = untriedUrl)
                    return true
                }
            }
        }

        if (!hasRetriedFreshFetch && !subjectId.isNullOrBlank() && detailPath.isNotBlank()) {
            hasRetriedFreshFetch = true
            triedUrls.clear()
            reloadStreamFromOmegaTech(forceRefresh = true)
            return true
        }

        return false
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnPlayerBack, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnMinimizeToMiniPlayer, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnSelectQuality, 0.95f)
        CinemaAnimations.attachPressEffect(binding.btnSelectSubtitle, 0.95f)
        CinemaAnimations.attachPressEffect(binding.btnDownloadCurrent, 0.95f)

        binding.btnPlayerBack.setOnClickListener {
            val player = exoPlayer
            if (player != null && (player.isPlaying || player.playbackState == Player.STATE_READY)) {
                minimizeToFloatingMiniPlayer()
            } else {
                finish()
            }
        }

        binding.btnMinimizeToMiniPlayer.setOnClickListener {
            minimizeToFloatingMiniPlayer()
        }

        binding.btnRetrySwitchServer.setOnClickListener {
            triedUrls.clear()
            hasRetriedFreshFetch = false
            reloadStreamFromOmegaTech(forceRefresh = true)
        }

        binding.btnErrorLowerQuality.setOnClickListener {
            showQualitySelectionDialog()
        }

        binding.btnSelectQuality.setOnClickListener {
            showQualitySelectionDialog()
        }

        binding.btnSelectSubtitle.setOnClickListener {
            showSubtitleSelectionDialog()
        }

        binding.btnDownloadCurrent.setOnClickListener {
            showDownloadDialog()
        }
    }

    private fun bindStreamResponseAndPlay(response: StreamResponse) {
        streamResponse = response
        omegaSubtitles = response.subtitles

        // Pilih subtitle Bahasa Indonesia otomatis jika tersedia dari OmegaTech
        if (omegaSubtitles.isNotEmpty() && selectedOmegaSubtitle == null) {
            selectedOmegaSubtitle = omegaSubtitles.firstOrNull {
                it.language.equals("id", true) ||
                    it.language.equals("in", true) ||
                    it.displayLanguage.contains("Indo", ignoreCase = true)
            }
            selectedOmegaSubtitle?.let {
                binding.btnSelectSubtitle.text = "Sub: ${it.language.uppercase()}"
            }
        } else if (omegaSubtitles.isEmpty()) {
            // Cadangan diam-diam ke OpenSubtitles hanya jika OmegaTech mengembalikan subtitles: []
            loadFallbackSubtitlesAsync(movieTitle)
        }

        val isPrem = PremiumManager.isPremium(this)
        val maxRes = if (isPrem) Int.MAX_VALUE else PremiumManager.FREE_MAX_RESOLUTION_HEIGHT
        val preferred = response.pickPreferredQuality(maxAllowedResolution = maxRes)

        if (preferred != null) {
            triedUrls.clear()
            playQualityStream(preferred, preserveCurrentPosition = false)
        } else {
            showErrorState(response.message ?: "Tidak ada stream MP4 yang tersedia.")
        }
    }

    private fun reloadStreamFromOmegaTech(forceRefresh: Boolean) {
        val id = subjectId.orEmpty()
        if (id.isBlank() || detailPath.isBlank()) {
            activeQuality?.let { playQualityStream(it, preserveCurrentPosition = true) }
                ?: showErrorState("Informasi film tidak lengkap untuk memuat ulang stream.")
            return
        }

        showLoadingOverlay("Menghubungkan ke OmegaTech MovieBox-pro...")
        lifecycleScope.launch {
            val fresh = StreamRepository.getOmegaStream(
                title = movieTitle,
                subjectId = id,
                detailPath = detailPath,
                season = season,
                episode = episode,
                forceRefresh = forceRefresh
            )
            if (fresh.hasPlayableStream()) {
                bindStreamResponseAndPlay(fresh)
            } else {
                showErrorState(fresh.message ?: "Server streaming sedang sibuk atau video tidak tersedia.")
            }
        }
    }

    private fun playQualityStream(
        quality: VideoQualityStream,
        preserveCurrentPosition: Boolean,
        explicitUrl: String? = null
    ) {
        val player = exoPlayer ?: return
        activeQuality = quality

        val targetUrl = explicitUrl
            ?: quality.playbackCandidates().firstOrNull { it !in triedUrls }
            ?: quality.playbackCandidates().firstOrNull()
            ?: quality.streamUrl

        activePlaybackUrl = targetUrl
        triedUrls.add(targetUrl)

        val sizeInfo = quality.readableSize.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        binding.tvPlayerServerName.text = "OmegaTech MP4 • ${quality.quality}$sizeInfo"
        binding.btnSelectQuality.text = "${quality.quality} ▾"
        showLoadingOverlay("Memuat stream ${quality.quality} MP4...")

        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(targetUrl))
        attachActiveSubtitleConfig(mediaItemBuilder)

        val seekPos = when {
            preserveCurrentPosition -> player.currentPosition.coerceAtLeast(0L)
            !hasRestoredPosition && startPositionMs > 2000L -> {
                hasRestoredPosition = true
                startPositionMs
            }
            else -> 0L
        }

        player.setMediaItem(mediaItemBuilder.build(), seekPos)
        player.prepare()
        player.playWhenReady = true

        PlaybackSessionManager.updateMeta(
            PlaybackSessionManager.SessionMeta(
                movieTitle = movieTitle,
                subjectId = subjectId,
                detailPath = detailPath,
                season = season,
                episode = episode,
                imdbId = imdbId,
                movieYear = movieYear,
                posterUrl = posterUrl,
                backdropUrl = backdropUrl,
                streamResponse = streamResponse,
                activeQuality = quality,
                activePlaybackUrl = targetUrl
            )
        )
    }

    private fun attachActiveSubtitleConfig(builder: MediaItem.Builder) {
        val omegaSub = selectedOmegaSubtitle
        if (omegaSub != null && omegaSub.url.isNotBlank()) {
            val mimeType = if (omegaSub.url.contains(".vtt", ignoreCase = true)) {
                MimeTypes.TEXT_VTT
            } else {
                MimeTypes.APPLICATION_SUBRIP
            }
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse(omegaSub.url))
                .setMimeType(mimeType)
                .setLanguage(omegaSub.language)
                .setLabel(omegaSub.displayLanguage)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subConfig))
            return
        }

        val fallbackTrack = selectedFallbackSubtitle
        if (fallbackTrack != null) {
            val subFile = File(cacheDir, "subtitles/sub_${fallbackTrack.id}_${fallbackTrack.language}.${fallbackTrack.format}")
            if (subFile.exists() && subFile.length() > 30) {
                val mimeType = if (fallbackTrack.format == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                    .setMimeType(mimeType)
                    .setLanguage(fallbackTrack.language)
                    .setLabel(fallbackTrack.displayLanguage)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
                builder.setSubtitleConfigurations(listOf(subConfig))
            }
        }
    }

    private fun showQualitySelectionDialog() {
        val qualities = streamResponse?.qualities.orEmpty()
        if (qualities.isEmpty()) {
            Toast.makeText(this, "Daftar kualitas belum tersedia", Toast.LENGTH_SHORT).show()
            return
        }

        val isPrem = PremiumManager.isPremium(this)
        val options = qualities.map { q ->
            val currentMark = if (q.resolution == activeQuality?.resolution && q.quality == activeQuality?.quality) " ✓" else ""
            val label = "${q.displayLabel()}$currentMark"
            if (q.resolution >= 1080) {
                if (isPrem) "⭐ $label" else "🔒 $label [VIP]"
            } else {
                label
            }
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Pilih Kualitas Video (OmegaTech MP4)")
            .setItems(options) { _, which ->
                val chosen = qualities[which]
                if (chosen.resolution >= 1080 && !isPrem) {
                    AlertDialog.Builder(this)
                        .setTitle("Kualitas 1080p Full HD")
                        .setMessage("Resolusi 1080p Full HD (${chosen.readableSize.ifBlank { "Full HD" }}) adalah fitur eksklusif CinemaHub VIP.\n\nTersedia paket 1 Bulan, 12 Bulan, hingga Selamanya mulai Rp 5.000.")
                        .setPositiveButton("Upgrade VIP") { _, _ ->
                            PremiumBottomSheetFragment.newInstance {
                                triedUrls.clear()
                                hasRetriedFreshFetch = false
                                playQualityStream(chosen, preserveCurrentPosition = true)
                            }.show(supportFragmentManager, PremiumBottomSheetFragment.TAG)
                        }
                        .setNegativeButton("Tetap 720p", null)
                        .show()
                    return@setItems
                }

                triedUrls.clear()
                hasRetriedFreshFetch = false
                playQualityStream(chosen, preserveCurrentPosition = true)
                Toast.makeText(this, "Beralih ke kualitas ${chosen.quality}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showDownloadDialog() {
        if (!PremiumManager.isPremium(this)) {
            exoPlayer?.pause()
            AlertDialog.Builder(this)
                .setTitle("Fitur Unduh Eksklusif VIP")
                .setMessage("Unduh video MP4 untuk ditonton offline khusus untuk member CinemaHub VIP.\n\nTersedia pilihan paket 1 Bulan, 12 Bulan, hingga Selamanya mulai Rp 5.000.")
                .setPositiveButton("Upgrade VIP") { _, _ ->
                    PremiumBottomSheetFragment.newInstance {
                        showDownloadDialog()
                    }.show(supportFragmentManager, PremiumBottomSheetFragment.TAG)
                }
                .setNegativeButton("Nanti", null)
                .show()
            return
        }

        val qualities = streamResponse?.qualities.orEmpty()
        if (qualities.isEmpty()) {
            Toast.makeText(this, "Tautan unduhan tidak tersedia", Toast.LENGTH_SHORT).show()
            return
        }

        val options = qualities.map { q -> "⬇ ${q.displayLabel()}" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Unduh Video MP4 (VIP)")
            .setItems(options) { _, which ->
                val chosen = qualities[which]
                val res = VideoDownloadManager.enqueueDownload(
                    context = this,
                    title = movieTitle,
                    qualityStream = chosen,
                    season = season,
                    episode = episode
                )
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun loadFallbackSubtitlesAsync(title: String) {
        if (imdbId.isNullOrBlank() && title.isBlank()) return
        isFetchingFallbackSubtitles = true
        lifecycleScope.launch {
            try {
                fallbackSubtitles = SubtitleRepository.getSubtitles(
                    tmdbId = "",
                    imdbId = imdbId,
                    title = title,
                    year = movieYear
                )
            } catch (_: Exception) {
                fallbackSubtitles = emptyList()
            } finally {
                isFetchingFallbackSubtitles = false
            }
        }
    }

    private fun showSubtitleSelectionDialog() {
        if (omegaSubtitles.isNotEmpty()) {
            val options = mutableListOf("Matikan Subtitle (Off)")
            options.addAll(omegaSubtitles.map { it.displayLanguage })

            val checked = if (selectedOmegaSubtitle == null) {
                0
            } else {
                val idx = omegaSubtitles.indexOfFirst { it.id == selectedOmegaSubtitle?.id }
                if (idx >= 0) idx + 1 else 0
            }

            AlertDialog.Builder(this)
                .setTitle("Pilih Subtitle")
                .setSingleChoiceItems(options.toTypedArray(), checked) { dialog, which ->
                    dialog.dismiss()
                    if (which == 0) {
                        selectedOmegaSubtitle = null
                        selectedFallbackSubtitle = null
                        binding.btnSelectSubtitle.text = "Subtitle ▾"
                        activeQuality?.let { playQualityStream(it, preserveCurrentPosition = true, explicitUrl = activePlaybackUrl) }
                        Toast.makeText(this, "Subtitle dinonaktifkan", Toast.LENGTH_SHORT).show()
                    } else {
                        val picked = omegaSubtitles[which - 1]
                        selectedOmegaSubtitle = picked
                        selectedFallbackSubtitle = null
                        binding.btnSelectSubtitle.text = "Sub: ${picked.language.uppercase()}"
                        activeQuality?.let { playQualityStream(it, preserveCurrentPosition = true, explicitUrl = activePlaybackUrl) }
                        Toast.makeText(this, "Subtitle aktif: ${picked.displayLanguage}", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Batal", null)
                .show()
            return
        }

        // Fallback OpenSubtitles jika OmegaTech subtitles: []
        if (isFetchingFallbackSubtitles) {
            Toast.makeText(this, "Sedang mencari subtitle...", Toast.LENGTH_SHORT).show()
            return
        }

        if (fallbackSubtitles.isEmpty()) {
            Toast.makeText(this, "Subtitle tidak tersedia untuk tayangan ini", Toast.LENGTH_SHORT).show()
            return
        }

        val options = mutableListOf("Matikan Subtitle (Off)")
        options.addAll(fallbackSubtitles.map { it.displayLanguage })
        val checked = if (selectedFallbackSubtitle == null) {
            0
        } else {
            val idx = fallbackSubtitles.indexOfFirst { it.id == selectedFallbackSubtitle?.id }
            if (idx >= 0) idx + 1 else 0
        }

        AlertDialog.Builder(this)
            .setTitle("Pilih Subtitle (Cadangan)")
            .setSingleChoiceItems(options.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                if (which == 0) {
                    selectedFallbackSubtitle = null
                    binding.btnSelectSubtitle.text = "Subtitle ▾"
                    activeQuality?.let { playQualityStream(it, preserveCurrentPosition = true, explicitUrl = activePlaybackUrl) }
                } else {
                    applyFallbackSubtitleTrack(fallbackSubtitles[which - 1])
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun applyFallbackSubtitleTrack(track: SubtitleTrack) {
        Toast.makeText(this, "Memuat subtitle ${track.displayLanguage}...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val subFile = SubtitleRepository.downloadAndValidateSubtitle(this@PlayerActivity, track)
            if (subFile == null || !subFile.exists() || subFile.length() < 30) {
                Toast.makeText(this@PlayerActivity, "Subtitle tidak tersedia atau format tidak valid.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            selectedOmegaSubtitle = null
            selectedFallbackSubtitle = track
            binding.btnSelectSubtitle.text = "Sub: ${track.language.uppercase()}"
            activeQuality?.let { playQualityStream(it, preserveCurrentPosition = true, explicitUrl = activePlaybackUrl) }
            Toast.makeText(this@PlayerActivity, "Subtitle aktif: ${track.displayLanguage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun savePlaybackProgress() {
        val player = exoPlayer ?: return
        val id = subjectId ?: return
        val pos = player.currentPosition
        val dur = player.duration

        if (dur > 0) {
            val percent = (pos * 100 / dur).toInt()
            if (percent >= 92) {
                WatchProgressManager.removeProgress(this, id)
            } else if (pos >= 3000) {
                WatchProgressManager.saveProgress(
                    context = this,
                    movieId = id,
                    title = movieTitle,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    positionMs = pos,
                    durationMs = dur,
                    detailPath = detailPath,
                    season = season,
                    episode = episode
                )
            }
        }
    }

    private fun minimizeToFloatingMiniPlayer() {
        savePlaybackProgress()
        isMinimizingToMiniPlayer = true
        binding.exoPlayerView.player = null
        PlaybackSessionManager.minimize()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
    }

    override fun onPause() {
        super.onPause()
        savePlaybackProgress()
        if (!isMinimizingToMiniPlayer) {
            exoPlayer?.pause()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.layoutPlayerLoading.animate().cancel()
        savePlaybackProgress()
        binding.exoPlayerView.player = null
        if (!isMinimizingToMiniPlayer) {
            PlaybackSessionManager.releaseSession()
        }
        exoPlayer = null
    }
}
