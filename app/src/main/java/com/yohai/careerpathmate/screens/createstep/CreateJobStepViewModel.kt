package com.yohai.careerpathmate.screens.createstep

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobStepEntity
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.uimodels.StepLocationUi
import com.yohai.careerpathmate.uimodels.StepStatusUi
import com.yohai.careerpathmate.validation.FormValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

@HiltViewModel
class CreateJobStepViewModel @Inject constructor(
    private val createStepRepo: CreateStepRepo
) : ViewModel() {
    var newStep = JobStepUiModel(
        date = Calendar.getInstance(),
        name = "",
        status = StepStatusUi.Current,
        location = StepLocationUi.Remote,
        jobId = ""
    )

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    fun setStepDate(cal: Calendar) {
        newStep = newStep.copy(
            date = cal
        )
    }

    fun setJobId(id: String) {
        newStep = newStep.copy(
            jobId = id
        )
    }

    fun setStepId(id: String?, callback: () -> Unit) {
        if (id != null) {
            viewModelScope.launch {
                newStep = JobStepUiModel(createStepRepo.getStepById(id))
                callback()
            }
        }
    }

    /**
     * Saves the step with a trimmed description. Repeated taps while saving (or after a
     * successful save) are ignored; a stable step id makes retries replace the same row.
     */
    fun saveStep() {
        val currentState = _saveState.value
        if (currentState == SaveState.Saving || currentState == SaveState.Success) return

        val validation = FormValidation.validateStepForm(newStep.name)
        if (!validation.isValid) return

        newStep = newStep.copy(name = validation.description.value)
        val entity = JobStepEntity(newStep)

        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            _saveState.value = try {
                createStepRepo.createStep(entity)
                SaveState.Success
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                SaveState.Failure(error)
            }
        }
    }
}
