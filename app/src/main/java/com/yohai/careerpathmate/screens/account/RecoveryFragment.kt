package com.yohai.careerpathmate.screens.account

import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentRecoveryBinding
import com.yohai.careerpathmate.validation.AuthField
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class RecoveryFragment :
    BaseFragment<FragmentRecoveryBinding>(FragmentRecoveryBinding::inflate) {

    private val viewModel: AuthFlowViewModel by viewModels()
    private val navArgs: RecoveryFragmentArgs by navArgs()

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.recovery_title)
    }

    override fun FragmentRecoveryBinding.initUI() {
        emailText.isVisible = navArgs.email.isNotBlank()
        emailText.text = navArgs.email

        updatePasswordButton.setOnClickListener { updatePassword() }
        requestNewLinkButton.setOnClickListener {
            viewModel.discardRecovery()
            findNavController().navigate(
                RecoveryFragmentDirections.actionRecoveryFragmentToForgotPasswordFragment(
                    email = navArgs.email
                )
            )
        }
        backToSignInButton.setOnClickListener { openSignIn() }
        confirmPasswordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                updatePassword()
                true
            } else {
                false
            }
        }
        passwordInput.doAfterTextChanged {
            viewModel.clearFieldError(AuthField.Password)
            viewModel.clearFieldError(AuthField.ConfirmPassword)
            viewModel.clearMessage()
        }
        confirmPasswordInput.doAfterTextChanged {
            viewModel.clearFieldError(AuthField.ConfirmPassword)
            viewModel.clearMessage()
        }
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    binding?.render(state)
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    if (event == AuthEvent.RecoveryCompleted) openTracker()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isRemoving) {
            // Leaving an unfinished recovery expires its short-lived session instead of
            // keeping a stale reset flow in front of the next app launch.
            viewModel.discardRecovery()
        }
    }

    private fun updatePassword() {
        val binding = binding ?: return
        viewModel.completeRecovery(
            password = binding.passwordInput.text?.toString().orEmpty(),
            confirmPassword = binding.confirmPasswordInput.text?.toString().orEmpty()
        )
    }

    private fun FragmentRecoveryBinding.render(state: AuthFormState) {
        authProgress.isVisible = state.isSubmitting
        updatePasswordButton.isEnabled = !state.isSubmitting
        requestNewLinkButton.isEnabled = !state.isSubmitting
        backToSignInButton.isEnabled = !state.isSubmitting

        passwordInputLayout.showError(root.context, state.errors.password, R.string.new_password_label)
        confirmPasswordInputLayout.showError(
            root.context,
            state.errors.confirmPassword,
            R.string.confirm_password_label
        )
        formMessage.isVisible = state.message != null
        formMessage.text = state.message?.toUserMessage(root.context).orEmpty()

        when {
            state.errors.password != null -> passwordInput.requestFocus()
            state.errors.confirmPassword != null -> confirmPasswordInput.requestFocus()
        }
    }

    private fun openTracker() {
        if (!isAdded) return
        val controller = findNavController()
        if (!controller.popBackStack(R.id.jobsListFragment, false) &&
            controller.currentDestination?.id != R.id.jobsListFragment
        ) {
            controller.navigate(R.id.jobsListFragment)
        }
    }

    private fun openSignIn() {
        val controller = findNavController()
        controller.navigate(
            R.id.signInFragment,
            null,
            NavOptions.Builder()
                .setPopUpTo(R.id.jobsListFragment, false)
                .build()
        )
    }
}
