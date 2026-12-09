package com.cinemahub.app.ui.posterlive

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.cinemahub.app.data.model.Movie
import com.cinemahub.app.data.repository.MovieRepository
import com.cinemahub.app.databinding.DialogPosterLivePickerBinding
import com.cinemahub.app.ui.adapter.MovieSearchAdapter
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pemilih & Pencarian Film Profesional untuk Poster Live:
 * Mencari langsung ke seluruh katalog OmegaTech MovieBox-pro via API,
 * dengan indikator loading yang jelas selama mengetik dan memuat hasil.
 */
class PosterLiveMoviePickerBottomSheet : BottomSheetDialogFragment() {

    private var _binding: DialogPosterLivePickerBinding? = null
    private val binding get() = _binding!!

    private var slotIndex: Int = 0
    private var onMovieSelected: ((Movie) -> Unit)? = null
    private lateinit var adapter: MovieSearchAdapter
    private var searchJob: Job? = null
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        slotIndex = arguments?.getInt(ARG_SLOT_INDEX, 0) ?: 0
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogPosterLivePickerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.tvPickerTitle.text = "Pilih Film untuk Kartu ${slotIndex + 1}"
        binding.btnClosePicker.setOnClickListener { dismiss() }

        adapter = MovieSearchAdapter(emptyList()) { movie ->
            onMovieSelected?.invoke(movie)
            dismiss()
        }
        binding.rvPickerMovies.layoutManager = LinearLayoutManager(requireContext())
        binding.rvPickerMovies.adapter = adapter

        // Muat katalog awal
        loadMovies("")

        binding.etPickerSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString().orEmpty()
                showLoadingState()
                searchJob?.cancel()
                searchJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(320L)
                    loadMovies(query)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun showLoadingState() {
        if (_binding == null) return
        binding.pbPickerLoading.visibility = View.VISIBLE
        binding.pbPickerInlineSpinner.visibility = View.VISIBLE
        binding.layoutPickerLoading.visibility = View.VISIBLE
        binding.tvPickerEmpty.visibility = View.GONE
        binding.rvPickerMovies.visibility = View.INVISIBLE
    }

    private fun loadMovies(query: String) {
        if (_binding == null) return
        showLoadingState()

        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = MovieRepository.searchMovies(query)
            if (!isAdded || _binding == null) return@launch
            binding.pbPickerLoading.visibility = View.GONE
            binding.pbPickerInlineSpinner.visibility = View.GONE
            binding.layoutPickerLoading.visibility = View.GONE

            val list = result.getOrDefault(emptyList())
            adapter.updateData(list)
            binding.rvPickerMovies.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
            binding.tvPickerEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    override fun onDestroyView() {
        searchJob?.cancel()
        loadJob?.cancel()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "PosterLiveMoviePickerBottomSheet"
        private const val ARG_SLOT_INDEX = "arg_slot_index"

        fun show(
            fragmentManager: androidx.fragment.app.FragmentManager,
            slotIndex: Int,
            onSelected: (Movie) -> Unit
        ) {
            PosterLiveMoviePickerBottomSheet().apply {
                arguments = Bundle().apply { putInt(ARG_SLOT_INDEX, slotIndex) }
                onMovieSelected = onSelected
            }.show(fragmentManager, TAG)
        }
    }
}
