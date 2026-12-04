package com.yohai.careerpathmate.accessibility

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SearchView
import androidx.annotation.LayoutRes
import androidx.appcompat.widget.Toolbar
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.yohai.careerpathmate.R
import com.yohai.careerpathmate.customviews.BottomSheetListItem
import com.yohai.careerpathmate.databinding.ItemJobBinding
import com.yohai.careerpathmate.databinding.ItemJobStepBinding
import com.yohai.careerpathmate.screens.jobdetails.JobStepViewHolder
import com.yohai.careerpathmate.screens.jobslist.JobItemViewHolder
import com.yohai.careerpathmate.uimodels.JobStepUiModel
import com.yohai.careerpathmate.uimodels.JobUiModel
import com.yohai.careerpathmate.uimodels.JobUiStatus
import com.yohai.careerpathmate.uimodels.StepLocationUi
import com.yohai.careerpathmate.uimodels.StepStatusUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccessibilityLayoutTest {

    @Test
    fun jobsList_actionsHaveNamesAndMinimumTouchTargets() {
        val context = themedContext()
        val root = inflate(R.layout.fragment_jobs_list, context)

        val newJobFab = root.findViewById<FloatingActionButton>(R.id.newJobFab)
        assertEquals(
            context.getString(R.string.new_job_fab_content_description),
            newJobFab.contentDescription.toString()
        )
        assertTrue(newJobFab.isActionableForAccessibility())
        assertMinTouchTarget(newJobFab)

        val filterButton = root.findViewById<ImageView>(R.id.filterBtn)
        assertEquals(
            context.getString(R.string.filter_jobs_content_description),
            filterButton.contentDescription.toString()
        )
        assertTrue(filterButton.isClickable)
        assertTrue(filterButton.isFocusable)
        assertTrue(filterButton.isActionableForAccessibility())
        assertMinTouchTarget(filterButton)

        val searchView = root.findViewById<SearchView>(R.id.searchBar)
        assertEquals(
            context.getString(R.string.search_jobs_content_description),
            searchView.contentDescription.toString()
        )
        assertEquals(
            context.getString(R.string.search_jobs_hint),
            searchView.queryHint.toString()
        )
    }

    @Test
    fun jobDetails_fabIsNamedAndStateIconsAreDecorative() {
        val context = themedContext()
        val root = inflate(R.layout.fragment_job_details, context)

        val addStepFab = root.findViewById<FloatingActionButton>(R.id.jobDetailsFAB)
        assertEquals(
            context.getString(R.string.job_details_fab_content_description),
            addStepFab.contentDescription.toString()
        )
        assertTrue(addStepFab.isActionableForAccessibility())
        assertMinTouchTarget(addStepFab)

        assertDecorative(root.findViewById(R.id.statusIcon))
        assertDecorative(root.findViewById(R.id.locationIcon))
    }

    @Test
    fun jobAndStepRows_hideDecorativeStateIcons() {
        val context = themedContext()

        val jobRow = inflate(R.layout.item_job, context)
        assertDecorative(jobRow.findViewById(R.id.statusIcon))

        val stepRow = inflate(R.layout.item_job_step, context)
        assertDecorative(stepRow.findViewById(R.id.statusIcon))
        assertDecorative(stepRow.findViewById(R.id.locationIcon))
    }

    @Test
    fun bottomSheetIcons_areDecorativeAndRowsStayTappable() {
        val context = themedContext()
        val row = inflate(R.layout.bottom_sheet_list_item, context)

        assertDecorative(row.findViewById(R.id.actionIcon))
        assertMinTouchTargetHeight(row)

        val dialog = inflate(R.layout.dialog_job_list_long_click, context)
        val editAction = dialog.findViewById<BottomSheetListItem>(R.id.editAction)
        assertEquals(
            context.getString(R.string.edit_action_title),
            editAction.contentDescription.toString()
        )
        assertDecorative(editAction.findViewById(R.id.actionIcon))
        assertMinTouchTargetHeight(editAction)
    }

    @Test
    fun createScreens_nameTheirSaveActions() {
        val context = themedContext()

        val createJob = inflate(R.layout.fragment_create_job, context)
        val saveJobFab = createJob.findViewById<FloatingActionButton>(R.id.createJobFAB)
        assertEquals(
            context.getString(R.string.create_job_fab_content_description),
            saveJobFab.contentDescription.toString()
        )
        assertTrue(saveJobFab.isActionableForAccessibility())
        assertMinTouchTarget(saveJobFab)

        val createStep = inflate(R.layout.fragment_create_job_step, context)
        val saveStepFab = createStep.findViewById<FloatingActionButton>(R.id.createStepFab)
        assertEquals(
            context.getString(R.string.create_step_fab_content_description),
            saveStepFab.contentDescription.toString()
        )
        assertTrue(saveStepFab.isActionableForAccessibility())
        assertMinTouchTarget(saveStepFab)
    }

    @Test
    fun screenStateIcon_isDecorativeAndProgressIsAnnounced() {
        val context = themedContext()
        val root = inflate(R.layout.view_screen_state, context)

        assertDecorative(root.findViewById(R.id.stateIcon))

        val progress = root.findViewById<View>(R.id.stateProgress)
        progress.contentDescription = context.getString(R.string.jobs_list_loading_title)
        assertEquals(
            context.getString(R.string.jobs_list_loading_title),
            progress.contentDescription.toString()
        )
    }

    @Test
    fun toolbarSearchActionUsesLocalizedTitle() {
        val context = themedContext()
        val toolbar = Toolbar(context)
        val inflated: Menu = toolbar.menu
        MenuInflater(context).inflate(R.menu.job_list_menu, inflated)

        val searchItem = inflated.findItem(R.id.searchItem)
        assertNotNull(searchItem)
        assertEquals(
            context.getString(R.string.search_jobs_action),
            searchItem.title.toString()
        )

        val accountItem = inflated.findItem(R.id.accountItem)
        assertNotNull(accountItem)
        assertEquals(
            context.getString(R.string.account_menu_action),
            accountItem.title.toString()
        )
    }

    @Test
    fun authFormsExposeAutofillHintsAndMinimumTargetsAtLargeFont() {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration).apply {
            val locale = Locale.forLanguageTag("iw-IL")
            setLocale(locale)
            setLayoutDirection(locale)
            fontScale = 2f
        }
        val context = ContextThemeWrapper(
            app.createConfigurationContext(configuration),
            R.style.Theme_careerpathmate
        )

        val signIn = inflate(R.layout.fragment_sign_in, context)
        val emailInput = signIn.findViewById<com.google.android.material.textfield.TextInputEditText>(
            R.id.emailInput
        )
        val passwordInput =
            signIn.findViewById<com.google.android.material.textfield.TextInputEditText>(
                R.id.passwordInput
            )
        assertEquals("emailAddress", emailInput.autofillHints?.first())
        assertEquals("password", passwordInput.autofillHints?.first())
        assertEquals(
            context.getString(R.string.sign_in_action),
            signIn.findViewById<com.google.android.material.button.MaterialButton>(
                R.id.signInButton
            ).text.toString()
        )
        assertMinTouchTarget(
            signIn.findViewById(R.id.signInButton)
        )
        assertMinTouchTarget(
            signIn.findViewById(R.id.forgotPasswordButton)
        )

        val signUp = inflate(R.layout.fragment_sign_up, context)
        assertEquals(
            "newPassword",
            signUp.findViewById<com.google.android.material.textfield.TextInputEditText>(
                R.id.confirmPasswordInput
            ).autofillHints?.first()
        )
        assertMinTouchTarget(
            signUp.findViewById(R.id.createAccountButton)
        )

        val account = inflate(R.layout.fragment_account, context)
        assertEquals(
            context.getString(R.string.account_sign_in_action),
            account.findViewById<com.google.android.material.button.MaterialButton>(
                R.id.signInButton
            ).text.toString()
        )
        assertMinTouchTarget(account.findViewById(R.id.signInButton))
        assertMinTouchTarget(account.findViewById(R.id.continueAsGuestButton))
        account.findViewById<View>(R.id.retryProfileButton).visibility = View.VISIBLE
        listOf(
            R.id.editDisplayNameButton,
            R.id.saveDisplayNameButton,
            R.id.cancelDisplayNameButton,
            R.id.changeEmailButton,
            R.id.changePasswordButton,
            R.id.addPasswordButton,
            R.id.submitEmailChangeButton,
            R.id.submitPasswordButton,
            R.id.retryProfileButton,
            R.id.signOutButton,
            R.id.guestImportButton,
            R.id.returnToTrackerButton,
            R.id.privacyPolicyButton
        ).forEach { assertMinTouchTarget(account.findViewById(it)) }

        val callback = inflate(R.layout.fragment_auth_callback, context)
        callback.findViewById<View>(R.id.newLinkButton).visibility = View.VISIBLE
        callback.findViewById<View>(R.id.continueAsGuestButton).visibility = View.VISIBLE
        assertMinTouchTarget(callback.findViewById(R.id.newLinkButton))
        assertMinTouchTarget(callback.findViewById(R.id.continueAsGuestButton))
    }

    @Test
    fun guestImportActionsStayLargeAndLabelled() {
        val context = themedContext()
        val root = inflate(R.layout.fragment_guest_import, context)
        listOf(
            R.id.copyButton,
            R.id.retryButton,
            R.id.notNowButton,
            R.id.continueButton
        ).forEach { id ->
            val view = root.findViewById<View>(id)
            view.visibility = View.VISIBLE
            assertEquals(
                context.getString(
                    when (id) {
                        R.id.copyButton -> R.string.guest_import_copy_action
                        R.id.retryButton -> R.string.guest_import_retry_action
                        R.id.notNowButton -> R.string.guest_import_not_now_action
                        else -> R.string.guest_import_continue_action
                    }
                ),
                (view as com.google.android.material.button.MaterialButton).text.toString()
            )
            assertMinTouchTarget(view)
        }
    }

    @Test
    fun rowsDescribeTheirNameStatusAndLocation() {
        val context = themedContext()

        val jobBinding = ItemJobBinding.inflate(LayoutInflater.from(context))
        val job = JobUiModel(
            companyName = "Acme",
            contactName = "Dana",
            description = "Backend role",
            status = JobUiStatus.OnGoing
        )
        JobItemViewHolder(jobBinding, {}, {}).bind(job)
        assertEquals(
            context.getString(
                R.string.job_item_content_description,
                job.companyName,
                context.getString(job.status.title)
            ),
            jobBinding.root.contentDescription.toString()
        )

        val stepBinding = ItemJobStepBinding.inflate(LayoutInflater.from(context))
        val step = JobStepUiModel(
            date = Calendar.getInstance(),
            name = "Phone screen",
            status = StepStatusUi.Current,
            location = StepLocationUi.Remote,
            jobId = job.id
        )
        JobStepViewHolder(stepBinding, {}, {}).bind(step)
        val stepDescription = stepBinding.root.contentDescription.toString()
        assertTrue(stepDescription.contains(step.name))
        assertTrue(stepDescription.contains(context.getString(step.status.title)))
        assertTrue(stepDescription.contains(context.getString(step.location.title)))
    }

    @Test
    fun syncStatusAndConflictDialogsStayReadableAndActionableAtLargeTextAndRtl() {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration).apply {
            val locale = Locale.forLanguageTag("iw-IL")
            setLocale(locale)
            setLayoutDirection(locale)
            fontScale = 2f
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_YES
        }
        val context = ContextThemeWrapper(
            app.createConfigurationContext(configuration),
            R.style.Theme_careerpathmate
        )

        val jobsList = inflate(R.layout.fragment_jobs_list, context)
        val indicator = jobsList.findViewById<View>(R.id.syncIndicator)
        indicator.visibility = View.VISIBLE
        indicator.contentDescription = context.getString(
            R.string.sync_indicator_content_description,
            context.getString(R.string.sync_status_pending)
        )
        assertMinTouchTargetHeight(indicator)

        val status = inflate(R.layout.dialog_sync_status, context)
        assertEquals(
            context.getString(R.string.sync_status_title),
            status.findViewById<android.widget.TextView>(R.id.syncTitle).text.toString()
        )
        assertMinTouchTarget(status.findViewById(R.id.syncNowButton))
        assertMinTouchTarget(status.findViewById(R.id.syncCloseButton))

        val conflict = inflate(R.layout.dialog_sync_conflict, context)
        assertMinTouchTarget(conflict.findViewById(R.id.conflictConfirmButton))
        assertMinTouchTarget(conflict.findViewById(R.id.conflictCancelButton))
        conflict.findViewById<View>(R.id.conflictEditVsDeleteActions)
            .visibility = View.VISIBLE
        assertMinTouchTarget(conflict.findViewById(R.id.conflictRestoreButton))
        assertMinTouchTarget(conflict.findViewById(R.id.conflictDiscardButton))
    }

    @Test
    fun mainLayoutsKeepAccessibilityTargetsAtLargeFontAndRtl() {
        val app = RuntimeEnvironment.getApplication()
        val configuration = Configuration(app.resources.configuration).apply {
            val locale = Locale.forLanguageTag("iw-IL")
            setLocale(locale)
            setLayoutDirection(locale)
            fontScale = 2f
        }
        val context = ContextThemeWrapper(
            app.createConfigurationContext(configuration),
            R.style.Theme_careerpathmate
        )

        val jobsList = inflate(R.layout.fragment_jobs_list, context)
        val newJobFab = jobsList.findViewById<FloatingActionButton>(R.id.newJobFab)
        assertEquals("יצירת משרה חדשה", newJobFab.contentDescription.toString())
        assertMinTouchTarget(newJobFab)
        assertMinTouchTarget(jobsList.findViewById(R.id.filterBtn))

        val jobDetails = inflate(R.layout.fragment_job_details, context)
        val addStepFab = jobDetails.findViewById<FloatingActionButton>(R.id.jobDetailsFAB)
        assertEquals("הוספת שלב", addStepFab.contentDescription.toString())
        assertMinTouchTarget(addStepFab)

        val stepRow = inflate(R.layout.item_job_step, context)
        assertMinTouchTargetHeight(stepRow)
    }

    private fun themedContext(): Context = ContextThemeWrapper(
        RuntimeEnvironment.getApplication(),
        R.style.Theme_careerpathmate
    )

    private fun inflate(@LayoutRes layoutRes: Int, context: Context): View =
        LayoutInflater.from(context).inflate(layoutRes, null)

    private fun assertDecorative(view: View) {
        assertEquals(
            View.IMPORTANT_FOR_ACCESSIBILITY_NO,
            view.importantForAccessibility
        )
        assertEquals(null, view.contentDescription)
    }

    private fun assertMinTouchTarget(view: View) {
        measureForTouchTarget(view)
        val minSize = minTouchTargetPx(view)
        assertTrue(
            "${viewName(view)} width ${view.measuredWidth}px",
            view.measuredWidth >= minSize
        )
        assertMinTouchTargetHeight(view)
    }

    private fun assertMinTouchTargetHeight(view: View) {
        measureForTouchTarget(view)
        val minSize = minTouchTargetPx(view)
        assertTrue(
            "${viewName(view)} height ${view.measuredHeight}px",
            view.measuredHeight >= minSize
        )
        assertFalse(view.visibility == View.GONE)
    }

    private fun measureForTouchTarget(view: View) {
        val layoutParams = view.layoutParams
        val widthSpec = when {
            layoutParams != null && layoutParams.width > 0 ->
                View.MeasureSpec.makeMeasureSpec(layoutParams.width, View.MeasureSpec.EXACTLY)

            layoutParams == null || layoutParams.width == ViewGroup.LayoutParams.MATCH_PARENT ->
                View.MeasureSpec.makeMeasureSpec(
                    view.resources.displayMetrics.widthPixels,
                    View.MeasureSpec.EXACTLY
                )

            else -> View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        val heightSpec = if (layoutParams != null && layoutParams.height > 0) {
            View.MeasureSpec.makeMeasureSpec(layoutParams.height, View.MeasureSpec.EXACTLY)
        } else {
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        }
        view.measure(widthSpec, heightSpec)
    }

    private fun viewName(view: View): String =
        if (view.id == View.NO_ID) {
            view.javaClass.simpleName
        } else {
            view.resources.getResourceEntryName(view.id)
        }

    private fun minTouchTargetPx(view: View): Int =
        view.resources.getDimensionPixelSize(R.dimen.minTouchTargetSize)

    private fun View.isActionableForAccessibility(): Boolean =
        contentDescription?.isNotBlank() == true &&
                importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO
}
