package com.yohai.careerpathmate.screens.createjob

import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.findNavController
import androidx.navigation.fragment.navArgs
import com.google.android.material.snackbar.Snackbar
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.customviews.FormInputText
import com.yohai.careerpathmate.customviews.SpinnerGenericAdapter
import com.yohai.careerpathmate.databinding.FragmentCreateJobBinding
import com.yohai.careerpathmate.uimodels.JobLocationUi
import com.yohai.careerpathmate.uimodels.JobUiStatus
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.validation.FieldError
import com.yohai.careerpathmate.validation.FormValidation
import com.yohai.careerpathmate.validation.JobFormValidation
import com.yohai.careerpathmate.validation.toUserMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class CreateJobFragment : BaseFragment<FragmentCreateJobBinding>(
    FragmentCreateJobBinding::inflate
) {
    private val viewModel: CreateJobViewModel by viewModels()
    private val navArgs: CreateJobFragmentArgs by navArgs()
    private var jobId: String? = null
    private var navigationHandled = false
    private var shownFailure: SaveState.Failure? = null
    private var recordGoneSnackbar: Snackbar? = null

    override fun FragmentCreateJobBinding.initUI() {
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            fabWrapper.updatePadding(bottom = insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        companyNameInputText.maxLength = FormValidation.COMPANY_NAME_MAX_LENGTH
        contactInputText.maxLength = FormValidation.CONTACT_NAME_MAX_LENGTH
        descriptionInputText.maxLength = FormValidation.JOB_DESCRIPTION_MAX_LENGTH

        companyNameInputText.input.doAfterTextChanged { updateSaveEnabled() }
        contactInputText.input.doAfterTextChanged { updateSaveEnabled() }
        descriptionInputText.input.doAfterTextChanged { updateSaveEnabled() }

        companyNameInputText.input.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                showFieldError(
                    companyNameInputText,
                    currentValidation().companyName.error,
                    R.string.company_name_label
                )
            }
        }
        contactInputText.input.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                showFieldError(
                    contactInputText,
                    currentValidation().contactName.error,
                    R.string.contact_name_label
                )
            }
        }
        descriptionInputText.input.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                showFieldError(
                    descriptionInputText,
                    currentValidation().description.error,
                    R.string.company_description_label
                )
            }
        }

        createJobFAB.setOnClickListener { attemptSave() }

        context?.let { context ->
            statusPickerSpinner.setAdapter(
                SpinnerGenericAdapter(
                    context,
                    JobUiStatus.values()
                ) {
                    context.getString(it.title)
                }
            )

            jobLocationSpinner.setAdapter(
                SpinnerGenericAdapter(
                    context,
                    JobLocationUi.values()
                ) {
                    context.getString(it.title)
                }
            )
        }

        updateSaveEnabled()
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.saveState.collect { state ->
                    binding?.let { renderSaveState(it, state) }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.recordGone.collect { gone ->
                    binding?.let {
                        it.createJobFAB.isEnabled = false
                        if (gone) showRecordGone(it)
                    }
                }
            }
        }
    }

    override fun initArguments() {
        jobId = navArgs.jobId
        val title = if (jobId == null) {
            R.string.create_job_title
        } else {
            R.string.edit_job_title
        }

        (activity as? MainActivity)?.setToolbarTitle(title)
        viewModel.setJobId(jobId) {
            viewLifecycleOwner.lifecycleScope.launch {
                binding?.apply {
                    viewModel.jobToCreate.let { job ->
                        companyNameInputText.input.setText(job.companyName)
                        contactInputText.input.setText(job.contactName)
                        descriptionInputText.input.setText(job.description)
                        jobLocationSpinner.setSelection(job.location)
                        statusPickerSpinner.setSelection(job.status)
                    }
                    updateSaveEnabled()
                }
            }
        }
    }

    private fun currentValidation(): JobFormValidation {
        val binding = binding ?: return FormValidation.validateJobForm("", "", "")
        return FormValidation.validateJobForm(
            companyName = binding.companyNameInputText.input.text.toString(),
            contactName = binding.contactInputText.input.text.toString(),
            description = binding.descriptionInputText.input.text.toString()
        )
    }

    private fun attemptSave() {
        val binding = binding ?: return
        val state = viewModel.saveState.value
        if (state == SaveState.Saving || state == SaveState.Success) return

        val validation = currentValidation()
        showAllErrors(binding, validation)
        if (!validation.isValid) {
            focusFirstInvalid(binding, validation)
            return
        }

        viewModel.jobToCreate = viewModel.jobToCreate.copy(
            companyName = validation.companyName.value,
            status = binding.statusPickerSpinner.selectedItem as JobUiStatus,
            location = binding.jobLocationSpinner.selectedItem as JobLocationUi,
            contactName = validation.contactName.value,
            description = validation.description.value
        )
        viewModel.save()
    }

    private fun showAllErrors(
        binding: FragmentCreateJobBinding,
        validation: JobFormValidation
    ) {
        showFieldError(
            binding.companyNameInputText,
            validation.companyName.error,
            R.string.company_name_label
        )
        showFieldError(
            binding.contactInputText,
            validation.contactName.error,
            R.string.contact_name_label
        )
        showFieldError(
            binding.descriptionInputText,
            validation.description.error,
            R.string.company_description_label
        )
    }

    private fun showFieldError(
        input: FormInputText,
        error: FieldError?,
        @StringRes labelRes: Int
    ) {
        input.setError(error?.toUserMessage(input.context, labelRes))
    }

    private fun focusFirstInvalid(
        binding: FragmentCreateJobBinding,
        validation: JobFormValidation
    ) {
        when {
            validation.companyName.error != null -> binding.companyNameInputText.input.requestFocus()
            validation.contactName.error != null -> binding.contactInputText.input.requestFocus()
            validation.description.error != null -> binding.descriptionInputText.input.requestFocus()
        }
    }

    private fun updateSaveEnabled() {
        val binding = binding ?: return
        val state = viewModel.saveState.value
        val canStartSave = state == SaveState.Idle || state is SaveState.Failure
        binding.createJobFAB.isEnabled = !viewModel.recordGone.value &&
            canStartSave &&
            currentValidation().isValid
    }

    private fun showRecordGone(binding: FragmentCreateJobBinding) {
        if (recordGoneSnackbar?.isShown == true) return
        recordGoneSnackbar = Snackbar.make(
            binding.root,
            R.string.job_record_gone_message,
            Snackbar.LENGTH_INDEFINITE
        ).setAction(R.string.back_to_jobs_action) {
            navigateUpOnce()
        }.also { it.show() }
    }

    private fun renderSaveState(
        binding: FragmentCreateJobBinding,
        state: SaveState
    ) {
        when (state) {
            SaveState.Idle -> {
                binding.saveProgress.isVisible = false
                binding.createJobFAB.isVisible = true
                updateSaveEnabled()
            }

            SaveState.Saving -> {
                binding.saveProgress.isVisible = true
                binding.createJobFAB.isVisible = false
                binding.createJobFAB.isEnabled = false
            }

            SaveState.Success -> {
                binding.saveProgress.isVisible = false
                binding.createJobFAB.isVisible = true
                navigateUpOnce()
            }

            is SaveState.Failure -> {
                binding.saveProgress.isVisible = false
                binding.createJobFAB.isVisible = true
                updateSaveEnabled()
                if (shownFailure !== state) {
                    shownFailure = state
                    Snackbar.make(
                        binding.root,
                        R.string.error_save_failed,
                        Snackbar.LENGTH_INDEFINITE
                    ).setAction(R.string.action_retry) {
                        viewModel.save()
                    }.show()
                }
            }
        }
    }

    private fun navigateUpOnce() {
        if (navigationHandled || !isAdded) return
        navigationHandled = true
        binding?.root?.findNavController()?.navigateUp()
    }
}
