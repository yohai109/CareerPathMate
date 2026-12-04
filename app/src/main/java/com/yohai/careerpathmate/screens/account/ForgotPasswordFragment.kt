package com.yohai.careerpathmate.screens.account

import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.navigation.fragment.navArgs
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentForgotPasswordBinding
import com.yohai.careerpathmate.validation.AuthField
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ForgotPasswordFragment :
    BaseFragment<FragmentForgotPasswordBinding>(FragmentForgotPasswordBinding::inflate) {

    private val viewModel: AuthFlowViewModel by viewModels()
    private val navArgs: ForgotPasswordFragmentArgs by navArgs()

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.forgot_password_title)
    }

    override fun FragmentForgotPasswordBinding.initUI() {
        emailInput.setText(navArgs.email)
        sendResetButton.setOnClickListener { sendReset() }
        backToSignInButton.setOnClickListener { findNavController().popBackStack() }
        emailInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                sendReset()
                true
            } else {
                false
            }
        }
        emailInput.doAfterTextChanged {
            viewModel.clearFieldError(AuthField.Email)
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
                    if (event is AuthEvent.PasswordResetSent && isAdded) {
                        findNavController().navigate(
                            ForgotPasswordFragmentDirections
                                .actionForgotPasswordFragmentToVerifyEmailFragment(
                                    email = event.email,
                                    purpose = VerifyEmailFragment.PURPOSE_RECOVERY
                                )
                        )
                    }
                }
            }
        }
    }

    private fun sendReset() {
        val binding = binding ?: return
        viewModel.sendPasswordReset(binding.emailInput.text?.toString().orEmpty())
    }

    private fun FragmentForgotPasswordBinding.render(state: AuthFormState) {
        authProgress.isVisible = state.isSubmitting
        sendResetButton.isEnabled = !state.isSubmitting
        backToSignInButton.isEnabled = !state.isSubmitting
        emailInputLayout.showError(root.context, state.errors.email, R.string.email_label)
        formMessage.isVisible = state.message != null
        formMessage.text = state.message?.toUserMessage(root.context).orEmpty()
        if (state.errors.email != null) emailInput.requestFocus()
    }
}
