package com.yohai.careerpathmate.uimodels

/**
 * The intentional states the job details screen can be in.
 *
 * [Content] may contain an empty steps list; the screen then shows the first-step prompt.
 */
sealed interface JobDetailsUiState {
    data object Loading : JobDetailsUiState

    data object Error : JobDetailsUiState

    /** The job disappeared while this screen was open, for example after a remote delete. */
    data object RecordGone : JobDetailsUiState

    data class Content(
        val job: JobUiModel,
        val steps: List<JobStepUiModel>
    ) : JobDetailsUiState
}
