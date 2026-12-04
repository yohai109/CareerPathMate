package com.yohai.careerpathmate.screens.createjob

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.uimodels.JobUiModel
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.validation.FormValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CreateJobViewModel @Inject constructor(private val repo: CreateJobRepo) : ViewModel() {
    var jobToCreate = JobUiModel(
        companyName = "",
        description = "",
        contactName = ""
    )

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    /**
     * Saves the current job, trimming optional and required text fields.
     *
     * The [SaveState.Saving]/[SaveState.Success] checks make repeated taps and repeated
     * inserts no-ops. The UI model keeps a stable id, so a retried save replaces the
     * same row rather than creating a duplicate.
     */
    fun save() {
        val currentState = _saveState.value
        if (currentState == SaveState.Saving || currentState == SaveState.Success) return

        val validation = FormValidation.validateJobForm(
            companyName = jobToCreate.companyName,
            contactName = jobToCreate.contactName,
            description = jobToCreate.description
        )
        if (!validation.isValid) return

        jobToCreate = jobToCreate.copy(
            companyName = validation.companyName.value,
            contactName = validation.contactName.value,
            description = validation.description.value
        )
        val entity = JobEntity(jobToCreate)

        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            _saveState.value = try {
                repo.save(entity)
                SaveState.Success
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                SaveState.Failure(error)
            }
        }
    }

    fun setJobId(jobId: String?, callback: () -> Unit) {
        jobId?.let {
            viewModelScope.launch {
                repo.getById(it).collect { collectedJob ->
                    jobToCreate = JobUiModel(collectedJob)
                    callback()
                }
            }
        }
    }
}
