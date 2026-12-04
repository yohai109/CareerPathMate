package com.yohai.careerpathmate.screens.createjob

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.JobEntity
import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.local.workspace.WorkspaceToken
import com.yohai.careerpathmate.uimodels.JobUiModel
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.validation.FormValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@HiltViewModel
class CreateJobViewModel @Inject constructor(
    private val repo: CreateJobRepo,
    private val workspaceManager: WorkspaceManager
) : ViewModel() {
    var jobToCreate = JobUiModel(
        companyName = "",
        description = "",
        contactName = ""
    )

    private var formWorkspace: WorkspaceToken? = null

    private val _saveState = MutableStateFlow<SaveState>(SaveState.Idle)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val _recordGone = MutableStateFlow(false)
    val recordGone: StateFlow<Boolean> = _recordGone.asStateFlow()

    init {
        viewModelScope.launch {
            workspaceManager.active.drop(1).collect {
                // The form belonged to the previous workspace; do not let it be submitted
                // against the newly active one.
                formWorkspace = workspaceManager.current()
                jobToCreate = JobUiModel(companyName = "", description = "", contactName = "")
                _saveState.value = SaveState.Idle
                _recordGone.value = false
            }
        }
    }

    /**
     * Saves the current job, trimming optional and required text fields.
     *
     * The [SaveState.Saving]/[SaveState.Success] checks make repeated taps and repeated
     * inserts no-ops. The UI model keeps a stable id, so a retried save replaces the
     * same row rather than creating a duplicate.
     */
    fun save() {
        if (_recordGone.value) return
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
        val token = formWorkspace ?: workspaceManager.current()

        _saveState.value = SaveState.Saving
        viewModelScope.launch {
            val newState = try {
                repo.save(entity, token)
                SaveState.Success
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                SaveState.Failure(error)
            }
            // A response that arrives after a workspace switch must not update the new form.
            if (workspaceManager.isActive(token)) {
                _saveState.value = newState
            }
        }
    }

    fun setJobId(jobId: String?, onRecordGone: () -> Unit = {}, callback: () -> Unit) {
        val token = workspaceManager.current()
        formWorkspace = token
        jobId?.let {
            viewModelScope.launch {
                repo.getById(it, token).collect { collectedJob ->
                    if (workspaceManager.isActive(token)) {
                        if (collectedJob == null) {
                            _recordGone.value = true
                            onRecordGone()
                        } else {
                            _recordGone.value = false
                            jobToCreate = JobUiModel(collectedJob)
                            callback()
                        }
                    }
                }
            }
        }
    }
}
