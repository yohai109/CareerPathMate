package com.yohai.careerpathmate.screens.jobdetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.model.StepLocation
import com.yohai.careerpathmate.local.model.StepStatus
import com.yohai.careerpathmate.screens.common.DeleteWithUndo
import com.yohai.careerpathmate.screens.common.PendingDeletion
import com.yohai.careerpathmate.screens.createstep.CreateStepRepo
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.JobUiModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

@HiltViewModel
class JobDetailsViewModel @Inject constructor(
    private val repo: JobDetailsRepo,
    private val createStepRepo: CreateStepRepo
) : ViewModel() {

    var jobId: String = ""

    private val stepDeletionController = DeleteWithUndo(viewModelScope) { pending ->
        repo.deleteStep(pending.id)
    }

    val pendingStepDeletion: StateFlow<PendingDeletion?> = stepDeletionController.pending

    fun currJob() = repo.currJob(jobId).map {
        JobUiModel(it)
    }

    fun steps() = combine(repo.steps(jobId), pendingStepDeletion) { steps, pending ->
        steps.filter { it.id != pending?.id }.map {
            JobStepUiModel(it)
        }
    }

    fun deleteStepWithUndo(id: String, name: String) {
        stepDeletionController.request(id, name)
    }

    fun undoPendingStepDeletion() {
        stepDeletionController.undo()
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