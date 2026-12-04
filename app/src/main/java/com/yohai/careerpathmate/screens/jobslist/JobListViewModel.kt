package com.yohai.careerpathmate.screens.jobslist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.screens.common.DeleteWithUndo
import com.yohai.careerpathmate.screens.common.PendingDeletion
import com.yohai.careerpathmate.uimodels.JobListUiState
import com.yohai.careerpathmate.uimodels.JobLocationUi
import com.yohai.careerpathmate.uimodels.JobUiModel
import com.yohai.careerpathmate.uimodels.JobUiStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class JobListViewModel @Inject constructor(
    private val repo: JobListRepo,
    workspaceManager: WorkspaceManager
) : ViewModel() {

    private data class Filters(
        val statuses: Set<JobUiStatus> = emptySet(),
        val locations: Set<JobLocationUi> = emptySet(),
        val searchTerm: String = ""
    ) {
        val isActive: Boolean
            get() = statuses.isNotEmpty() || locations.isNotEmpty() || searchTerm.isNotBlank()

        fun matches(job: JobUiModel): Boolean =
            (statuses.isEmpty() || job.status in statuses) &&
                (locations.isEmpty() || job.location in locations) &&
                job.companyName.contains(searchTerm.trim(), ignoreCase = true)
    }

    private val filtersFlow = MutableStateFlow(Filters())
    private val retryTrigger = MutableStateFlow(0)

    private val statusFilter: MutableSet<JobUiStatus> = linkedSetOf()
    private val locationFilter: MutableSet<JobLocationUi> = linkedSetOf()

    private val deleteWithUndo = DeleteWithUndo(viewModelScope) { pending ->
        repo.deleteJobs(pending.id)
    }

    val pendingDeletion: StateFlow<PendingDeletion?> = deleteWithUndo.pending

    init {
        viewModelScope.launch {
            workspaceManager.active.drop(1).collect {
                // Never carry a pending delete, filter or search term into another account.
                deleteWithUndo.undo()
                statusFilter.clear()
                locationFilter.clear()
                filtersFlow.value = Filters()
                retryTrigger.update { value -> value + 1 }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<JobListUiState> = combine(
        filtersFlow,
        pendingDeletion,
        retryTrigger
    ) { filters, pending, _ -> filters to pending }
        .flatMapLatest { (filters, pending) ->
            repo.allJobs
                .map { jobs ->
                    val matchingJobs = jobs.filter(filters::matches)
                    val visibleJobs = matchingJobs.filter { it.id != pending?.id }

                    when {
                        jobs.isEmpty() -> JobListUiState.Empty
                        filters.isActive && matchingJobs.isEmpty() -> JobListUiState.FilteredEmpty
                        visibleJobs.isEmpty() -> JobListUiState.Empty
                        else -> JobListUiState.Content(visibleJobs)
                    }
                }
                .catch { emit(JobListUiState.Error) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = JobListUiState.Loading
        )

    fun isFiltered(status: JobUiStatus) = status in statusFilter
    fun isFiltered(location: JobLocationUi) = location in locationFilter

    fun deleteJobWithUndo(id: String, name: String) {
        deleteWithUndo.request(id, name)
    }

    fun undoPendingDeletion() {
        deleteWithUndo.undo()
    }

    fun toggleStatusFilter(status: JobUiStatus) {
        if (!statusFilter.add(status)) {
            statusFilter.remove(status)
        }
        filtersFlow.update { it.copy(statuses = statusFilter.toSet()) }
    }

    fun toggleLocationFilter(location: JobLocationUi) {
        if (!locationFilter.add(location)) {
            locationFilter.remove(location)
        }
        filtersFlow.update { it.copy(locations = locationFilter.toSet()) }
    }

    fun setSearchTerm(searchTerm: String) {
        filtersFlow.update { it.copy(searchTerm = searchTerm) }
    }

    fun clearFilters() {
        statusFilter.clear()
        locationFilter.clear()
        filtersFlow.value = Filters()
    }

    fun retry() {
        retryTrigger.update { it + 1 }
    }
}
