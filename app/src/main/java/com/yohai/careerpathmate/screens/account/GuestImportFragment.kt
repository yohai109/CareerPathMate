package com.yohai.careerpathmate.screens.account

import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentGuestImportBinding
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@AndroidEntryPoint
class GuestImportFragment :
    BaseFragment<FragmentGuestImportBinding>(FragmentGuestImportBinding::inflate) {

    private val viewModel: GuestImportViewModel by viewModels()

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.guest_import_title)
    }

    override fun FragmentGuestImportBinding.initUI() {
        copyButton.setOnClickListener { viewModel.copyToAccount() }
        retryButton.setOnClickListener { viewModel.retryImport() }
        notNowButton.setOnClickListener { finish() }
        continueButton.setOnClickListener { finish() }
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    binding?.render(state)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    delay(PROGRESS_REFRESH_MILLIS)
                    viewModel.refresh()
                }
            }
        }
    }

    private fun FragmentGuestImportBinding.render(state: GuestImportUiState) {
        importLoading.isVisible = state.stage == GuestImportStage.Loading
        importTitle.isVisible = state.stage != GuestImportStage.Loading
        targetAccountText.isVisible = state.stage != GuestImportStage.Loading &&
            state.stage != GuestImportStage.NotSignedIn
        countsText.isVisible = targetAccountText.isVisible
        importMessage.isVisible = state.stage != GuestImportStage.Loading
        guestPreservationNote.isVisible = state.stage != GuestImportStage.Loading

        val label = state.targetLabel.ifBlank {
            getString(R.string.guest_import_target_unknown)
        }
        targetAccountText.text = getString(
            R.string.guest_import_target_account,
            root.context.bidiIsolated(label)
        )
        val jobCount = resources.getQuantityString(
            R.plurals.guest_jobs,
            state.guestJobCount,
            state.guestJobCount
        )
        val stepCount = resources.getQuantityString(
            R.plurals.guest_steps,
            state.guestStepCount,
            state.guestStepCount
        )
        countsText.text = getString(R.string.guest_import_counts, jobCount, stepCount)

        copyButton.isVisible = state.stage == GuestImportStage.Ready
        notNowButton.isVisible = state.stage == GuestImportStage.Ready
        retryButton.isVisible = state.stage == GuestImportStage.Failed
        continueButton.isVisible = state.stage in setOf(
            GuestImportStage.NotSignedIn,
            GuestImportStage.Empty,
            GuestImportStage.Queued,
            GuestImportStage.InProgress,
            GuestImportStage.Completed,
            GuestImportStage.Failed
        )

        val showProgress = state.stage in setOf(
            GuestImportStage.Queued,
            GuestImportStage.InProgress,
            GuestImportStage.Completed
        ) && state.totalRecords > 0
        importProgress.isVisible = showProgress
        importProgress.progress = if (state.stage == GuestImportStage.Completed) {
            100
        } else {
            state.progressPercent
        }
        progressText.isVisible = showProgress
        if (showProgress) {
            progressText.text = getString(
                R.string.guest_import_progress_format,
                state.syncedRecords,
                state.totalRecords,
                state.copiedJobs + state.copiedSteps
            )
        }

        failureText.isVisible = state.stage == GuestImportStage.Failed
        importMessage.text = when (state.stage) {
            GuestImportStage.Loading -> ""
            GuestImportStage.NotSignedIn -> getString(R.string.guest_import_not_signed_in)
            GuestImportStage.Empty -> getString(R.string.guest_import_empty_message)
            GuestImportStage.Ready -> getString(R.string.guest_import_ready_message)
            GuestImportStage.Queued -> getString(R.string.guest_import_queued_message)
            GuestImportStage.InProgress -> getString(R.string.guest_import_in_progress_message)
            GuestImportStage.Completed -> getString(R.string.guest_import_completed_message)
            GuestImportStage.Failed -> ""
        }
        failureText.text = getString(R.string.guest_import_failed_message)

        val enabled = !state.busy && state.stage != GuestImportStage.Loading
        copyButton.isEnabled = enabled
        retryButton.isEnabled = enabled
        notNowButton.isEnabled = enabled
        continueButton.isEnabled = enabled
    }

    private fun finish() {
        if (!isAdded) return
        val controller = findNavController()
        if (controller.previousBackStackEntry?.destination?.id == R.id.accountFragment) {
            controller.navigateUp()
            return
        }
        if (!controller.popBackStack(R.id.jobsListFragment, false) &&
            controller.currentDestination?.id != R.id.jobsListFragment
        ) {
            controller.navigate(R.id.jobsListFragment)
        }
    }

    private companion object {
        const val PROGRESS_REFRESH_MILLIS = 1_500L
    }
}
