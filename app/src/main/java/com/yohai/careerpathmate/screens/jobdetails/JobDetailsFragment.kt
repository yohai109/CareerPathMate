package com.yohai.careerpathmate.screens.jobdetails

import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import androidx.navigation.fragment.navArgs
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import androidx.navigation.NavController
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentJobDetailsBinding
import com.yohai.careerpathmate.screens.createstep.CreateJobStepFragmentArgs
import com.yohai.careerpathmate.screens.jobdetails.steplongclickdialog.StepLongClickDialog
import com.yohai.careerpathmate.screens.jobdetails.steplongclickdialog.StepLongClickDialogArgs
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import com.yohai.careerpathmate.uimodels.JobDetailsUiState
import com.yohai.careerpathmate.uimodels.JobUiModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class JobDetailsFragment : BaseFragment<FragmentJobDetailsBinding>(
    FragmentJobDetailsBinding::inflate
) {
    private val viewModel: JobDetailsViewModel by viewModels()
    private val navArgs: JobDetailsFragmentArgs by navArgs()
    private var deleteSnackbar: Snackbar? = null
    private var shownDeletionId: String? = null

    override fun FragmentJobDetailsBinding.initUI() {
        parentFragmentManager.setFragmentResultListener(
            StepLongClickDialog.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, result ->
            val stepId = result.getString(StepLongClickDialog.RESULT_STEP_ID)
                ?: return@setFragmentResultListener
            val stepName = result.getString(StepLongClickDialog.RESULT_STEP_NAME).orEmpty()
            viewModel.deleteStepWithUndo(stepId, stepName)
        }

        jobDetailsFAB.setOnClickListener {
            navigateToCreateStep()
        }

        stepsRV.adapter = JobStepsAdapter(
            {
                navigateToStep(
                    detailDestinationId = R.id.detailStepLongClickDialog,
                    singlePaneDestinationId = R.id.StepLongClickDialog,
                    arguments = StepLongClickDialogArgs(
                        stepId = it.id,
                        stepStatus = it.status,
                        stepName = it.name
                    ).toBundle()
                )
            },
            {
                navigateToStep(
                    detailDestinationId = R.id.detailCreateJobStepFragment,
                    singlePaneDestinationId = R.id.createJobStepFragment,
                    arguments = CreateJobStepFragmentArgs(
                        jobId = viewModel.jobId,
                        stepId = it.id
                    ).toBundle()
                )
            }
        )
        stepsRV.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
    }

    override fun initArguments() {
        viewModel.jobId = navArgs.jobId
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.CREATED) {
                viewModel.uiState.collect { renderState(it) }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.pendingStepDeletion.collect { pending ->
                    if (pending == null) {
                        deleteSnackbar?.dismiss()
                        deleteSnackbar = null
                        shownDeletionId = null
                        return@collect
                    }

                    if (pending.id == shownDeletionId) {
                        return@collect
                    }

                    val root = binding?.root ?: return@collect
                    shownDeletionId = pending.id
                    deleteSnackbar?.dismiss()
                    deleteSnackbar = Snackbar.make(
                        root,
                        getString(
                            R.string.step_deleted_with_undo,
                            root.context.bidiIsolated(pending.name)
                        ),
                        Snackbar.LENGTH_INDEFINITE
                    ).setAction(R.string.undo_action) {
                        viewModel.undoPendingStepDeletion()
                    }.addCallback(object : Snackbar.Callback() {
                        override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                            if (deleteSnackbar === transientBottomBar) {
                                deleteSnackbar = null
                                shownDeletionId = null
                            }
                        }
                    }).also { it.show() }
                }
            }
        }
    }

    private fun renderState(state: JobDetailsUiState) {
        val binding = binding ?: return
        when (state) {
            JobDetailsUiState.Loading -> {
                binding.jobContent.isVisible = false
                binding.screenState.showLoading(
                    titleRes = R.string.job_details_loading_title,
                    messageRes = R.string.job_details_loading_message
                )
            }

            JobDetailsUiState.Error -> {
                binding.jobContent.isVisible = false
                binding.screenState.showError(
                    titleRes = R.string.screen_state_error_title,
                    messageRes = R.string.screen_state_error_message,
                    actionLabelRes = R.string.action_retry
                ) {
                    viewModel.retry()
                }
            }

            JobDetailsUiState.RecordGone -> {
                binding.jobContent.isVisible = false
                binding.screenState.showMessage(
                    iconRes = R.drawable.ic_red_x,
                    titleRes = R.string.record_gone_title,
                    messageRes = R.string.job_record_gone_message,
                    actionLabelRes = R.string.back_to_jobs_action
                ) {
                    binding.root.findNavController().navigateUp()
                }
            }

            is JobDetailsUiState.Content -> {
                binding.screenState.hide()
                binding.jobContent.isVisible = true
                jobInfo(state.job)

                (binding.stepsRV.adapter as? JobStepsAdapter)?.submitList(state.steps)
                val hasSteps = state.steps.isNotEmpty()
                binding.stepsRV.isVisible = hasSteps
                if (hasSteps) {
                    binding.stepsEmptyState.hide()
                } else {
                    binding.stepsEmptyState.showMessage(
                        iconRes = R.drawable.ic_plus,
                        titleRes = R.string.job_details_empty_steps_title,
                        messageRes = R.string.job_details_empty_steps_message,
                        actionLabelRes = R.string.job_details_add_first_step
                    ) {
                        navigateToCreateStep()
                    }
                }
            }
        }
    }

    private fun navigateToCreateStep() {
        navigateToStep(
            detailDestinationId = R.id.detailCreateJobStepFragment,
            singlePaneDestinationId = R.id.createJobStepFragment,
            arguments = CreateJobStepFragmentArgs(jobId = viewModel.jobId).toBundle()
        )
    }

    /**
     * The same details destination is hosted either by the activity's navigation
     * graph (single-pane) or by the two-pane detail graph. Pick the matching
     * destination id so navigation works in both hosts without duplicating the
     * screen.
     */
    private fun navigateToStep(
        detailDestinationId: Int,
        singlePaneDestinationId: Int,
        arguments: android.os.Bundle
    ) {
        val controller: NavController = binding?.root?.findNavController() ?: return
        val destinationId = if (controller.graph.findNode(detailDestinationId) != null) {
            detailDestinationId
        } else {
            singlePaneDestinationId
        }
        controller.navigate(destinationId, arguments)
    }

    private fun jobInfo(jobToShow: JobUiModel) {
        binding?.apply {
            (activity as? MainActivity)?.setToolbarTitle(jobToShow.companyName)

            contact.text = jobToShow.contactName
            description.text = jobToShow.description

            status.setText(jobToShow.status.title)
            statusIcon.setImageResource(jobToShow.status.icon)

            location.setText(jobToShow.location.title)
            locationIcon.setImageResource(jobToShow.location.icon)
        }
    }
}