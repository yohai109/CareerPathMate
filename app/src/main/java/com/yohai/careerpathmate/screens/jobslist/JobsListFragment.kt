package com.yohai.careerpathmate.screens.jobslist

import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.SearchView.OnQueryTextListener
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.findNavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentJobsListBinding
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.screens.common.WindowSize
import com.yohai.careerpathmate.screens.jobdetails.JobDetailsFragmentArgs
import com.yohai.careerpathmate.screens.jobslist.joblongclickdialog.JobLongClickDialog
import com.yohai.careerpathmate.screens.sync.SyncStatusDialogFragment
import com.yohai.careerpathmate.screens.sync.SyncStatusViewModel
import com.yohai.careerpathmate.screens.sync.labelRes
import com.yohai.careerpathmate.sync.SyncOverallStatus
import com.yohai.careerpathmate.sync.SyncStatusUiState
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import com.yohai.careerpathmate.uimodels.JobListUiState
import com.yohai.careerpathmate.uimodels.JobLocationUi
import com.yohai.careerpathmate.uimodels.JobUiStatus
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch


@AndroidEntryPoint
class JobsListFragment : BaseFragment<FragmentJobsListBinding>(FragmentJobsListBinding::inflate) {
    private val viewModel: JobListViewModel by viewModels()
    private val syncViewModel: SyncStatusViewModel by viewModels()
    private var deleteSnackbar: Snackbar? = null
    private var shownDeletionId: String? = null
    private var detailNavController: NavController? = null

    @Inject
    lateinit var workspaceManager: WorkspaceManager

