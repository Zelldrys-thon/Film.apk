package com.cinemahub.app.core.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Kumpulan utilitas animasi ringan berbasis transform & opacity (GPU-accelerated)
 * untuk pengalaman sinematik modern tanpa membebani main thread.
 */
object CinemaAnimations {

    private val decelerate = DecelerateInterpolator(1.6f)
    private val overshoot = OvershootInterpolator(1.4f)

    /**
     * Efek micro-interaction (scale halus) saat kartu atau tombol ditekan / di-hover.
     * Menggunakan ViewPropertyAnimator (GPU layer) tanpa alokasi objek berlebih.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachPressEffect(view: View, pressedScale: Float = 0.96f) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(110L)
                        .setInterpolator(decelerate)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(160L)
                        .setInterpolator(overshoot)
                        .start()
                }
            }
            false // Jangan telan event agar OnClickListener tetap berjalan normal
        }

        // Dukungan hover untuk perangkat desktop / tablet / Chromebook dengan mouse/trackpad
        view.setOnHoverListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> {
                    v.animate()
                        .scaleX(1.03f)
                        .scaleY(1.03f)
                        .translationZ(6f)
                        .setDuration(150L)
                        .setInterpolator(decelerate)
                        .start()
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationZ(0f)
                        .setDuration(150L)
                        .setInterpolator(decelerate)
                        .start()
                }
            }
            false
        }
    }

    /**
     * Staggered fade + slide-up ringan saat item daftar pertama kali muncul.
     */
    fun animateItemEntrance(view: View, position: Int, maxStaggerItems: Int = 6) {
        val delay = (position.coerceAtMost(maxStaggerItems) * 35L)
        view.alpha = 0f
        view.translationY = 22f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(delay)
            .setDuration(260L)
            .setInterpolator(decelerate)
            .start()
    }

    /**
     * Smooth reveal untuk kontainer halaman atau detail film.
     */
    fun animatePageReveal(view: View, durationMs: Long = 280L) {
        view.alpha = 0f
        view.translationY = 14f
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(durationMs)
            .setInterpolator(decelerate)
            .start()
    }

    /**
     * Animasi skeleton pulse halus (opacity only) untuk loading state tanpa dependency tambahan.
     * Menyimpan referensi animator di tag view agar selalu dapat dihentikan tanpa memory leak.
     */
    fun startSkeletonPulse(view: View) {
        stopSkeletonPulse(view)
        val animator = ObjectAnimator.ofFloat(view, View.ALPHA, 0.35f, 0.85f).apply {
            duration = 850L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = decelerate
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
