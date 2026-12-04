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
import androidx.core.view.marginBottom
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
import com.yohai.careerpathmate.uimodels.JobLocationUi
import com.yohai.careerpathmate.uimodels.JobUiStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


@AndroidEntryPoint
class JobsListFragment : BaseFragment<FragmentJobsListBinding>(FragmentJobsListBinding::inflate) {
    private val viewModel: JobListViewModel by viewModels()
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
            findNavController().navigate(JobsListFragmentDirections.actionJobsListFragmentToCreateJobFragment())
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
            filterMenu.root.isVisible = !filterMenu.root.isVisible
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
                viewModel.jobs.collect {
                    withContext(Dispatchers.Main) {
                        (binding?.jobsListRV?.adapter as? JobListAdapter)?.submitList(it)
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

    private val menuProvider = object : MenuProvider {
        override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
            menuInflater.inflate(R.menu.job_list_menu, menu)
        }

        override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
            when (menuItem.itemId) {
                R.id.searchItem -> binding?.apply {
                    searchContainer.isVisible = !searchContainer.isVisible
                }
            }
            return true
        }
    }
}