package com.shiftandchangemedia.soundmi.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.shiftandchangemedia.soundmi.R
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.SourceType
import com.shiftandchangemedia.soundmi.sources.AudioUtils

class AudioListAdapter(
    private val onClick: (AudioItem, Int) -> Unit,
    private val onLongClick: (AudioItem, Int) -> Boolean
) : RecyclerView.Adapter<AudioListAdapter.Holder>() {

    private val items = mutableListOf<AudioItem>()
    private var playingUri: String? = null

    fun submitList(newItems: List<AudioItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun setPlayingUri(uri: String?) {
        if (playingUri == uri) return
        playingUri = uri
        notifyDataSetChanged()
    }

    fun currentItems(): List<AudioItem> = items.toList()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_audio_row, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context
        val isNowPlaying = !item.isFolder && playingUri != null && playingUri == item.uri

        holder.itemView.isSelected = isNowPlaying
        holder.txtTitle.text = item.title
        holder.txtTitle.setTextColor(
            ContextCompat.getColor(
                ctx,
                if (isNowPlaying) R.color.accent_cyan else R.color.text_primary
            )
        )
        holder.txtSubtitle.text = item.subtitle.ifBlank { item.source.badge }

        val iconRes = when {
            item.source == SourceType.BLUETOOTH && item.isFolder -> R.drawable.ic_bluetooth
            item.isFolder && item.source == SourceType.GOOGLE_DRIVE -> R.drawable.ic_drive
            item.isFolder && (item.source == SourceType.LAN_DLNA || item.source == SourceType.LAN_SMB || item.source == SourceType.LAN_WEBDAV) -> R.drawable.ic_lan
            item.isFolder -> R.drawable.ic_folder
            else -> R.drawable.ic_music
        }
        holder.imgIcon.setImageResource(iconRes)
        val iconTint = when {
            isNowPlaying -> R.color.accent_cyan
            item.source == SourceType.GOOGLE_DRIVE -> R.color.accent_amber
            item.source == SourceType.LAN_DLNA || item.source == SourceType.LAN_SMB || item.source == SourceType.LAN_WEBDAV -> R.color.accent_emerald
            item.source == SourceType.BLUETOOTH -> R.color.accent_cyan
            item.isFolder -> R.color.accent_amber
            else -> R.color.text_secondary
        }
        holder.imgIcon.setColorFilter(ContextCompat.getColor(ctx, iconTint))

        val badgeText = item.format.ifBlank { item.source.badge }
        holder.txtBadge.text = badgeText
        holder.txtBadge.setTextColor(
            ContextCompat.getColor(
                ctx,
                when {
                    badgeText == "CONNECTED" -> R.color.accent_emerald
                    item.isFolder -> R.color.accent_amber
                    else -> R.color.accent_cyan
                }
            )
        )

        if (item.durationMs > 0L) {
            holder.txtDuration.visibility = View.VISIBLE
            holder.txtDuration.text = AudioUtils.formatDuration(item.durationMs)
        } else {
            holder.txtDuration.visibility = View.GONE
        }

        holder.itemView.setOnClickListener { onClick(item, position) }
        holder.itemView.setOnLongClickListener { onLongClick(item, position) }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val imgIcon: ImageView = view.findViewById(R.id.imgRowIcon)
        val txtTitle: TextView = view.findViewById(R.id.txtRowTitle)
        val txtSubtitle: TextView = view.findViewById(R.id.txtRowSubtitle)
        val txtBadge: TextView = view.findViewById(R.id.txtRowBadge)
        val txtDuration: TextView = view.findViewById(R.id.txtRowDuration)
    }
}
