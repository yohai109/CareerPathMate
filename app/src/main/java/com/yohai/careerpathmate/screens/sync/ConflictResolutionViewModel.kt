package com.yohai.careerpathmate.screens.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.local.model.SyncEntityType
import com.yohai.careerpathmate.sync.ConflictResolutionResult
import com.yohai.careerpathmate.sync.SyncConflictChoice
import com.yohai.careerpathmate.sync.SyncConflictDetail
import com.yohai.careerpathmate.sync.SyncStatusRepository
import com.yohai.careerpathmate.sync.SyncUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConflictResolutionUiState(
    val loading: Boolean = true,
    val detail: SyncConflictDetail? = null,
    val choices: Map<String, SyncConflictChoice> = emptyMap(),
    val submitting: Boolean = false,
    val message: SyncUserMessage? = null,
    val gone: Boolean = false
) {
    val canConfirm: Boolean
        get() = detail != null &&
            !detail.serverDeleted &&
            detail.fields.isNotEmpty() &&
            detail.fields.all { choices[it.key] != null } &&
            !submitting
}

@HiltViewModel
class ConflictResolutionViewModel @Inject constructor(
    private val repository: SyncStatusRepository
) : ViewModel() {

    private val _state = MutableStateFlow(ConflictResolutionUiState())
    val state: StateFlow<ConflictResolutionUiState> = _state.asStateFlow()

    private var started = false
    private var lastRevision: Long? = null

    fun start(entityType: SyncEntityType, entityId: String) {
        if (started) return
        started = true
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            repository.observeConflict(entityType, entityId).collect { detail ->
                _state.update { current ->
                    if (detail == null) {
                        current.copy(
                            loading = false,
                            detail = null,
                            gone = true,
                            choices = emptyMap()
                        )
                    } else {
                        val revisionChanged = lastRevision != null &&
                            lastRevision != detail.serverRevision
                        lastRevision = detail.serverRevision
                        current.copy(
                            loading = false,
                            detail = detail,
                            gone = false,
                            choices = if (revisionChanged) {
                                emptyMap()
                            } else {
                                current.choices.filterKeys { key ->
                                    detail.fields.any { it.key == key }
                                }
                            },
                            message = if (revisionChanged) {
                                SyncUserMessage.ConflictNeedsReview
                            } else {
                                current.message
                            }
                        )
                    }
                }
            }
        }
    }

    fun choose(field: String, choice: SyncConflictChoice) {
        _state.update {
            it.copy(choices = it.choices + (field to choice), message = null)
        }
    }

    fun confirm() {
        val detail = _state.value.detail ?: return
        if (!_state.value.canConfirm || _state.value.submitting) return
        _state.update { it.copy(submitting = true, message = null) }
        viewModelScope.launch {
            val result = repository.resolveConflict(
                detail.entityType,
                detail.entityId,
                detail.serverRevision,
                _state.value.choices
            )
            _state.update {
                it.copy(
                    submitting = false,
                    message = result.toMessage(),
                    gone = result == ConflictResolutionResult.Gone
                )
            }
        }
    }

    fun discard() {
        val detail = _state.value.detail ?: return
        if (_state.value.submitting) return
        _state.update { it.copy(submitting = true, message = null) }
        viewModelScope.launch {
            val result = repository.discardConflict(detail.entityType, detail.entityId)
            _state.update {
                it.copy(
                    submitting = false,
                    message = result.toMessage(),
                    gone = result == ConflictResolutionResult.Discarded
                )
            }
        }
    }

    fun restoreAsNew() {
        val detail = _state.value.detail ?: return
        if (_state.value.submitting) return
        _state.update { it.copy(submitting = true, message = null) }
        viewModelScope.launch {
            val result = repository.restoreAsNew(detail.entityType, detail.entityId)
            _state.update {
                it.copy(
                    submitting = false,
                    message = result.toMessage(),
                    gone = result == ConflictResolutionResult.RestoredAsNew
                )
            }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}

private fun ConflictResolutionResult.toMessage(): SyncUserMessage? = when (this) {
    ConflictResolutionResult.Applied -> SyncUserMessage.ConflictApplied
    ConflictResolutionResult.NeedsReview -> SyncUserMessage.ConflictNeedsReview
    ConflictResolutionResult.EditVsDelete -> null
    ConflictResolutionResult.MissingChoices -> SyncUserMessage.ConflictMissingChoices
    ConflictResolutionResult.Gone -> SyncUserMessage.ConflictGone
    ConflictResolutionResult.Invalid -> SyncUserMessage.ConflictInvalid
    ConflictResolutionResult.RestoredAsNew -> SyncUserMessage.RestoredAsNew
    ConflictResolutionResult.RestoreUnavailable -> SyncUserMessage.RestoreUnavailable
    ConflictResolutionResult.Discarded -> SyncUserMessage.Discarded
}
