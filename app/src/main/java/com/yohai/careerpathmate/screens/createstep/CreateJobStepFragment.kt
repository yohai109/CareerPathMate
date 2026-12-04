package com.yohai.careerpathmate.screens.createstep

import android.app.DatePickerDialog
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
import com.yohai.careerpathmate.databinding.FragmentCreateJobStepBinding
import com.yohai.careerpathmate.uimodels.SaveState
import com.yohai.careerpathmate.uimodels.StepLocationUi
import com.yohai.careerpathmate.uimodels.StepStatusUi
import com.yohai.careerpathmate.validation.FieldError
import com.yohai.careerpathmate.validation.FormValidation
import com.yohai.careerpathmate.validation.StepFormValidation
import com.yohai.careerpathmate.validation.toUserMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import java.util.Calendar

@AndroidEntryPoint
class CreateJobStepFragment : BaseFragment<FragmentCreateJobStepBinding>(
    FragmentCreateJobStepBinding::inflate
) {

    private val args: CreateJobStepFragmentArgs by navArgs()
    private val viewModel: CreateJobStepViewModel by viewModels()
    private var navigationHandled = false
    private var shownFailure: SaveState.Failure? = null
    private var recordGoneSnackbar: Snackbar? = null

    override fun FragmentCreateJobStepBinding.initUI() {
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())

            fabWrapper.updatePadding(bottom = insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        stepDescriptionInput.maxLength = FormValidation.STEP_DESCRIPTION_MAX_LENGTH
        stepDescriptionInput.input.doAfterTextChanged { updateSaveEnabled() }
        stepDescriptionInput.input.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                showStepDescriptionError(currentValidation().description.error)
            }
        }

        dateTextView.setOnClickListener {
            val c = viewModel.newStep.date ?: Calendar.getInstance()

            val year = c.get(Calendar.YEAR)
            val month = c.get(Calendar.MONTH)
            val day = c.get(Calendar.DAY_OF_MONTH)

            val datePickerDialog = context?.let { context ->
                DatePickerDialog(
                    context,
                    { _, year, monthOfYear, dayOfMonth ->
                        val cal = Calendar.getInstance().apply {
                            set(year, monthOfYear, dayOfMonth)
                        }
                        viewModel.setStepDate(cal)
                        val dat = getString(R.string.date_format, dayOfMonth, monthOfYear + 1, year)
                        dateTextView.text = dat
                        dateTextView.contentDescription = getString(
                            R.string.date_picker_content_description,
                            dat
                        )
                        updateSaveEnabled()
                    },

                    year,
                    month,
                    day
                )
            }
            datePickerDialog?.show()
        }
        context?.let { context ->
            stepStatusSpinner.setAdapter(
                SpinnerGenericAdapter(
                    context,
                    StepStatusUi.values()
                ) {
                    context.getString(it.title)
                }
            )

            stepLocationSpinner.setAdapter(
                SpinnerGenericAdapter(
                    context,
                    StepLocationUi.values()
                ) {
                    context.getString(it.title)
                }
            )
        }
        createStepFab.setOnClickListener { attemptSave() }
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
                        it.createStepFab.isEnabled = false
                        if (gone) showRecordGone(it)
                    }
                }
            }
        }
    }

    override fun initArguments() {
        val title = if (args.stepId == null) {
            R.string.create_step_title
        } else {
            R.string.edit_step_title
        }
        (activity as? MainActivity)?.setToolbarTitle(title)
        viewModel.setJobId(args.jobId)
        viewModel.setStepId(args.stepId) {
            updateUi()
        }
    }

    private fun updateUi() {
        viewLifecycleOwner.lifecycleScope.launch {
            binding?.apply {
                stepDescriptionInput.input.setText(viewModel.newStep.name)
                stepLocationSpinner.setSelection(viewModel.newStep.location)
                stepStatusSpinner.setSelection(viewModel.newStep.status)
                val formattedDate = viewModel.newStep.date?.let {
                    val year = it.get(Calendar.YEAR)
                    val month = it.get(Calendar.MONTH)
                    val day = it.get(Calendar.DAY_OF_MONTH)

                    getString(R.string.date_format, day, month + 1, year)
                } ?: getString(R.string.step_date_needs_review)
                dateTextView.text = formattedDate
                dateTextView.contentDescription = getString(
                    R.string.date_picker_content_description,
                    formattedDate
                )
                updateSaveEnabled()
            }
        }
    }

    private fun currentValidation(): StepFormValidation {
        val binding = binding ?: return FormValidation.validateStepForm("")
        return FormValidation.validateStepForm(
            binding.stepDescriptionInput.input.text.toString()
        )
    }

    private fun attemptSave() {
        val binding = binding ?: return
        val state = viewModel.saveState.value
        if (state == SaveState.Saving || state == SaveState.Success) return

        if (viewModel.newStep.date == null) {
            Snackbar.make(
                binding.root,
                R.string.step_date_needs_review,
                Snackbar.LENGTH_LONG
            ).show()
            return
        }

        val validation = currentValidation()
        showStepDescriptionError(validation.description.error)
        if (!validation.isValid) {
            binding.stepDescriptionInput.input.requestFocus()
            return
        }

        viewModel.newStep = viewModel.newStep.copy(
            name = validation.description.value,
            status = binding.stepStatusSpinner.selectedItem as StepStatusUi,
            location = binding.stepLocationSpinner.selectedItem as StepLocationUi
        )
        viewModel.saveStep()
    }

    private fun showStepDescriptionError(error: FieldError?) {
        val input = binding?.stepDescriptionInput ?: return
        input.setError(error?.toUserMessage(input.context, R.string.step_description_label))
    }

    private fun updateSaveEnabled() {
        val binding = binding ?: return
        val state = viewModel.saveState.value
        val canStartSave = state == SaveState.Idle || state is SaveState.Failure
        binding.createStepFab.isEnabled = !viewModel.recordGone.value &&
            canStartSave &&
            viewModel.newStep.date != null &&
            currentValidation().isValid
    }

    private fun showRecordGone(binding: FragmentCreateJobStepBinding) {
        if (recordGoneSnackbar?.isShown == true) return
        recordGoneSnackbar = Snackbar.make(
            binding.root,
            R.string.step_record_gone_message,
            Snackbar.LENGTH_INDEFINITE
        ).setAction(R.string.back_to_jobs_action) {
            navigateUpOnce()
        }.also { it.show() }
    }

    private fun renderSaveState(
        binding: FragmentCreateJobStepBinding,
        state: SaveState
    ) {
        when (state) {
            SaveState.Idle -> {
                binding.saveProgress.isVisible = false
                binding.createStepFab.isVisible = true
                updateSaveEnabled()
            }

            SaveState.Saving -> {
                binding.saveProgress.isVisible = true
                binding.createStepFab.isVisible = false
                binding.createStepFab.isEnabled = false
            }

            SaveState.Success -> {
                binding.saveProgress.isVisible = false
                binding.createStepFab.isVisible = true
                navigateUpOnce()
            }

            is SaveState.Failure -> {
                binding.saveProgress.isVisible = false
                binding.createStepFab.isVisible = true
                updateSaveEnabled()
                if (shownFailure !== state) {
                    shownFailure = state
                    Snackbar.make(
                        binding.root,
                        R.string.error_save_failed,
                        Snackbar.LENGTH_INDEFINITE
                    ).setAction(R.string.action_retry) {
                        viewModel.saveStep()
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
