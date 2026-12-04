package com.yohai.careerpathmate.screens.backup

import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.backup.LocalBackupDocument
import com.yohai.careerpathmate.backup.LocalBackupMessage
import com.yohai.careerpathmate.backup.LocalBackupUiState
import com.yohai.careerpathmate.backup.LocalBackupViewModel
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentLocalBackupBinding
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LocalBackupFragment :
    BaseFragment<FragmentLocalBackupBinding>(FragmentLocalBackupBinding::inflate) {

    private val viewModel: LocalBackupViewModel by viewModels()
    private var shownPendingRestore: LocalBackupDocument? = null

    private val createBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportTo(uri)
    }

    private val openBackup = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importFrom(uri)
    }

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.local_backup_title)
    }

    override fun FragmentLocalBackupBinding.initUI() {
        exportBackupButton.setOnClickListener {
            createBackup.launch(suggestedFileName())
        }
        restoreBackupButton.setOnClickListener {
            openBackup.launch(
                arrayOf(
                    "application/json",
                    "text/json",
                    "text/plain",
                    "application/octet-stream"
                )
            )
        }
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    binding?.render(state)
                    showConfirmationIfNeeded(state)
                }
            }
        }
    }

    private fun FragmentLocalBackupBinding.render(state: LocalBackupUiState) {
        localBackupCounts.text = getString(
            R.string.local_backup_counts,
            jobs(state.jobCount),
            steps(state.stepCount)
        )
        localBackupProgress.isVisible = state.busy
        exportBackupButton.isEnabled = !state.busy
        restoreBackupButton.isEnabled = !state.busy

        val message = state.message
        localBackupMessage.isVisible = message != null && !state.busy
        if (message != null) {
            localBackupMessage.text = messageText(message, state)
            localBackupMessage.setTextColor(
                MaterialColors.getColor(
                    root,
                    if (state.messageIsError) {
                        androidx.appcompat.R.attr.colorError
                    } else {
                        androidx.appcompat.R.attr.colorPrimary
                    }
                )
            )
        }
    }

    private fun FragmentLocalBackupBinding.messageText(
        message: LocalBackupMessage,
        state: LocalBackupUiState
    ): String = when (message) {
        LocalBackupMessage.ExportSucceeded -> getString(
            R.string.local_backup_export_success,
            jobs(state.messageJobCount),
            steps(state.messageStepCount)
        )

        LocalBackupMessage.ExportFailed -> getString(R.string.local_backup_export_failed)
        LocalBackupMessage.LoadFailed -> getString(R.string.local_backup_load_failed)
        LocalBackupMessage.InvalidFile -> getString(R.string.local_backup_invalid_file)
        LocalBackupMessage.UnsupportedVersion ->
            getString(R.string.local_backup_unsupported_version)

        LocalBackupMessage.FileTooLarge -> getString(R.string.local_backup_file_too_large)
        LocalBackupMessage.DuplicateIds -> getString(R.string.local_backup_duplicate_ids)
        LocalBackupMessage.MissingParent -> getString(R.string.local_backup_missing_parent)
        LocalBackupMessage.Collision -> getString(
            R.string.local_backup_collision,
            jobIds(state.conflictingJobCount),
            stepIds(state.conflictingStepCount)
        )

        LocalBackupMessage.ImportSucceeded -> getString(
            if (state.workspaceIsGuest) {
                R.string.local_backup_import_success_guest
            } else {
                R.string.local_backup_import_success_account
            },
            jobs(state.messageJobCount),
            steps(state.messageStepCount)
        )

        LocalBackupMessage.ImportFailed -> getString(R.string.local_backup_import_failed)
        LocalBackupMessage.WorkspaceChanged ->
            getString(R.string.local_backup_workspace_changed)
    }

    private fun jobs(count: Int): String =
        resources.getQuantityString(R.plurals.count_jobs, count, count)

    private fun steps(count: Int): String =
        resources.getQuantityString(R.plurals.count_steps, count, count)

    private fun jobIds(count: Int): String =
        resources.getQuantityString(R.plurals.count_job_ids, count, count)

    private fun stepIds(count: Int): String =
        resources.getQuantityString(R.plurals.count_step_ids, count, count)

    private fun showConfirmationIfNeeded(state: LocalBackupUiState) {
        val pending = state.pendingRestore
        if (pending == null) {
            shownPendingRestore = null
            return
        }
        if (pending === shownPendingRestore) return
        shownPendingRestore = pending

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.local_backup_confirm_title)
            .setMessage(
                getString(
                    R.string.local_backup_confirm_message,
                    jobs(state.pendingJobCount),
                    steps(state.pendingStepCount)
                )
            )
            .setNegativeButton(R.string.cancel_action) { _, _ ->
                viewModel.cancelRestore()
            }
            .setPositiveButton(R.string.local_backup_confirm_action) { _, _ ->
                viewModel.confirmRestore()
            }
            .setOnCancelListener { viewModel.cancelRestore() }
            .show()
    }

    private fun suggestedFileName(): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return "careerpathmate-backup-$day.json"
    }
}
