package com.cinemahub.app.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.cinemahub.app.R
import com.cinemahub.app.data.model.CastMember
import com.cinemahub.app.databinding.ItemCastMemberBinding

class CastAdapter(
    private val castList: List<CastMember>
) : RecyclerView.Adapter<CastAdapter.CastViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CastViewHolder {
        val binding = ItemCastMemberBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CastViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CastViewHolder, position: Int) {
        holder.bind(castList[position])
    }

    override fun getItemCount(): Int = castList.size

    inner class CastViewHolder(
        private val binding: ItemCastMemberBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(cast: CastMember) {
            binding.tvCastName.text = cast.name
            binding.tvCastRole.text = cast.role

            if (cast.avatarUrl.isNotEmpty()) {
                binding.ivCastAvatar.load(cast.avatarUrl) {
                    crossfade(true)
                    placeholder(R.drawable.placeholder_avatar)
                    error(R.drawable.placeholder_avatar)
                }
            } else {
                binding.ivCastAvatar.setImageResource(R.drawable.placeholder_avatar)
            }
        }
    }
}
