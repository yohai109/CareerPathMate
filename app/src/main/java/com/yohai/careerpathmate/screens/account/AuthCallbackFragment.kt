package com.yohai.careerpathmate.screens.account

import androidx.core.os.bundleOf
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
import com.yohai.careerpathmate.auth.PendingAuthFlow
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentAuthCallbackBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AuthCallbackFragment :
    BaseFragment<FragmentAuthCallbackBinding>(FragmentAuthCallbackBinding::inflate) {

    private val viewModel: AuthCallbackViewModel by viewModels()
    private val navArgs: AuthCallbackFragmentArgs by navArgs()
    private var navigationHandled = false

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.auth_callback_title)
        viewModel.start(navArgs.callbackUri)
    }

    override fun FragmentAuthCallbackBinding.initUI() {
        newLinkButton.setOnClickListener { requestNewLink() }
        backToSignInButton.setOnClickListener { openSignIn() }
        continueAsGuestButton.setOnClickListener { returnToTracker() }
    }

    override fun initObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    binding?.render(state)
                    handleNavigation(state)
                }
            }
        }
    }

    private fun FragmentAuthCallbackBinding.render(state: AuthCallbackUiState) {
        when (state) {
            AuthCallbackUiState.Processing -> {
                authProgress.isVisible = true
                callbackTitle.setText(R.string.auth_callback_title)
                callbackMessage.setText(R.string.auth_callback_processing_message)
                newLinkButton.isVisible = false
                backToSignInButton.isVisible = false
                continueAsGuestButton.isVisible = false
            }

            AuthCallbackUiState.SignedIn -> {
                authProgress.isVisible = true
                callbackTitle.setText(R.string.auth_callback_title)
                callbackMessage.setText(R.string.auth_callback_processing_message)
                newLinkButton.isVisible = false
                backToSignInButton.isVisible = false
                continueAsGuestButton.isVisible = false
            }

            is AuthCallbackUiState.Recovery -> {
                authProgress.isVisible = true
                callbackTitle.setText(R.string.auth_callback_title)
                callbackMessage.setText(R.string.auth_callback_processing_message)
                newLinkButton.isVisible = false
                backToSignInButton.isVisible = false
                continueAsGuestButton.isVisible = false
            }

            is AuthCallbackUiState.Failure -> {
                authProgress.isVisible = false
                val expired = state.message == AuthMessage.ExpiredLink
                callbackTitle.setText(
                    if (expired) {
                        R.string.auth_callback_expired_title
                    } else {
                        R.string.auth_callback_failure_title
                    }
                )
                callbackMessage.text = getString(
                    R.string.auth_callback_message_format,
                    getString(
                        if (expired) {
                            R.string.auth_callback_expired_message
                        } else {
                            R.string.auth_callback_generic_failure_message
                        }
                    ),
                    state.message.toUserMessage(requireContext())
                )
                newLinkButton.isVisible = canRequestNewLink(state)
                backToSignInButton.isVisible = true
                continueAsGuestButton.isVisible = true
            }
        }
    }

    private fun canRequestNewLink(state: AuthCallbackUiState.Failure): Boolean {
        if (state.email.isNullOrBlank()) return false
        return when (viewModel.pendingPurpose()) {
            PendingAuthFlow.Confirmation, PendingAuthFlow.Recovery -> true
            PendingAuthFlow.EmailChange -> false
            PendingAuthFlow.Google, null -> false
        }
    }

    private fun handleNavigation(state: AuthCallbackUiState) {
        if (navigationHandled || !isAdded) return
        when (state) {
            AuthCallbackUiState.SignedIn -> {
                navigationHandled = true
                openGuestImport()
            }

            is AuthCallbackUiState.Recovery -> {
                navigationHandled = true
                findNavController().navigate(
                    AuthCallbackFragmentDirections.actionAuthCallbackFragmentToRecoveryFragment(
                        email = state.email.orEmpty()
                    )
                )
            }

            else -> Unit
        }
    }

    private fun requestNewLink() {
        val state = viewModel.state.value as? AuthCallbackUiState.Failure ?: return
        val email = state.email?.takeIf { it.isNotBlank() } ?: return
        val purpose = when (viewModel.pendingPurpose()) {
            PendingAuthFlow.Recovery -> VerifyEmailFragment.PURPOSE_RECOVERY
            else -> VerifyEmailFragment.PURPOSE_SIGNUP
        }
        findNavController().navigate(
            R.id.verifyEmailFragment,
            bundleOf(
                "email" to email,
                "purpose" to purpose
            )
        )
    }

    private fun openSignIn() {
        if (!isAdded) return
        navigationHandled = true
        findNavController().navigate(
            R.id.signInFragment,
            null,
            NavOptions.Builder()
                .setPopUpTo(R.id.jobsListFragment, false)
                .build()
        )
    }

    private fun returnToTracker() {
        if (!isAdded) return
        val controller = findNavController()
        if (!controller.popBackStack(R.id.jobsListFragment, false) &&
            controller.currentDestination?.id != R.id.jobsListFragment
        ) {
            controller.navigate(R.id.jobsListFragment)
        }
    }

    private fun openGuestImport() {
        if (!isAdded) return
        findNavController().navigate(
            R.id.guestImportFragment,
            null,
            NavOptions.Builder()
                .setPopUpTo(R.id.jobsListFragment, false)
                .build()
        )
    }
}
