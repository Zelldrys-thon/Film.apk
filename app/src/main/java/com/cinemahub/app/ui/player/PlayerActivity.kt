package com.cinemahub.app.ui.player

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import coil.load
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.StreamServer
import com.cinemahub.app.data.model.SubtitleTrack
import com.cinemahub.app.data.repository.SubtitleRepository
import com.cinemahub.app.databinding.ActivityPlayerBinding
import kotlinx.coroutines.launch
import java.io.File

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MOVIE_TITLE = "extra_movie_title"
        const val EXTRA_STREAM_RESPONSE = "extra_stream_response"
        const val EXTRA_TMDB_ID = "extra_tmdb_id"
        const val EXTRA_IMDB_ID = "extra_imdb_id"
        const val EXTRA_MOVIE_YEAR = "extra_movie_year"
        const val EXTRA_POSTER_URL = "extra_poster_url"
        const val EXTRA_BACKDROP_URL = "extra_backdrop_url"
        const val EXTRA_START_POSITION_MS = "extra_start_position_ms"
    }

    private lateinit var binding: ActivityPlayerBinding
    private var streamResponse: StreamResponse? = null
    private var currentServerIndex = 0
    private var exoPlayer: ExoPlayer? = null

    private var movieTitle: String = "Film Bioskop"
    private var tmdbId: String? = null
    private var imdbId: String? = null
    private var movieYear: Int? = null
    private var posterUrl: String = ""
    private var backdropUrl: String = ""
    private var startPositionMs: Long = 0L
    private var hasRestoredPosition: Boolean = false

    private var availableSubtitles: List<SubtitleTrack> = emptyList()
    private var selectedSubtitleTrack: SubtitleTrack? = null
    private var currentMediaUrl: String = ""
    private var isFetchingSubtitles: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        enableImmersiveMode()

        movieTitle = intent.getStringExtra(EXTRA_MOVIE_TITLE) ?: "Film Bioskop"
        tmdbId = intent.getStringExtra(EXTRA_TMDB_ID)
        imdbId = intent.getStringExtra(EXTRA_IMDB_ID)
        movieYear = if (intent.hasExtra(EXTRA_MOVIE_YEAR)) intent.getIntExtra(EXTRA_MOVIE_YEAR, 0) else null
        posterUrl = intent.getStringExtra(EXTRA_POSTER_URL) ?: ""
        backdropUrl = intent.getStringExtra(EXTRA_BACKDROP_URL) ?: ""
        startPositionMs = intent.getLongExtra(EXTRA_START_POSITION_MS, 0L)
        if (startPositionMs == 0L && !tmdbId.isNullOrBlank()) {
            startPositionMs = com.cinemahub.app.core.progress.WatchProgressManager.getProgress(this, tmdbId!!)?.positionMs ?: 0L
        }

        streamResponse = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(EXTRA_STREAM_RESPONSE, StreamResponse::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getSerializableExtra(EXTRA_STREAM_RESPONSE) as? StreamResponse
        }

        binding.tvPlayerTitle.text = movieTitle

        // Tampilkan backdrop pada overlay loading agar area video tidak pernah kosong/hitam polos
        val previewImage = backdropUrl.ifBlank { posterUrl }
        if (previewImage.isNotBlank()) {
            binding.ivPlayerLoadingBackdrop.load(previewImage) {
                crossfade(true)
            }
        }

        // Laporkan aktivitas menonton film ke Analytics & Dashboard Developer secara langsung
        com.cinemahub.app.core.analytics.AnalyticsManager.trackWatchMovie(movieTitle, tmdbId)

        setupExoPlayer()
        setupListeners()

        val servers = streamResponse?.servers.orEmpty()
        if (servers.isNotEmpty()) {
            // Hanya muat subtitle secara asinkron jika ada server native (embed sudah memiliki CC sendiri)
            if (servers.any { it.type != "embed" }) {
                loadSubtitlesAsync(movieTitle)
            }
            val firstNativeIndex = servers.indexOfFirst { it.type != "embed" }
            val startIndex = if (firstNativeIndex >= 0) firstNativeIndex else 0
            loadServer(startIndex)
        } else {
            Toast.makeText(this, "Tidak ada server video yang tersedia", Toast.LENGTH_SHORT).show()
            finish()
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

    private fun setupExoPlayer() {
        // Optimasi LoadControl agar pemutaran awal HLS/MP4 lebih cepat tanpa mengurangi kualitas video
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                50_000, // maxBufferMs
                1_500,  // bufferForPlaybackMs (mulai putar cepat)
                2_500   // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()
        binding.exoPlayerView.player = player

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        showLoadingOverlay("Memuat buffer stream HD...")
                    }
                    Player.STATE_READY -> {
                        hideLoadingOverlay()
                        binding.layoutPlayerError.visibility = View.GONE
                    }
                    Player.STATE_ENDED -> {
                        hideLoadingOverlay()
                        tmdbId?.let { id ->
                            com.cinemahub.app.core.progress.WatchProgressManager.removeProgress(this@PlayerActivity, id)
                        }
                    }
                    Player.STATE_IDLE -> {
                        // Idle state
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                hideLoadingOverlay()
                binding.layoutPlayerError.visibility = View.VISIBLE
                binding.tvPlayerErrorDesc.text = "Gagal memutar stream (${error.errorCodeName}). Silakan coba server cadangan."
            }
        })

        // Batasi kualitas maksimal 720p untuk pengguna Gratis, tanpa batas (1080p) untuk VIP
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(this)
        val trackParams = player.trackSelectionParameters.buildUpon()
        if (!isPrem) {
            trackParams.setMaxVideoSize(1280, 720)
        } else {
            trackParams.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
        }
        player.trackSelectionParameters = trackParams.build()

        exoPlayer = player
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnPlayerBack, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnSwitchServer, 0.95f)
        CinemaAnimations.attachPressEffect(binding.btnSelectQuality, 0.95f)
        CinemaAnimations.attachPressEffect(binding.btnSelectSubtitle, 0.95f)

        binding.btnPlayerBack.setOnClickListener {
            finish()
        }

        binding.btnSwitchServer.setOnClickListener {
            showServerSelectionDialog()
        }

        binding.btnRetrySwitchServer.setOnClickListener {
            showServerSelectionDialog()
        }

        binding.btnSelectQuality.setOnClickListener {
            showQualitySelectionDialog()
        }

        binding.btnSelectSubtitle.setOnClickListener {
            showSubtitleSelectionDialog()
        }
    }

    private fun showQualitySelectionDialog() {
        val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(this)
        val qualities = listOf(
            "Auto (Menyesuaikan Koneksi)" to -1,
            "1080p Full HD (Ketajaman Maksimal)" to 1080,
            "720p HD (Standar)" to 720,
            "480p SD (Hemat Kuota)" to 480,
            "360p (Sangat Hemat)" to 360
        )

        val options = qualities.map { (label, height) ->
            if (height == 1080) {
                if (isPrem) "⭐ $label" else "🔒 $label [VIP]"
            } else {
                label
            }
        }.toTypedArray()

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Pilih Kualitas Video")
            .setItems(options) { _, which ->
                val (chosenLabel, targetHeight) = qualities[which]

                if (targetHeight == 1080 && !isPrem) {
                    androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("👑 Kualitas 1080p Full HD")
                        .setMessage("Kualitas 1080p Full HD adalah fitur eksklusif CinemaHub VIP.\n\nNikmati ketajaman gambar sinematik tanpa batas seumur hidup hanya Rp 10.000!")
                        .setPositiveButton("Upgrade VIP") { _, _ ->
                            com.cinemahub.app.ui.premium.PremiumBottomSheetFragment.newInstance {
                                applyResolution(1080, "1080p FHD")
                            }.show(supportFragmentManager, com.cinemahub.app.ui.premium.PremiumBottomSheetFragment.TAG)
                        }
                        .setNegativeButton("Tetap 720p", null)
                        .show()
                    return@setItems
                }

                applyResolution(targetHeight, if (targetHeight == -1) "Auto" else "${targetHeight}p")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun applyResolution(targetHeight: Int, displayLabel: String) {
        binding.btnSelectQuality.text = "Kualitas: $displayLabel ▾"
        val player = exoPlayer ?: return
        val builder = player.trackSelectionParameters.buildUpon()

        if (targetHeight == -1) {
            builder.clearVideoSizeConstraints()
            val isPrem = com.cinemahub.app.core.premium.PremiumManager.isPremium(this)
            if (!isPrem) {
                builder.setMaxVideoSize(1280, 720)
            }
        } else {
            builder.setMaxVideoSize(Int.MAX_VALUE, targetHeight)
            builder.setMinVideoSize(0, (targetHeight * 0.75).toInt())
        }
        player.trackSelectionParameters = builder.build()
        Toast.makeText(this, "Resolusi video diatur ke: $displayLabel", Toast.LENGTH_SHORT).show()
    }

    private fun loadServer(index: Int) {
        val servers = streamResponse?.servers.orEmpty()
        if (index in servers.indices) {
            currentServerIndex = index
            val server = servers[index]

            binding.tvPlayerServerName.text = "Memutar: ${server.name}"
            binding.layoutPlayerError.visibility = View.GONE

            if (server.type == "embed") {
                // Gunakan WebView fallback jika server bertipe embed web
                exoPlayer?.pause()
                binding.exoPlayerView.visibility = View.GONE
                binding.wvPlayer.visibility = View.VISIBLE
                loadWebViewEmbed(server.url)
            } else {
                // Native ExoPlayer (HLS / MP4) - 100% Ad-Free, Zero Popups
                binding.wvPlayer.visibility = View.GONE
                binding.wvPlayer.stopLoading()
                binding.exoPlayerView.visibility = View.VISIBLE

                playMediaUrl(server.url)
            }
        }
    }

    private fun playMediaUrl(url: String) {
        val player = exoPlayer ?: return
        currentMediaUrl = url
        showLoadingOverlay("Menghubungkan ke stream native HD...")

        val uri = Uri.parse(url)
        val mediaItemBuilder = MediaItem.Builder().setUri(uri)

        // Lampirkan subtitle jika pengguna sudah memilih track subtitle yang tervalidasi
        selectedSubtitleTrack?.let { track ->
            val subFile = File(cacheDir, "subtitles/sub_${track.id}_${track.language}.${track.format}")
            if (subFile.exists() && subFile.length() > 30) {
                val mimeType = if (track.format == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
                val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                    .setMimeType(mimeType)
                    .setLanguage(track.language)
                    .setLabel(track.displayLanguage)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
                mediaItemBuilder.setSubtitleConfigurations(listOf(subConfig))
            }
        }

        val initialPosition = if (!hasRestoredPosition && startPositionMs > 2000L) {
            hasRestoredPosition = true
            startPositionMs
        } else {
            player.currentPosition.coerceAtLeast(0L)
        }

        player.setMediaItem(mediaItemBuilder.build(), initialPosition)
        player.prepare()
        player.playWhenReady = true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun loadWebViewEmbed(url: String) {
        val webView = binding.wvPlayer
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true

        var customView: View? = null
        var customViewCallback: android.webkit.WebChromeClient.CustomViewCallback? = null

        webView.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    onHideCustomView()
                    return
                }
                customView = view
                customViewCallback = callback
                binding.layoutPlayerToolbar.visibility = View.GONE
                (window.decorView as android.widget.FrameLayout).addView(
                    customView,
                    android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() {
                if (customView == null) return
                binding.layoutPlayerToolbar.visibility = View.VISIBLE
                (window.decorView as android.widget.FrameLayout).removeView(customView)
                customView = null
                customViewCallback?.onCustomViewHidden()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean {
                return false // Blokir pembuatan popup window baru
            }
        }

        val targetUri = Uri.parse(url)
        val allowedHost = targetUri.host?.lowercase() ?: ""

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                // Injeksi awal untuk membendung window.open sebelum script halaman dieksekusi
                view?.evaluateJavascript(
                    """
                    (function() {
                        window.open = function() { return null; };
                        try { Object.freeze(window.open); } catch(e) {}
                    })();
                    """.trimIndent(),
                    null
                )
            }

            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                hideLoadingOverlay()

                // Pembersihan iklan ringan terbatas 3 pass (tanpa setInterval permanen yang memicu lag DOM)
                view?.evaluateJavascript(
                    """
                    (function() {
                        window.open = function() { return null; };
                        var removeAds = function() {
                            var selectors = 'a[href*="shopee"], a[href*="lazada"], a[href*="tokopedia"], a[href*="affiliate"], [id*="pop"], [class*="pop"], [id*="banner"], [class*="banner"]';
                            var ads = document.querySelectorAll(selectors);
                            ads.forEach(function(el) { el.remove(); });
                        };
                        removeAds();
                        setTimeout(removeAds, 800);
                        setTimeout(removeAds, 2200);
                    })();
                    """.trimIndent(),
                    null
                )
            }

            private fun handleUrlOverride(uri: Uri, isMainFrame: Boolean): Boolean {
                val scheme = uri.scheme?.lowercase() ?: ""
                val host = uri.host?.lowercase() ?: ""
                val urlString = uri.toString().lowercase()

                // 1. Blokir semua skema non-http/https (intent://, market://, shopee://, dll)
                if (scheme != "http" && scheme != "https") {
                    return true // Telan dan abaikan redirect intent ilegal
                }

                // 2. Blokir domain iklan, popunder, e-commerce hijacking (Shopee, Lazada, dll)
                val blockedAdKeywords = listOf(
                    "shopee", "shp.ee", "lazada", "tokopedia", "blibli", "affiliate", "involve",
                    "pyppo", "adclick", "popads", "bet", "slot", "judi", "casino",
                    "tracker", "analytics", "doubleclick", "syndication", "direct-link",
                    "onclick", "onclickads", "propellerads", "adsterra", "criteo", "adnxs",
                    "shopeemobile", "s.shopee"
                )

                if (blockedAdKeywords.any { host.contains(it) || urlString.contains(it) }) {
                    return true // Blokir navigasi iklan atau Shopee redirect
                }

                // 3. Strict Host-Locking: Jika navigasi mencoba keluar dari host film
                if (isMainFrame && allowedHost.isNotEmpty()) {
                    val isHostAllowed = host == allowedHost || host.endsWith(".$allowedHost")
                    if (!isHostAllowed) {
                        return true // Tolak redirect ke luar host film (mencegah layar dibajak Shopee)
                    }
                }

                return false // Izinkan player memuat video
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return false
                return handleUrlOverride(Uri.parse(url), isMainFrame = true)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val isMainFrame = request.isForMainFrame
                return handleUrlOverride(uri, isMainFrame)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: android.webkit.WebResourceRequest?
            ): android.webkit.WebResourceResponse? {
                val uri = request?.url ?: return null
                val host = uri.host?.lowercase() ?: ""
                val urlString = uri.toString().lowercase()

                val blockedAdKeywords = listOf(
                    "shopee", "shp.ee", "lazada", "tokopedia", "affiliate", "involve",
                    "pyppo", "adclick", "popads", "bet", "slot", "judi", "casino",
                    "propellerads", "adsterra", "doubleclick", "adnxs"
                )

                if (blockedAdKeywords.any { host.contains(it) || urlString.contains(it) }) {
                    // Kembalikan response kosong agar script iklan tidak pernah diunduh
                    return android.webkit.WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        java.io.ByteArrayInputStream(ByteArray(0))
                    )
                }

                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(
                view: WebView?,
                errorCode: Int,
                description: String?,
                failingUrl: String?
            ) {
                // Abaikan error skema eksternal atau URL iklan yang dicegat
                if (failingUrl?.startsWith("intent:") == true || errorCode == ERROR_UNSUPPORTED_SCHEME) {
                    return
                }
                super.onReceivedError(view, errorCode, description, failingUrl)
            }
        }
        val serverLabel = streamResponse?.servers?.getOrNull(currentServerIndex)?.name ?: "Server Video"
        showLoadingOverlay("Menghubungkan ke $serverLabel...")
        webView.loadUrl(url)
    }

    private fun showServerSelectionDialog() {
        val servers = streamResponse?.servers.orEmpty()
        if (servers.isEmpty()) return

        val serverNames = servers.map { it.name }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Pilih Server Streaming")
            .setSingleChoiceItems(serverNames, currentServerIndex) { dialog, which ->
                loadServer(which)
                dialog.dismiss()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun loadSubtitlesAsync(title: String) {
        val targetTmdbId = tmdbId ?: ""
        if (targetTmdbId.isBlank() && imdbId.isNullOrBlank()) {
            return
        }

        isFetchingSubtitles = true
        lifecycleScope.launch {
            try {
                availableSubtitles = SubtitleRepository.getSubtitles(
                    tmdbId = targetTmdbId,
                    imdbId = imdbId,
                    title = title,
                    year = movieYear
                )
            } catch (_: Exception) {
                availableSubtitles = emptyList()
            } finally {
                isFetchingSubtitles = false
            }
        }
    }

    private fun showSubtitleSelectionDialog() {
        val servers = streamResponse?.servers.orEmpty()
        val currentServer = servers.getOrNull(currentServerIndex)

        if (currentServer?.type == "embed") {
            AlertDialog.Builder(this)
                .setTitle("Subtitle Web Embed")
                .setMessage("Server saat ini memutar video melalui web embed. Anda dapat mengaktifkan dan memilih subtitle secara langsung melalui tombol [CC] di dalam player video.")
                .setPositiveButton("Mengerti", null)
                .show()
            return
        }

        if (isFetchingSubtitles) {
            Toast.makeText(this, "Sedang mencari subtitle film...", Toast.LENGTH_SHORT).show()
            return
        }

        if (availableSubtitles.isEmpty()) {
            Toast.makeText(this, "Subtitle tidak tersedia untuk film ini", Toast.LENGTH_SHORT).show()
            return
        }

        val options = mutableListOf<String>()
        options.add("Matikan Subtitle (Off)")
        options.addAll(availableSubtitles.map { it.displayLanguage })

        val checkedItem = if (selectedSubtitleTrack == null) {
            0
        } else {
            val idx = availableSubtitles.indexOfFirst { it.id == selectedSubtitleTrack?.id }
            if (idx >= 0) idx + 1 else 0
        }

        AlertDialog.Builder(this)
            .setTitle("Pilih Subtitle Film")
            .setSingleChoiceItems(options.toTypedArray(), checkedItem) { dialog, which ->
                dialog.dismiss()
                if (which == 0) {
                    disableSubtitle()
                } else {
                    val track = availableSubtitles[which - 1]
                    applySubtitleTrack(track)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun applySubtitleTrack(track: SubtitleTrack) {
        val player = exoPlayer ?: return
        if (currentMediaUrl.isBlank()) return

        Toast.makeText(this, "Memuat subtitle ${track.displayLanguage}...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val subFile = SubtitleRepository.downloadAndValidateSubtitle(this@PlayerActivity, track)
            if (subFile == null || !subFile.exists() || subFile.length() < 30) {
                // Respons API salah, kosong, HTML, atau raw JSON -> Jangan rusak pemutaran film!
                Toast.makeText(
                    this@PlayerActivity,
                    "Subtitle tidak tersedia atau format tidak valid.",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            selectedSubtitleTrack = track
            binding.btnSelectSubtitle.text = "Sub: ${track.language.uppercase()}"

            // Terapkan ke ExoPlayer dengan mempertahankan posisi pemutaran saat ini
            val currentPos = player.currentPosition
            val playWhenReady = player.playWhenReady

            val mimeType = if (track.format == "vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                .setMimeType(mimeType)
                .setLanguage(track.language)
                .setLabel(track.displayLanguage)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()

            val mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(currentMediaUrl))
                .setSubtitleConfigurations(listOf(subConfig))
                .build()

            player.setMediaItem(mediaItem, currentPos)
            player.playWhenReady = playWhenReady
            Toast.makeText(this@PlayerActivity, "Subtitle aktif: ${track.displayLanguage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun disableSubtitle() {
        val player = exoPlayer ?: return
        if (currentMediaUrl.isBlank()) return

        selectedSubtitleTrack = null
        binding.btnSelectSubtitle.text = "Subtitle ▾"

        val currentPos = player.currentPosition
        val playWhenReady = player.playWhenReady

        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(currentMediaUrl))
            .build()

        player.setMediaItem(mediaItem, currentPos)
        player.playWhenReady = playWhenReady
        Toast.makeText(this, "Subtitle dinonaktifkan", Toast.LENGTH_SHORT).show()
    }

    private fun savePlaybackProgress() {
        val player = exoPlayer ?: return
        val id = tmdbId ?: return
        val pos = player.currentPosition
        val dur = player.duration

        if (dur > 0) {
            val percent = (pos * 100 / dur).toInt()
            if (percent >= 90) {
                com.cinemahub.app.core.progress.WatchProgressManager.removeProgress(this, id)
            } else if (pos >= 3000) {
                com.cinemahub.app.core.progress.WatchProgressManager.saveProgress(
                    context = this,
                    movieId = id,
                    title = movieTitle,
                    posterUrl = posterUrl,
                    backdropUrl = backdropUrl,
                    positionMs = pos,
                    durationMs = dur
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        savePlaybackProgress()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        binding.layoutPlayerLoading.animate().cancel()
        savePlaybackProgress()
        exoPlayer?.release()
        exoPlayer = null
        binding.wvPlayer.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
    }
}
