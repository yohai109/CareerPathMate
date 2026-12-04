package com.yohai.careerpathmate.screens.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yohai.careerpathmate.sync.SyncStatusRepository
import com.yohai.careerpathmate.sync.SyncStatusUiState
import com.yohai.careerpathmate.sync.SyncUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SyncStatusViewModel @Inject constructor(
    private val repository: SyncStatusRepository
) : ViewModel() {

    val state: StateFlow<SyncStatusUiState> = repository.observeStatus().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SyncStatusUiState()
    )

    private val _message = MutableStateFlow<SyncUserMessage?>(null)
    val message: StateFlow<SyncUserMessage?> = _message.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    fun syncNow() {
        if (_syncing.value) return
        _syncing.value = true
        _message.value = null
        viewModelScope.launch {
            _message.value = repository.syncNow()
            _syncing.value = false
        }
    }

    fun clearMessage() {
        _message.value = null
    }
}
