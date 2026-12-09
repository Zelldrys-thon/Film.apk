package com.cinemahub.app.core.player

import android.content.Context
import android.content.Intent
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.VideoQualityStream
import com.cinemahub.app.ui.player.PlayerActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pengelola sesi ExoPlayer persisten untuk mendukung transisi mulus antara
 * Player layar penuh dan Floating Mini-Player saat pengguna berpindah halaman.
 */
object PlaybackSessionManager {

    data class SessionMeta(
        val movieTitle: String,
        val subjectId: String?,
        val detailPath: String,
        val season: Int,
        val episode: Int,
        val imdbId: String?,
        val movieYear: Int?,
        val posterUrl: String,
        val backdropUrl: String,
        val streamResponse: StreamResponse?,
        val activeQuality: VideoQualityStream?,
        val activePlaybackUrl: String?
    )

    private var player: ExoPlayer? = null
    private var sessionMeta: SessionMeta? = null

    private val _isMinimizedFlow = MutableStateFlow(false)
    val isMinimizedFlow: StateFlow<Boolean> = _isMinimizedFlow.asStateFlow()

    private val _isPlayingFlow = MutableStateFlow(false)
    val isPlayingFlow: StateFlow<Boolean> = _isPlayingFlow.asStateFlow()

    private val sharedListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlayingFlow.value = isPlaying
        }

        override fun onPlayerError(error: PlaybackException) {
            _isPlayingFlow.value = false
        }
    }

    fun attachPlayer(newPlayer: ExoPlayer, meta: SessionMeta) {
        if (player != null && player !== newPlayer) {
            player?.removeListener(sharedListener)
            player?.release()
        }
        player = newPlayer
        sessionMeta = meta
        newPlayer.removeListener(sharedListener)
        newPlayer.addListener(sharedListener)
        _isPlayingFlow.value = newPlayer.isPlaying
        _isMinimizedFlow.value = false
    }

    fun updateMeta(meta: SessionMeta) {
        sessionMeta = meta
    }

    fun getPlayer(): ExoPlayer? = player

    fun getMeta(): SessionMeta? = sessionMeta

    fun hasActiveSession(): Boolean = player != null && sessionMeta != null

    fun minimize() {
        if (player != null && sessionMeta != null) {
            _isMinimizedFlow.value = true
        }
    }

    fun restoreToFullscreen(context: Context) {
        val meta = sessionMeta ?: return
        _isMinimizedFlow.value = false
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_MOVIE_TITLE, meta.movieTitle)
            putExtra(PlayerActivity.EXTRA_TMDB_ID, meta.subjectId)
            putExtra(PlayerActivity.EXTRA_DETAIL_PATH, meta.detailPath)
            putExtra(PlayerActivity.EXTRA_SEASON, meta.season)
            putExtra(PlayerActivity.EXTRA_EPISODE, meta.episode)
            putExtra(PlayerActivity.EXTRA_IMDB_ID, meta.imdbId)
            meta.movieYear?.let { putExtra(PlayerActivity.EXTRA_MOVIE_YEAR, it) }
            putExtra(PlayerActivity.EXTRA_POSTER_URL, meta.posterUrl)
            putExtra(PlayerActivity.EXTRA_BACKDROP_URL, meta.backdropUrl)
            putExtra(PlayerActivity.EXTRA_STREAM_RESPONSE, meta.streamResponse)
            putExtra(PlayerActivity.EXTRA_RESTORE_SESSION, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun togglePlayPause() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
        } else {
            p.play()
        }
    }

    fun releaseSession() {
        player?.removeListener(sharedListener)
        player?.release()
        player = null
        sessionMeta = null
        _isPlayingFlow.value = false
        _isMinimizedFlow.value = false
    }
}
