package com.yohai.careerpathmate.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LocalBackupMessage {
    ExportSucceeded,
    ExportFailed,
    LoadFailed,
    InvalidFile,
    UnsupportedVersion,
    FileTooLarge,
    DuplicateIds,
    MissingParent,
    Collision,
    ImportSucceeded,
    ImportFailed,
    WorkspaceChanged
}

data class LocalBackupUiState(
    val jobCount: Int = 0,
    val stepCount: Int = 0,
    val workspaceIsGuest: Boolean = true,
    val busy: Boolean = true,
    val pendingRestore: LocalBackupDocument? = null,
    val pendingJobCount: Int = 0,
    val pendingStepCount: Int = 0,
    val message: LocalBackupMessage? = null,
    val messageIsError: Boolean = false,
    val messageJobCount: Int = 0,
    val messageStepCount: Int = 0,
    val conflictingJobCount: Int = 0,
    val conflictingStepCount: Int = 0
)

@HiltViewModel
class LocalBackupViewModel @Inject constructor(
    private val service: LocalBackupService,
    private val fileStore: LocalBackupFileStore
) : ViewModel() {

    private val _state = MutableStateFlow(LocalBackupUiState())
    val state: StateFlow<LocalBackupUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { loadSummary() }
    }

    fun refresh() {
        if (_state.value.busy) return
        viewModelScope.launch { loadSummary() }
    }

    fun exportTo(uri: Uri) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                val export = service.export()
                fileStore.write(uri, export.json)
                _state.value = _state.value.copy(
                    busy = false,
                    jobCount = export.jobCount,
                    stepCount = export.stepCount,
                    message = LocalBackupMessage.ExportSucceeded,
                    messageIsError = false,
                    messageJobCount = export.jobCount,
                    messageStepCount = export.stepCount
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.value = _state.value.copy(
                    busy = false,
                    message = LocalBackupMessage.ExportFailed,
                    messageIsError = true
                )
            }
        }
    }

    fun importFrom(uri: Uri) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.value = _state.value.copy(
                busy = true,
                message = null,
                pendingRestore = null
            )
            val text = try {
                fileStore.read(uri)
            } catch (_: LocalBackupFileTooLargeException) {
                finishWithMessage(LocalBackupMessage.FileTooLarge, isError = true)
                return@launch
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                finishWithMessage(LocalBackupMessage.InvalidFile, isError = true)
                return@launch
            }

            when (val parsed = LocalBackupCodec.decode(text)) {
                is LocalBackupCodec.ParseResult.Failure -> {
                    finishWithMessage(parsed.error.toMessage(), isError = true)
                }

                is LocalBackupCodec.ParseResult.Success -> {
                    val document = parsed.document
                    try {
                        val preview = service.preview(document)
                        if (preview.hasConflicts) {
                            _state.value = _state.value.copy(
                                busy = false,
                                message = LocalBackupMessage.Collision,
                                messageIsError = true,
                                conflictingJobCount = preview.conflictingJobs,
                                conflictingStepCount = preview.conflictingSteps
                            )
                        } else {
                            _state.value = _state.value.copy(
                                busy = false,
                                pendingRestore = document,
                                pendingJobCount = preview.jobCount,
                                pendingStepCount = preview.stepCount
                            )
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        finishWithMessage(LocalBackupMessage.InvalidFile, isError = true)
                    }
                }
            }
        }
    }

    fun confirmRestore() {
        val document = _state.value.pendingRestore ?: return
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            val result = try {
                service.restore(document)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                LocalBackupRestoreResult.Failed()
            }
            when (result) {
                is LocalBackupRestoreResult.Success -> {
                    val summary = runCatching { service.summary() }.getOrNull()
                    _state.value = _state.value.copy(
                        busy = false,
                        pendingRestore = null,
                        jobCount = summary?.jobCount ?: _state.value.jobCount,
                        stepCount = summary?.stepCount ?: _state.value.stepCount,
                        workspaceIsGuest = result.workspaceIsGuest,
                        message = LocalBackupMessage.ImportSucceeded,
                        messageIsError = false,
                        messageJobCount = result.jobCount,
                        messageStepCount = result.stepCount
                    )
                }

                is LocalBackupRestoreResult.Collisions -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        pendingRestore = null,
                        message = LocalBackupMessage.Collision,
                        messageIsError = true,
                        conflictingJobCount = result.collisions.jobCount,
                        conflictingStepCount = result.collisions.stepCount
                    )
                }

                is LocalBackupRestoreResult.Invalid -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        pendingRestore = null,
                        message = result.error.toMessage(),
                        messageIsError = true
                    )
                }

                LocalBackupRestoreResult.WorkspaceChanged -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        pendingRestore = null,
                        message = LocalBackupMessage.WorkspaceChanged,
                        messageIsError = true
                    )
                }

                is LocalBackupRestoreResult.Failed -> {
                    _state.value = _state.value.copy(
                        busy = false,
                        pendingRestore = null,
                        message = LocalBackupMessage.ImportFailed,
                        messageIsError = true
                    )
                }
            }
        }
    }

    fun cancelRestore() {
        if (_state.value.busy) return
        _state.value = _state.value.copy(pendingRestore = null)
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    private suspend fun loadSummary() {
        _state.value = _state.value.copy(busy = true)
        try {
            val summary = service.summary()
            _state.value = _state.value.copy(
                busy = false,
                jobCount = summary.jobCount,
                stepCount = summary.stepCount,
                workspaceIsGuest = summary.workspaceIsGuest
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            finishWithMessage(LocalBackupMessage.LoadFailed, isError = true)
        }
    }

    private fun finishWithMessage(message: LocalBackupMessage, isError: Boolean) {
        _state.value = _state.value.copy(
            busy = false,
            pendingRestore = null,
            message = message,
            messageIsError = isError,
            messageJobCount = 0,
            messageStepCount = 0,
            conflictingJobCount = 0,
            conflictingStepCount = 0
        )
    }

    private fun LocalBackupError.toMessage(): LocalBackupMessage = when (this) {
        LocalBackupError.UnsupportedVersion -> LocalBackupMessage.UnsupportedVersion
        LocalBackupError.TooLarge -> LocalBackupMessage.FileTooLarge
        LocalBackupError.DuplicateId -> LocalBackupMessage.DuplicateIds
        LocalBackupError.MissingParent -> LocalBackupMessage.MissingParent
        LocalBackupError.Malformed,
        LocalBackupError.UnsupportedFormat,
        LocalBackupError.InvalidStructure -> LocalBackupMessage.InvalidFile
    }
}
