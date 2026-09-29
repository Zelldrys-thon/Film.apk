package com.cinemahub.app.ui.player

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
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

    @SuppressLint("SetJavaScriptEnabled")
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

        setupWebView()
        setupListeners()

        val servers = streamResponse?.servers.orEmpty()
        if (servers.isNotEmpty()) {
            loadServer(0)
        } else {
            Toast.makeText(this, "Tidak ada server video yang tersedia", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val webView = binding.wvPlayer
        val settings = webView.settings

        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.databaseEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.allowFileAccess = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 80) {
                    binding.pbPlayerLoading.visibility = View.GONE
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                binding.pbPlayerLoading.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                binding.pbPlayerLoading.visibility = View.GONE
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val urlString = uri.toString().lowercase()

                // Smart AdBlocker / Pop-up Blocker:
                // Blokir skema non-http(s) seperti intent://, market://, whatsapp://, tel://
                val scheme = uri.scheme?.lowercase() ?: ""
                if (scheme != "http" && scheme != "https") {
                    return true // Block redirect
                }

                // Blokir domain iklan, popunder, dan judi yang sering ada di free hoster
                val adKeywords = listOf(
                    "adclick", "popads", "bet", "slot", "judi", "casino",
                    "tracker", "analytics", "doubleclick", "syndication", "direct-link"
                )

                val host = uri.host?.lowercase() ?: ""
                if (adKeywords.any { host.contains(it) || urlString.contains(it) }) {
                    return true // Block ad redirect
                }

                return false // Izinkan player memuat video
            }
        }
    }

    private fun setupListeners() {
        binding.btnPlayerBack.setOnClickListener {
            finish()
        }

        binding.btnSwitchServer.setOnClickListener {
            showServerSelectionDialog()
        }
    }

    private fun loadServer(index: Int) {
        val servers = streamResponse?.servers.orEmpty()
        if (index in servers.indices) {
            currentServerIndex = index
            val server = servers[index]

            binding.tvPlayerServerName.text = "Memutar: ${server.name}"
            binding.pbPlayerLoading.visibility = View.VISIBLE
            binding.wvPlayer.loadUrl(server.url)
        }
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

    private fun enableImmersiveMode() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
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

    override fun onDestroy() {
        binding.wvPlayer.apply {
            stopLoading()
            loadUrl("about:blank")
            clearHistory()
            removeAllViews()
            destroy()
        }
        super.onDestroy()
    }
}
