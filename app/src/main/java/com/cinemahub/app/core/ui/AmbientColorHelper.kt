package com.cinemahub.app.core.ui

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap

/**
 * Mengekstrak warna ambient gelap-sinematik dari artwork film secara ringan
 * tanpa dependency tambahan, lalu menganimasikan transisi warna latar belakangnya.
 */
object AmbientColorHelper {

    private const val TAG_LAST_COLOR = 0x5A02C101
    private const val TAG_ANIMATOR = 0x5A02C102
    private const val DEFAULT_AMBIENT = 0xFF12263C.toInt()

    /**
     * Menghitung warna ambient sinematik dari array ARGB piksel yang telah di-downsample.
     * Menjaga saturasi moderat dan lightness rendah agar teks terang tetap kontras tinggi.
     */
    fun computeAmbientColor(argbPixels: IntArray, fallbackColor: Int = DEFAULT_AMBIENT): Int {
        if (argbPixels.isEmpty()) return fallbackColor

        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0L

        for (px in argbPixels) {
            val a = Color.alpha(px)
            if (a < 180) continue
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            // Abaikan piksel terlalu gelap/putih agar warna khas film lebih terasa
            val lum = (r + g + b) / 3
            if (lum < 22 || lum > 238) continue
            rSum += r
            gSum += g
            bSum += b
            count++
        }

        if (count == 0L) return fallbackColor

        val rawColor = Color.rgb(
            (rSum / count).toInt().coerceIn(0, 255),
            (gSum / count).toInt().coerceIn(0, 255),
            (bSum / count).toInt().coerceIn(0, 255)
        )

        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(rawColor, hsl)
        hsl[1] = (hsl[1] * 1.15f).coerceIn(0.28f, 0.72f)
        hsl[2] = hsl[2].coerceIn(0.16f, 0.28f)
        return ColorUtils.HSLToColor(hsl)
    }

    fun extractFromDrawable(drawable: Drawable?): Int {
        if (drawable == null) return DEFAULT_AMBIENT
        return try {
            val bmp = (drawable as? BitmapDrawable)?.bitmap
                ?: drawable.toBitmap(width = 16, height = 16)
            val scaled = if (bmp.width > 16 || bmp.height > 16) {
                android.graphics.Bitmap.createScaledBitmap(bmp, 16, 16, true)
            } else {
                bmp
            }
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            if (scaled !== bmp) scaled.recycle()
            computeAmbientColor(pixels)
        } catch (_: Exception) {
            DEFAULT_AMBIENT
        }
    }

    fun animateAmbientBackdrop(targetView: View, drawable: Drawable?, baseBottomColor: Int = 0xFF080A10.toInt()) {
        val nextColor = extractFromDrawable(drawable)
        val prevColor = (targetView.getTag(TAG_LAST_COLOR) as? Int) ?: DEFAULT_AMBIENT

        (targetView.getTag(TAG_ANIMATOR) as? ValueAnimator)?.cancel()

        if (CinemaAnimations.isReducedMotionEnabled(targetView.context)) {
            applyGradient(targetView, nextColor, baseBottomColor)
            targetView.setTag(TAG_LAST_COLOR, nextColor)
            return
        }

        val animator = ValueAnimator.ofArgb(prevColor, nextColor).apply {
            duration = 420L
            addUpdateListener { anim ->
                val c = anim.animatedValue as Int
                applyGradient(targetView, c, baseBottomColor)
            }
        }
        targetView.setTag(TAG_LAST_COLOR, nextColor)
        targetView.setTag(TAG_ANIMATOR, animator)
        animator.start()
    }

    private fun applyGradient(view: View, topAmbientColor: Int, bottomColor: Int) {
        val softMid = ColorUtils.blendARGB(topAmbientColor, bottomColor, 0.58f)
        view.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(topAmbientColor, 185),
                ColorUtils.setAlphaComponent(softMid, 225),
                bottomColor
            )
        )
    }
}
