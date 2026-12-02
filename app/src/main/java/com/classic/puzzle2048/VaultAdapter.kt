package com.classic.puzzle2048

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.classic.puzzle2048.databinding.ItemVaultBinding

/**
 * Lightweight RecyclerView adapter for vault items with per-item show/hide state.
 */
class VaultAdapter(
    private val onItemClick: (PasswordEntry) -> Unit,
    private val onItemLongClick: (PasswordEntry) -> Unit,
    private val onDeleteClick: (PasswordEntry) -> Unit
) : ListAdapter<PasswordEntry, VaultAdapter.VaultViewHolder>(EntryDiffCallback) {

    private val revealedIds = HashSet<String>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VaultViewHolder {
        val binding = ItemVaultBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VaultViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VaultViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(
        holder: VaultViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_VISIBILITY)) {
            holder.bindPasswordState(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    fun hideEntry(id: String) {
        revealedIds.remove(id)
    }

    fun clearAll() {
        revealedIds.clear()
        submitList(emptyList())
    }

    inner class VaultViewHolder(
        private val binding: ItemVaultBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onItemClick(getItem(pos))
                }
            }

            binding.root.setOnLongClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onItemLongClick(getItem(pos))
                }
                true
            }

            binding.btnToggleVisibility.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    val item = getItem(pos)
                    if (!revealedIds.add(item.id)) {
                        revealedIds.remove(item.id)
                    }
                    notifyItemChanged(pos, PAYLOAD_VISIBILITY)
                }
            }

            binding.btnDelete.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    onDeleteClick(getItem(pos))
                }
            }
        }

        fun bind(entry: PasswordEntry) {
            binding.tvLabel.text = entry.label
            bindPasswordState(entry)
        }

        fun bindPasswordState(entry: PasswordEntry) {
            val isRevealed = entry.id in revealedIds
            if (isRevealed) {
                binding.tvPassword.typeface = Typeface.MONOSPACE
                binding.tvPassword.text = entry.password
                binding.btnToggleVisibility.setImageResource(R.drawable.ic_visibility_off)
            } else {
                binding.tvPassword.typeface = Typeface.DEFAULT
                binding.tvPassword.setText(R.string.masked_password)
                binding.btnToggleVisibility.setImageResource(R.drawable.ic_visibility)
            }
        }
    }

    private object EntryDiffCallback : DiffUtil.ItemCallback<PasswordEntry>() {
        override fun areItemsTheSame(oldItem: PasswordEntry, newItem: PasswordEntry): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: PasswordEntry, newItem: PasswordEntry): Boolean {
            return oldItem == newItem
        }
    }

    companion object {
        private const val PAYLOAD_VISIBILITY = "visibility"
    }
}
