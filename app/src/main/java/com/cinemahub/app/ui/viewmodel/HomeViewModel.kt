package com.cinemahub.app.ui.viewmodel

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.repository.MovieRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class HomeViewModel : ViewModel() {

    private val _featuredMovie = MutableLiveData<Movie?>()
    val featuredMovie: LiveData<Movie?> = _featuredMovie

    private val _forYouMovies = MutableLiveData<List<Movie>>()
    val forYouMovies: LiveData<List<Movie>> = _forYouMovies

    private val _trendingMovies = MutableLiveData<List<Movie>>()
    val trendingMovies: LiveData<List<Movie>> = _trendingMovies

    private val _latestMovies = MutableLiveData<List<Movie>>()
    val latestMovies: LiveData<List<Movie>> = _latestMovies

    private val _genreActionMovies = MutableLiveData<List<Movie>>()
    val genreActionMovies: LiveData<List<Movie>> = _genreActionMovies

    private val _isLoading = MutableLiveData<Boolean>()
    val isLoading: LiveData<Boolean> = _isLoading

    private val _errorMessage = MutableLiveData<String?>()
    val errorMessage: LiveData<String?> = _errorMessage

    init {
        loadHomeData()
    }

    fun loadHomeData() {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            try {
                val forYouDeferred = async { MovieRepository.getForYouMovies() }
                val trendingDeferred = async { MovieRepository.getTrendingMovies() }
                val latestDeferred = async { MovieRepository.getNowPlayingMovies() }
                val actionDeferred = async { MovieRepository.getMoviesByGenre(28) } // Genre Aksi (28)

                val forYouResult = forYouDeferred.await()
                val trendingResult = trendingDeferred.await()
                val latestResult = latestDeferred.await()
                val actionResult = actionDeferred.await()

                val forYou = forYouResult.getOrDefault(emptyList())
                val trending = trendingResult.getOrDefault(emptyList())
                val latest = latestResult.getOrDefault(emptyList())
                val action = actionResult.getOrDefault(emptyList())

                _forYouMovies.value = forYou
                _trendingMovies.value = trending
                _latestMovies.value = latest
                _genreActionMovies.value = action

                val hero = forYou.firstOrNull() ?: trending.firstOrNull() ?: MovieRepository.getFeaturedMovie()
                _featuredMovie.value = hero

                _isLoading.value = false
            } catch (e: Exception) {
                _isLoading.value = false
                _errorMessage.value = "Gagal memuat film dari API: ${e.localizedMessage ?: "Koneksi bermasalah"}"
                _featuredMovie.value = MovieRepository.getFeaturedMovie()
                _forYouMovies.value = MovieRepository.getAllMovies()
                _latestMovies.value = MovieRepository.getAllMovies()
            }
        }
    }
}
