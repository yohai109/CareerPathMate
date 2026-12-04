package com.yohai.careerpathmate.screens.jobslist

import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.widget.SearchView.OnQueryTextListener
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentJobsListBinding
import com.yohai.careerpathmate.screens.jobslist.joblongclickdialog.JobLongClickDialog
import com.yohai.careerpathmate.screens.sync.SyncStatusDialogFragment
import com.yohai.careerpathmate.screens.sync.SyncStatusViewModel
import com.yohai.careerpathmate.screens.sync.labelRes
import com.yohai.careerpathmate.sync.SyncOverallStatus
import com.yohai.careerpathmate.sync.SyncStatusUiState
import com.yohai.careerpathmate.uimodels.JobListUiState
import com.yohai.careerpathmate.uimodels.JobLocationUi
import com.yohai.careerpathmate.uimodels.JobUiStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch


@AndroidEntryPoint
class JobsListFragment : BaseFragment<FragmentJobsListBinding>(FragmentJobsListBinding::inflate) {
    private val viewModel: JobListViewModel by viewModels()
    private val syncViewModel: SyncStatusViewModel by viewModels()
    private var deleteSnackbar: Snackbar? = null
    private var shownDeletionId: String? = null

    override fun FragmentJobsListBinding.initUI() {
        parentFragmentManager.setFragmentResultListener(
            JobLongClickDialog.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, result ->
            val jobId = result.getString(JobLongClickDialog.RESULT_JOB_ID) ?: return@setFragmentResultListener
            val jobName = result.getString(JobLongClickDialog.RESULT_JOB_NAME).orEmpty()
            viewModel.deleteJobWithUndo(jobId, jobName)
        }

        var initialPadding: Int? = null
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (initialPadding == null) {
                initialPadding = jobsListRV.paddingBottom
            }
            jobsListRV.updatePadding(bottom = initialPadding + insets.bottom)
            fabWrapper.updatePadding(bottom = insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        newJobFab.setOnClickListener {
            navigateToCreateJob()
        }

        syncIndicator.setOnClickListener {
            if (parentFragmentManager.findFragmentByTag(SyncStatusDialogFragment.TAG) == null) {
                SyncStatusDialogFragment.newInstance()
                    .show(parentFragmentManager, SyncStatusDialogFragment.TAG)
            }
        }

        jobsListRV.adapter = JobListAdapter(
            onClickListener = {
                val action = JobsListFragmentDirections
                    .actionJobsListFragmentToJobDetailsFragment(
                        jobId = it.id
                    )
                root.findNavController().navigate(action)
            },
            onLongClickListener = {
                val navController = root.findNavController()
                val action = JobsListFragmentDirections
                    .actionJobsListFragmentToJobListLongClickDialog(
                        jobId = it.id,
                        jobStatus = it.status,
                        jobName = it.companyName
                    )
                navController.navigate(action)
            }
        )

        jobsListRV.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
        val dividerItemDecoration = DividerItemDecoration(
            jobsListRV.context,
            RecyclerView.VERTICAL
        )

        jobsListRV.addItemDecoration(dividerItemDecoration)

        (activity as? MenuHost)?.addMenuProvider(
            menuProvider,
            viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )

        searchBar.setOnQueryTextListener(object : OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                viewModel.setSearchTerm(query ?: "")
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                viewModel.setSearchTerm(newText ?: "")
                return true
            }
        })

        filterBtn.setOnClickListener {
            val filtersVisible = !filterMenu.root.isVisible
            filterMenu.root.isVisible = filtersVisible
            filterBtn.isSelected = filtersVisible
            filterBtn.contentDescription = getString(
                if (filtersVisible) {
                    R.string.hide_filters_content_description
                } else {
                    R.string.filter_jobs_content_description
                }
            )
        }

        JobUiStatus.values().forEach { currStatus ->
            val chip = Chip(context).apply {
                setText(currStatus.title)
                setChipIconResource(currStatus.icon)
                isSelected = viewModel.isFiltered(currStatus)

                setOnClickListener {
                    it.isSelected = !it.isSelected
                    viewModel.toggleStatusFilter(currStatus)
                }
            }
            filterMenu.statusFilterOptions.addView(chip)
        }

