package com.chiller3.bcr.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ActionMode
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.paging.PagingData
import androidx.recyclerview.widget.LinearLayoutManager
import com.chiller3.bcr.MainActivity
import com.chiller3.bcr.R
import com.chiller3.bcr.databinding.FragmentRecordingsBinding
import kotlinx.coroutines.launch

class RecordingsFragment : Fragment(),
    RecordingsAdapter.OnItemClickListener,
    RecordingsAdapter.OnSelectionChangeListener,
    RecordingsAdapter.OnActionClickListener {

    private var _binding: FragmentRecordingsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: PlayerViewModel by activityViewModels()

    val recordingsAdapter: RecordingsAdapter by lazy {
        RecordingsAdapter(this, this, this)
    }

    private var actionMode: ActionMode? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentRecordingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.recyclerViewRecordings.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = recordingsAdapter
        }

        setupFilters()

        viewModel.searchResults.observe(viewLifecycleOwner) { list ->
            lifecycleScope.launch {
                recordingsAdapter.submitData(PagingData.from(list))
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun setupFilters() {
        val density = resources.displayMetrics.density
        val chipLarge = 16f * density
        val chipSmall = 4f * density
        val count = binding.chipGroupFilters.childCount
        for (i in 0 until count) {
            val chip = binding.chipGroupFilters.getChildAt(i) as? com.google.android.material.chip.Chip ?: continue
            val (tl, tr, bl, br) = when {
                count == 1 -> arrayOf(chipLarge, chipLarge, chipLarge, chipLarge)
                i == 0 -> arrayOf(chipLarge, chipSmall, chipLarge, chipSmall)
                i == count - 1 -> arrayOf(chipSmall, chipLarge, chipSmall, chipLarge)
                else -> arrayOf(chipSmall, chipSmall, chipSmall, chipSmall)
            }
            chip.shapeAppearanceModel = com.google.android.material.shape.ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(tl)
                .setTopRightCornerSize(tr)
                .setBottomLeftCornerSize(bl)
                .setBottomRightCornerSize(br)
                .build()
        }

        binding.chipGroupFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull()
            val filter = when (checkedId) {
                R.id.chip_filter_incoming -> "in"
                R.id.chip_filter_outgoing -> "out"
                R.id.chip_filter_conference -> "conference"
                else -> null
            }
            viewModel.setFilterDirection(filter)
        }
    }

    override fun onItemClick(recording: Recording) {
        val activity = requireActivity() as? MainActivity
        activity?.playRecording(recording)
    }

    override fun onShareClick(recording: Recording) {
        shareRecordings(setOf(recording))
    }

    override fun onRenameClick(recording: Recording) {
        renameRecording(recording)
    }

    override fun onDeleteClick(recording: Recording) {
        deleteRecordings(setOf(recording))
    }

    override fun onItemLongClick(recording: Recording): Boolean {
        startSelectionMode()
        recordingsAdapter.toggleSelection(recording)
        return true
    }

    override fun onSelectionChanged(selectedItemCount: Int) {
        if (selectedItemCount == 0) {
            exitSelectionMode()
        } else {
            actionMode?.invalidate()
        }
    }

    private fun startSelectionMode() {
        if (!recordingsAdapter.selectionMode) {
            recordingsAdapter.selectionMode = true
            val activity = requireActivity() as? androidx.appcompat.app.AppCompatActivity
            actionMode = activity?.startSupportActionMode(actionModeCallback)
        }
    }

    fun exitSelectionMode() {
        if (recordingsAdapter.selectionMode) {
            recordingsAdapter.selectionMode = false
            actionMode?.finish()
            actionMode = null
        }
    }

    private fun shareRecordings(selectedRecordings: Set<Recording>) {
        if (selectedRecordings.isEmpty()) return
        val fileUris = ArrayList<Uri>()
        for (recording in selectedRecordings) {
            val uri = if (recording.uri.scheme == "file") {
                androidx.core.content.FileProvider.getUriForFile(
                    requireContext(),
                    "${requireContext().packageName}.fileprovider",
                    java.io.File(recording.uri.path!!)
                )
            } else {
                recording.uri
            }
            fileUris.add(uri)
        }
        val shareIntent = Intent().apply {
            action = Intent.ACTION_SEND_MULTIPLE
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, fileUris)
            type = "audio/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.share_recordings_title)))
    }

    private fun deleteRecordings(selectedRecordings: Set<Recording>) {
        if (selectedRecordings.isEmpty()) return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.action_delete)
            .setMessage(R.string.dialog_confirm_delete_recordings_message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                lifecycleScope.launch {
                    viewModel.deleteRecordings(selectedRecordings)
                    exitSelectionMode()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun renameRecording(recording: Recording) {
        val input = EditText(requireContext())
        input.setText(recording.filename)
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.action_rename)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val newFilename = input.text.toString()
                if (newFilename.isNotBlank() && newFilename != recording.filename) {
                    lifecycleScope.launch {
                        val success = viewModel.renameRecording(recording, newFilename)
                        if (success) {
                            Toast.makeText(requireContext(), R.string.toast_recording_renamed, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(requireContext(), R.string.toast_rename_failed, Toast.LENGTH_SHORT).show()
                        }
                        exitSelectionMode()
                    }
                } else if (newFilename == recording.filename) {
                    Toast.makeText(requireContext(), R.string.toast_same_filename, Toast.LENGTH_SHORT).show()
                    exitSelectionMode()
                } else {
                    Toast.makeText(requireContext(), R.string.toast_filename_empty, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel) { dialog, _ ->
                dialog.cancel()
                exitSelectionMode()
            }
            .show()
    }

    private val actionModeCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            mode?.menuInflater?.inflate(R.menu.player_selection_menu, menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean {
            menu?.findItem(R.id.action_share)?.isVisible = recordingsAdapter.getSelectedItems().isNotEmpty()
            menu?.findItem(R.id.action_delete)?.isVisible = recordingsAdapter.getSelectedItems().isNotEmpty()
            menu?.findItem(R.id.action_rename)?.isVisible = recordingsAdapter.getSelectedItems().size == 1
            return true
        }

        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean {
            return when (item?.itemId) {
                R.id.action_share -> {
                    shareRecordings(recordingsAdapter.getSelectedItems())
                    mode?.finish()
                    true
                }
                R.id.action_delete -> {
                    deleteRecordings(recordingsAdapter.getSelectedItems())
                    true
                }
                R.id.action_rename -> {
                    val selected = recordingsAdapter.getSelectedItems()
                    if (selected.size == 1) renameRecording(selected.first())
                    true
                }
                R.id.action_select_all -> {
                    recordingsAdapter.selectAll()
                    true
                }
                R.id.action_clear_selection -> {
                    exitSelectionMode()
                    true
                }
                else -> false
            }
        }

        override fun onDestroyActionMode(mode: ActionMode?) {
            exitSelectionMode()
        }
    }
}
