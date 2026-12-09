package com.cinemahub.app.ui.posterlive

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Renderer Poster Live:
 * - Mendukung berbagai tema gradient latar belakang (Studio Hitam, Merah Sinema, Biru Neon, dll).
 * - Mendukung pengaturan scale dan posisi (X/Y) per-layer untuk Foto Kamu & 4 Kartu Film.
 * - Urutan layer: (1) Background Theme -> (2) 4 Kartu Kaca Film -> (3) Foto Kamu di depan kartu.
 */
object PosterLiveRenderer {

    enum class BgTheme(
        val id: String,
        val label: String,
        val topColor: Int,
        val midColor: Int,
        val bottomColor: Int,
        val glowColor: Int,
        val swatchStart: Int,
        val swatchEnd: Int,
        val accentHex: Int = 0
    ) {
        STUDIO_BLACK(
            id = "studio_black",
            label = "Studio Hitam",
            topColor = 0xFF070910.toInt(),
            midColor = 0xFF111625.toInt(),
            bottomColor = 0xFF030407.toInt(),
            glowColor = 0xFF222D48.toInt(),
            swatchStart = 0xFF1F293D.toInt(),
            swatchEnd = 0xFF05070C.toInt()
        ),
        CRIMSON_CINEMA(
            id = "crimson_cinema",
            label = "Merah Sinema",
            topColor = 0xFF24060D.toInt(),
            midColor = 0xFF5C0F21.toInt(),
            bottomColor = 0xFF110306.toInt(),
            glowColor = 0xFFD92638.toInt(),
            swatchStart = 0xFFEF4444.toInt(),
            swatchEnd = 0xFF3B0712.toInt()
        ),
        CYBER_BLUE(
            id = "cyber_blue",
            label = "Biru Neon",
            topColor = 0xFF04142E.toInt(),
            midColor = 0xFF0B366B.toInt(),
            bottomColor = 0xFF020917.toInt(),
            glowColor = 0xFF0EA5E9.toInt(),
            swatchStart = 0xFF38BDF8.toInt(),
            swatchEnd = 0xFF082042.toInt()
        ),
        GALAXY_PURPLE(
            id = "galaxy_purple",
            label = "Ungu Galaksi",
            topColor = 0xFF180833.toInt(),
            midColor = 0xFF431675.toInt(),
            bottomColor = 0xFF0A0318.toInt(),
            glowColor = 0xFFA855F7.toInt(),
            swatchStart = 0xFFC084FC.toInt(),
            swatchEnd = 0xFF240B47.toInt()
        ),
        LUXURY_GOLD(
            id = "luxury_gold",
            label = "Emas Mewah",
            topColor = 0xFF1F1505.toInt(),
            midColor = 0xFF54390C.toInt(),
            bottomColor = 0xFF0C0802.toInt(),
            glowColor = 0xFFF59E0B.toInt(),
            swatchStart = 0xFFFBBF24.toInt(),
            swatchEnd = 0xFF362205.toInt()
        ),
        TROPICAL_SUNSET(
            id = "tropical_sunset",
            label = "Senja Tropis",
            topColor = 0xFF2E0B26.toInt(),
            midColor = 0xFF8C282B.toInt(),
            bottomColor = 0xFF160516.toInt(),
            glowColor = 0xFFF97316.toInt(),
            swatchStart = 0xFFFB923C.toInt(),
            swatchEnd = 0xFF5B1237.toInt(),
            accentHex = 0xFFEA580C.toInt()
        ),
        EMERALD_AURORA(
            id = "emerald_aurora",
            label = "Hijau Zamrud",
            topColor = 0xFF031F19.toInt(),
            midColor = 0xFF0B5240.toInt(),
            bottomColor = 0xFF020C0A.toInt(),
            glowColor = 0xFF10B981.toInt(),
            swatchStart = 0xFF34D399.toInt(),
            swatchEnd = 0xFF052E24.toInt()
        ),
        VAPORWAVE_PINK(
            id = "vaporwave_pink",
            label = "Pink Neon",
            topColor = 0xFF290726.toInt(),
            midColor = 0xFF6B145C.toInt(),
            bottomColor = 0xFF11041F.toInt(),
            glowColor = 0xFFEC4899.toInt(),
            swatchStart = 0xFFF472B6.toInt(),
            swatchEnd = 0xFF3B0A52.toInt(),
            accentHex = 0xFF8B5CF6.toInt()
        ),
        ARCTIC_ICE(
            id = "arctic_ice",
            label = "Es Arktik",
            topColor = 0xFF0B253E.toInt(),
            midColor = 0xFF1F5887.toInt(),
            bottomColor = 0xFF061321.toInt(),
            glowColor = 0xFF7DD3FC.toInt(),
            swatchStart = 0xFFBAE6FD.toInt(),
            swatchEnd = 0xFF0E3358.toInt()
        ),
        PRISM_AURORA(
            id = "prism_aurora",
            label = "Pelangi Aurora",
            topColor = 0xFF231047.toInt(),
            midColor = 0xFF0F596E.toInt(),
            bottomColor = 0xFF290B2A.toInt(),
            glowColor = 0xFF22D3EE.toInt(),
            swatchStart = 0xFF22D3EE.toInt(),
            swatchEnd = 0xFFEC4899.toInt(),
            accentHex = 0xFFA855F7.toInt()
        ),
        FIERY_AMBER(
            id = "fiery_amber",
            label = "Oranye Api",
            topColor = 0xFF2B0E03.toInt(),
            midColor = 0xFF7C2D12.toInt(),
            bottomColor = 0xFF140602.toInt(),
            glowColor = 0xFFFB923C.toInt(),
            swatchStart = 0xFFFB923C.toInt(),
            swatchEnd = 0xFF7C2D12.toInt()
        ),
        SILVER_NOIR(
            id = "silver_noir",
            label = "Perak Monokrom",
            topColor = 0xFF1E242E.toInt(),
            midColor = 0xFF3B4454.toInt(),
            bottomColor = 0xFF090B0E.toInt(),
            glowColor = 0xFF94A3B8.toInt(),
            swatchStart = 0xFFCBD5E1.toInt(),
            swatchEnd = 0xFF1E293B.toInt()
        )
    }

