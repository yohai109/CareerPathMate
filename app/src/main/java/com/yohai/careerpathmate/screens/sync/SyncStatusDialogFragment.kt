package com.yohai.careerpathmate.screens.sync

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import com.google.android.material.button.MaterialButton
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.databinding.DialogSyncStatusBinding
import com.yohai.careerpathmate.sync.SyncConflictSummary
import com.yohai.careerpathmate.sync.SyncOverallStatus
import com.yohai.careerpathmate.sync.SyncQueueItem
import com.yohai.careerpathmate.sync.SyncStatusUiState
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import dagger.hilt.android.AndroidEntryPoint
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SyncStatusDialogFragment : DialogFragment() {

    private val viewModel: SyncStatusViewModel by viewModels()
    private var _binding: DialogSyncStatusBinding? = null
    private val binding: DialogSyncStatusBinding
        get() = checkNotNull(_binding)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogSyncStatusBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.syncNowButton.setOnClickListener { viewModel.syncNow() }
        binding.syncCloseButton.setOnClickListener { dismissAllowingStateLoss() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (!state.visible) {
                        dismissAllowingStateLoss()
                    } else {
                        render(state)
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.syncing.collect { syncing ->
                    binding.syncProgress.isVisible = syncing
                    binding.syncNowButton.isEnabled = !syncing
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.message.collect { message ->
                    binding.syncMessage.isVisible = message != null
                    if (message != null) {
                        binding.syncMessage.setText(message.messageRes())
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT
        )
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun render(state: SyncStatusUiState) {
        binding.syncSummary.setText(state.overall.labelRes())
        binding.syncSummary.text = summaryText(state)
        binding.syncLastSuccess.text = state.lastSuccessAt?.let { lastSuccess ->
            getString(
                R.string.sync_last_success,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(lastSuccess))
            )
        } ?: getString(R.string.sync_last_success_never)

        binding.syncPendingLabel.isVisible = state.pending.isNotEmpty()
        binding.syncPendingList.isVisible = state.pending.isNotEmpty()
        binding.syncPendingList.text = state.pending.joinToString("\n") { queueText(it) }

        binding.syncFailuresLabel.isVisible = state.failures.isNotEmpty()
        binding.syncFailuresList.isVisible = state.failures.isNotEmpty()
        binding.syncFailuresList.text = state.failures.joinToString("\n") { failureText(it) }

        binding.syncConflictsLabel.isVisible = state.conflicts.isNotEmpty()
        binding.syncConflictsContainer.isVisible = state.conflicts.isNotEmpty()
        binding.syncConflictsContainer.removeAllViews()
        state.conflicts.forEach { conflict ->
            binding.syncConflictsContainer.addView(conflictButton(conflict))
        }

        binding.syncReauthMessage.isVisible = state.reauthenticationRequired
        binding.syncNowButton.isEnabled = state.overall != SyncOverallStatus.NeedsReauthentication
        binding.syncNowButton.setText(
            if (state.overall == SyncOverallStatus.NeedsReauthentication) {
                R.string.sync_sign_in_again_action
            } else {
                R.string.sync_now_action
            }
        )
        binding.syncNowButton.setOnClickListener {
            if (state.overall == SyncOverallStatus.NeedsReauthentication) {
                val activity = activity
                dismissAllowingStateLoss()
                activity?.let {
                    runCatching {
                        it.findNavController(R.id.nav_host_fragment)
                            .navigate(R.id.accountFragment)
                    }
                }
            } else {
                viewModel.syncNow()
            }
        }
    }

    private fun summaryText(state: SyncStatusUiState): String = when (state.overall) {
        SyncOverallStatus.Pending -> resources.getQuantityString(
            R.plurals.sync_summary_pending,
            state.pendingCount,
            state.pendingCount
        )

        SyncOverallStatus.Failed -> resources.getQuantityString(
            R.plurals.sync_summary_failed,
            state.failureCount,
            state.failureCount
        )

        SyncOverallStatus.Conflict -> resources.getQuantityString(
            R.plurals.sync_summary_conflict,
            state.conflictCount,
            state.conflictCount
        )

        SyncOverallStatus.Synced -> getString(R.string.sync_summary_synced)
        SyncOverallStatus.NotSynced -> getString(R.string.sync_summary_not_synced)
        SyncOverallStatus.Syncing -> getString(R.string.sync_status_syncing)
        SyncOverallStatus.NeedsReauthentication -> getString(
            R.string.sync_summary_reauthentication
        )

        SyncOverallStatus.Hidden -> ""
    }

    private fun queueText(item: SyncQueueItem): String = when (item.entityType) {
        com.yohai.careerpathmate.local.model.SyncEntityType.Job ->
            getString(R.string.sync_item_job, requireContext().bidiIsolated(item.label))

        com.yohai.careerpathmate.local.model.SyncEntityType.Step ->
            getString(R.string.sync_item_step, requireContext().bidiIsolated(item.label))
    }

    private fun failureText(item: SyncQueueItem): String {
        val base = queueText(item)
        return item.failureCode?.let {
            getString(R.string.sync_failure_with_code, base, it)
        } ?: base
    }

    private fun conflictButton(conflict: SyncConflictSummary): MaterialButton =
        MaterialButton(requireContext()).apply {
            isAllCaps = false
            minHeight = resources.getDimensionPixelSize(R.dimen.minTouchTargetSize)
            val item = when (conflict.entityType) {
                com.yohai.careerpathmate.local.model.SyncEntityType.Job ->
                    getString(
                        R.string.sync_item_job,
                        requireContext().bidiIsolated(conflict.label)
                    )

                com.yohai.careerpathmate.local.model.SyncEntityType.Step ->
                    getString(
                        R.string.sync_item_step,
                        requireContext().bidiIsolated(conflict.label)
                    )
            }
            text = if (conflict.serverDeleted) {
                getString(R.string.sync_conflict_row_deleted, item)
            } else {
                resources.getQuantityString(
                    R.plurals.sync_conflict_row_fields,
                    conflict.fieldCount,
                    item,
                    conflict.fieldCount
                )
            }
            contentDescription = getString(
                R.string.sync_conflict_review_content_description,
                text
            )
            setOnClickListener {
                ConflictResolutionDialogFragment
                    .newInstance(conflict.entityType, conflict.entityId)
                    .show(parentFragmentManager, ConflictResolutionDialogFragment.TAG)
            }
        }

    companion object {
        const val TAG = "sync-status"

        fun newInstance(): SyncStatusDialogFragment = SyncStatusDialogFragment()
    }
}
