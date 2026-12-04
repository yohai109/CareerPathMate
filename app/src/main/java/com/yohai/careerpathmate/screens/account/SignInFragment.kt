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
import com.yohai.careerpathmate.databinding.FragmentSignInBinding
import com.yohai.careerpathmate.validation.AuthField
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SignInFragment : BaseFragment<FragmentSignInBinding>(FragmentSignInBinding::inflate) {

    private val viewModel: AuthFlowViewModel by viewModels()
    private var launchedGoogle = false
    private var pausedForGoogle = false

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.sign_in_title)
    }

    override fun FragmentSignInBinding.initUI() {
        signInButton.setOnClickListener {
            viewModel.signIn(
                email = emailInput.text?.toString().orEmpty(),
                password = passwordInput.text?.toString().orEmpty()
            )
        }
        googleSignInButton.setOnClickListener { viewModel.startGoogleSignIn() }
        forgotPasswordButton.setOnClickListener {
            findNavController().navigate(
                SignInFragmentDirections.actionSignInFragmentToForgotPasswordFragment(
                    email = emailInput.text?.toString().orEmpty()
                )
            )
        }
        createAccountButton.setOnClickListener {
            findNavController().navigate(
                SignInFragmentDirections.actionSignInFragmentToSignUpFragment()
            )
        }
        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                signInButton.performClick()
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
                                R.id.verifyEmailFragment,
                                androidx.core.os.bundleOf(
                                    "email" to event.email,
                                    "purpose" to VerifyEmailFragment.PURPOSE_SIGNUP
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

    private fun FragmentSignInBinding.render(state: AuthFormState) {
        authProgress.isVisible = state.isSubmitting
        signInButton.isEnabled = !state.isSubmitting
        googleSignInButton.isEnabled = !state.isSubmitting
        forgotPasswordButton.isEnabled = !state.isSubmitting
        createAccountButton.isEnabled = !state.isSubmitting

        emailInputLayout.showError(root.context, state.errors.email, R.string.email_label)
        passwordInputLayout.showError(root.context, state.errors.password, R.string.password_label)

        formMessage.isVisible = state.message != null
        formMessage.text = state.message?.toUserMessage(root.context).orEmpty()

        when {
            state.errors.email != null -> emailInput.requestFocus()
            state.errors.password != null -> passwordInput.requestFocus()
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
