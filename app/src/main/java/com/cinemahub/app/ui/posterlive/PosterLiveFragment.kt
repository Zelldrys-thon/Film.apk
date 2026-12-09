package com.cinemahub.app.ui.posterlive

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentPosterLiveBinding
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Halaman Poster Live:
 * - Tombol "Ganti Warna Latar" yang membuka kotak persegi berisi banyak pilihan warna gradient lingkaran.
 * - Bar layer tipis menyamping (click-only untuk memilih layer, tombol delete per layer, dan "+ Kartu").
 * - Pengeditan scale & posisi dilakukan langsung di dalam poster (drag badan = geser, tarik sudut / cubit = scale).
 * - Export gratis ke MP4 1080x1920 (30fps, 10 detik) langsung ke Galeri.
 */
class PosterLiveFragment : Fragment() {

    private var _binding: FragmentPosterLiveBinding? = null
    private val binding get() = _binding!!

    private var rawPhotoBitmap: Bitmap? = null
    private var cutoutPhotoBitmap: Bitmap? = null
    private var removeBgEnabled: Boolean = true

    private val selectedMovies = arrayOfNulls<Movie>(4)
    private val slotBitmaps = arrayOfNulls<Bitmap>(4)

    private var activeBgTheme: PosterLiveRenderer.BgTheme = PosterLiveRenderer.BgTheme.STUDIO_BLACK
    private var photoTransform = PosterLiveRenderer.LayerTransform()
    private val cardTransforms = MutableList(4) { PosterLiveRenderer.LayerTransform() }
    private var activeLayer: PosterLiveRenderer.HitTarget? = null
    private var isPaletteOpen = false

