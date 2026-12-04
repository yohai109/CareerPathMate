package com.yohai.careerpathmate.screens.account

import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.baseclasses.BaseFragment
import com.yohai.careerpathmate.databinding.DialogDeleteAccountBinding
import com.yohai.careerpathmate.databinding.FragmentAccountBinding
import com.yohai.careerpathmate.uiformatting.bidiIsolated
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AccountFragment : BaseFragment<FragmentAccountBinding>(FragmentAccountBinding::inflate) {

    private val viewModel: AccountViewModel by viewModels()

    private val createExportDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            viewModel.cancelExport()
        } else {
            viewModel.writeExport(uri)
        }
    }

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

        editDisplayNameButton.setOnClickListener { viewModel.beginDisplayNameEdit() }
        saveDisplayNameButton.setOnClickListener { viewModel.saveDisplayName() }
        cancelDisplayNameButton.setOnClickListener {
            viewModel.cancelDisplayNameEdit()
            viewModel.clearMessage()
        }
        displayNameInput.doAfterTextChanged {
            viewModel.onDisplayNameDraftChanged(it?.toString().orEmpty())
        }
        displayNameInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                viewModel.saveDisplayName()
                true
            } else {
                false
            }
        }

        changeEmailButton.setOnClickListener { viewModel.beginEmailChange() }
        changePasswordButton.setOnClickListener { viewModel.beginPasswordChange() }
        addPasswordButton.setOnClickListener { viewModel.beginPasswordChange() }
        cancelEmailChangeButton.setOnClickListener { cancelCredentialForm() }
        cancelPasswordButton.setOnClickListener { cancelCredentialForm() }
        submitEmailChangeButton.setOnClickListener {
            viewModel.requestEmailChange(
                newEmail = newEmailInput.text?.toString().orEmpty(),
                currentPassword = currentPasswordForEmailInput.text?.toString().orEmpty()
            )
        }
        submitPasswordButton.setOnClickListener {
            viewModel.updatePassword(
                currentPassword = currentPasswordInput.text?.toString().orEmpty(),
                newPassword = newPasswordInput.text?.toString().orEmpty(),
                confirmPassword = confirmNewPasswordInput.text?.toString().orEmpty()
            )
        }
        retryProfileButton.setOnClickListener { viewModel.retryProfile() }
        signOutButton.setOnClickListener { confirmSignOut() }
        exportAccountButton.setOnClickListener { confirmExport() }
        deleteAccountButton.setOnClickListener { confirmDeleteAccount() }
        guestImportButton.setOnClickListener {
            findNavController().navigate(
                AccountFragmentDirections.actionAccountFragmentToGuestImportFragment()
            )
        }
        privacyPolicyButton.setOnClickListener { openPrivacyPolicy() }

        listOf(
            newEmailInput,
            currentPasswordForEmailInput,
            currentPasswordInput,
            newPasswordInput,
            confirmNewPasswordInput
        ).forEach { input ->
            input.doAfterTextChanged { viewModel.clearMessage() }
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
                        is AccountEvent.LaunchExportPicker ->
                            createExportDocument.launch(event.suggestedFileName)

                        AccountEvent.AccountDeleted -> returnToTracker()
                    }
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

        if (!state.signedIn) {
            clearAccountFields()
            return
        }

        displayNameText.text = state.displayName.ifBlank {
            getString(R.string.account_display_name_empty)
        }
        signedInEmail.text = state.email.orEmpty()
        signedInEmail.isVisible = !state.email.isNullOrBlank()
        connectedMethods.text = if (state.connectedMethods.isEmpty()) {
            getString(R.string.account_connected_methods_none)
        } else {
            state.connectedMethods.joinToString { providerLabel(root.context, it) }
        }

        editDisplayNameButton.isVisible = !state.displayNameEditing
        displayNameEditor.isVisible = state.displayNameEditing
        if (state.displayNameEditing &&
            displayNameInput.text?.toString() != state.displayNameDraft
        ) {
            displayNameInput.setText(state.displayNameDraft)
            displayNameInput.setSelection(state.displayNameDraft.length)
        }
        displayNameInputLayout.showError(
            root.context,
            state.displayNameError,
            R.string.account_display_name_label
        )
        displayNameError.isVisible = false

        profileLoadingContent.isVisible = state.profileLoading
        retryProfileButton.isVisible = state.showProfileRetry

        changeEmailButton.isVisible = state.canChangeEmail
        changePasswordButton.isVisible = state.canChangePassword
        addPasswordButton.isVisible = state.canAddPassword
        emailChangeForm.isVisible =
            state.credentialForm == AccountCredentialForm.EmailChange
        passwordChangeForm.isVisible =
            state.credentialForm == AccountCredentialForm.PasswordChange
        currentPasswordInputLayout.isVisible = state.canChangePassword

        currentPasswordForEmailInputLayout.showError(
            root.context,
            state.currentPasswordError,
            R.string.account_current_password_label
        )
        newEmailInputLayout.showError(
            root.context,
            state.errors.email,
            R.string.account_new_email_label
        )
        currentPasswordInputLayout.showError(
            root.context,
            state.currentPasswordError,
            R.string.account_current_password_label
        )
        newPasswordInputLayout.showError(
            root.context,
            state.errors.password,
            R.string.new_password_label
        )
        confirmNewPasswordInputLayout.showError(
            root.context,
            state.errors.confirmPassword,
            R.string.confirm_password_label
        )

        val pendingEmail = state.pendingEmailChange
        pendingEmailChangeMessage.isVisible = !pendingEmail.isNullOrBlank()
        if (!pendingEmail.isNullOrBlank()) {
            pendingEmailChangeMessage.text = getString(
                R.string.account_email_verification_required,
                root.context.bidiIsolated(pendingEmail)
            )
        }

        accountActionProgress.isVisible = state.submitting || state.exporting ||
            state.deletingAccount
        val enabled = !state.submitting && !state.exporting && !state.deletingAccount
        editDisplayNameButton.isEnabled = enabled
        saveDisplayNameButton.isEnabled = enabled
        cancelDisplayNameButton.isEnabled = enabled
        changeEmailButton.isEnabled = enabled
        changePasswordButton.isEnabled = enabled
        addPasswordButton.isEnabled = enabled
        submitEmailChangeButton.isEnabled = enabled
        submitPasswordButton.isEnabled = enabled
        cancelEmailChangeButton.isEnabled = enabled
        cancelPasswordButton.isEnabled = enabled
        retryProfileButton.isEnabled = enabled
        signOutButton.isEnabled = enabled
        exportAccountButton.isEnabled = enabled
        deleteAccountButton.isEnabled = enabled
        returnToTrackerButton.isEnabled = enabled
        guestImportButton.isEnabled = enabled

        val message = state.message
        accountMessage.isVisible = message != null
        if (message != null) {
            accountMessage.text = if (message == AccountMessage.EmailVerificationSent &&
                !pendingEmail.isNullOrBlank()
            ) {
                getString(
                    R.string.account_email_verification_required,
                    root.context.bidiIsolated(pendingEmail)
                )
            } else {
                message.toUserMessage(root.context)
            }
            accountMessage.setTextColor(
                MaterialColors.getColor(
                    root,
                    if (state.messageIsError) {
                        androidx.appcompat.R.attr.colorError
                    } else {
                        androidx.appcompat.R.attr.colorPrimary
                    }
                )
            )
        }
    }

    private fun FragmentAccountBinding.clearAccountFields() {
        displayNameInput.text?.clear()
        newEmailInput.text?.clear()
        currentPasswordForEmailInput.text?.clear()
        currentPasswordInput.text?.clear()
        newPasswordInput.text?.clear()
        confirmNewPasswordInput.text?.clear()
    }

    private fun cancelCredentialForm() {
        viewModel.cancelCredentialForm()
        viewModel.clearMessage()
    }

    private fun confirmSignOut() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.account_sign_out_title)
            .setMessage(R.string.account_sign_out_message)
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.account_sign_out_confirm) { _, _ ->
                viewModel.signOut()
            }
            .show()
    }

    private fun confirmExport() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.account_export_disclosure_title)
            .setMessage(R.string.account_export_disclosure_message)
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.account_export_action) { _, _ ->
                viewModel.requestExport()
            }
            .show()
    }

    private fun confirmDeleteAccount() {
        val state = viewModel.state.value
        if (!state.signedIn) return
        if (state.canAddPassword) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.account_delete_google_only_title)
                .setMessage(R.string.account_delete_google_only_message)
                .setNegativeButton(R.string.cancel_action, null)
                .setPositiveButton(R.string.account_add_password_action) { _, _ ->
                    viewModel.beginPasswordChange()
                }
                .show()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.account_delete_title)
            .setMessage(R.string.account_delete_message)
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.account_delete_continue) { _, _ ->
                promptDeletePassword()
            }
            .show()
    }

    private fun promptDeletePassword() {
        val dialogBinding = DialogDeleteAccountBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.account_delete_verify_title)
            .setMessage(R.string.account_delete_verify_message)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.cancel_action, null)
            .setPositiveButton(R.string.account_delete_confirm, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener {
                    val password = dialogBinding.deletePasswordInput.text?.toString().orEmpty()
                    if (password.isEmpty()) {
                        dialogBinding.deletePasswordInputLayout.error =
                            getString(R.string.error_field_required)
                    } else {
                        dialogBinding.deletePasswordInputLayout.error = null
                        dialogBinding.deletePasswordInput.text?.clear()
                        dialog.dismiss()
                        viewModel.deleteAccount(password)
                    }
                }
        }
        dialog.setOnDismissListener {
            dialogBinding.deletePasswordInput.text?.clear()
        }
        dialog.show()
    }

    private fun openPrivacyPolicy() {
        val url = getString(R.string.privacy_policy_url)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                requireContext(),
                getString(R.string.privacy_policy_open_failed, url),
                Toast.LENGTH_LONG
            ).show()
        }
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
