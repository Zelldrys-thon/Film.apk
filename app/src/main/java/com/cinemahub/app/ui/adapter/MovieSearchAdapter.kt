package com.cinemahub.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.databinding.ItemMovieSearchBinding
import java.util.Locale

class MovieSearchAdapter(
    private var movies: List<Movie>,
    private val onMovieClick: (Movie) -> Unit
) : RecyclerView.Adapter<MovieSearchAdapter.SearchViewHolder>() {

    fun updateData(newMovies: List<Movie>) {
        this.movies = newMovies
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SearchViewHolder {
        val binding = ItemMovieSearchBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SearchViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SearchViewHolder, position: Int) {
        holder.bind(movies[position])
    }

    override fun getItemCount(): Int = movies.size

    inner class SearchViewHolder(
        private val binding: ItemMovieSearchBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(movie: Movie) {
            binding.tvSearchTitle.text = movie.title
            binding.tvSearchRating.text = String.format(Locale.US, "%.1f", movie.rating)
            binding.tvSearchYear.text = movie.releaseYear.toString()
            binding.tvSearchDuration.text = movie.duration
            binding.tvSearchGenres.text = movie.genres.joinToString(" • ")
            binding.tvSearchOverview.text = movie.overview

            binding.ivSearchPoster.load(movie.posterUrl) {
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
