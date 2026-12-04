package com.yohai.careerpathmate.screens.jobslist.joblongclickdialog

import android.os.Bundle
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseBottomSheetDialogFragment
import com.yohai.careerpathmate.databinding.DialogJobListLongClickBinding
import com.yohai.careerpathmate.local.model.JobStatus
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import com.yohai.careerpathmate.uimodels.JobUiStatus
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class JobLongClickDialog : BaseBottomSheetDialogFragment<DialogJobListLongClickBinding>(
    DialogJobListLongClickBinding::inflate
) {
    private val viewModel: JobListLongClickViewModel by viewModels()
    private val arg: JobLongClickDialogArgs by navArgs()
    private var jobId: String? = null
    private var currStatus: JobUiStatus? = null

    override fun DialogJobListLongClickBinding.initUI() {
        when (currStatus) {
            JobUiStatus.OnGoing -> markAsOnGoingAction.isVisible = false
            JobUiStatus.Old -> markAsArchiveAction.isVisible = false
            JobUiStatus.Yes -> markAsYesAction.isVisible = false
            JobUiStatus.No -> markAsNoAction.isVisible = false
            null -> Toast.makeText(
                context?.applicationContext,
                context?.getString(R.string.error_illegal_argument),
                Toast.LENGTH_SHORT
            ).show()
        }

        editAction.setOnClickListener {
            jobId?.let { jobId ->
                val action = JobLongClickDialogDirections
                    .actionJobLongClickDialogToCreateJobFragment(
                        jobId
                    )

                this@JobLongClickDialog.findNavController().navigate(action)
            }
        }

        markAsNoAction.setOnClickListener {
            jobId?.let { id -> viewModel.updateStatus(id, JobStatus.No) }
            this@JobLongClickDialog.dismiss()
        }

        markAsArchiveAction.setOnClickListener {
            jobId?.let { id -> viewModel.updateStatus(id, JobStatus.Old) }
            this@JobLongClickDialog.dismiss()
        }
        markAsYesAction.setOnClickListener {
            jobId?.let { id -> viewModel.updateStatus(id, JobStatus.Yes) }
            this@JobLongClickDialog.dismiss()
        }
        markAsOnGoingAction.setOnClickListener {
            jobId?.let { id -> viewModel.updateStatus(id, JobStatus.OnGoing) }
            this@JobLongClickDialog.dismiss()
        }
        deleteAction.setOnClickListener {
            showDeleteConfirmation()
        }
    }

    private fun showDeleteConfirmation() {
        val id = jobId ?: return
        val name = arg.jobName.ifBlank { getString(R.string.unnamed_job) }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_job_confirmation_title)
            .setMessage(
                getString(
                    R.string.delete_job_confirmation_message,
                    requireContext().bidiIsolated(name)
                )
            )
            .setNegativeButton(R.string.cancel_action, null)
            .setNeutralButton(R.string.archive_instead_action) { _, _ ->
                viewModel.updateStatus(id, JobStatus.Old)
                dismiss()
            }
            .setPositiveButton(R.string.delete_job_confirm_action) { _, _ ->
                parentFragmentManager.setFragmentResult(
                    REQUEST_KEY,
                    bundleOf(RESULT_JOB_ID to id, RESULT_JOB_NAME to name)
                )
                dismiss()
            }
            .show()
    }

    override fun initObservers() {

    }

    override fun Bundle.initArguments() {
        jobId = arg.jobId
        currStatus = arg.jobStatus
    }

    companion object {
        const val REQUEST_KEY = "delete_job_request"
        const val RESULT_JOB_ID = "job_id"
        const val RESULT_JOB_NAME = "job_name"
    }
}