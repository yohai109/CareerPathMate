package com.yohai.careerpathmate.screens.jobdetails

import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import androidx.navigation.fragment.navArgs
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentJobDetailsBinding
import com.yohai.careerpathmate.screens.jobdetails.steplongclickdialog.StepLongClickDialog
import com.yohai.careerpathmate.uimodels.JobUiModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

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

        var initialPadding: Int? = null
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (initialPadding == null) {
                initialPadding = stepsRV.paddingBottom
            }
            stepsRV.updatePadding(bottom = (initialPadding ?: 0) + insets.bottom)
            fabWrapper.updatePadding(bottom = insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        jobDetailsFAB.setOnClickListener {
            val action = JobDetailsFragmentDirections
                .actionJobDetailsFragmentToCreateJobStepFragment(
                    viewModel.jobId
                )
            it.findNavController().navigate(action)
        }

        stepsRV.adapter = JobStepsAdapter(
            {
                val action = JobDetailsFragmentDirections
                    .actionJobDetailsFragmentToStepLongClickDialog(
                        stepId = it.id,
                        stepStatus = it.status,
                        stepName = it.name
                    )
                root.findNavController().navigate(action)
            },
            {
                val action = JobDetailsFragmentDirections
                    .actionJobDetailsFragmentToCreateJobStepFragment(
                        jobId = viewModel.jobId,
                        stepId = it.id
                    )

                root.findNavController().navigate(action)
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
                viewModel.currJob().collect {
                    withContext(Dispatchers.Main) {
                        jobInfo(it)
                    }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.CREATED) {
                viewModel.steps().collect {
                    Timber.d("Job steps updated")
                    (binding?.stepsRV?.adapter as? JobStepsAdapter)?.submitList(it)
                }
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
                        getString(R.string.step_deleted_with_undo, pending.name),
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