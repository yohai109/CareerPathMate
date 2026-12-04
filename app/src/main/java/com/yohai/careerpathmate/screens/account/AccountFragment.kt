package com.yohai.careerpathmate.screens.account

import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.FragmentAccountBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AccountFragment : BaseFragment<FragmentAccountBinding>(FragmentAccountBinding::inflate) {

    private val viewModel: AccountViewModel by viewModels()

    override fun initArguments() {
        (activity as? MainActivity)?.setToolbarTitle(R.string.account_title)
    }

    override fun FragmentAccountBinding.initUI() {
        signInButton.setOnClickListener {
            findNavController().navigate(
                AccountFragmentDirections.actionAccountFragmentToSignInFragment()
            )
        }
        createAccountButton.setOnClickListener {
            findNavController().navigate(
                AccountFragmentDirections.actionAccountFragmentToSignUpFragment()
            )
        }
        continueAsGuestButton.setOnClickListener { returnToTracker() }
        returnToTrackerButton.setOnClickListener { returnToTracker() }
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

    private fun FragmentAccountBinding.render(state: AccountUiState) {
        accountProgress.isVisible = state.loading
        accountLoadingMessage.isVisible = state.loading
        guestContent.isVisible = !state.loading && !state.signedIn
        signedInContent.isVisible = !state.loading && state.signedIn
        notConfiguredMessage.isVisible = !state.loading && !state.signedIn && !state.configured
        signedInEmail.text = state.email.orEmpty()
        signedInEmail.isVisible = !state.email.isNullOrBlank()
    }

    private fun returnToTracker() {
        val controller = findNavController()
        if (!controller.popBackStack(R.id.jobsListFragment, false) &&
            controller.currentDestination?.id != R.id.jobsListFragment
        ) {
            controller.navigateUp()
        }
    }
}