    sealed class HitTarget {
        data object Photo : HitTarget()
        data class Card(val slotIndex: Int) : HitTarget()
    }

    data class LayerTransform(
        val scale: Float = 1f,
        val offsetX: Float = 0f,
        val offsetY: Float = 0f
    ) {
        fun clamped(): LayerTransform = LayerTransform(
            scale = scale.coerceIn(0.35f, 2.40f),
            offsetX = offsetX.coerceIn(-0.55f, 0.55f),
            offsetY = offsetY.coerceIn(-0.55f, 0.55f)
        )
    }

    data class FilmCardItem(
        val title: String = "",
        val posterBitmap: Bitmap? = null
    ) {
        val isEmpty: Boolean get() = title.isBlank() && posterBitmap == null
    }

    data class RenderState(
        val subjectBitmap: Bitmap? = null,
        val cards: List<FilmCardItem> = List(4) { FilmCardItem() },
        val bgTheme: BgTheme = BgTheme.STUDIO_BLACK,
        val photoTransform: LayerTransform = LayerTransform(),
        val cardTransforms: List<LayerTransform> = List(4) { LayerTransform() }
    )

    private val subjectPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cardShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val posterBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141A2B.toInt() }
    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val subHintPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB8D6DCE8.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x77FFFFFF
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val selectionBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF38BDF8.toInt()
    }
    private val selectionHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
    }

    private data class SlotSpec(
        val xRatio: Float,
        val yRatio: Float,
        val baseTiltDeg: Float,
        val phaseRad: Float
    )

    private val cardSlots = listOf(
        SlotSpec(0.245f, 0.225f, -9.5f, 0.0f),
        SlotSpec(0.755f, 0.245f, 8.5f, 1.57f),
        SlotSpec(0.240f, 0.675f, 7.5f, 3.14f),
        SlotSpec(0.760f, 0.695f, -8.5f, 4.71f)
    )

    fun drawFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        state: RenderState,
        progress: Float,
        selectedTarget: HitTarget? = null
    ) {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val angle = (2.0 * PI * progress.toDouble()).toFloat()

        // 1. Latar Tema Gradient
        drawThemeBackground(canvas, w, h, state.bgTheme)

        // 2. Layer Kartu Film (DIBELAKANG Foto Kamu)
        val cards = state.cards
        for (i in 0 until minOf(4, cards.size)) {
            val tf = state.cardTransforms.getOrElse(i) { LayerTransform() }
            val isSelected = selectedTarget is HitTarget.Card && selectedTarget.slotIndex == i && !cards[i].isEmpty
            drawGlassCard(canvas, w, h, cards[i], cardSlots[i], i, angle, tf, isSelected)
        }

        // 3. Layer Foto Kamu (DI DEPAN Kartu Film)
        val subj = state.subjectBitmap
        if (subj != null && !subj.isRecycled) {
            val isSelected = selectedTarget is HitTarget.Photo
            drawSubject(canvas, w, h, subj, angle, state.bgTheme, state.photoTransform, isSelected)
        } else {
            drawPhotoPlaceholderCard(canvas, w, h)
        }

        // 4. Watermark halus
        footerPaint.textSize = w * 0.025f
        footerPaint.letterSpacing = 0.14f
        canvas.drawText("CINEHUB • POSTER LIVE", w * 0.5f, h * 0.968f, footerPaint)
    }

    /**
     * Menghitung target sentuhan (Foto Kamu di depan terlebih dahulu, lalu 4 kartu film di belakangnya).
     */
    fun hitTest(x: Float, y: Float, width: Int, height: Int, state: RenderState, progress: Float): HitTarget? {
        if (width <= 0 || height <= 0) return null
        val w = width.toFloat()
        val h = height.toFloat()
        val angle = (2.0 * PI * progress.toDouble()).toFloat()

        // Cek area Foto Kamu / kartu Foto Kamu (layer paling depan)
        val subj = state.subjectBitmap
        if (subj != null && !subj.isRecycled) {
            val subjRect = subjectDstRect(w, h, subj, angle, state.photoTransform)
            if (subjRect.contains(x, y)) return HitTarget.Photo
        } else {
            val cardRect = photoPlaceholderRect(w, h)
            if (cardRect.contains(x, y)) return HitTarget.Photo
        }

        // Cek 4 kartu kaca miring
        for (i in cardSlots.indices.reversed()) {
            val slot = cardSlots[i]
            val tf = state.cardTransforms.getOrElse(i) { LayerTransform() }
            val cx = cardCenterX(w, slot, angle, tf)
            val cy = cardCenterY(h, slot, angle, tf)
            val cardW = w * 0.365f * tf.scale
            val cardH = cardW * 1.44f
            val halfW = cardW * 0.5f
            val halfH = cardH * 0.5f
            val tiltRad = Math.toRadians(-(slot.baseTiltDeg + 2.2f * sin(angle + slot.phaseRad)).toDouble())

            val dx = x - cx
            val dy = y - cy
            val lx = (dx * cos(tiltRad) - dy * sin(tiltRad)).toFloat()
            val ly = (dx * sin(tiltRad) + dy * cos(tiltRad)).toFloat()
            if (lx in -halfW..halfW && ly in -halfH..halfH) {
                return HitTarget.Card(i)
            }
        }

        return null
    }

    private fun drawThemeBackground(canvas: Canvas, w: Float, h: Float, theme: BgTheme) {
        canvas.drawColor(theme.bottomColor)

        val baseColors = if (theme.accentHex != 0) {
            intArrayOf(theme.topColor, theme.midColor, theme.accentHex, theme.bottomColor)
        } else {
            intArrayOf(theme.topColor, theme.midColor, theme.bottomColor)
        }
        val baseStops = if (theme.accentHex != 0) {
            floatArrayOf(0f, 0.38f, 0.72f, 1f)
        } else {
            floatArrayOf(0f, 0.45f, 1f)
        }

        val linearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.85f, h,
                baseColors,
                baseStops,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, linearPaint)

        val glowAlpha70 = withAlpha(theme.glowColor, 0x6E)
        val glowAlpha25 = withAlpha(theme.glowColor, 0x26)
        val glowTransparent = withAlpha(theme.glowColor, 0x00)
        val studioGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                h * 0.42f,
                max(w, h) * 0.65f,
                intArrayOf(glowAlpha70, glowAlpha25, glowTransparent),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, studioGlowPaint)

        // Subtle vignette agar teks dan kartu tetap kontras
        val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f,
                h * 0.48f,
                max(w, h) * 0.78f,
                intArrayOf(0x00000000, 0x22000000, 0x7A000000),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, vignettePaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun photoPlaceholderRect(w: Float, h: Float): RectF {
        val cardW = w * 0.40f
        val cardH = cardW * 1.38f
        val left = (w - cardW) * 0.5f
        val top = (h - cardH) * 0.48f
        return RectF(left, top, left + cardW, top + cardH)
    }

    private fun drawPhotoPlaceholderCard(canvas: Canvas, w: Float, h: Float) {
        val rect = photoPlaceholderRect(w, h)
        val radius = rect.width() * 0.11f

        cardShadowPaint.color = 0x88000000.toInt()
        canvas.drawRoundRect(
            RectF(rect.left, rect.top + w * 0.02f, rect.right, rect.bottom + w * 0.035f),
            radius,
            radius,
            cardShadowPaint
        )

        cardGlassPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0xE01C253B.toInt(), 0xD4111726.toInt()),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, cardGlassPaint)

        cardBorderPaint.strokeWidth = max(2f, w * 0.003f)
        cardBorderPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0xB838BDF8.toInt(), 0x45FFFFFF, 0x9038BDF8.toInt()),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, cardBorderPaint)

        val cx = rect.centerX()
        val cy = rect.centerY() - rect.height() * 0.08f
        val r = rect.width() * 0.14f
        val circleBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2638BDF8 }
        canvas.drawCircle(cx, cy, r, circleBg)
        plusPaint.strokeWidth = max(3f, w * 0.005f)
        val arm = r * 0.46f
        canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint)

        val textW = (rect.width() * 0.84f).toInt().coerceAtLeast(10)
        titlePaint.textSize = rect.width() * 0.115f
        val head = StaticLayout.Builder.obtain("Foto Kamu", 0, "Foto Kamu".length, titlePaint, textW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        canvas.save()
        canvas.translate(rect.centerX() - textW * 0.5f, cy + r + rect.height() * 0.06f)
        head.draw(canvas)
        canvas.restore()

        val hint = "Ketuk untuk\nmasukkan foto"
        subHintPaint.textSize = rect.width() * 0.075f
        val sub = StaticLayout.Builder.obtain(hint, 0, hint.length, subHintPaint, textW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        canvas.save()
        canvas.translate(rect.centerX() - textW * 0.5f, cy + r + rect.height() * 0.15f)
        sub.draw(canvas)
        canvas.restore()
    }

    private fun subjectDstRect(
        w: Float,
        h: Float,
        subj: Bitmap,
        angle: Float,
        transform: LayerTransform
    ): RectF {
        val baseH = h * 0.82f
        val baseScale = baseH / subj.height.toFloat().coerceAtLeast(1f)
        val baseW = subj.width.toFloat() * baseScale
        val targetW = baseW * transform.scale
        val targetH = baseH * transform.scale
        val breathY = h * 0.006f * sin(angle)

        val baseCenterX = w * 0.5f
        val baseCenterY = h * 0.96f - baseH * 0.5f
        val cx = baseCenterX + w * transform.offsetX
        val cy = baseCenterY + h * transform.offsetY + breathY

        return RectF(
            cx - targetW * 0.5f,
            cy - targetH * 0.5f,
            cx + targetW * 0.5f,
            cy + targetH * 0.5f
        )
    }

    private fun drawSubject(
        canvas: Canvas,
        w: Float,
        h: Float,
        subj: Bitmap,
        angle: Float,
        theme: BgTheme,
        transform: LayerTransform,
        isSelected: Boolean
    ) {
        val dst = subjectDstRect(w, h, subj, angle, transform)

        // Subtle rim glow behind cutout so subject separates cleanly from cards behind it
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                dst.centerX(),
                dst.centerY(),
                max(dst.width(), w * 0.44f),
                intArrayOf(0x36000000, 0x00000000),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(dst.centerX(), dst.centerY(), max(dst.width() * 0.55f, w * 0.44f), glow)

        subjectPaint.colorFilter = null
        canvas.drawBitmap(subj, null, dst, subjectPaint)

        // Smooth floor fade matching active theme bottom color
        val fade0 = withAlpha(theme.bottomColor, 0x00)
        val fadeMid = withAlpha(theme.bottomColor, 0xCC)
        val fadeFull = withAlpha(theme.bottomColor, 0xFF)
        val floorFade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, h * 0.80f, 0f, h,
                intArrayOf(fade0, fadeMid, fadeFull),
                floatArrayOf(0f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, h * 0.80f, w, h, floorFade)

        if (isSelected) {
            drawSelectionOutline(canvas, dst, w, 14f)
        }
    }

    private fun cardCenterX(w: Float, slot: SlotSpec, angle: Float, transform: LayerTransform): Float {
        return w * (slot.xRatio + transform.offsetX) + (w * 0.014f * sin(angle + slot.phaseRad))
    }

    private fun cardCenterY(h: Float, slot: SlotSpec, angle: Float, transform: LayerTransform): Float {
        return h * (slot.yRatio + transform.offsetY) + (h * 0.016f * cos(angle + slot.phaseRad * 1.15f))
    }

    private fun drawGlassCard(
        canvas: Canvas,
        w: Float,
        h: Float,
        item: FilmCardItem,
        slot: SlotSpec,
        slotIndex: Int,
        angle: Float,
        transform: LayerTransform,
        isSelected: Boolean
    ) {
        val cx = cardCenterX(w, slot, angle, transform)
        val cy = cardCenterY(h, slot, angle, transform)
        val tilt = slot.baseTiltDeg + 2.2f * sin(angle + slot.phaseRad)

        val cardW = w * 0.365f * transform.scale
        val cardH = cardW * 1.44f
        val radius = cardW * 0.105f
        val halfW = cardW * 0.5f
        val halfH = cardH * 0.5f
        val rect = RectF(-halfW, -halfH, halfW, halfH)

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tilt)

        cardShadowPaint.color = 0x70000000
        canvas.drawRoundRect(
            RectF(rect.left, rect.top + cardW * 0.03f, rect.right, rect.bottom + cardW * 0.06f),
            radius,
            radius,
            cardShadowPaint
        )

        cardGlassPaint.shader = LinearGradient(
            -halfW, -halfH, halfW, halfH,
            intArrayOf(0xCC1C2438.toInt(), 0xB8111624.toInt(), 0xC80D111C.toInt()),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, cardGlassPaint)

        cardBorderPaint.strokeWidth = max(1.5f, w * 0.0024f)
        cardBorderPaint.shader = LinearGradient(
            -halfW, -halfH, halfW, halfH,
            intArrayOf(0x90FFFFFF.toInt(), 0x24FFFFFF, 0x55FFFFFF),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, cardBorderPaint)

        val pad = cardW * 0.072f
        val posterTop = -halfH + pad
        val posterBottom = halfH - cardH * 0.24f
        val posterRect = RectF(-halfW + pad, posterTop, halfW - pad, posterBottom)
        val posterRadius = radius * 0.65f

        canvas.save()
        val clipPath = Path().apply { addRoundRect(posterRect, posterRadius, posterRadius, Path.Direction.CW) }
        canvas.clipPath(clipPath)
        val bmp = item.posterBitmap
        if (bmp != null && !bmp.isRecycled) {
            val crop = centerCropBitmapRect(bmp.width, bmp.height, posterRect.width(), posterRect.height())
            canvas.drawBitmap(bmp, crop, posterRect, posterBitmapPaint)
        } else {
            canvas.drawRect(posterRect, placeholderPaint)
            val pcx = posterRect.centerX()
            val pcy = posterRect.centerY()
            val arm = cardW * 0.09f
            plusPaint.strokeWidth = max(2.5f, cardW * 0.011f)
            canvas.drawLine(pcx - arm, pcy, pcx + arm, pcy, plusPaint)
            canvas.drawLine(pcx, pcy - arm, pcx, pcy + arm, plusPaint)
        }
        canvas.restore()

        val label = if (item.title.isNotBlank()) item.title else "Pilih Film ${slotIndex + 1}"
        val textWidth = (cardW - pad * 2f).toInt().coerceAtLeast(10)
        titlePaint.textSize = max(6f, cardW * 0.088f)
        val layout = StaticLayout.Builder.obtain(label, 0, label.length, titlePaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 1.05f)
            .build()

        val textAreaTop = posterBottom + cardH * 0.032f
        val availableH = (halfH - pad * 0.7f) - textAreaTop
        val textOffsetY = textAreaTop + max(0f, (availableH - layout.height) * 0.45f)
        canvas.save()
        canvas.translate(-halfW + pad, textOffsetY)
        layout.draw(canvas)
        canvas.restore()

        if (isSelected) {
            drawSelectionOutline(canvas, rect, w, radius)
        }

        canvas.restore()
    }

    /**
     * Mengembalikan titik sudut layer yang sedang dipilih dalam koordinat canvas
     * untuk mendeteksi drag sudut (1-finger scale langsung di poster).
     */
    fun getSelectedCornerPoints(
        width: Int,
        height: Int,
        state: RenderState,
        progress: Float,
        target: HitTarget
    ): List<Pair<Float, Float>> {
        if (width <= 0 || height <= 0) return emptyList()
        val w = width.toFloat()
        val h = height.toFloat()
        val angle = (2.0 * PI * progress.toDouble()).toFloat()

        return when (target) {
            is HitTarget.Photo -> {
                val subj = state.subjectBitmap ?: return emptyList()
                if (subj.isRecycled) return emptyList()
                val dst = subjectDstRect(w, h, subj, angle, state.photoTransform)
                listOf(
                    dst.left to dst.top,
                    dst.right to dst.top,
                    dst.left to dst.bottom,
                    dst.right to dst.bottom
                )
            }
            is HitTarget.Card -> {
                val item = state.cards.getOrNull(target.slotIndex) ?: return emptyList()
                if (item.isEmpty) return emptyList()
                val slot = cardSlots.getOrNull(target.slotIndex) ?: return emptyList()
                val tf = state.cardTransforms.getOrElse(target.slotIndex) { LayerTransform() }
                val cx = cardCenterX(w, slot, angle, tf)
                val cy = cardCenterY(h, slot, angle, tf)
                val cardW = w * 0.365f * tf.scale
                val cardH = cardW * 1.44f
                val halfW = cardW * 0.5f
                val halfH = cardH * 0.5f
                val tiltRad = Math.toRadians((slot.baseTiltDeg + 2.2f * sin(angle + slot.phaseRad)).toDouble())
                val cosT = cos(tiltRad).toFloat()
                val sinT = sin(tiltRad).toFloat()

                val localCorners = listOf(
                    -halfW to -halfH,
                    halfW to -halfH,
                    -halfW to halfH,
                    halfW to halfH
                )
                localCorners.map { (lx, ly) ->
                    val wx = cx + (lx * cosT - ly * sinT)
                    val wy = cy + (lx * sinT + ly * cosT)
                    wx to wy
                }
            }
        }
    }

    /**
     * Mengembalikan titik pusat layer dalam koordinat canvas.
     */
    fun getLayerCenter(
        width: Int,
        height: Int,
        state: RenderState,
        progress: Float,
        target: HitTarget
    ): Pair<Float, Float>? {
        if (width <= 0 || height <= 0) return null
        val w = width.toFloat()
        val h = height.toFloat()
        val angle = (2.0 * PI * progress.toDouble()).toFloat()
        return when (target) {
            is HitTarget.Photo -> {
                val subj = state.subjectBitmap ?: return null
                if (subj.isRecycled) return null
                val dst = subjectDstRect(w, h, subj, angle, state.photoTransform)
                dst.centerX() to dst.centerY()
            }
            is HitTarget.Card -> {
                val slot = cardSlots.getOrNull(target.slotIndex) ?: return null
                val tf = state.cardTransforms.getOrElse(target.slotIndex) { LayerTransform() }
                cardCenterX(w, slot, angle, tf) to cardCenterY(h, slot, angle, tf)
            }
        }
    }

    private fun drawSelectionOutline(canvas: Canvas, rect: RectF, canvasWidth: Float, radius: Float) {
        val stroke = max(2.5f, canvasWidth * 0.0055f)
        val dash = stroke * 2.4f
        selectionBorderPaint.strokeWidth = stroke
        selectionBorderPaint.pathEffect = DashPathEffect(floatArrayOf(dash, dash * 0.7f), 0f)
        canvas.drawRoundRect(rect, radius, radius, selectionBorderPaint)

        val dotR = stroke * 2.1f
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, stroke * 0.75f)
            color = 0xFF38BDF8.toInt()
        }
        val corners = listOf(
            rect.left to rect.top,
            rect.right to rect.top,
            rect.left to rect.bottom,
            rect.right to rect.bottom
        )
        corners.forEach { (cx, cy) ->
            canvas.drawCircle(cx, cy, dotR, selectionHandlePaint)
            canvas.drawCircle(cx, cy, dotR, ringPaint)
        }
    }

    private fun centerCropBitmapRect(srcW: Int, srcH: Int, dstW: Float, dstH: Float): Rect {
        val targetAspect = dstW / dstH.coerceAtLeast(1f)
        val srcAspect = srcW.toFloat() / srcH.toFloat().coerceAtLeast(1f)
        return if (srcAspect > targetAspect) {
            val cropW = (srcH * targetAspect).toInt().coerceAtLeast(1)
            val left = ((srcW - cropW) / 2).coerceAtLeast(0)
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / targetAspect).toInt().coerceAtLeast(1)
            val top = ((srcH - cropH) / 2).coerceAtLeast(0)
            Rect(0, top, srcW, top + cropH)
        }
    }
}
