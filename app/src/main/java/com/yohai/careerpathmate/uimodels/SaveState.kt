package com.yohai.careerpathmate.uimodels

/**
 * State of an asynchronous save operation. The UI uses it to show progress,
 * prevent duplicate submissions, report failures and navigate on success.
 */
sealed interface SaveState {
    data object Idle : SaveState
    data object Saving : SaveState
    data object Success : SaveState
    data class Failure(val cause: Throwable? = null) : SaveState
}
