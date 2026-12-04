package com.yohai.careerpathmate.screens.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PendingDeletion(val id: String, val name: String)

/**
 * Delays a destructive delete long enough for the user to undo it from a Snackbar.
 *
 * The item stays visible until the delete is committed, so callers should filter
 * [pending] out of their displayed list. A new request commits the previous pending
 * delete immediately instead of silently losing it.
 */
class DeleteWithUndo(
    private val scope: CoroutineScope,
    private val undoWindowMillis: Long = DEFAULT_UNDO_WINDOW_MILLIS,
    private val delete: suspend (PendingDeletion) -> Unit
) {
    private val _pending = MutableStateFlow<PendingDeletion?>(null)
    val pending: StateFlow<PendingDeletion?> = _pending.asStateFlow()

    private var deletionJob: Job? = null

    fun request(id: String, name: String) {
        commitPreviousPendingDeletion()

        val pendingDeletion = PendingDeletion(id, name)
        _pending.value = pendingDeletion
        deletionJob = scope.launch {
            delay(undoWindowMillis)
            try {
                delete(pendingDeletion)
            } finally {
                if (_pending.value == pendingDeletion) {
                    _pending.value = null
                }
            }
        }
    }

    fun undo() {
        deletionJob?.cancel()
        deletionJob = null
        _pending.value = null
    }

    private fun commitPreviousPendingDeletion() {
        val previous = _pending.value ?: return
        deletionJob?.cancel()
        deletionJob = null
        _pending.value = null
        scope.launch { delete(previous) }
    }

    companion object {
        const val DEFAULT_UNDO_WINDOW_MILLIS = 5_000L
    }
}
