package com.yohai.careerpathmate.screens.jobdetails

import androidx.recyclerview.widget.RecyclerView
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.databinding.ItemJobStepBinding
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import com.yohai.careerpathmate.uiformatting.formatLocalizedDate
import com.yohai.careerpathmate.uimodels.JobStepUiModel

class JobStepViewHolder(
    private val binding: ItemJobStepBinding,
    private val clickListener: (JobStepUiModel) -> Unit,
    private val longClickListener: (JobStepUiModel) -> Unit
) : RecyclerView.ViewHolder(binding.root) {
    private lateinit var currStep: JobStepUiModel

    init {
        binding.root.setOnClickListener {
            clickListener(currStep)
        }
        binding.root.setOnLongClickListener {
            longClickListener(currStep)
            true
        }
    }

    fun bind(jobStepUiModel: JobStepUiModel) {
        binding.apply {
            currStep = jobStepUiModel
            stepName.text = jobStepUiModel.name
            val formattedDate = jobStepUiModel.date
                ?.let { root.context.formatLocalizedDate(it) }
                ?: root.context.getString(R.string.step_date_needs_review)
            date.text = formattedDate

            indicator.setBackgroundResource(jobStepUiModel.status.indicatorColor)
            status.setText(jobStepUiModel.status.title)
            statusIcon.setImageResource(jobStepUiModel.status.icon)

            location.setText(jobStepUiModel.location.title)
            locationIcon.setImageResource(jobStepUiModel.location.icon)

            root.contentDescription = root.context.getString(
                R.string.job_step_content_description,
                root.context.bidiIsolated(jobStepUiModel.name),
                root.context.bidiIsolated(formattedDate),
                root.context.getString(jobStepUiModel.status.title),
                root.context.getString(jobStepUiModel.location.title)
            )
        }
    }
}