package com.yohai.careerpathmate.screens.jobdetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.screens.common.DeleteWithUndo
import com.yohai.careerpathmate.screens.common.PendingDeletion
import com.yohai.careerpathmate.screens.createstep.CreateStepRepo
import com.yohai.careerpathmate.uimodels.JobDetailsUiState
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.JobUiModel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Named
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class JobDetailsViewModel @Inject constructor(
    private val repo: JobDetailsRepo,
    private val createStepRepo: CreateStepRepo,
    private val workspaceManager: WorkspaceManager,
    @Named(JobDetailsModule.AUTO_CREATED_STEP_NAME) private val autoCreatedStepName: String
) : ViewModel() {

    private val jobIdFlow = MutableStateFlow<String?>(null)
    private val retryTrigger = MutableStateFlow(0)
    private var jobWorkspace: WorkspaceToken? = null

    var jobId: String
        get() = jobIdFlow.value.orEmpty()
        set(value) {
            jobWorkspace = workspaceManager.current()
            jobIdFlow.value = value
        }

    private val stepDeletionController = DeleteWithUndo(viewModelScope) { pending ->
        repo.deleteStep(pending.id)
    }

    val pendingStepDeletion: StateFlow<PendingDeletion?> = stepDeletionController.pending

    init {
        viewModelScope.launch {
            workspaceManager.active.drop(1).collect {
                // A job id from the previous workspace must never resolve in the new one.
                jobWorkspace = null
                jobIdFlow.value = null
                stepDeletionController.undo()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<JobDetailsUiState> = combine(jobIdFlow, retryTrigger) { jobId, _ ->
        jobId
    }.flatMapLatest { jobId ->
        if (jobId == null) {
            flowOf(JobDetailsUiState.Loading)
        } else {
            val token = jobWorkspace ?: workspaceManager.current()
            val contentFlow: Flow<JobDetailsUiState> = combine(
                repo.currJob(jobId, token),
                repo.steps(jobId, token),
                pendingStepDeletion
            ) { job, steps, pending ->
                if (job == null) {
                    JobDetailsUiState.RecordGone
                } else {
                    JobDetailsUiState.Content(
                        job = JobUiModel(job),
                        steps = steps
                            .filter { it.id != pending?.id }
                            .map(::JobStepUiModel)
                    )
                }
            }
            contentFlow.catch { emit(JobDetailsUiState.Error) }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = JobDetailsUiState.Loading
    )

    fun deleteStepWithUndo(id: String, name: String) {
        stepDeletionController.request(id, name)
    }

    fun undoPendingStepDeletion() {
        stepDeletionController.undo()
    }

    fun retry() {
        retryTrigger.update { it + 1 }
    }

    fun createStep() {
        val token = jobWorkspace ?: workspaceManager.current()
        viewModelScope.launch(Dispatchers.IO) {
            createStepRepo.createStep(
                JobStepEntity(
                    date = Calendar.getInstance(),
                    jobId = jobId,
                    status = StepStatus.Current,
                    name = autoCreatedStepName,
                    location = StepLocation.Remote
                ),
                token
            )
        }
    }
}
