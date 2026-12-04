package com.yohai.careerpathmate.screens.jobdetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.screens.common.DeleteWithUndo
import com.yohai.careerpathmate.screens.common.PendingDeletion
import com.yohai.careerpathmate.screens.createstep.CreateStepRepo
import com.yohai.careerpathmate.uimodels.JobDetailsUiState
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.JobUiModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

@HiltViewModel
class JobDetailsViewModel @Inject constructor(
    private val repo: JobDetailsRepo,
    private val createStepRepo: CreateStepRepo
) : ViewModel() {

    private val jobIdFlow = MutableStateFlow<String?>(null)
    private val retryTrigger = MutableStateFlow(0)

    var jobId: String
        get() = jobIdFlow.value.orEmpty()
        set(value) {
            jobIdFlow.value = value
        }

    private val stepDeletionController = DeleteWithUndo(viewModelScope) { pending ->
        repo.deleteStep(pending.id)
    }

    val pendingStepDeletion: StateFlow<PendingDeletion?> = stepDeletionController.pending

    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<JobDetailsUiState> = combine(jobIdFlow, retryTrigger) { jobId, _ ->
        jobId
    }.flatMapLatest { jobId ->
        if (jobId == null) {
            flowOf(JobDetailsUiState.Loading)
        } else {
            val contentFlow: Flow<JobDetailsUiState> = combine(
                repo.currJob(jobId),
                repo.steps(jobId),
                pendingStepDeletion
            ) { job, steps, pending ->
                JobDetailsUiState.Content(
                    job = JobUiModel(job),
                    steps = steps
                        .filter { it.id != pending?.id }
                        .map(::JobStepUiModel)
                )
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
        viewModelScope.launch(Dispatchers.IO) {
            createStepRepo.createStep(
                JobStepEntity(
                    date = Calendar.getInstance(),
                    jobId = jobId,
                    status = StepStatus.Current,
                    name = "auto created",
                    location = StepLocation.Remote
                )
            )
        }
    }
}
