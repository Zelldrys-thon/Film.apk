package com.cinemahub.app.core.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.Interpolator
import androidx.core.view.animation.PathInterpolatorCompat

/**
 * Sistem Motion Global CinemaHub (GPU-accelerated: transform & opacity only).
 * Menghormati preferensi system reduced-motion (ANIMATOR_DURATION_SCALE == 0).
 */
object CinemaAnimations {

    const val DURATION_MICRO = 140L
    const val DURATION_COMPONENT = 220L
    const val DURATION_FLOATING = 280L
    const val DURATION_PAGE = 260L

    // Cubic-bezier ease-out sinematik (halus di akhir, tanpa pantulan berlebihan)
    private val easeOutCinematic: Interpolator = PathInterpolatorCompat.create(0.22f, 1f, 0.36f, 1f)
    private val easeInCinematic: Interpolator = PathInterpolatorCompat.create(0.4f, 0f, 1f, 1f)

    fun isReducedMotionEnabled(context: Context?): Boolean {
        if (!ValueAnimator.areAnimatorsEnabled()) return true
        if (context == null) return false
        return try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale == 0f
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Efek micro-interaction (140ms) untuk sentuhan & hover pointer.
     * Perangkat sentuh hanya mendapat press feedback; hover hanya aktif untuk mouse/trackpad.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachPressEffect(view: View, pressedScale: Float = 0.96f) {
        view.setOnTouchListener { v, event ->
            val dur = if (isReducedMotionEnabled(v.context)) 0L else DURATION_MICRO
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(dur)
                        .setInterpolator(easeOutCinematic)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(dur)
                        .setInterpolator(easeOutCinematic)
                        .start()
                }
            }
            false
        }

        view.setOnHoverListener { v, event ->
            val dur = if (isReducedMotionEnabled(v.context)) 0L else DURATION_MICRO
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> {
                    v.animate()
                        .scaleX(1.025f)
                        .scaleY(1.025f)
                        .translationZ(6f)
                        .setDuration(dur)
                        .setInterpolator(easeOutCinematic)
                        .start()
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationZ(0f)
                        .setDuration(dur)
                        .setInterpolator(easeOutCinematic)
                        .start()
                }
            }
            false
        }
    }

    /**
     * Transisi masuk Floating Window (scale 0.94 -> 1.0 + alpha 0 -> 1 + backdrop dim).
     */
    fun animateFloatingWindowIn(backdrop: View?, windowCard: View) {
        if (isReducedMotionEnabled(windowCard.context)) {
            backdrop?.alpha = 1f
            windowCard.alpha = 1f
            windowCard.scaleX = 1f
            windowCard.scaleY = 1f
            windowCard.translationY = 0f
            return
        }

        backdrop?.let {
            it.alpha = 0f
            it.animate()
                .alpha(1f)
                .setDuration(DURATION_FLOATING)
                .setInterpolator(easeOutCinematic)
                .start()
        }

        windowCard.alpha = 0f
        windowCard.scaleX = 0.94f
        windowCard.scaleY = 0.94f
        windowCard.translationY = 18f
        windowCard.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(DURATION_FLOATING)
            .setInterpolator(easeOutCinematic)
            .start()
    }

    /**
     * Transisi keluar Floating Window kembali dengan halus.
     */
    fun animateFloatingWindowOut(backdrop: View?, windowCard: View, onEnd: () -> Unit) {
        if (isReducedMotionEnabled(windowCard.context)) {
            onEnd()
            return
        }

        backdrop?.animate()
            ?.alpha(0f)
            ?.setDuration(DURATION_COMPONENT)
            ?.setInterpolator(easeInCinematic)
            ?.start()

        windowCard.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .translationY(14f)
            .setDuration(DURATION_COMPONENT)
            .setInterpolator(easeInCinematic)
            .withEndAction(onEnd)
            .start()
    }

    /**
     * Transisi pendek untuk floating navigation / dropdown panel (180-220ms).
     */
    fun animateDropdownIn(panel: View) {
        panel.visibility = View.VISIBLE
        if (isReducedMotionEnabled(panel.context)) {
            panel.alpha = 1f
            panel.translationY = 0f
            return
        }
        panel.alpha = 0f
        panel.translationY = -12f
        panel.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(DURATION_COMPONENT)
            .setInterpolator(easeOutCinematic)
            .start()
    }

    fun animateDropdownOut(panel: View, onEnd: (() -> Unit)? = null) {
        if (isReducedMotionEnabled(panel.context)) {
            panel.visibility = View.GONE
            onEnd?.invoke()
            return
        }
        panel.animate()
            .alpha(0f)
            .translationY(-10f)
            .setDuration(DURATION_MICRO)
            .setInterpolator(easeInCinematic)
            .withEndAction {
                panel.visibility = View.GONE
                onEnd?.invoke()
            }
            .start()
    }

    /**
     * Staggered entrance ringan untuk item daftar (dibatasi maksimal 6 item awal agar scroll tetap ringan).
     */
    fun animateItemEntrance(view: View, position: Int, maxStaggerItems: Int = 6) {
        if (isReducedMotionEnabled(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val delay = (position.coerceAtMost(maxStaggerItems) * 28L)
        view.alpha = 0f
        view.translationY = 16f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delay)
            .setDuration(DURATION_COMPONENT)
            .setInterpolator(easeOutCinematic)
            .start()
    }

    /**
     * Smooth reveal untuk kontainer halaman.
     */
    fun animatePageReveal(view: View, durationMs: Long = DURATION_PAGE) {
        if (isReducedMotionEnabled(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = 12f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(durationMs)
            .setInterpolator(easeOutCinematic)
            .start()
    }

    /**
     * Animasi skeleton loading berbasis opacity saja.
     */
    fun startSkeletonPulse(view: View) {
        stopSkeletonPulse(view)
        if (isReducedMotionEnabled(view.context)) {
            view.alpha = 0.65f
            return
        }
        val animator = ObjectAnimator.ofFloat(view, View.ALPHA, 0.38f, 0.82f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = easeOutCinematic
        }
        view.setTag(TAG_SKELETON_ANIMATOR, animator)
        animator.start()
    }

    fun stopSkeletonPulse(view: View) {
        val existing = view.getTag(TAG_SKELETON_ANIMATOR) as? ObjectAnimator
        existing?.cancel()
        view.setTag(TAG_SKELETON_ANIMATOR, null)
        view.alpha = 1f
    }

    private const val TAG_SKELETON_ANIMATOR = 0x5A01B203
}
