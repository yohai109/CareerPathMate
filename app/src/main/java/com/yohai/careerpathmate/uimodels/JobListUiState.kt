package com.yohai.careerpathmate.uimodels

/**
 * The intentional states the jobs list screen can be in.
 *
 * [Content] is only used when there is at least one visible job. Empty-with-no-jobs
 * and empty-because-of-filters are kept separate so the screen can offer the right CTA.
 */
sealed interface JobListUiState {
    data object Loading : JobListUiState

    data object Empty : JobListUiState

    data object FilteredEmpty : JobListUiState

    data object Error : JobListUiState

    data class Content(val jobs: List<JobUiModel>) : JobListUiState
}
