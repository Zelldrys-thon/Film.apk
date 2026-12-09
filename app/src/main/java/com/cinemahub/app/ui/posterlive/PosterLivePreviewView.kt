package com.cinemahub.app.ui.posterlive

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import com.cinemahub.app.core.ui.CinemaAnimations
import kotlin.math.hypot
import kotlin.math.max

/**
 * Live 9:16 preview canvas interaktif untuk Poster Live:
 * - Ketuk kartu kosong untuk memilih Foto / Film.
 * - Ketuk layer yang sudah terisi untuk memilihnya, lalu edit scale & posisi langsung di poster
 *   (drag badan layer untuk pindah posisi, drag titik sudut atau pinch 2 jari untuk ubah scale).
 */
class PosterLivePreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var state = PosterLiveRenderer.RenderState()
    private var selectedTarget: PosterLiveRenderer.HitTarget? = null
    private var progress: Float = 0f
    private var animator: ValueAnimator? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var isDragging = false
    private var isCornerResizing = false
    private var resizeStartDist = 1f
    private var resizeStartScale = 1f
    private var resizeCenterX = 0f
    private var resizeCenterY = 0f
    private var didPinch = false
    private var activeDragTarget: PosterLiveRenderer.HitTarget? = null

    var onPhotoTap: (() -> Unit)? = null
    var onCardTap: ((Int) -> Unit)? = null
    var onEmptyTap: (() -> Unit)? = null
    var onLayerAutoSelect: ((PosterLiveRenderer.HitTarget) -> Unit)? = null
    var onLayerTransformChanged: ((PosterLiveRenderer.HitTarget, PosterLiveRenderer.LayerTransform) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                val target = activeDragTarget ?: selectedTarget ?: findFilledTargetAt(detector.focusX, detector.focusY)
                if (target != null && isTargetFilled(target)) {
                    activeDragTarget = target
                    isCornerResizing = false
                    didPinch = true
                    onLayerAutoSelect?.invoke(target)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                return false
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val target = activeDragTarget ?: return false
                val current = getTransformFor(target)
                val updated = current.copy(scale = current.scale * detector.scaleFactor).clamped()
                onLayerTransformChanged?.invoke(target, updated)
                return true
            }
        }
    )

    fun setRenderState(newState: PosterLiveRenderer.RenderState) {
        this.state = newState
        invalidate()
    }

    fun setSelectedTarget(target: PosterLiveRenderer.HitTarget?) {
        this.selectedTarget = target
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startLoop()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    private fun startLoop() {
        if (CinemaAnimations.isReducedMotionEnabled(context)) {
            progress = 0.12f
            invalidate()
            return
        }
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 10_000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                progress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopLoop() {
        animator?.cancel()
        animator = null
    }

    private fun isTargetFilled(target: PosterLiveRenderer.HitTarget): Boolean {
        return when (target) {
            is PosterLiveRenderer.HitTarget.Photo -> state.subjectBitmap != null && !state.subjectBitmap!!.isRecycled
            is PosterLiveRenderer.HitTarget.Card -> state.cards.getOrNull(target.slotIndex)?.isEmpty == false
        }
    }

    private fun findFilledTargetAt(x: Float, y: Float): PosterLiveRenderer.HitTarget? {
        val hit = PosterLiveRenderer.hitTest(x, y, width, height, state, progress) ?: return null
        return if (isTargetFilled(hit)) hit else null
    }

    private fun getTransformFor(target: PosterLiveRenderer.HitTarget): PosterLiveRenderer.LayerTransform {
        return when (target) {
            is PosterLiveRenderer.HitTarget.Photo -> state.photoTransform
            is PosterLiveRenderer.HitTarget.Card -> state.cardTransforms.getOrElse(target.slotIndex) { PosterLiveRenderer.LayerTransform() }
        }
    }

    private fun isNearSelectedCorner(x: Float, y: Float): Boolean {
        val sel = selectedTarget ?: return false
        if (!isTargetFilled(sel)) return false
        val corners = PosterLiveRenderer.getSelectedCornerPoints(width, height, state, progress, sel)
        val hitRadius = max(36f, width * 0.085f)
        return corners.any { (cx, cy) -> hypot(x - cx, y - cy) <= hitRadius }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                isDragging = false
                isCornerResizing = false
                didPinch = false

                val sel = selectedTarget
                if (sel != null && isTargetFilled(sel) && isNearSelectedCorner(event.x, event.y)) {
                    val center = PosterLiveRenderer.getLayerCenter(width, height, state, progress, sel)
                    if (center != null) {
                        activeDragTarget = sel
                        isCornerResizing = true
                        resizeCenterX = center.first
                        resizeCenterY = center.second
                        resizeStartDist = max(24f, hypot(event.x - resizeCenterX, event.y - resizeCenterY))
                        resizeStartScale = getTransformFor(sel).scale
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }

                activeDragTarget = findFilledTargetAt(event.x, event.y)
                if (activeDragTarget != null) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val fallback = activeDragTarget ?: selectedTarget
                if (fallback != null && isTargetFilled(fallback)) {
                    activeDragTarget = fallback
                    isCornerResizing = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val target = activeDragTarget
                    if (target != null && isTargetFilled(target) && width > 0 && height > 0) {
                        val moved = hypot(event.x - downX, event.y - downY)
                        if (!isDragging && moved > touchSlop) {
                            isDragging = true
                            onLayerAutoSelect?.invoke(target)
                        }
                        if (isDragging) {
                            if (isCornerResizing) {
                                val dist = max(16f, hypot(event.x - resizeCenterX, event.y - resizeCenterY))
                                val ratio = dist / resizeStartDist
                                val current = getTransformFor(target)
                                val updated = current.copy(scale = resizeStartScale * ratio).clamped()
                                onLayerTransformChanged?.invoke(target, updated)
                            } else {
                                val dx = (event.x - lastX) / width.toFloat()
                                val dy = (event.y - lastY) / height.toFloat()
                                val current = getTransformFor(target)
                                val updated = current.copy(
                                    offsetX = current.offsetX + dx,
                                    offsetY = current.offsetY + dy
                                ).clamped()
                                onLayerTransformChanged?.invoke(target, updated)
                            }
                        }
                    }
                }
                lastX = event.x
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_UP && !isDragging && !didPinch) {
                    val moved = hypot(event.x - downX, event.y - downY)
                    if (moved < maxOf(28f, touchSlop * 1.5f)) {
                        val target = PosterLiveRenderer.hitTest(event.x, event.y, width, height, state, progress)
                        when (target) {
                            is PosterLiveRenderer.HitTarget.Photo -> onPhotoTap?.invoke()
                            is PosterLiveRenderer.HitTarget.Card -> onCardTap?.invoke(target.slotIndex)
                            null -> onEmptyTap?.invoke()
                        }
                        performClick()
                    }
                }
                isDragging = false
                isCornerResizing = false
                didPinch = false
                activeDragTarget = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        PosterLiveRenderer.drawFrame(canvas, width, height, state, progress, selectedTarget)
    }
}
