package com.cinemahub.app.ui.viewmodel

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.repository.MovieRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SearchViewModel : ViewModel() {

    private val _searchResults = MutableLiveData<List<Movie>>()
    val searchResults: LiveData<List<Movie>> = _searchResults

    private val _isSearching = MutableLiveData<Boolean>()
    val isSearching: LiveData<Boolean> = _isSearching

    private val _errorMessage = MutableLiveData<String?>()
    val errorMessage: LiveData<String?> = _errorMessage

    private var searchJob: Job? = null
    private var lastQuery: String = ""

    init {
        // Initially show catalog / popular movies
        searchMovies("", debounceMs = 0)
    }

    fun onQueryChanged(query: String) {
        lastQuery = query
        searchMovies(query, debounceMs = 400)
    }

    fun retry() {
        searchMovies(lastQuery, debounceMs = 0)
    }

    private fun searchMovies(query: String, debounceMs: Long) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounceMs > 0) {
                delay(debounceMs)
            }

            _isSearching.value = true
            _errorMessage.value = null

            try {
                val result = MovieRepository.searchMovies(query)
                val list = result.getOrDefault(emptyList())
                _searchResults.value = list
                _isSearching.value = false
            } catch (e: Exception) {
                _isSearching.value = false
                _errorMessage.value = "Gagal mencari film: ${e.localizedMessage ?: "Koneksi bermasalah"}"
                _searchResults.value = emptyList()
            }
        }
    }
}
