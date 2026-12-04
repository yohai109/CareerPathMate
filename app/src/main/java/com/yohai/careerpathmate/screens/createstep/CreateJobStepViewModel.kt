package com.yohai.careerpathmate.screens.createstep

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.uimodels.StepLocationUi
import com.yohai.careerpathmate.uimodels.StepStatusUi
import com.yohai.careerpathmate.validation.FormValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Calendar
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@HiltViewModel
class CreateJobStepViewModel @Inject constructor(
    private val createStepRepo: CreateStepRepo,
    private val workspaceManager: WorkspaceManager
) : ViewModel() {
    var newStep = JobStepUiModel(
        date = Calendar.getInstance(),
        name = "",
        status = StepStatusUi.Current,
        location = StepLocationUi.Remote,
        jobId = ""
    )

    private var formWorkspace: WorkspaceToken? = null

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val _recordGone = MutableStateFlow(false)
    val recordGone: StateFlow<Boolean> = _recordGone.asStateFlow()

    init {
        viewModelScope.launch {
            workspaceManager.active.drop(1).collect {
                formWorkspace = workspaceManager.current()
                newStep = JobStepUiModel(
                    date = Calendar.getInstance(),
                    name = "",
                    status = StepStatusUi.Current,
                    location = StepLocationUi.Remote,
                    jobId = ""
                )
                _saveState.value = SaveState.Idle
                _recordGone.value = false
            }
        }
    }

    fun setStepDate(cal: Calendar) {
        newStep = newStep.copy(
            date = cal
        )
    }

    fun setJobId(id: String) {
        formWorkspace = workspaceManager.current()
        newStep = newStep.copy(
            jobId = id
        )
    }

    fun setStepId(id: String?, onRecordGone: () -> Unit = {}, callback: () -> Unit) {
        if (id != null) {
            val token = formWorkspace ?: workspaceManager.current()
            viewModelScope.launch {
                createStepRepo.observeStepById(id, token).collect { step ->
                    if (workspaceManager.isActive(token)) {
                        if (step == null) {
                            _recordGone.value = true
                            onRecordGone()
                        } else {
                            _recordGone.value = false
                            newStep = JobStepUiModel(step)
                            callback()
                        }
                    }
                }
            }
        }
    }

    /**
     * Saves the step with a trimmed description. Repeated taps while saving (or after a
     * successful save) are ignored; a stable step id makes retries replace the same row.
     */
    fun saveStep() {
        if (_recordGone.value) return
        val currentState = _saveState.value
        if (currentState == SaveState.Saving || currentState == SaveState.Success) return

        val validation = FormValidation.validateStepForm(newStep.name)
        if (!validation.isValid) return

        // A legacy date that could not be parsed must be reviewed rather than replaced by
        // today's date during an unrelated edit.
        if (newStep.date == null) return

        newStep = newStep.copy(name = validation.description.value)
        val entity = JobStepEntity(newStep)
        val token = formWorkspace ?: workspaceManager.current()

        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            val newState = try {
                createStepRepo.createStep(entity, token)
                SaveState.Success
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                SaveState.Failure(error)
            }
            if (workspaceManager.isActive(token)) {
                _saveState.value = newState
            }
        }
    }
}
