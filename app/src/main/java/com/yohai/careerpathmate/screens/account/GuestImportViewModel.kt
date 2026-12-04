package com.yohai.careerpathmate.screens.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.auth.AuthService
import com.yohai.careerpathmate.auth.AuthSessionState
import com.yohai.careerpathmate.guestimport.GuestImportOverview
import com.yohai.careerpathmate.guestimport.GuestImportService
import com.yohai.careerpathmate.guestimport.GuestImportStartResult
import com.yohai.careerpathmate.local.model.GuestImportStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class GuestImportStage {
    Loading,
    NotSignedIn,
    Empty,
    Ready,
    Queued,
    InProgress,
    Completed,
    Failed
}

data class GuestImportUiState(
    val stage: GuestImportStage = GuestImportStage.Loading,
    val targetLabel: String = "",
    val guestJobCount: Int = 0,
    val guestStepCount: Int = 0,
    val totalJobs: Int = 0,
    val totalSteps: Int = 0,
    val copiedJobs: Int = 0,
    val copiedSteps: Int = 0,
    val syncedJobs: Int = 0,
    val syncedSteps: Int = 0,
    val busy: Boolean = false
) {
    val totalRecords: Int
        get() = totalJobs + totalSteps

    val syncedRecords: Int
        get() = syncedJobs + syncedSteps

    val progressPercent: Int
        get() = if (totalRecords == 0) {
            0
        } else {
            ((syncedRecords.toLong() * 100L) / totalRecords.toLong()).toInt()
        }
}

@HiltViewModel
class GuestImportViewModel @Inject constructor(
    private val importService: GuestImportService,
    private val authService: AuthService
) : ViewModel() {

    private val _state = MutableStateFlow(GuestImportUiState())
    val state: StateFlow<GuestImportUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null
    private var actionJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true || actionJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            load()
        }
    }

    fun copyToAccount() {
        if (actionJob?.isActive == true) return
        actionJob = viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            try {
                when (importService.startImport()) {
                    is GuestImportStartResult.Started,
                    is GuestImportStartResult.Existing ->
                        importService.resumePendingImport()

                    else -> Unit
                }
            } finally {
                load()
            }
        }
    }

    fun retryImport() {
        if (actionJob?.isActive == true) return
        actionJob = viewModelScope.launch {
            _state.value = _state.value.copy(busy = true)
            try {
                importService.retryImport()
            } finally {
                load()
            }
        }
    }

    private suspend fun load() {
        val overview = importService.loadOverview()
        val sessionState = authService.sessionState.value
        val user = (sessionState as? AuthSessionState.SignedIn)?.session?.user
        _state.value = reduce(overview, user?.id, user?.displayName, user?.email)
    }

    private fun reduce(
        overview: GuestImportOverview,
        userId: String?,
        displayName: String?,
        email: String?
    ): GuestImportUiState {
        if (userId == null) {
            return GuestImportUiState(
                stage = GuestImportStage.NotSignedIn,
                guestJobCount = overview.guestJobCount,
                guestStepCount = overview.guestStepCount
            )
        }

        val label = displayName?.trim().orEmpty().ifBlank { email.orEmpty() }
        val session = overview.session
        val stage = when {
            session == null && overview.guestJobCount == 0 -> GuestImportStage.Empty
            session == null -> GuestImportStage.Ready
            session.status == GuestImportStatus.Queued -> GuestImportStage.Queued
            session.status == GuestImportStatus.InProgress -> GuestImportStage.InProgress
            session.status == GuestImportStatus.Completed -> GuestImportStage.Completed
            else -> GuestImportStage.Failed
        }

        return GuestImportUiState(
            stage = stage,
            targetLabel = label,
            guestJobCount = overview.guestJobCount,
            guestStepCount = overview.guestStepCount,
            totalJobs = session?.totalJobs ?: overview.guestJobCount,
            totalSteps = session?.totalSteps ?: overview.guestStepCount,
            copiedJobs = session?.copiedJobs ?: 0,
            copiedSteps = session?.copiedSteps ?: 0,
            syncedJobs = session?.syncedJobs ?: 0,
            syncedSteps = session?.syncedSteps ?: 0
        )
    }
}
