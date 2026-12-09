package com.cinemahub.app.ui.adapter

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.ItemHeroSlideBinding
import java.util.Locale

class HeroBannerAdapter(
    private var movies: List<Movie>,
    private val onWatchClick: (Movie, View) -> Unit,
    private val onDetailClick: (Movie, View) -> Unit,
    private val onArtworkLoaded: (Int, Drawable) -> Unit
) : RecyclerView.Adapter<HeroBannerAdapter.HeroViewHolder>() {

    companion object {
        const val COMING_SOON_HERO_ID = "promo_coming_soon_2027"
    }

    fun updateData(newMovies: List<Movie>) {
        this.movies = newMovies
        notifyDataSetChanged()
    }

    fun getItemAt(position: Int): Movie? = movies.getOrNull(position)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HeroViewHolder {
        val binding = ItemHeroSlideBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        CinemaAnimations.attachPressEffect(binding.btnHeroWatch, 0.96f)
        CinemaAnimations.attachPressEffect(binding.btnHeroDetail, 0.96f)
        return HeroViewHolder(binding)
    }

    override fun onBindViewHolder(holder: HeroViewHolder, position: Int) {
        holder.bind(movies[position], position)
    }

    override fun getItemCount(): Int = movies.size

    inner class HeroViewHolder(
        private val binding: ItemHeroSlideBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(movie: Movie, position: Int) {
            if (movie.id == COMING_SOON_HERO_ID) {
                binding.tvHeroTag.text = "COMING SOON 2027"
                binding.tvHeroTitle.text = movie.title
                binding.tvHeroOverview.text = movie.overview
                binding.tvHeroRating.text = "HOT"
                binding.tvHeroYear.text = "2027"
                binding.tvHeroGenre.text = movie.genres.joinToString(" • ")

                binding.ivHeroBackdrop.load(R.drawable.banner_coming_soon_2027) {
                    crossfade(240)
                    target(
                        onSuccess = { result ->
                            binding.ivHeroBackdrop.setImageDrawable(result)
                            onArtworkLoaded(position, result)
                        }
                    )
                }
                binding.root.setOnClickListener { onDetailClick(movie, binding.ivHeroBackdrop) }
                binding.btnHeroWatch.setOnClickListener { onWatchClick(movie, binding.ivHeroBackdrop) }
                binding.btnHeroDetail.setOnClickListener { onDetailClick(movie, binding.ivHeroBackdrop) }
                return
            }

            binding.tvHeroTag.text = if (movie.isSeries) "SERIAL UNGGULAN" else "FILM UNGGULAN"
            binding.tvHeroTitle.text = movie.title
            binding.tvHeroOverview.text = movie.overview.ifBlank {
                "Saksikan tayangan pilihan dengan kualitas sinematik dan detail lengkap."
            }
            binding.tvHeroRating.text = String.format(Locale.US, "%.1f", movie.rating)
            binding.tvHeroYear.text = movie.releaseYear.toString()
            binding.tvHeroGenre.text = movie.genres.take(3).joinToString(" • ")

            val art = movie.backdropUrl.ifEmpty { movie.posterUrl }
            binding.ivHeroBackdrop.load(art) {
                crossfade(240)
                placeholder(R.drawable.placeholder_backdrop)
                error(R.drawable.placeholder_backdrop)
                target(
                    onStart = { binding.ivHeroBackdrop.setImageResource(R.drawable.placeholder_backdrop) },
                    onSuccess = { result ->
                        binding.ivHeroBackdrop.setImageDrawable(result)
                        onArtworkLoaded(position, result)
                    },
                    onError = { binding.ivHeroBackdrop.setImageResource(R.drawable.placeholder_backdrop) }
                )
            }

            binding.root.setOnClickListener { onDetailClick(movie, binding.ivHeroBackdrop) }
            binding.btnHeroWatch.setOnClickListener { onWatchClick(movie, binding.ivHeroBackdrop) }
            binding.btnHeroDetail.setOnClickListener { onDetailClick(movie, binding.ivHeroBackdrop) }
        }
    }
}
