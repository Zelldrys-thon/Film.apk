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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.datasource.DefaultDataSource
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.StreamServer
import com.cinemahub.app.databinding.ActivityPlayerBinding

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MOVIE_TITLE = "extra_movie_title"
        const val EXTRA_STREAM_RESPONSE = "extra_stream_response"
    }

    private lateinit var binding: ActivityPlayerBinding
    private var streamResponse: StreamResponse? = null
    private var currentServerIndex = 0
    private var exoPlayer: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        enableImmersiveMode()

        val movieTitle = intent.getStringExtra(EXTRA_MOVIE_TITLE) ?: "Film Bioskop"
        streamResponse = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getSerializableExtra(EXTRA_STREAM_RESPONSE, StreamResponse::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getSerializableExtra(EXTRA_STREAM_RESPONSE) as? StreamResponse
        }

        binding.tvPlayerTitle.text = movieTitle

        setupExoPlayer()
        setupListeners()

        val servers = streamResponse?.servers.orEmpty()
        if (servers.isNotEmpty()) {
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

    private fun setupExoPlayer() {
        val player = ExoPlayer.Builder(this).build()
        binding.exoPlayerView.player = player

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        binding.pbPlayerLoading.visibility = View.VISIBLE
                        binding.layoutPlayerError.visibility = View.GONE
                    }
                    Player.STATE_READY -> {
                        binding.pbPlayerLoading.visibility = View.GONE
                        binding.layoutPlayerError.visibility = View.GONE
                    }
                    Player.STATE_ENDED -> {
                        binding.pbPlayerLoading.visibility = View.GONE
                    }
                    Player.STATE_IDLE -> {
                        // Idle state
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                binding.pbPlayerLoading.visibility = View.GONE
                binding.layoutPlayerError.visibility = View.VISIBLE
                binding.tvPlayerErrorDesc.text = "Gagal memutar stream (${error.errorCodeName}). Silakan coba server cadangan."
            }
        })

        exoPlayer = player
    }

    private fun setupListeners() {
        binding.btnPlayerBack.setOnClickListener {
            finish()
        }

        binding.btnSwitchServer.setOnClickListener {
            showServerSelectionDialog()
        }

        binding.btnRetrySwitchServer.setOnClickListener {
            showServerSelectionDialog()
        }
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
        binding.pbPlayerLoading.visibility = View.VISIBLE

        val uri = Uri.parse(url)
        val mediaItem = MediaItem.fromUri(uri)

        player.setMediaItem(mediaItem)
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
                binding.pbPlayerLoading.visibility = View.GONE

                // Injeksi script untuk mematikan popup window dan menghapus banner iklan/e-commerce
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
                        setInterval(removeAds, 2000);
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
        binding.pbPlayerLoading.visibility = View.VISIBLE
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

    override fun onPause() {
        super.onPause()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        exoPlayer?.release()
        exoPlayer = null
        binding.wvPlayer.destroy()
    }
}