    private val photoPickerLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            if (uri != null) handlePickedPhoto(uri)
        }

    private val legacyPickerLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) handlePickedPhoto(uri)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPosterLiveBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupCanvasAndControls()
        renderActiveThemeButton()
        renderThemeCirclePalette()
        renderLayerStrip()
        pushRenderState()
    }

    private fun setupCanvasAndControls() {
        CinemaAnimations.attachPressEffect(binding.btnExportMp4, 0.96f)
        CinemaAnimations.attachPressEffect(binding.btnToggleBgPalette, 0.98f)

        binding.posterLivePreview.onPhotoTap = {
            if (hasSubjectPhoto()) {
                selectLayer(PosterLiveRenderer.HitTarget.Photo)
            } else {
                openPhotoPicker()
            }
        }

        binding.posterLivePreview.onCardTap = { slotIndex ->
            if (isCardFilled(slotIndex)) {
                selectLayer(PosterLiveRenderer.HitTarget.Card(slotIndex))
            } else {
                openMoviePicker(slotIndex)
            }
        }

        binding.posterLivePreview.onEmptyTap = {
            if (activeLayer != null) {
                selectLayer(null)
            }
        }

        binding.posterLivePreview.onLayerAutoSelect = { target ->
            if (activeLayer != target) {
                activeLayer = target
                binding.posterLivePreview.setSelectedTarget(target)
                renderLayerStrip()
            }
        }

        binding.posterLivePreview.onLayerTransformChanged = { target, newTransform ->
            updateLayerTransform(target, newTransform)
        }

        binding.btnToggleBgPalette.setOnClickListener {
            isPaletteOpen = !isPaletteOpen
            binding.cardBgPalette.visibility = if (isPaletteOpen) View.VISIBLE else View.GONE
        }

        binding.switchRemoveBg.setOnCheckedChangeListener { _, isChecked ->
            removeBgEnabled = isChecked
            if (isChecked && rawPhotoBitmap != null && cutoutPhotoBitmap == null) {
                runCutoutOnRawPhoto()
            } else {
                pushRenderState()
            }
        }

        binding.btnExportMp4.setOnClickListener {
            exportVideoMp4()
        }
    }

    private fun hasSubjectPhoto(): Boolean = rawPhotoBitmap != null

    private fun isCardFilled(slotIndex: Int): Boolean {
        return selectedMovies.getOrNull(slotIndex) != null || slotBitmaps.getOrNull(slotIndex) != null
    }

    private fun selectLayer(target: PosterLiveRenderer.HitTarget?) {
        activeLayer = target
        binding.posterLivePreview.setSelectedTarget(target)
        renderLayerStrip()
    }

    private fun updateLayerTransform(
        target: PosterLiveRenderer.HitTarget,
        transform: PosterLiveRenderer.LayerTransform
    ) {
        val clamped = transform.clamped()
        when (target) {
            is PosterLiveRenderer.HitTarget.Photo -> photoTransform = clamped
            is PosterLiveRenderer.HitTarget.Card -> {
                if (target.slotIndex in cardTransforms.indices) {
                    cardTransforms[target.slotIndex] = clamped
                }
            }
        }
        pushRenderState()
    }

    private fun renderActiveThemeButton() {
        binding.tvActiveThemeName.text = activeBgTheme.label
        binding.viewActiveThemeDot.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(activeBgTheme.swatchStart, activeBgTheme.swatchEnd)
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke((1.5f * resources.displayMetrics.density).roundToInt(), 0xAAFFFFFF.toInt())
        }
    }

    private fun renderThemeCirclePalette() {
        val grid = binding.gridBgColorCircles
        grid.removeAllViews()
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        PosterLiveRenderer.BgTheme.entries.forEachIndexed { index, theme ->
            val isSelected = theme == activeBgTheme
            val col = index % 4
            val row = index / 4

            val cell = FrameLayout(ctx).apply {
                layoutParams = GridLayout.LayoutParams(
                    GridLayout.spec(row, 1f),
                    GridLayout.spec(col, 1f)
                ).apply {
                    width = 0
                    height = 0
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                }
                contentDescription = theme.label
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    activeBgTheme = theme
                    renderActiveThemeButton()
                    renderThemeCirclePalette()
                    pushRenderState()
                }
            }

            val circle = View(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER)
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(theme.swatchStart, theme.swatchEnd)
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(
                        dp(if (isSelected) 3 else 1),
                        if (isSelected) Color.WHITE else 0x55FFFFFF
                    )
                }
            }

            cell.addView(circle)
            grid.addView(cell)
        }
    }

    private fun renderLayerStrip() {
        val container = binding.containerLayers
        container.removeAllViews()

        // 1. Layer Foto Kamu (hanya tampil jika sudah ada foto di poster — tanpa tombol +Foto)
        if (hasSubjectPhoto()) {
            addLayerRow(
                label = "Foto Kamu",
                isSelected = activeLayer is PosterLiveRenderer.HitTarget.Photo,
                onClick = { selectLayer(PosterLiveRenderer.HitTarget.Photo) },
                onDelete = { deletePhotoLayer() }
            )
        }

        // 2. Layer Kartu Film yang sudah ada di dalam poster (persegi panjang menurun ke bawah)
        for (i in 0 until 4) {
            if (!isCardFilled(i)) continue
            val rawTitle = selectedMovies[i]?.title?.takeIf { it.isNotBlank() } ?: "Film ${i + 1}"
            addLayerRow(
                label = "Kartu ${i + 1} • $rawTitle",
                isSelected = activeLayer == PosterLiveRenderer.HitTarget.Card(i),
                onClick = { selectLayer(PosterLiveRenderer.HitTarget.Card(i)) },
                onDelete = { deleteCardLayer(i) }
            )
        }

        // 3. Tombol "+ Kartu" jika masih ada slot film yang kosong
        val firstEmptySlot = (0 until 4).firstOrNull { !isCardFilled(it) }
        if (firstEmptySlot != null) {
            addCardButtonRow(label = "+ Kartu") {
                openMoviePicker(firstEmptySlot)
            }
        }
    }

    private fun addLayerRow(
        label: String,
        isSelected: Boolean,
        onClick: () -> Unit,
        onDelete: () -> Unit
    ) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        val rowCard = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { bottomMargin = dp(6) }
            radius = dp(10).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(
                if (isSelected) ContextCompat.getColor(ctx, R.color.cinema_primary_container)
                else ContextCompat.getColor(ctx, R.color.bg_surface_elevated)
            )
            strokeWidth = dp(1)
            strokeColor = if (isSelected) {
                ContextCompat.getColor(ctx, R.color.cinema_primary)
            } else {
                ContextCompat.getColor(ctx, R.color.stroke_card)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }

        val tvLabel = TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(if (isSelected) Color.WHITE else ContextCompat.getColor(ctx, R.color.text_primary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        val btnDel = TextView(ctx).apply {
            text = "Hapus"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(ContextCompat.getColor(ctx, R.color.status_error))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(30)
            ).apply { marginStart = dp(8) }
            setPadding(dp(10), 0, dp(10), 0)
            contentDescription = "Hapus $label"
            isClickable = true
            isFocusable = true
            setOnClickListener { onDelete() }
        }

        row.addView(tvLabel)
        row.addView(btnDel)
        rowCard.addView(row)
        binding.containerLayers.addView(rowCard)
    }

    private fun addCardButtonRow(label: String, onClick: () -> Unit) {
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).roundToInt()

        val rowCard = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            )
            radius = dp(10).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.bg_chip))
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(ctx, R.color.cinema_primary)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

        val tv = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(ContextCompat.getColor(ctx, R.color.cinema_accent))
            maxLines = 1
        }

        rowCard.addView(tv)
        binding.containerLayers.addView(rowCard)
    }

    private fun deletePhotoLayer() {
        rawPhotoBitmap = null
        cutoutPhotoBitmap = null
        photoTransform = PosterLiveRenderer.LayerTransform()
        if (activeLayer is PosterLiveRenderer.HitTarget.Photo) {
            activeLayer = null
            binding.posterLivePreview.setSelectedTarget(null)
        }
        renderLayerStrip()
        pushRenderState()
    }

    private fun deleteCardLayer(slotIndex: Int) {
        selectedMovies[slotIndex] = null
        slotBitmaps[slotIndex] = null
        cardTransforms[slotIndex] = PosterLiveRenderer.LayerTransform()
        if (activeLayer == PosterLiveRenderer.HitTarget.Card(slotIndex)) {
            activeLayer = null
            binding.posterLivePreview.setSelectedTarget(null)
        }
        renderLayerStrip()
        pushRenderState()
    }

    private fun openPhotoPicker() {
        try {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (_: Exception) {
            legacyPickerLauncher.launch("image/*")
        }
    }

    private fun openMoviePicker(slotIndex: Int) {
        PosterLiveMoviePickerBottomSheet.show(parentFragmentManager, slotIndex) { movie ->
            assignMovieToSlot(slotIndex, movie)
        }
    }

    private fun handlePickedPhoto(uri: Uri) {
        binding.pbSegmentLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val decoded = SubjectCutoutHelper.decodeScaledBitmap(requireContext(), uri, 1280)
            if (!isAdded || _binding == null) return@launch
            if (decoded == null) {
                binding.pbSegmentLoading.visibility = View.GONE
                Toast.makeText(requireContext(), "Gagal membaca foto yang dipilih", Toast.LENGTH_SHORT).show()
                return@launch
            }
            rawPhotoBitmap = decoded
            cutoutPhotoBitmap = null
            if (removeBgEnabled) {
                cutoutPhotoBitmap = SubjectCutoutHelper.removeBackground(decoded)
            }
            binding.pbSegmentLoading.visibility = View.GONE
            activeLayer = PosterLiveRenderer.HitTarget.Photo
            binding.posterLivePreview.setSelectedTarget(activeLayer)
            renderLayerStrip()
            pushRenderState()
        }
    }

    private fun runCutoutOnRawPhoto() {
        val raw = rawPhotoBitmap ?: return
        binding.pbSegmentLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            cutoutPhotoBitmap = SubjectCutoutHelper.removeBackground(raw)
            if (!isAdded || _binding == null) return@launch
            binding.pbSegmentLoading.visibility = View.GONE
            pushRenderState()
        }
    }

    private fun assignMovieToSlot(slotIndex: Int, movie: Movie) {
        selectedMovies[slotIndex] = movie
        val ctx = context ?: return
        val url = movie.posterUrl.ifBlank { movie.backdropUrl }
        if (url.isBlank()) {
            slotBitmaps[slotIndex] = null
            activeLayer = PosterLiveRenderer.HitTarget.Card(slotIndex)
            binding.posterLivePreview.setSelectedTarget(activeLayer)
            renderLayerStrip()
            pushRenderState()
            return
        }

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                val loader = ImageLoader(ctx)
                val req = ImageRequest.Builder(ctx)
                    .data(url)
                    .allowHardware(false)
                    .size(540, 810)
                    .build()
                val res = loader.execute(req)
                (res as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
            }
            slotBitmaps[slotIndex] = bmp
            if (isAdded && _binding != null) {
                activeLayer = PosterLiveRenderer.HitTarget.Card(slotIndex)
                binding.posterLivePreview.setSelectedTarget(activeLayer)
                renderLayerStrip()
                pushRenderState()
            }
        }
    }

    private fun currentRenderState(): PosterLiveRenderer.RenderState {
        val subject = if (removeBgEnabled) cutoutPhotoBitmap ?: rawPhotoBitmap else rawPhotoBitmap
        val cards = (0 until 4).map { idx ->
            PosterLiveRenderer.FilmCardItem(
                title = selectedMovies[idx]?.title.orEmpty(),
                posterBitmap = slotBitmaps[idx]
            )
        }
        return PosterLiveRenderer.RenderState(
            subjectBitmap = subject,
            cards = cards,
            bgTheme = activeBgTheme,
            photoTransform = photoTransform,
            cardTransforms = cardTransforms.toList()
        )
    }

    private fun pushRenderState() {
        if (_binding == null) return
        binding.posterLivePreview.setRenderState(currentRenderState())
    }

    private fun exportVideoMp4() {
        val state = currentRenderState()
        if (state.subjectBitmap == null) {
            Toast.makeText(requireContext(), "Ketuk kartu \"Foto Kamu\" terlebih dahulu!", Toast.LENGTH_SHORT).show()
            return
        }

        binding.btnExportMp4.isEnabled = false
        binding.layoutExportProgress.visibility = View.VISIBLE
        binding.pbExportProgress.progress = 0
        binding.tvExportStatus.text = "Menyiapkan render MP4 1080p (10 detik)..."

        lifecycleScope.launch {
            try {
                val result = PosterLiveMp4Exporter.exportToGallery(
                    context = requireContext(),
                    state = state,
                    onProgress = { pct ->
                        activity?.runOnUiThread {
                            if (_binding != null) {
                                binding.pbExportProgress.progress = pct
                                binding.tvExportStatus.text = "Merender Poster Live MP4... $pct%"
                            }
                        }
                    }
                )
                if (!isAdded || _binding == null) return@launch
                binding.btnExportMp4.isEnabled = true
                binding.layoutExportProgress.visibility = View.GONE

                AlertDialog.Builder(requireContext())
                    .setTitle("Poster Live Tersimpan!")
                    .setMessage("Video MP4 (${result.width}x${result.height}, 10 detik) berhasil disimpan gratis ke Galeri Movies/CinemaHub:\n${result.displayName}")
                    .setPositiveButton("Putar Video") { _, _ ->
                        result.uri?.let { videoUri ->
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(videoUri, "video/mp4")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { startActivity(intent) }
                        }
                    }
                    .setNegativeButton("Tutup", null)
                    .show()
            } catch (e: Exception) {
                if (!isAdded || _binding == null) return@launch
                binding.btnExportMp4.isEnabled = true
                binding.layoutExportProgress.visibility = View.GONE
                Toast.makeText(
                    requireContext(),
                    "Gagal render MP4: ${e.localizedMessage ?: "Coba ulangi"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
