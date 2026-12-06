package com.chiller3.bcr.player

import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.chiller3.bcr.R
import java.text.DateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

class RecordingsAdapter(
    private val onItemClickListener: OnItemClickListener,
    private val onSelectionChangeListener: OnSelectionChangeListener,
    private val onActionClickListener: OnActionClickListener
) : PagingDataAdapter<Recording, RecordingsAdapter.RecordingViewHolder>(RecordingDiffCallback()) {

    private val selectedItems = mutableSetOf<Recording>()
    private var expandedPosition = -1
    var selectionMode = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    clearSelection()
                }
                notifyDataSetChanged()
            }
        }

    interface OnItemClickListener {
        fun onItemClick(recording: Recording)
        fun onItemLongClick(recording: Recording): Boolean
    }

    interface OnSelectionChangeListener {
        fun onSelectionChanged(selectedItemCount: Int)
    }

    interface OnActionClickListener {
        fun onShareClick(recording: Recording)
        fun onRenameClick(recording: Recording)
        fun onDeleteClick(recording: Recording)
    }

    inner class RecordingViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val cardView: com.google.android.material.card.MaterialCardView = itemView.findViewById(R.id.card_view)
        val filenameTextView: TextView = itemView.findViewById(R.id.text_view_filename)
        val detailsTextView: TextView = itemView.findViewById(R.id.text_view_details)
        val checkBox: CheckBox = itemView.findViewById(R.id.checkbox_select)
        val expandableLayout: View = itemView.findViewById(R.id.layout_expandable)
        val expandIcon: View = itemView.findViewById(R.id.image_view_expand)
        val shareButton: View = itemView.findViewById(R.id.button_share)
        val renameButton: View = itemView.findViewById(R.id.button_rename)
        val deleteButton: View = itemView.findViewById(R.id.button_delete)

        init {
            val mainContent: View = itemView.findViewById(R.id.main_content)
            val clickListener = View.OnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    getItem(position)?.let { recording ->
                        if (selectionMode) {
                            toggleSelection(recording)
                        } else {
                            if (expandedPosition == position) {
                                expandedPosition = -1
                                notifyItemChanged(position)
                            }
                            onItemClickListener.onItemClick(recording)
                        }
                    }
                }
            }
            itemView.setOnClickListener(clickListener)
            mainContent.setOnClickListener(clickListener)
            filenameTextView.setOnClickListener(clickListener)
            detailsTextView.setOnClickListener(clickListener)
            itemView.setOnLongClickListener { 
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    getItem(position)?.let { recording ->
                        onItemClickListener.onItemLongClick(recording)
                    }
                }
                true
            }
            checkBox.setOnClickListener { 
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    getItem(position)?.let { recording ->
                        toggleSelection(recording)
                    }
                }
            }
            expandIcon.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    val prevExpanded = expandedPosition
                    expandedPosition = if (expandedPosition == position) -1 else position
                    if (prevExpanded != -1) notifyItemChanged(prevExpanded)
                    if (expandedPosition != -1) notifyItemChanged(expandedPosition)
                }
            }
            shareButton.setOnClickListener {
                getItem(bindingAdapterPosition)?.let { onActionClickListener.onShareClick(it) }
            }
            renameButton.setOnClickListener {
                getItem(bindingAdapterPosition)?.let { onActionClickListener.onRenameClick(it) }
            }
            deleteButton.setOnClickListener {
                getItem(bindingAdapterPosition)?.let { onActionClickListener.onDeleteClick(it) }
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecordingViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_recording, parent, false)
        return RecordingViewHolder(view)
    }

    override fun onBindViewHolder(holder: RecordingViewHolder, position: Int) {
        val recording = getItem(position)
        recording?.let {
            holder.filenameTextView.text = it.readableName

            val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
            val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
            val dateStr = dateFormat.format(java.util.Date(it.dateMillis))
            val timeStr = timeFormat.format(java.util.Date(it.dateMillis))
            val res = holder.itemView.context
            val typeStr = res.getString(when (it.direction?.lowercase()) {
                "in" -> R.string.direction_incoming
                "out" -> R.string.direction_outgoing
                "conference" -> R.string.direction_conference
                else -> R.string.direction_unknown
            })
            val formattedDuration = if (TimeUnit.MILLISECONDS.toHours(it.durationMillis) > 0) {
                String.format(
                    Locale.getDefault(),
                    "%02d:%02d:%02d",
                    TimeUnit.MILLISECONDS.toHours(it.durationMillis),
                    TimeUnit.MILLISECONDS.toMinutes(it.durationMillis) % 60,
                    TimeUnit.MILLISECONDS.toSeconds(it.durationMillis) % 60
                )
            } else {
                String.format(
                    Locale.getDefault(),
                    "%02d:%02d",
                    TimeUnit.MILLISECONDS.toMinutes(it.durationMillis) % 60,
                    TimeUnit.MILLISECONDS.toSeconds(it.durationMillis) % 60
                )
            }
            val formattedSize = Formatter.formatShortFileSize(holder.itemView.context, it.sizeBytes)
            holder.detailsTextView.text = "$dateStr • $typeStr • $timeStr | $formattedDuration | $formattedSize"

            val totalCount = itemCount
            val density = holder.itemView.resources.displayMetrics.density
            val radiusLarge = 20f * density
            val radiusSmall = 4f * density

            val (tl, tr, bl, br) = when {
                totalCount == 1 -> arrayOf(radiusLarge, radiusLarge, radiusLarge, radiusLarge)
                position == 0 -> arrayOf(radiusLarge, radiusLarge, radiusSmall, radiusSmall)
                position == totalCount - 1 -> arrayOf(radiusSmall, radiusSmall, radiusLarge, radiusLarge)
                else -> arrayOf(radiusSmall, radiusSmall, radiusSmall, radiusSmall)
            }

            holder.cardView.shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(tl)
                .setTopRightCornerSize(tr)
                .setBottomLeftCornerSize(bl)
                .setBottomRightCornerSize(br)
                .build()

            holder.checkBox.visibility = if (selectionMode) View.VISIBLE else View.GONE
            holder.checkBox.isChecked = selectedItems.contains(it)

            val isExpanded = position == expandedPosition && !selectionMode
            holder.expandableLayout.visibility = if (isExpanded) View.VISIBLE else View.GONE
            holder.expandIcon.rotation = if (isExpanded) 180f else 0f
            holder.expandIcon.visibility = if (selectionMode) View.GONE else View.VISIBLE
        }
    }

    fun toggleSelection(recording: Recording) {
        if (selectedItems.contains(recording)) {
            selectedItems.remove(recording)
        } else {
            selectedItems.add(recording)
        }
        onSelectionChangeListener.onSelectionChanged(selectedItems.size)
        notifyItemChanged(snapshot().indexOf(recording))
    }

    fun clearSelection() {
        selectedItems.clear()
        onSelectionChangeListener.onSelectionChanged(0)
        notifyDataSetChanged()
    }

    fun getSelectedItems(): Set<Recording> = selectedItems

    fun selectAll() {
        snapshot().items.forEach { recording ->
            if (!selectedItems.contains(recording)) {
                selectedItems.add(recording)
            }
        }
        onSelectionChangeListener.onSelectionChanged(selectedItems.size)
        notifyDataSetChanged()
    }

    class RecordingDiffCallback : DiffUtil.ItemCallback<Recording>() {
        override fun areItemsTheSame(oldItem: Recording, newItem: Recording): Boolean {
            return oldItem.uri == newItem.uri
        }

        override fun areContentsTheSame(oldItem: Recording, newItem: Recording): Boolean {
            return oldItem == newItem
        }
    }
}
