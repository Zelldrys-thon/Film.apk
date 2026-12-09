package com.cinemahub.app.ui.detail

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.databinding.ItemFloatingPosterBinding
import kotlinx.coroutines.Job
import kotlin.math.abs
import com.cinemahub.app.R
import com.cinemahub.app.core.analytics.AnalyticsManager
import com.cinemahub.app.core.download.VideoDownloadManager
import com.cinemahub.app.core.premium.PremiumManager
import com.cinemahub.app.core.progress.WatchProgressManager
import com.cinemahub.app.core.ui.AmbientColorHelper
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.core.wishlist.WishlistManager
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.model.StreamResponse
import com.cinemahub.app.data.model.VideoQualityStream
import com.cinemahub.app.data.repository.MovieRepository
import com.cinemahub.app.data.repository.StreamRepository
import com.cinemahub.app.databinding.DialogMovieDetailFloatingBinding
import com.cinemahub.app.ui.player.PlayerActivity
import com.cinemahub.app.ui.premium.PremiumBottomSheetFragment
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Floating Movie Detail Window yang muncul halus dengan transisi scale + fade
 * dan backdrop dimming saat pengguna mengetuk poster film di katalog.
 */
class MovieDetailFloatingDialog : DialogFragment() {

    private var _binding: DialogMovieDetailFloatingBinding? = null
    private val binding get() = _binding!!

    private var movieId: String = ""
    private var detailPath: String = ""
    private var titleHint: String = ""
    private var posterHint: String = ""
    private var backdropHint: String = ""
    private var initialPositionMs: Long = 0L

    private var currentMovie: Movie? = null
    private var selectedSeason: Int = 0
    private var selectedEpisode: Int = 0
    private var isClosing: Boolean = false

