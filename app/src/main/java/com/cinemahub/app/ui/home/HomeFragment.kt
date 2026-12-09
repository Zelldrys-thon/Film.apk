package com.cinemahub.app.ui.home

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.AmbientColorHelper
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.core.ui.CinemaCarouselHelper
import com.cinemahub.app.core.updater.GitHubConfigDialog
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.FragmentHomeBinding
import com.cinemahub.app.ui.MainActivity
import com.cinemahub.app.ui.adapter.HeroBannerAdapter
import com.cinemahub.app.ui.adapter.MovieCardAdapter
import com.cinemahub.app.ui.detail.MovieDetailActivity
import com.cinemahub.app.ui.search.SearchActivity
import com.cinemahub.app.ui.settings.SettingsActivity
import com.cinemahub.app.ui.viewmodel.HomeViewModel
import java.util.Locale
import kotlin.random.Random

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels()

    private lateinit var heroAdapter: HeroBannerAdapter
    private lateinit var forYouAdapter: MovieCardAdapter
    private lateinit var trendingAdapter: MovieCardAdapter
    private lateinit var latestAdapter: MovieCardAdapter
    private lateinit var actionAdapter: MovieCardAdapter
    private lateinit var continueWatchingAdapter: com.cinemahub.app.ui.adapter.ContinueWatchingAdapter

    private val heroDrawables = mutableMapOf<Int, Drawable>()
    private var heroSlides: List<Movie> = emptyList()
    private var activeHeroIndex: Int = 0
    private var currentFeaturedMovie: Movie? = null
    private var allMoviesPool: MutableList<Movie> = mutableListOf()
    private var rawForYou: List<Movie> = emptyList()
    private var rawTrending: List<Movie> = emptyList()
    private var rawLatest: List<Movie> = emptyList()
    private var rawAction: List<Movie> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupTopBarButtons()
        setupGenreFilterChips()
        setupRecyclerViews()
        setupListeners()
        observeViewModel()
    }

    private var isMenuOpen: Boolean = false

    private fun setupTopBarButtons() {
        CinemaAnimations.attachPressEffect(binding.btnQuickSearch, 0.94f)
        CinemaAnimations.attachPressEffect(binding.btnHomeMenu, 0.92f)

        // Quick Search Pill
        binding.btnQuickSearch.setOnClickListener {
            closeFloatingMenuIfOpen()
            startActivity(Intent(requireContext(), SearchActivity::class.java))
            @Suppress("DEPRECATION")
            requireActivity().overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        }

        // Floating Navigation Menu Trigger
        binding.btnHomeMenu.setOnClickListener {
            if (isMenuOpen) closeFloatingMenuIfOpen() else openFloatingMenu()
        }

        binding.viewHomeMenuScrim.setOnClickListener {
            closeFloatingMenuIfOpen()
        }

        binding.menuItemDiscovery.setOnClickListener {
            closeFloatingMenuIfOpen()
            startActivity(Intent(requireContext(), com.cinemahub.app.ui.discovery.CinematicDiscoveryActivity::class.java))
            @Suppress("DEPRECATION")
            requireActivity().overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        }

        binding.menuItemWatchParty.setOnClickListener {
            closeFloatingMenuIfOpen()
            val base = com.cinemahub.app.core.analytics.AnalyticsManager.getActiveBaseUrl().trimEnd('/')
            val wpUri = android.net.Uri.parse("$base/watch-party")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, wpUri))
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Gagal membuka Watch Party", Toast.LENGTH_SHORT).show()
            }
        }

        binding.menuItemUpdate.setOnClickListener {
            closeFloatingMenuIfOpen()
            val mainActivity = activity as? MainActivity ?: return@setOnClickListener
            GitHubConfigDialog.show(
                activity = mainActivity,
                preferences = mainActivity.updatePreferences,
                updateManager = mainActivity.appUpdateManager,
                coroutineScope = viewLifecycleOwner.lifecycleScope
            )
        }

        binding.menuItemSettings.setOnClickListener {
            closeFloatingMenuIfOpen()
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
            @Suppress("DEPRECATION")
            requireActivity().overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        }
    }

    private fun openFloatingMenu() {
        isMenuOpen = true
        binding.viewHomeMenuScrim.visibility = View.VISIBLE
        binding.viewHomeMenuScrim.alpha = 0f
        binding.viewHomeMenuScrim.animate()
            .alpha(1f)
            .setDuration(CinemaAnimations.DURATION_MICRO)
            .start()
        CinemaAnimations.animateDropdownIn(binding.cardHomeFloatingMenu)
    }

    private fun closeFloatingMenuIfOpen() {
        if (!isMenuOpen) return
        isMenuOpen = false
        binding.viewHomeMenuScrim.animate()
            .alpha(0f)
            .setDuration(CinemaAnimations.DURATION_MICRO)
            .withEndAction {
                if (_binding != null) binding.viewHomeMenuScrim.visibility = View.GONE
            }
            .start()
        CinemaAnimations.animateDropdownOut(binding.cardHomeFloatingMenu)
    }

    private fun setupGenreFilterChips() {
        binding.chipGroupGenre.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipAll
            val filterKeyword = when (checkedId) {
                R.id.chipAction -> "Action"
                R.id.chipComedy -> "Comedy"
                R.id.chipHorror -> "Horror"
                R.id.chipScifi -> "Sci-Fi"
                R.id.chipDrama -> "Drama"
                R.id.chipAnimation -> "Animation"
                R.id.chipRomance -> "Romance"
                else -> null
            }

            applyGenreFilter(filterKeyword)
        }
    }

    private fun applyGenreFilter(keyword: String?) {
        if (keyword == null) {
            forYouAdapter.updateData(rawForYou)
            trendingAdapter.updateData(rawTrending)
            latestAdapter.updateData(rawLatest)
            actionAdapter.updateData(rawAction)
        } else {
            val aliases = when (keyword) {
                "Action" -> listOf("Action", "Aksi")
                "Comedy" -> listOf("Comedy", "Komedi")
                "Horror" -> listOf("Horror", "Horor")
                "Animation" -> listOf("Animation", "Animasi", "Keluarga", "Family")
                "Romance" -> listOf("Romance", "Romantis")
                else -> listOf(keyword)
            }
            val filter: (Movie) -> Boolean = { m ->
                m.genres.any { g -> aliases.any { alias -> g.contains(alias, ignoreCase = true) } }
            }
            forYouAdapter.updateData(rawForYou.filter(filter))
            trendingAdapter.updateData(rawTrending.filter(filter))
            latestAdapter.updateData(rawLatest.filter(filter))
            actionAdapter.updateData(rawAction.filter(filter))
        }
    }

    private fun setupRecyclerViews() {
        // Swipeable Hero Showcase Carousel + PagerSnapHelper + Dynamic Ambient Color
        heroAdapter = HeroBannerAdapter(
            movies = emptyList(),
            onWatchClick = { movie, _ -> handleHeroAction(movie) },
            onDetailClick = { movie, _ -> handleHeroAction(movie) },
            onArtworkLoaded = { pos, drawable ->
                heroDrawables[pos] = drawable
                if (pos == activeHeroIndex && _binding != null) {
                    AmbientColorHelper.animateAmbientBackdrop(binding.viewHomeAmbientBg, drawable)
                }
            }
        )
        val heroLm = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvHeroShowcase.layoutManager = heroLm
        binding.rvHeroShowcase.adapter = heroAdapter
        PagerSnapHelper().attachToRecyclerView(binding.rvHeroShowcase)
        binding.rvHeroShowcase.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val pos = heroLm.findFirstCompletelyVisibleItemPosition()
                    if (pos >= 0 && pos < heroSlides.size) {
                        onHeroSlideChanged(pos)
                    }
                }
            }
        })

        continueWatchingAdapter = com.cinemahub.app.ui.adapter.ContinueWatchingAdapter(emptyList()) { progress ->
            openDetailWithProgress(progress)
        }
        binding.rvContinueWatching.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvContinueWatching.setHasFixedSize(true)
        binding.rvContinueWatching.adapter = continueWatchingAdapter
        CinemaCarouselHelper.attach(binding.rvContinueWatching)

        forYouAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvForYouMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvForYouMovies.setHasFixedSize(true)
        binding.rvForYouMovies.adapter = forYouAdapter
        CinemaCarouselHelper.attach(binding.rvForYouMovies)

        trendingAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvTrendingMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvTrendingMovies.setHasFixedSize(true)
        binding.rvTrendingMovies.adapter = trendingAdapter
        CinemaCarouselHelper.attach(binding.rvTrendingMovies)

        latestAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvLatestMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvLatestMovies.setHasFixedSize(true)
        binding.rvLatestMovies.adapter = latestAdapter
        CinemaCarouselHelper.attach(binding.rvLatestMovies)

        actionAdapter = MovieCardAdapter(emptyList()) { openDetail(it) }
        binding.rvActionMovies.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvActionMovies.setHasFixedSize(true)
        binding.rvActionMovies.adapter = actionAdapter
        CinemaCarouselHelper.attach(binding.rvActionMovies)
    }

    private fun onHeroSlideChanged(pos: Int) {
        activeHeroIndex = pos
        currentFeaturedMovie = heroSlides.getOrNull(pos)
        if (heroSlides.isNotEmpty()) {
            binding.tvHeroSlideCounter.text = "${pos + 1} / ${heroSlides.size}"
        }
        heroDrawables[pos]?.let {
            AmbientColorHelper.animateAmbientBackdrop(binding.viewHomeAmbientBg, it)
        }
    }

    private fun setupListeners() {
        CinemaAnimations.attachPressEffect(binding.btnRandomMovie, 0.93f)

        binding.btnRetryHome.setOnClickListener {
            viewModel.loadHomeData()
        }

        // Randomize Movie Slide Smoothly
        binding.btnRandomMovie.setOnClickListener {
            randomizeFeaturedMovie()
        }
    }

    private fun randomizeFeaturedMovie() {
        if (heroSlides.size > 1) {
            var nextIdx = Random.nextInt(heroSlides.size)
            if (nextIdx == activeHeroIndex) nextIdx = (activeHeroIndex + 1) % heroSlides.size
            binding.rvHeroShowcase.smoothScrollToPosition(nextIdx)
            onHeroSlideChanged(nextIdx)
            heroSlides.getOrNull(nextIdx)?.let {
                Toast.makeText(requireContext(), "Sorotan: ${it.title}", Toast.LENGTH_SHORT).show()
            }
        } else if (allMoviesPool.isNotEmpty()) {
            val selected = allMoviesPool[Random.nextInt(allMoviesPool.size)]
            refreshHeroSlides(listOf(selected))
        }
    }

    private fun observeViewModel() {
        viewModel.isLoading.observe(viewLifecycleOwner) { isLoading ->
            binding.pbHomeLoading.visibility = if (isLoading) View.VISIBLE else View.GONE
            val showSkeleton = isLoading && rawForYou.isEmpty()
            if (showSkeleton) {
                binding.layoutHomeSkeleton.visibility = View.VISIBLE
                binding.cardFeatured.visibility = View.GONE
                CinemaAnimations.startSkeletonPulse(binding.layoutHomeSkeleton)
            } else {
                CinemaAnimations.stopSkeletonPulse(binding.layoutHomeSkeleton)
                binding.layoutHomeSkeleton.visibility = View.GONE
                binding.cardFeatured.visibility = View.VISIBLE
            }
        }

        viewModel.errorMessage.observe(viewLifecycleOwner) { error ->
            if (!error.isNullOrEmpty()) {
                binding.layoutHomeError.visibility = View.VISIBLE
                binding.tvHomeErrorMessage.text = error
            } else {
                binding.layoutHomeError.visibility = View.GONE
            }
        }

        viewModel.featuredMovie.observe(viewLifecycleOwner) { movie ->
            if (movie != null && heroSlides.isEmpty()) {
                refreshHeroSlides(buildPreferredHeroSlides(listOf(movie)))
            }
        }

        viewModel.forYouMovies.observe(viewLifecycleOwner) { list ->
            rawForYou = list
            updatePool(list)
            forYouAdapter.updateData(list)
            if (list.isNotEmpty()) {
                refreshHeroSlides(buildPreferredHeroSlides(list + rawTrending))
            }
        }

        viewModel.trendingMovies.observe(viewLifecycleOwner) { list ->
            rawTrending = list
            updatePool(list)
            trendingAdapter.updateData(list)
            if (heroSlides.size <= 2 && list.isNotEmpty()) {
                refreshHeroSlides(buildPreferredHeroSlides(rawForYou + list))
            }
        }

        viewModel.latestMovies.observe(viewLifecycleOwner) { list ->
            rawLatest = list
            updatePool(list)
            latestAdapter.updateData(list)
        }

        viewModel.genreActionMovies.observe(viewLifecycleOwner) { list ->
            rawAction = list
            updatePool(list)
            actionAdapter.updateData(list)
        }
    }

    private fun handleHeroAction(movie: Movie) {
        if (movie.id == HeroBannerAdapter.COMING_SOON_HERO_ID) {
            startActivity(Intent(requireContext(), SearchActivity::class.java))
            @Suppress("DEPRECATION")
            requireActivity().overridePendingTransition(R.anim.fragment_enter, R.anim.fragment_exit)
        } else {
            openDetail(movie)
        }
    }

    private fun buildPreferredHeroSlides(source: List<Movie>): List<Movie> {
        val comingSoonPromo = Movie(
            id = HeroBannerAdapter.COMING_SOON_HERO_ID,
            title = "2027 is Coming",
            originalTitle = "2027 is Coming",
            overview = "Frozen III, Ahsoka Season 2, Spider-Man: Beyond the Spider-Verse & Avengers: Secret Wars segera hadir!",
            posterUrl = "",
            backdropUrl = "",
            releaseYear = 2027,
            rating = 9.5,
            ratingCount = "Soon",
            duration = "Coming Soon",
            genres = listOf("Frozen III", "Spider-Man", "Avengers"),
            director = "CinemaHub Spotlight",
            ageRating = "SU"
        )

        val cleaned = source
            .distinctBy { it.id }
            .filter { m -> !m.title.contains("jagun", ignoreCase = true) }

        val cartoonOrFamily = cleaned.filter { m ->
            val t = m.title.lowercase()
            m.genres.any { g ->
                g.contains("Animation", true) || g.contains("Family", true) || g.contains("Cartoon", true) || g.contains("Anime", true)
            } || t.contains("toy story") || t.contains("frozen") || t.contains("spider") || t.contains("zootopia") || t.contains("moana") || t.contains("minions")
        }
        val others = cleaned.filter { m -> cartoonOrFamily.none { it.id == m.id } }
        return (listOf(comingSoonPromo) + cartoonOrFamily + others).take(8)
    }

    private fun updatePool(list: List<Movie>) {
        for (m in list) {
            if (allMoviesPool.none { it.id == m.id }) {
                allMoviesPool.add(m)
            }
        }
    }

    private fun refreshHeroSlides(slides: List<Movie>) {
        if (slides.isEmpty()) return
        heroSlides = slides
        heroDrawables.clear()
        heroAdapter.updateData(slides)
        activeHeroIndex = 0
        currentFeaturedMovie = slides.firstOrNull()
        binding.tvHeroSlideCounter.text = "1 / ${slides.size}"
    }

    override fun onResume() {
        super.onResume()
        refreshContinueWatching()
    }

    private fun refreshContinueWatching() {
        val list = com.cinemahub.app.core.progress.WatchProgressManager.getAllProgress(requireContext())
        if (list.isNotEmpty()) {
            binding.layoutContinueWatching.visibility = View.VISIBLE
            continueWatchingAdapter.updateData(list)
        } else {
            binding.layoutContinueWatching.visibility = View.GONE
        }
    }

    private fun openDetail(movie: Movie) {
        com.cinemahub.app.ui.detail.MovieDetailFloatingDialog.show(parentFragmentManager, movie)
    }

    private fun openDetailWithProgress(progress: com.cinemahub.app.core.progress.WatchProgress) {
        com.cinemahub.app.ui.detail.MovieDetailFloatingDialog.showFromProgress(
            fragmentManager = parentFragmentManager,
            movieId = progress.movieId,
            detailPath = progress.detailPath,
            title = progress.title,
            posterUrl = progress.posterUrl,
            backdropUrl = progress.backdropUrl,
            positionMs = progress.positionMs,
            season = progress.season,
            episode = progress.episode
        )
    }

    override fun onDestroyView() {
        super.onDestroyView()
        CinemaAnimations.stopSkeletonPulse(binding.layoutHomeSkeleton)
        _binding = null
    }
}
