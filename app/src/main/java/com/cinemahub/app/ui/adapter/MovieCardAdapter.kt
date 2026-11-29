package com.cinemahub.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.ItemMovieCardBinding
import java.util.Locale

class MovieCardAdapter(
    private var movies: List<Movie>,
    private val onMovieClick: (Movie) -> Unit
) : RecyclerView.Adapter<MovieCardAdapter.MovieViewHolder>() {

    private var lastAnimatedPosition = -1

    fun updateData(newMovies: List<Movie>) {
        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = movies.size
            override fun getNewListSize(): Int = newMovies.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return movies[oldItemPosition].id == newMovies[newItemPosition].id
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return movies[oldItemPosition] == newMovies[newItemPosition]
            }
        })
        this.movies = newMovies
        diffResult.dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MovieViewHolder {
        val binding = ItemMovieCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        CinemaAnimations.attachPressEffect(binding.root, pressedScale = 0.95f)
        return MovieViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MovieViewHolder, position: Int) {
        holder.bind(movies[position])
        if (position > lastAnimatedPosition && position < 8) {
            CinemaAnimations.animateItemEntrance(holder.itemView, position)
            lastAnimatedPosition = position
        }
    }

    override fun onViewDetachedFromWindow(holder: MovieViewHolder) {
        super.onViewDetachedFromWindow(holder)
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        holder.itemView.translationY = 0f
    }

    override fun getItemCount(): Int = movies.size

    inner class MovieViewHolder(
        private val binding: ItemMovieCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(movie: Movie) {
            binding.tvMovieTitle.text = movie.title
            binding.tvYearBadge.text = movie.releaseYear.toString()
            binding.tvRatingBadge.text = String.format(Locale.US, "%.1f", movie.rating)
            binding.tvMovieGenre.text = movie.genres.joinToString(" • ")

            binding.ivPoster.load(movie.posterUrl) {
                crossfade(true)
                placeholder(R.drawable.placeholder_poster)
                error(R.drawable.placeholder_poster)
            }

            binding.root.setOnClickListener {
                onMovieClick(movie)
            }
        }
    }
}