    private val wishlistManager by lazy { WishlistManager.getInstance(requireContext()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Translucent_NoTitleBar)
        arguments?.let {
            movieId = it.getString(ARG_MOVIE_ID).orEmpty()
            detailPath = it.getString(ARG_DETAIL_PATH).orEmpty()
            titleHint = it.getString(ARG_MOVIE_TITLE).orEmpty()
            posterHint = it.getString(ARG_POSTER_URL).orEmpty()
            backdropHint = it.getString(ARG_BACKDROP_URL).orEmpty()
            initialPositionMs = it.getLong(ARG_START_POSITION_MS, 0L)
            selectedSeason = it.getInt(ARG_SEASON, 0)
            selectedEpisode = it.getInt(ARG_EPISODE, 0)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.apply {
                    blurBehindRadius = 32
                }
            }
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismissSmoothly()
                true
            } else {
                false
            }
        }
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogMovieDetailFloatingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.tvFloatingTitle.text = titleHint.ifBlank { "Memuat Film..." }

        CinemaAnimations.animateFloatingWindowIn(binding.floatingBackdrop, binding.floatingCard)
        setupListeners()
        setupPager()
    }

    // ---------- Poster pager (tengah besar, kiri-kanan kecil & gelap) ----------

    private data class Slide(
        val id: String,
        val detailPath: String,
        val title: String,
        val poster: String,
        val backdrop: String,
        val meta: String
    )

    private var slides: List<Slide> = emptyList()
    private var selectedIndex: Int = 0
    private var posterAdapter: FloatingPosterAdapter? = null
    private var loadJob: Job? = null

    private fun buildSlides(): List<Slide> {
        val all = MovieRepository.getCachedCatalog().map {
            Slide(
                id = it.id,
                detailPath = it.detailPath,
                title = it.title,
                poster = it.posterUrl.ifBlank { it.backdropUrl },
                backdrop = it.backdropUrl,
                meta = listOfNotNull(
                    it.releaseYear.takeIf { y -> y > 0 }?.toString(),
                    it.genres.take(2).joinToString(" â€¢ ").ifBlank { null }
                ).joinToString(" â€¢ ")
            )
        }
        val idx = all.indexOfFirst { it.id == movieId }
        if (idx < 0) {
            val stub = Slide(movieId, detailPath, titleHint, posterHint.ifBlank { backdropHint }, backdropHint, "")
            return listOf(stub) + all.take(24)
        }
        val from = (idx - 15).coerceAtLeast(0)
        val to = (idx + 25).coerceAtMost(all.size)
        return all.subList(from, to)
    }

    private fun setupPager() {
        slides = buildSlides()
        selectedIndex = slides.indexOfFirst { it.id == movieId }.coerceAtLeast(0)

        val density = resources.displayMetrics.density
        val sidePad = ((resources.displayMetrics.widthPixels - ITEM_BOX_DP * density) / 2f).toInt().coerceAtLeast(0)

        val rv = binding.rvFloatingPager
        val lm = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        rv.layoutManager = lm
        rv.setPadding(sidePad, 0, sidePad, 0)
        val snap = LinearSnapHelper()
        snap.attachToRecyclerView(rv)

        val adapter = FloatingPosterAdapter(
            items = slides,
            onArtwork = { pos, drawable ->
                if (pos == selectedIndex && _binding != null) {
                    AmbientColorHelper.animateAmbientBackdrop(binding.viewFloatingAmbient, drawable, 0xFF05070C.toInt())
                }
            },
            onClick = { pos -> if (pos != selectedIndex) rv.smoothScrollToPosition(pos) }
        )
        posterAdapter = adapter
        rv.adapter = adapter

        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                applyPagerDepth()
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return
                val v = snap.findSnapView(lm) ?: return
                val pos = lm.getPosition(v)
                if (pos != selectedIndex && pos in slides.indices) onSlideSelected(pos)
            }
        })

        lm.scrollToPositionWithOffset(selectedIndex, 0)
        rv.post { applyPagerDepth() }

        slides.getOrNull(selectedIndex)?.let { binding.tvFloatingMeta.text = it.meta }
        loadMovieDetail()
    }

    private fun applyPagerDepth() {
        if (_binding == null) return
        val rv = binding.rvFloatingPager
        val center = rv.width / 2f
        val boxPx = ITEM_BOX_DP * resources.displayMetrics.density
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val ratio = (abs((child.left + child.right) / 2f - center) / boxPx).coerceIn(0f, 1f)
            val scale = 1f - 0.2f * ratio
            child.scaleX = scale
            child.scaleY = scale
            child.findViewById<View>(R.id.viewPosterDim)?.alpha = 0.78f * ratio
        }
    }

    private fun onSlideSelected(pos: Int) {
        val slide = slides[pos]
        selectedIndex = pos
        movieId = slide.id
        detailPath = slide.detailPath
        titleHint = slide.title
        posterHint = slide.poster
        backdropHint = slide.backdrop
        selectedSeason = 0
        selectedEpisode = 0
        initialPositionMs = 0L
        currentMovie = null

        binding.tvFloatingTitle.text = slide.title
        binding.tvFloatingMeta.text = slide.meta
        binding.layoutFloatingSeries.visibility = View.GONE
        binding.btnFloatingWatch.text = "Putar"
        updateWishlistIcon(wishlistManager.isWishlisted(slide.id))
        posterAdapter?.drawables?.get(pos)?.let {
            AmbientColorHelper.animateAmbientBackdrop(binding.viewFloatingAmbient, it, 0xFF05070C.toInt())
        }
        loadMovieDetail()
    }

    private class FloatingPosterAdapter(
        private val items: List<Slide>,
        private val onArtwork: (Int, android.graphics.drawable.Drawable) -> Unit,
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<FloatingPosterAdapter.VH>() {

        val drawables = mutableMapOf<Int, android.graphics.drawable.Drawable>()

        class VH(val b: ItemFloatingPosterBinding) : RecyclerView.ViewHolder(b.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(ItemFloatingPosterBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.b.ivFloatingPoster.setImageResource(R.drawable.placeholder_poster)
            if (item.poster.isNotBlank()) {
                holder.b.ivFloatingPoster.load(item.poster) {
                    crossfade(200)
                    target(onSuccess = { d ->
                        holder.b.ivFloatingPoster.setImageDrawable(d)
                        drawables[position] = d
                        onArtwork(position, d)
                    })
                }
            }
            holder.b.root.setOnClickListener {
                val p = holder.bindingAdapterPosition
                if (p != RecyclerView.NO_POSITION) onClick(p)
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnFloatingClose, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnFloatingWishlist, 0.92f)
        CinemaAnimations.attachPressEffect(binding.btnFloatingWatch, 0.96f)
        CinemaAnimations.attachPressEffect(binding.btnFloatingDownload, 0.96f)

        binding.floatingBackdrop.setOnClickListener { dismissSmoothly() }
        binding.btnFloatingClose.setOnClickListener { dismissSmoothly() }

        binding.btnFloatingWishlist.setOnClickListener {
            val movie = currentMovie ?: return@setOnClickListener
            val options = arrayOf(
                if (wishlistManager.isInCollection(movie.id, WishlistManager.CollectionCategory.MY_LIST)) "âœ“ Hapus dari My List" else "+ Tambah ke My List",
                if (wishlistManager.isInCollection(movie.id, WishlistManager.CollectionCategory.FAVORITES)) "âœ“ Hapus dari Favorites" else "+ Tambah ke Favorites",
                if (wishlistManager.isInCollection(movie.id, WishlistManager.CollectionCategory.WATCH_LATER)) "âœ“ Hapus dari Watch Later" else "+ Tambah ke Watch Later"
            )
            AlertDialog.Builder(requireContext())
                .setTitle("Simpan ke Koleksi Pribadi")
                .setItems(options) { _, which ->
                    val cat = when (which) {
                        1 -> WishlistManager.CollectionCategory.FAVORITES
                        2 -> WishlistManager.CollectionCategory.WATCH_LATER
                        else -> WishlistManager.CollectionCategory.MY_LIST
                    }
                    when (wishlistManager.toggleCollection(movie, cat)) {
                        WishlistManager.ToggleResult.ADDED -> {
                            updateWishlistIcon(wishlistManager.isWishlisted(movie.id))
                            Toast.makeText(requireContext(), "Ditambahkan ke ${cat.label}", Toast.LENGTH_SHORT).show()
                        }
                        WishlistManager.ToggleResult.REMOVED -> {
                            updateWishlistIcon(wishlistManager.isWishlisted(movie.id))
                            Toast.makeText(requireContext(), "Dihapus dari ${cat.label}", Toast.LENGTH_SHORT).show()
                        }
                        WishlistManager.ToggleResult.LIMIT_REACHED -> {
                            PremiumBottomSheetFragment.newInstance()
                                .show(parentFragmentManager, PremiumBottomSheetFragment.TAG)
                        }
                    }
                }
                .setNegativeButton("Tutup", null)
                .show()
        }

        binding.btnFloatingSeason.setOnClickListener { showSeasonPicker() }
        binding.btnFloatingEpisode.setOnClickListener { showEpisodePicker() }

        binding.btnFloatingWatch.setOnClickListener {
            val movie = currentMovie ?: return@setOnClickListener
            fetchStreamAndAct(movie, forDownload = false)
        }

        binding.btnFloatingDownload.setOnClickListener {
            val movie = currentMovie ?: return@setOnClickListener
            if (!PremiumManager.isPremium(requireContext())) {
                AlertDialog.Builder(requireContext())
                    .setTitle("Fitur Unduh Eksklusif VIP")
                    .setMessage("Unduh video MP4 offline tersedia khusus member CinemaHub VIP (mulai Rp 5.000).")
                    .setPositiveButton("Upgrade VIP") { _, _ ->
                        PremiumBottomSheetFragment.newInstance {
                            fetchStreamAndAct(movie, forDownload = true)
                        }.show(parentFragmentManager, PremiumBottomSheetFragment.TAG)
                    }
                    .setNegativeButton("Nanti", null)
                    .show()
                return@setOnClickListener
            }
            fetchStreamAndAct(movie, forDownload = true)
        }

        binding.btnFloatingFullDetail.setOnClickListener {
            val hostActivity = activity ?: return@setOnClickListener
            val m = currentMovie
            val intent = Intent(hostActivity, MovieDetailActivity::class.java).apply {
                putExtra(MovieDetailActivity.EXTRA_MOVIE_ID, m?.id ?: movieId)
                putExtra(MovieDetailActivity.EXTRA_DETAIL_PATH, m?.detailPath ?: detailPath)
                putExtra(MovieDetailActivity.EXTRA_MOVIE_TITLE, m?.title ?: titleHint)
                putExtra(MovieDetailActivity.EXTRA_START_POSITION_MS, initialPositionMs)
                putExtra(MovieDetailActivity.EXTRA_SEASON, selectedSeason)
                putExtra(MovieDetailActivity.EXTRA_EPISODE, selectedEpisode)
            }
            startActivity(intent)
            dismissAllowingStateLoss()
        }
    }

    private fun loadMovieDetail() {
        loadJob?.cancel()
        val requestedId = movieId
        binding.pbFloatingLoading.visibility = View.VISIBLE
        loadJob = lifecycleScope.launch {
            val result = MovieRepository.getMovieDetails(requestedId, detailPath, titleHint)
            if (!isAdded || _binding == null || requestedId != movieId) return@launch
            binding.pbFloatingLoading.visibility = View.GONE

            val movie = result.getOrNull()
            if (movie != null) {
                bindMovie(movie)
            } else {
                Toast.makeText(
                    requireContext(),
                    result.exceptionOrNull()?.localizedMessage ?: "Gagal memuat detail film.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun bindMovie(movie: Movie) {
        currentMovie = movie
        updateWishlistIcon(wishlistManager.isWishlisted(movie.id))

        binding.tvFloatingTitle.text = movie.title
        binding.tvFloatingMeta.text = listOf(
            movie.releaseYear.takeIf { it > 0 }?.toString().orEmpty(),
            movie.duration,
            movie.genres.take(2).joinToString(" â€¢ ")
        ).filter { it.isNotBlank() }.joinToString(" â€¢ ")

        if (movie.isSeries && movie.seasons.isNotEmpty()) {
            if (selectedSeason <= 0 || movie.seasons.none { it.seasonNumber == selectedSeason }) {
                selectedSeason = movie.seasons.first().seasonNumber
            }
            val seasonObj = movie.seasons.first { it.seasonNumber == selectedSeason }
            if (selectedEpisode <= 0 || selectedEpisode > seasonObj.episodeCount) {
                selectedEpisode = 1
            }
            binding.layoutFloatingSeries.visibility = View.VISIBLE
            binding.btnFloatingSeason.text = "Season $selectedSeason â–¾"
            binding.btnFloatingEpisode.text = "Episode $selectedEpisode â–¾"
            binding.btnFloatingWatch.text = "Tonton S${selectedSeason}E${selectedEpisode}"
        } else {
            selectedSeason = 0
            selectedEpisode = 0
            binding.layoutFloatingSeries.visibility = View.GONE
            val saved = WatchProgressManager.getProgress(requireContext(), movie.id)
            binding.btnFloatingWatch.text = if (saved != null && saved.positionMs > 2000L) {
                initialPositionMs = saved.positionMs
                "Lanjutkan"
            } else {
                "Putar"
            }
        }

        if (movie.detailPath.isNotBlank() || movie.title.isNotBlank()) {
            StreamRepository.prefetchStream(
                subjectId = movie.id,
                detailPath = movie.detailPath,
                season = if (movie.isSeries) selectedSeason.coerceAtLeast(1) else 0,
                episode = if (movie.isSeries) selectedEpisode.coerceAtLeast(1) else 0,
                title = movie.title,
                year = movie.releaseYear
            )
        }
    }

    private fun showSeasonPicker() {
        val seasons = currentMovie?.seasons.orEmpty()
        if (seasons.isEmpty()) return
        val labels = seasons.map { "Season ${it.seasonNumber} (${it.episodeCount} Episode)" }.toTypedArray()
        val checked = seasons.indexOfFirst { it.seasonNumber == selectedSeason }.coerceAtLeast(0)
        AlertDialog.Builder(requireContext())
            .setTitle("Pilih Season")
            .setSingleChoiceItems(labels, checked) { d, which ->
                selectedSeason = seasons[which].seasonNumber
                selectedEpisode = 1
                currentMovie?.let { bindMovie(it) }
                d.dismiss()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showEpisodePicker() {
        val seasonObj = currentMovie?.seasons?.firstOrNull { it.seasonNumber == selectedSeason } ?: return
        val count = seasonObj.episodeCount.coerceAtLeast(1)
        val labels = (1..count).map { "Episode $it" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Pilih Episode (Season $selectedSeason)")
            .setSingleChoiceItems(labels, (selectedEpisode - 1).coerceIn(0, count - 1)) { d, which ->
                selectedEpisode = which + 1
                currentMovie?.let { bindMovie(it) }
                d.dismiss()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun fetchStreamAndAct(movie: Movie, forDownload: Boolean) {
        val se = if (movie.isSeries) selectedSeason.coerceAtLeast(1) else 0
        val ep = if (movie.isSeries) selectedEpisode.coerceAtLeast(1) else 0

        if (movie.detailPath.isBlank() && movie.title.isBlank()) {
            Toast.makeText(requireContext(), "Data film belum lengkap.", Toast.LENGTH_SHORT).show()
            return
        }

        val cached = StreamRepository.getCachedStream(movie.id, movie.detailPath, se, ep, movie.title)
        if (cached != null && cached.hasPlayableStream()) {
            if (forDownload) showDownloadPicker(movie, cached, se, ep) else launchPlayer(movie, cached)
            return
        }

        binding.pbFloatingLoading.visibility = View.VISIBLE
        binding.btnFloatingWatch.isEnabled = false
        binding.btnFloatingDownload.isEnabled = false

        lifecycleScope.launch {
            val res = StreamRepository.getStreamForMedia(
                subjectId = movie.id,
                detailPath = movie.detailPath,
                season = se,
                episode = ep,
                title = movie.title,
                year = movie.releaseYear
            )
            if (!isAdded) return@launch
            binding.pbFloatingLoading.visibility = View.GONE
            binding.btnFloatingWatch.isEnabled = true
            binding.btnFloatingDownload.isEnabled = true

            if (res.hasPlayableStream()) {
                if (forDownload) showDownloadPicker(movie, res, se, ep) else launchPlayer(movie, res)
            } else {
                Toast.makeText(
                    requireContext(),
                    res.message ?: "Stream video belum tersedia.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showDownloadPicker(movie: Movie, stream: StreamResponse, se: Int, ep: Int) {
        val qualities = stream.qualities
        if (qualities.isEmpty()) return
        val labels = qualities.map { "â¬‡ ${it.displayLabel()}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Pilih Kualitas Unduhan MP4 (VIP)")
            .setItems(labels) { _, which ->
                val result = VideoDownloadManager.enqueueDownload(
                    context = requireContext(),
                    title = movie.title,
                    qualityStream = qualities[which],
                    season = se,
                    episode = ep
                )
                Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun launchPlayer(movie: Movie, stream: StreamResponse, isTrailer: Boolean = false) {
        val ctx = context ?: return
        if (!isTrailer) {
            wishlistManager.addToCollection(movie, WishlistManager.CollectionCategory.RECENTLY_WATCHED)
        }
        val displayTitle = if (!isTrailer && movie.isSeries && selectedSeason > 0 && selectedEpisode > 0) {
            "${movie.title} â€¢ S${selectedSeason}E${selectedEpisode}"
        } else if (isTrailer) {
            "${movie.title} (Trailer)"
        } else {
            movie.title
        }

        val intent = Intent(ctx, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_MOVIE_TITLE, displayTitle)
            putExtra(PlayerActivity.EXTRA_STREAM_RESPONSE, stream)
            putExtra(PlayerActivity.EXTRA_TMDB_ID, movie.id)
            putExtra(PlayerActivity.EXTRA_DETAIL_PATH, movie.detailPath)
            putExtra(PlayerActivity.EXTRA_SEASON, if (isTrailer) 0 else selectedSeason)
            putExtra(PlayerActivity.EXTRA_EPISODE, if (isTrailer) 0 else selectedEpisode)
            putExtra(PlayerActivity.EXTRA_IMDB_ID, movie.imdbId)
            putExtra(PlayerActivity.EXTRA_MOVIE_YEAR, movie.releaseYear)
            putExtra(PlayerActivity.EXTRA_POSTER_URL, movie.posterUrl)
            putExtra(PlayerActivity.EXTRA_BACKDROP_URL, movie.backdropUrl)
            putExtra(PlayerActivity.EXTRA_START_POSITION_MS, if (isTrailer) 0L else initialPositionMs)
        }
        startActivity(intent)
        activity?.overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        dismissAllowingStateLoss()
    }

    private fun updateWishlistIcon(saved: Boolean) {
        binding.btnFloatingWishlist.setImageResource(
            if (saved) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark
        )
    }

    private fun dismissSmoothly() {
        if (isClosing || _binding == null) return
        isClosing = true
        CinemaAnimations.animateFloatingWindowOut(binding.floatingBackdrop, binding.floatingCard) {
            if (isAdded) dismissAllowingStateLoss()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val TAG = "MovieDetailFloatingDialog"
        private const val ITEM_BOX_DP = 256f
        private const val ARG_MOVIE_ID = "arg_movie_id"
        private const val ARG_DETAIL_PATH = "arg_detail_path"
        private const val ARG_MOVIE_TITLE = "arg_movie_title"
        private const val ARG_POSTER_URL = "arg_poster_url"
        private const val ARG_BACKDROP_URL = "arg_backdrop_url"
        private const val ARG_START_POSITION_MS = "arg_start_pos"
        private const val ARG_SEASON = "arg_season"
        private const val ARG_EPISODE = "arg_episode"

        fun show(
            fragmentManager: FragmentManager,
            movie: Movie
        ) {
            if (fragmentManager.findFragmentByTag(TAG) != null) return
            MovieDetailFloatingDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_MOVIE_ID, movie.id)
                    putString(ARG_DETAIL_PATH, movie.detailPath)
                    putString(ARG_MOVIE_TITLE, movie.title)
                    putString(ARG_POSTER_URL, movie.posterUrl)
                    putString(ARG_BACKDROP_URL, movie.backdropUrl)
                }
            }.show(fragmentManager, TAG)
        }

        fun showFromProgress(
            fragmentManager: FragmentManager,
            movieId: String,
            detailPath: String,
            title: String,
            posterUrl: String,
            backdropUrl: String,
            positionMs: Long,
            season: Int,
            episode: Int
        ) {
            if (fragmentManager.findFragmentByTag(TAG) != null) return
            MovieDetailFloatingDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_MOVIE_ID, movieId)
                    putString(ARG_DETAIL_PATH, detailPath)
                    putString(ARG_MOVIE_TITLE, title)
                    putString(ARG_POSTER_URL, posterUrl)
                    putString(ARG_BACKDROP_URL, backdropUrl)
                    putLong(ARG_START_POSITION_MS, positionMs)
                    putInt(ARG_SEASON, season)
                    putInt(ARG_EPISODE, episode)
                }
            }.show(fragmentManager, TAG)
        }
    }
}
