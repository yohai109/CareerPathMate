package com.yohai.careerpathmate.screens.account

import androidx.core.view.isVisible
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
import com.yohai.careerpathmate.databinding.FragmentVerifyEmailBinding
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class VerifyEmailFragment :
    BaseFragment<FragmentVerifyEmailBinding>(FragmentVerifyEmailBinding::inflate) {

    private val viewModel: AuthFlowViewModel by viewModels()
    private val navArgs: VerifyEmailFragmentArgs by navArgs()

    private val isRecovery: Boolean
        get() = navArgs.purpose == PURPOSE_RECOVERY

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.verify_email_title)
    }

    override fun FragmentVerifyEmailBinding.initUI() {
        emailText.text = navArgs.email
        verifyMessage.text = getString(
            if (isRecovery) {
                R.string.verify_email_recovery_message
            } else {
                R.string.verify_email_signup_message
            },
            root.context.bidiIsolated(navArgs.email)
        )

        resendButton.setOnClickListener {
            if (isRecovery) {
                viewModel.resendPasswordReset(navArgs.email)
            } else {
                viewModel.resendConfirmation(navArgs.email)
            }
        }
        differentEmailButton.setOnClickListener {
            findNavController().popBackStack()
        }
        backToSignInButton.setOnClickListener { openSignIn() }
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    binding?.render(state)
                }
            }
        }
    }

    private fun FragmentVerifyEmailBinding.render(state: AuthFormState) {
        authProgress.isVisible = state.isResending || state.isSubmitting
        resendButton.isEnabled = state.resendCooldownSeconds == 0 &&
                !state.isResending &&
                !state.isSubmitting
        resendButton.setText(
            if (state.isResending) R.string.resending_email_action else R.string.resend_email_action
        )
        resendCooldown.isVisible = state.resendCooldownSeconds > 0
        resendCooldown.text = if (state.resendCooldownSeconds > 0) {
            resources.getQuantityString(
                R.plurals.resend_wait_message,
                state.resendCooldownSeconds,
                state.resendCooldownSeconds
            )
        } else {
            ""
        }
        formMessage.isVisible = state.message != null
        formMessage.text = state.message?.toUserMessage(root.context).orEmpty()
        formMessage.setTextColor(
            com.google.android.material.color.MaterialColors.getColor(
                formMessage,
                if (state.message == AuthMessage.Resent) {
                    com.google.android.material.R.attr.colorOnSurfaceVariant
                } else {
                    androidx.appcompat.R.attr.colorError
                }
            )
        )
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

    companion object {
        const val PURPOSE_SIGNUP = "signup"
        const val PURPOSE_RECOVERY = "recovery"
    }
}
