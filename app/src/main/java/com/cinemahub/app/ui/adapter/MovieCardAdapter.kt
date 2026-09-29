package com.cinemahub.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.ItemMovieCardBinding
import java.util.Locale

class MovieCardAdapter(
    private var movies: List<Movie>,
    private val onMovieClick: (Movie) -> Unit
) : RecyclerView.Adapter<MovieCardAdapter.MovieViewHolder>() {

    fun updateData(newMovies: List<Movie>) {
        this.movies = newMovies
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MovieViewHolder {
        val binding = ItemMovieCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MovieViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MovieViewHolder, position: Int) {
        holder.bind(movies[position])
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
