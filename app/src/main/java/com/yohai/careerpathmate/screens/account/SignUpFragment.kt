package com.yohai.careerpathmate.screens.account

import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.inputmethod.EditorInfo
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentSignUpBinding
import com.yohai.careerpathmate.validation.AuthField
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SignUpFragment : BaseFragment<FragmentSignUpBinding>(FragmentSignUpBinding::inflate) {

    private val viewModel: AuthFlowViewModel by viewModels()
    private var launchedGoogle = false
    private var pausedForGoogle = false

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.sign_up_title)
    }

    override fun FragmentSignUpBinding.initUI() {
        createAccountButton.setOnClickListener {
            viewModel.signUp(
                email = emailInput.text?.toString().orEmpty(),
                password = passwordInput.text?.toString().orEmpty(),
                confirmPassword = confirmPasswordInput.text?.toString().orEmpty()
            )
        }
        googleSignInButton.setOnClickListener { viewModel.startGoogleSignIn() }
        signInButton.setOnClickListener {
            findNavController().popBackStack()
        }
        confirmPasswordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                createAccountButton.performClick()
                true
            } else {
                false
            }
        }
        emailInput.doAfterTextChanged {
            viewModel.clearFieldError(AuthField.Email)
            viewModel.clearMessage()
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
                    when (event) {
                        AuthEvent.SignedIn -> openTracker()
                        is AuthEvent.ConfirmationRequired -> {
                            if (!isAdded) return@collect
                            findNavController().navigate(
                                SignUpFragmentDirections.actionSignUpFragmentToVerifyEmailFragment(
                                    email = event.email,
                                    purpose = VerifyEmailFragment.PURPOSE_SIGNUP
                                )
                            )
                        }

                        is AuthEvent.LaunchGoogle -> launchGoogle(event.url)
                        else -> Unit
                    }
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (launchedGoogle) {
            pausedForGoogle = true
            launchedGoogle = false
        }
    }

    override fun onResume() {
        super.onResume()
        if (pausedForGoogle) {
            pausedForGoogle = false
            viewModel.onGoogleBrowserReturned()
        }
    }

    private fun FragmentSignUpBinding.render(state: AuthFormState) {
        authProgress.isVisible = state.isSubmitting
        createAccountButton.isEnabled = !state.isSubmitting
        googleSignInButton.isEnabled = !state.isSubmitting
        signInButton.isEnabled = !state.isSubmitting

        emailInputLayout.showError(root.context, state.errors.email, R.string.email_label)
        passwordInputLayout.showError(root.context, state.errors.password, R.string.password_label)
        confirmPasswordInputLayout.showError(
            root.context,
            state.errors.confirmPassword,
            R.string.confirm_password_label
        )

        formMessage.isVisible = state.message != null
        formMessage.text = state.message?.toUserMessage(root.context).orEmpty()

        when {
            state.errors.email != null -> emailInput.requestFocus()
            state.errors.password != null -> passwordInput.requestFocus()
            state.errors.confirmPassword != null -> confirmPasswordInput.requestFocus()
        }
    }

    private fun launchGoogle(url: String) {
        launchedGoogle = true
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        try {
            startActivity(intent)
        } catch (exception: ActivityNotFoundException) {
            launchedGoogle = false
        }
    }

    private fun openTracker() {
        if (!isAdded) return
        val controller = findNavController()
        controller.navigate(
            R.id.guestImportFragment,
            null,
            NavOptions.Builder()
                .setPopUpTo(R.id.jobsListFragment, false)
                .build()
        )
    }
}
