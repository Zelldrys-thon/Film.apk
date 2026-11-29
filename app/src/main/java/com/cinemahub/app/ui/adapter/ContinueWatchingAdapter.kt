package com.cinemahub.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.core.progress.WatchProgress
import com.cinemahub.app.core.ui.CinemaAnimations
import com.cinemahub.app.databinding.ItemContinueWatchingBinding

class ContinueWatchingAdapter(
    private var items: List<WatchProgress>,
    private val onItemClick: (WatchProgress) -> Unit
) : RecyclerView.Adapter<ContinueWatchingAdapter.ViewHolder>() {

    fun updateData(newItems: List<WatchProgress>) {
        val diffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = items.size
            override fun getNewListSize(): Int = newItems.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return items[oldItemPosition].movieId == newItems[newItemPosition].movieId
            }
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                return items[oldItemPosition] == newItems[newItemPosition]
            }
        })
        this.items = newItems
        diffResult.dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemContinueWatchingBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        CinemaAnimations.attachPressEffect(binding.root, pressedScale = 0.96f)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(
        private val binding: ItemContinueWatchingBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: WatchProgress) {
            binding.tvMovieTitle.text = item.title
            val percent = item.progressPercent
            val remainMin = item.remainingMinutes

            val progressDesc = if (remainMin > 0) {
                "$percent% • Tersisa ${remainMin}m"
            } else {
                "$percent% ditonton"
            }
            binding.tvProgressText.text = progressDesc
            binding.progressBarWatch.progress = percent

            val imageSource = item.backdropUrl.ifBlank { item.posterUrl }
            binding.ivThumbnail.load(imageSource) {
                crossfade(true)
                placeholder(R.drawable.placeholder_backdrop)
                error(R.drawable.placeholder_backdrop)
            }

            binding.root.setOnClickListener {
                onItemClick(item)
            }
        }
    }
}
