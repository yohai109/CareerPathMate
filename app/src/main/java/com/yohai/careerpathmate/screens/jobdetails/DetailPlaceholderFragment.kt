package com.yohai.careerpathmate.screens.jobdetails

import android.os.Bundle
import android.view.View
import androidx.fragment.app.Fragment
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R

/**
 * Empty detail pane shown beside the job list on expanded windows.
 *
 * On narrower windows this destination is never displayed because the two-pane
 * layout is only selected at the expanded width breakpoint.
 */
class DetailPlaceholderFragment : Fragment(R.layout.fragment_detail_placeholder) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (activity as? MainActivity)?.setToolbarTitle(R.string.job_list_title)
    }
}