    private val detailHostLifecycleCallbacks =
        object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentViewCreated(
                fm: FragmentManager,
                f: Fragment,
                v: View,
                savedInstanceState: Bundle?
            ) {
                if (f is NavHostFragment && f.id == R.id.detailPane) {
                    detailNavController = f.navController
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        childFragmentManager.registerFragmentLifecycleCallbacks(
            detailHostLifecycleCallbacks,
            false
        )
    }

    override fun onDestroy() {
        childFragmentManager.unregisterFragmentLifecycleCallbacks(detailHostLifecycleCallbacks)
        super.onDestroy()
    }

    override fun FragmentJobsListBinding.initUI() {
        parentFragmentManager.setFragmentResultListener(
            JobLongClickDialog.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, result ->
            val jobId = result.getString(JobLongClickDialog.RESULT_JOB_ID) ?: return@setFragmentResultListener
            val jobName = result.getString(JobLongClickDialog.RESULT_JOB_NAME).orEmpty()
            viewModel.deleteJobWithUndo(jobId, jobName)
        }

        setupDetailPane()

        listPane.newJobFab.setOnClickListener {
            navigateToCreateJob()
        }

        listPane.syncIndicator.setOnClickListener {
            if (parentFragmentManager.findFragmentByTag(SyncStatusDialogFragment.TAG) == null) {
                SyncStatusDialogFragment.newInstance()
                    .show(parentFragmentManager, SyncStatusDialogFragment.TAG)
            }
        }

        listPane.jobsListRV.adapter = JobListAdapter(
            onClickListener = {
                openJobDetails(it.id)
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

        listPane.jobsListRV.layoutManager =
            LinearLayoutManager(context, RecyclerView.VERTICAL, false)
        val dividerItemDecoration = DividerItemDecoration(
            listPane.jobsListRV.context,
            RecyclerView.VERTICAL
        )

        listPane.jobsListRV.addItemDecoration(dividerItemDecoration)

        (activity as? MenuHost)?.addMenuProvider(
            menuProvider,
            viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )

        listPane.searchBar.setOnQueryTextListener(object : OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                viewModel.setSearchTerm(query ?: "")
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                viewModel.setSearchTerm(newText ?: "")
                return true
            }
        })

        listPane.filterBtn.setOnClickListener {
            val filtersVisible = !listPane.filterMenu.root.isVisible
            listPane.filterMenu.root.isVisible = filtersVisible
            listPane.filterBtn.isSelected = filtersVisible
            listPane.filterBtn.contentDescription = getString(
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
            listPane.filterMenu.statusFilterOptions.addView(chip)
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
            listPane.filterMenu.locationFilterOptions.addView(chip)
        }
    }

    /**
     * Expanded windows (>= 840dp) keep the list visible beside a separate detail
     * navigation host. Narrower windows continue to use the existing single-pane
     * navigation flow.
     */
    private fun setupDetailPane() {
        val binding = binding ?: return
        if (!WindowSize.supportsTwoPane(resources.configuration)) return

        var detailHost =
            childFragmentManager.findFragmentById(R.id.detailPane) as? NavHostFragment
        if (detailHost == null) {
            detailHost = NavHostFragment.create(R.navigation.detail_nav_graph)
            childFragmentManager.beginTransaction()
                .replace(R.id.detailPane, detailHost, DETAIL_NAV_HOST_TAG)
                .commitNow()
        }
        // A restored host may not have created its controller yet; the fragment
        // lifecycle callback above binds it as soon as its view exists.
        detailNavController = detailHost?.let { host ->
            runCatching { host.navController }.getOrNull()
        }
    }

    private fun openJobDetails(jobId: String) {
        val detailController = detailNavController
        if (detailController != null) {
            val options = NavOptions.Builder()
                .setPopUpTo(R.id.detailPlaceholderFragment, false)
                .setLaunchSingleTop(true)
                .build()
            detailController.navigate(
                R.id.detailJobDetailsFragment,
                JobDetailsFragmentArgs(jobId).toBundle(),
                options
            )
            return
        }

        val action = JobsListFragmentDirections
            .actionJobsListFragmentToJobDetailsFragment(jobId = jobId)
        binding?.root?.findNavController()?.navigate(action)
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
                var lastWorkspaceId = workspaceManager.current().workspace.id
                workspaceManager.active.collect { token ->
                    val activeWorkspaceId = token.workspace.id
                    if (activeWorkspaceId != lastWorkspaceId) {
                        lastWorkspaceId = activeWorkspaceId
                        // Details from the previous account must not stay visible beside
                        // the newly active account's list.
                        detailNavController?.popBackStack(
                            R.id.detailPlaceholderFragment,
                            false
                        )
                    }
                }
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
                        getString(
                            R.string.job_deleted_with_undo,
                            root.context.bidiIsolated(pending.name)
                        ),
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
        binding.listPane.syncIndicator.isVisible = state.visible
        if (!state.visible) return

        val summary = when (state.overall) {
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

            else -> getString(state.overall.labelRes())
        }
        binding.listPane.syncIndicatorText.text = summary
        binding.listPane.syncIndicatorAction.setText(
            if (state.overall == SyncOverallStatus.NeedsReauthentication) {
                R.string.sync_sign_in_again_action
            } else {
                R.string.sync_status_title
            }
        )
        binding.listPane.syncIndicator.contentDescription = getString(
            R.string.sync_indicator_content_description,
            summary
        )
    }

    private fun renderState(state: JobListUiState) {
        val binding = binding ?: return
        when (state) {
            JobListUiState.Loading -> {
                binding.listPane.jobsListRV.isVisible = false
                binding.listPane.screenState.showLoading(
                    titleRes = R.string.jobs_list_loading_title,
                    messageRes = R.string.jobs_list_loading_message
                )
            }

            JobListUiState.Empty -> {
                binding.listPane.jobsListRV.isVisible = false
                binding.listPane.screenState.showMessage(
                    iconRes = R.drawable.ic_plus,
                    titleRes = R.string.jobs_list_empty_title,
                    messageRes = R.string.jobs_list_empty_message,
                    actionLabelRes = R.string.jobs_list_add_first_job
                ) {
                    navigateToCreateJob()
                }
            }

            JobListUiState.FilteredEmpty -> {
                binding.listPane.jobsListRV.isVisible = false
                binding.listPane.screenState.showMessage(
                    iconRes = R.drawable.ic_search,
                    titleRes = R.string.jobs_list_filtered_empty_title,
                    messageRes = R.string.jobs_list_filtered_empty_message,
                    actionLabelRes = R.string.jobs_list_clear_filters
                ) {
                    clearFilters()
                }
            }

            JobListUiState.Error -> {
                binding.listPane.jobsListRV.isVisible = false
                binding.listPane.screenState.showError(
                    titleRes = R.string.screen_state_error_title,
                    messageRes = R.string.screen_state_error_message,
                    actionLabelRes = R.string.action_retry
                ) {
                    viewModel.retry()
                }
            }

            is JobListUiState.Content -> {
                binding.listPane.screenState.hide()
                binding.listPane.jobsListRV.isVisible = true
                (binding.listPane.jobsListRV.adapter as? JobListAdapter)?.submitList(state.jobs)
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
        binding?.listPane?.apply {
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
                R.id.searchItem -> binding?.listPane?.apply {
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

    private companion object {
        const val DETAIL_NAV_HOST_TAG = "job_list_detail_nav_host"
    }
}
