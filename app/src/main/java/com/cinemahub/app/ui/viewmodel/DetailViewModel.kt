package com.cinemahub.app.ui.viewmodel

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.repository.MovieRepository
import kotlinx.coroutines.launch

class DetailViewModel : ViewModel() {

    private val _movieDetail = MutableLiveData<Movie?>()
    val movieDetail: LiveData<Movie?> = _movieDetail

    private val _similarMovies = MutableLiveData<List<Movie>>()
    val similarMovies: LiveData<List<Movie>> = _similarMovies

    private val _isLoading = MutableLiveData<Boolean>()
    val isLoading: LiveData<Boolean> = _isLoading

    private val _errorMessage = MutableLiveData<String?>()
    val errorMessage: LiveData<String?> = _errorMessage

    fun loadMovie(id: String, detailPath: String? = null, titleHint: String? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null

            val result = MovieRepository.getMovieDetails(id, detailPath, titleHint)
            if (result.isSuccess) {
                val movie = result.getOrNull()
                _movieDetail.value = movie
                _isLoading.value = false

                val similarResult = MovieRepository.getSimilarMovies(movie?.id ?: id, movie)
                _similarMovies.value = similarResult.getOrDefault(emptyList())
            } else {
                _isLoading.value = false
                _errorMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Gagal memuat detail film"
            }
        }
    }
}
