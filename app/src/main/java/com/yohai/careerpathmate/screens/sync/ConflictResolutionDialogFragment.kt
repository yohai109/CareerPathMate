package com.yohai.careerpathmate.screens.sync

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.databinding.DialogSyncConflictBinding
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.sync.SyncConflictChoice
import com.yohai.careerpathmate.sync.SyncConflictDetail
import com.yohai.careerpathmate.sync.SyncUserMessage
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ConflictResolutionDialogFragment : DialogFragment() {

    private val viewModel: ConflictResolutionViewModel by viewModels()
    private var _binding: DialogSyncConflictBinding? = null
    private val binding: DialogSyncConflictBinding
        get() = checkNotNull(_binding)
    private var renderedRevision: Long? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogSyncConflictBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val entityType = arguments?.getString(ARG_ENTITY_TYPE)
            ?.let { runCatching { SyncEntityType.valueOf(it) }.getOrNull() }
        val entityId = arguments?.getString(ARG_ENTITY_ID)
        if (entityType == null || entityId.isNullOrBlank()) {
            dismissAllowingStateLoss()
            return
        }

        binding.conflictConfirmButton.setOnClickListener { viewModel.confirm() }
        binding.conflictCancelButton.setOnClickListener { dismissAllowingStateLoss() }
        binding.conflictDiscardButton.setOnClickListener { confirmDiscard() }
        binding.conflictRestoreButton.setOnClickListener { confirmRestore() }

        viewModel.start(entityType, entityId)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    if (state.message == SyncUserMessage.ConflictApplied ||
                        state.message == SyncUserMessage.RestoredAsNew ||
                        state.message == SyncUserMessage.Discarded
                    ) {
                        dismissAllowingStateLoss()
                        return@collect
                    }
                    render(state.detail, state)
                    state.message?.let { message ->
                        binding.conflictMessage.isVisible = true
                        binding.conflictMessage.setText(message.messageRes())
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        renderedRevision = null
        super.onDestroyView()
    }

    private fun render(detail: SyncConflictDetail?, state: ConflictResolutionUiState) {
        binding.conflictProgress.isVisible = state.loading || state.submitting
        binding.conflictMessage.isVisible = state.message != null
        state.message?.let { binding.conflictMessage.setText(it.messageRes()) }

        if (detail == null) {
            binding.conflictTitle.setText(
                if (state.loading) {
                    R.string.sync_conflict_loading
                } else {
                    R.string.sync_conflict_gone
                }
            )
            binding.conflictSubtitle.setText(
                if (state.loading) {
                    R.string.sync_conflict_explanation
                } else {
                    R.string.sync_conflict_gone_explanation
                }
            )
            binding.conflictFieldsContainer.removeAllViews()
            binding.conflictFieldsContainer.isVisible = false
            binding.conflictEditVsDeleteMessage.isVisible = false
            binding.conflictEditVsDeleteActions.isVisible = false
            binding.conflictConfirmButton.isVisible = false
            return
        }

        binding.conflictTitle.text = getString(
            R.string.sync_conflict_title,
            requireContext().bidiIsolated(detail.label)
        )
        binding.conflictSubtitle.setText(R.string.sync_conflict_explanation)
        binding.conflictFieldsContainer.isVisible = !detail.serverDeleted
        binding.conflictEditVsDeleteMessage.isVisible = detail.serverDeleted
        binding.conflictEditVsDeleteActions.isVisible = detail.serverDeleted
        binding.conflictConfirmButton.isVisible = !detail.serverDeleted
        binding.conflictConfirmButton.isEnabled = state.canConfirm
        binding.conflictDiscardButton.isEnabled = !state.submitting
        binding.conflictRestoreButton.isEnabled = !state.submitting

        if (detail.serverDeleted) {
            binding.conflictFieldsContainer.removeAllViews()
            renderedRevision = detail.serverRevision
            return
        }

        if (renderedRevision != detail.serverRevision) {
            renderedRevision = detail.serverRevision
            buildFieldRows(detail)
        }
        updateChoiceRows(detail, state)
    }

    private fun buildFieldRows(detail: SyncConflictDetail) {
        binding.conflictFieldsContainer.removeAllViews()
        detail.fields.forEach { field ->
            val container = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, spacing(), 0, spacing())
            }
            container.addView(TextView(requireContext()).apply {
                text = getString(fieldLabelRes(field.key))
                textSize = TEXT_SP
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                contentDescription = getString(
                    R.string.sync_conflict_field_label,
                    text
                )
            })

            val values = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 2f
            }
            values.addView(valueColumn(
                getString(R.string.sync_conflict_local_heading),
                field.localValue
            ), weighted())
            values.addView(valueColumn(
                getString(R.string.sync_conflict_cloud_heading),
                field.cloudValue
            ), weighted())
            container.addView(values)

            val group = RadioGroup(requireContext()).apply {
                orientation = RadioGroup.HORIZONTAL
                id = View.generateViewId()
            }
            val local = radioButton(
                getString(
                    R.string.sync_conflict_choose_local,
                    getString(fieldLabelRes(field.key))
                ),
                View.generateViewId()
            )
            val cloud = radioButton(
                getString(
                    R.string.sync_conflict_choose_cloud,
                    getString(fieldLabelRes(field.key))
                ),
                View.generateViewId()
            )
            group.addView(local)
            group.addView(cloud)
            group.tag = field.key
            local.tag = field.key
            cloud.tag = field.key
            group.setOnCheckedChangeListener { _, checkedId ->
                when (checkedId) {
                    local.id -> viewModel.choose(field.key, SyncConflictChoice.Local)
                    cloud.id -> viewModel.choose(field.key, SyncConflictChoice.Cloud)
                }
            }
            container.addView(group)

            val divider = View(requireContext()).apply {
                setBackgroundResource(R.color.sync_divider)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1
                )
            }
            binding.conflictFieldsContainer.addView(container)
            binding.conflictFieldsContainer.addView(divider)
        }
    }

    private fun updateChoiceRows(
        detail: SyncConflictDetail,
        state: ConflictResolutionUiState
    ) {
        detail.fields.forEach { field ->
            val group = binding.conflictFieldsContainer.findViewWithTag<RadioGroup>(field.key)
                ?: return@forEach
            val choice = state.choices[field.key] ?: return@forEach
            val selectedId = when (choice) {
                SyncConflictChoice.Local -> group.getChildAt(0).id
                SyncConflictChoice.Cloud -> group.getChildAt(1).id
            }
            if (group.checkedRadioButtonId != selectedId) group.check(selectedId)
        }
    }

    private fun valueColumn(heading: String, value: String): LinearLayout =
        LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, spacing() / 2, spacing(), spacing() / 2)
            addView(TextView(requireContext()).apply {
                text = heading
                textSize = TEXT_SMALL_SP
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            addView(TextView(requireContext()).apply {
                text = value.ifBlank { getString(R.string.sync_conflict_empty_value) }
                textSize = TEXT_SP
            })
        }

    private fun radioButton(text: String, id: Int): RadioButton =
        RadioButton(requireContext()).apply {
            this.id = id
            this.text = text
            contentDescription = text
            minHeight = resources.getDimensionPixelSize(R.dimen.minTouchTargetSize)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

    private fun weighted() = LinearLayout.LayoutParams(
        0,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        1f
    )

    private fun spacing(): Int = resources.getDimensionPixelSize(R.dimen.syncSpacingSmall)

    private fun confirmDiscard() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sync_conflict_discard_title)
            .setMessage(R.string.sync_conflict_discard_message)
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.sync_conflict_discard_confirm) { _, _ ->
                viewModel.discard()
            }
            .show()
    }

    private fun confirmRestore() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sync_conflict_restore_title)
            .setMessage(R.string.sync_conflict_restore_message)
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.sync_conflict_restore_confirm) { _, _ ->
                viewModel.restoreAsNew()
            }
            .show()
    }

    companion object {
        const val TAG = "sync-conflict"
        private const val ARG_ENTITY_TYPE = "entityType"
        private const val ARG_ENTITY_ID = "entityId"
        private const val TEXT_SP = 16f
        private const val TEXT_SMALL_SP = 14f

        fun newInstance(
            entityType: SyncEntityType,
            entityId: String
        ): ConflictResolutionDialogFragment = ConflictResolutionDialogFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_ENTITY_TYPE, entityType.name)
                putString(ARG_ENTITY_ID, entityId)
            }
        }
    }
}
