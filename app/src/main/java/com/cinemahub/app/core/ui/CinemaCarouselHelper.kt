package com.cinemahub.app.core.ui

import android.view.View
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import kotlin.math.abs

/**
 * Mengubah RecyclerView horizontal menjadi Carousel Film interaktif dengan
 * smooth momentum snapping, subtle depth scale, dan crisp VPLUS white outline focus.
 */
object CinemaCarouselHelper {

    fun attach(recyclerView: RecyclerView, enableScaleDepth: Boolean = true) {
        if (recyclerView.onFlingListener == null) {
            LinearSnapHelper().attachToRecyclerView(recyclerView)
        }

        if (!enableScaleDepth) return

        val strokeIdle = (1f * recyclerView.resources.displayMetrics.density).toInt()
        val strokeActive = (1.6f * recyclerView.resources.displayMetrics.density).toInt()

        val applyDepth: () -> Unit = {
            val anchorX = recyclerView.paddingStart + 82f * recyclerView.resources.displayMetrics.density
            val maxDist = (recyclerView.width * 0.7f).coerceAtLeast(1f)
            val reduced = CinemaAnimations.isReducedMotionEnabled(recyclerView.context)

            var bestIdx = -1
            var bestDist = Float.MAX_VALUE
            for (i in 0 until recyclerView.childCount) {
                val child: View = recyclerView.getChildAt(i)
                val childCenter = (child.left + child.right) / 2f
                val d = abs(childCenter - anchorX)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }

            for (i in 0 until recyclerView.childCount) {
                val child: View = recyclerView.getChildAt(i)
                val childCenter = (child.left + child.right) / 2f
                val distRatio = (abs(childCenter - anchorX) / maxDist).coerceIn(0f, 1f)
                if (!reduced) {
                    val scale = 1f - (distRatio * 0.045f)
                    val alpha = 1f - (distRatio * 0.14f)
                    child.scaleX = scale
                    child.scaleY = scale
                    child.alpha = alpha
                }
                if (child is MaterialCardView) {
                    val isFocused = i == bestIdx
                    child.strokeColor = if (isFocused) 0xEBFFFFFF.toInt() else 0x22FFFFFF
                    child.strokeWidth = if (isFocused) strokeActive else strokeIdle
                }
            }
        }

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                applyDepth()
            }
        })
        recyclerView.post { applyDepth() }
    }
}