        JobLocationUi.values().forEach { currLocation ->
            val chip = Chip(context).apply {
                setText(currLocation.title)
                setChipIconResource(currLocation.icon)
                isSelected = viewModel.isFiltered(currLocation)

                setOnClickListener {
                    it.isSelected = !it.isSelected
                    viewModel.toggleLocationFilter(currLocation)
                }
            }
            filterMenu.locationFilterOptions.addView(chip)
        }
    }

    override fun initObservers() {
        lifecycleScope.launch(Dispatchers.Main) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.CREATED) {
                viewModel.uiState.collect { renderState(it) }
            }
        }

        lifecycleScope.launch(Dispatchers.Main) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                syncViewModel.state.collect { renderSyncIndicator(it) }
            }
        }

        lifecycleScope.launch(Dispatchers.Main) {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.pendingDeletion.collect { pending ->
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
                        getString(R.string.job_deleted_with_undo, pending.name),
                        Snackbar.LENGTH_INDEFINITE
                    ).setAction(R.string.undo_action) {
                        viewModel.undoPendingDeletion()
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

    private fun renderSyncIndicator(state: SyncStatusUiState) {
        val binding = binding ?: return
        binding.syncIndicator.isVisible = state.visible
        if (!state.visible) return

        val summary = when (state.overall) {
            SyncOverallStatus.Pending -> getString(
                R.string.sync_summary_pending,
                state.pendingCount
            )

            SyncOverallStatus.Failed -> getString(
                R.string.sync_summary_failed,
                state.failureCount
            )

            SyncOverallStatus.Conflict -> getString(
                R.string.sync_summary_conflict,
                state.conflictCount
            )

            else -> getString(state.overall.labelRes())
        }
        binding.syncIndicatorText.text = summary
        binding.syncIndicatorAction.setText(
            if (state.overall == SyncOverallStatus.NeedsReauthentication) {
                R.string.sync_sign_in_again_action
            } else {
                R.string.sync_status_title
            }
        )
        binding.syncIndicator.contentDescription = getString(
            R.string.sync_indicator_content_description,
            summary
        )
    }

    private fun renderState(state: JobListUiState) {
        val binding = binding ?: return
        when (state) {
            JobListUiState.Loading -> {
                binding.jobsListRV.isVisible = false
                binding.screenState.showLoading(
                    titleRes = R.string.jobs_list_loading_title,
                    messageRes = R.string.jobs_list_loading_message
                )
            }

            JobListUiState.Empty -> {
                binding.jobsListRV.isVisible = false
                binding.screenState.showMessage(
                    iconRes = R.drawable.ic_plus,
                    titleRes = R.string.jobs_list_empty_title,
                    messageRes = R.string.jobs_list_empty_message,
                    actionLabelRes = R.string.jobs_list_add_first_job
                ) {
                    navigateToCreateJob()
                }
            }

            JobListUiState.FilteredEmpty -> {
                binding.jobsListRV.isVisible = false
                binding.screenState.showMessage(
                    iconRes = R.drawable.ic_search,
                    titleRes = R.string.jobs_list_filtered_empty_title,
                    messageRes = R.string.jobs_list_filtered_empty_message,
                    actionLabelRes = R.string.jobs_list_clear_filters
                ) {
                    clearFilters()
                }
            }

            JobListUiState.Error -> {
                binding.jobsListRV.isVisible = false
                binding.screenState.showError(
                    titleRes = R.string.screen_state_error_title,
                    messageRes = R.string.screen_state_error_message,
                    actionLabelRes = R.string.action_retry
                ) {
                    viewModel.retry()
                }
            }

            is JobListUiState.Content -> {
                binding.screenState.hide()
                binding.jobsListRV.isVisible = true
                (binding.jobsListRV.adapter as? JobListAdapter)?.submitList(state.jobs)
            }
        }
    }

    private fun navigateToCreateJob() {
        findNavController().navigate(
            JobsListFragmentDirections.actionJobsListFragmentToCreateJobFragment()
        )
    }

    private fun clearFilters() {
        viewModel.clearFilters()
        binding?.apply {
            searchBar.setQuery("", false)
            clearFilterChips(filterMenu.statusFilterOptions)
            clearFilterChips(filterMenu.locationFilterOptions)
        }
    }

    private fun clearFilterChips(options: android.widget.LinearLayout) {
        for (index in 0 until options.childCount) {
            (options.getChildAt(index) as? Chip)?.isSelected = false
        }
    }

    private val menuProvider = object : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menuInflater.inflate(R.menu.job_list_menu, menu)
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
            when (menuItem.itemId) {
                R.id.searchItem -> binding?.apply {
                    searchContainer.isVisible = !searchContainer.isVisible
                }

                R.id.accountItem -> {
                    val controller = binding?.root?.findNavController() ?: return false
                    if (controller.currentDestination?.id == R.id.jobsListFragment) {
                        controller.navigate(
                            JobsListFragmentDirections
                                .actionJobsListFragmentToAccountFragment()
                        )
                    }
                }

                R.id.localBackupItem -> {
                    val controller = binding?.root?.findNavController() ?: return false
                    if (controller.currentDestination?.id == R.id.jobsListFragment) {
                        controller.navigate(
                            JobsListFragmentDirections
                                .actionJobsListFragmentToLocalBackupFragment()
                        )
                    }
                }
            }
            return true
        }
    }
}