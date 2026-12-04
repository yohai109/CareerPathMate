package com.yohai.careerpathmate.screens.account

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.navigation.fragment.NavHostFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import com.yohai.careerpathmate.MainActivity
import com.yohai.careerpathmate.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountAuthUiTest {

    private lateinit var activity: MainActivity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(MainActivity::class.java)
            .create()
            .start()
            .resume()
            .get()
        idle()
    }

    @Test
    fun accountMenuOpensGuestExplanationAndCanBeDismissed() {
        Shadows.shadowOf(activity).clickMenuItem(R.id.accountItem)
        idle()

        assertTrue(activity.findViewById<View>(R.id.guestContent).isVisible)
        assertNotNull(activity.findViewById<View>(R.id.signInButton))

        activity.findViewById<View>(R.id.continueAsGuestButton).performClick()
        idle()
        assertEquals(R.id.jobsListFragment, navController().currentDestination?.id)
    }

    @Test
    fun privacyPolicyLinkOpensThePublishedPolicyUrl() {
        Shadows.shadowOf(activity).clickMenuItem(R.id.accountItem)
        idle()

        val privacyButton = activity.findViewById<MaterialButton>(R.id.privacyPolicyButton)
        assertEquals(
            activity.getString(R.string.privacy_policy_link),
            privacyButton.text.toString()
        )
        privacyButton.performClick()
        idle()

        val started = Shadows.shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(
            Uri.parse("https://yohai109.github.io/CareerPathMate/privacy/"),
            started.data
        )
        assertEquals(
            activity.getString(R.string.privacy_policy_url),
            started.data?.toString()
        )
    }

    @Test
    fun emptySignInFormShowsAccessibleInlineValidation() {
        Shadows.shadowOf(activity).clickMenuItem(R.id.accountItem)
        idle()
        activity.findViewById<View>(R.id.signInButton).performClick()
        idle()

        activity.findViewById<View>(R.id.signInButton).performClick()
        idle()

        val emailLayout = activity.findViewById<TextInputLayout>(R.id.emailInputLayout)
        val passwordLayout = activity.findViewById<TextInputLayout>(R.id.passwordInputLayout)
        assertEquals(activity.getString(R.string.error_field_required), emailLayout.error)
        assertEquals(activity.getString(R.string.error_field_required), passwordLayout.error)
        assertTrue(emailLayout.isErrorEnabled)
        assertTrue(passwordLayout.isErrorEnabled)
    }

    @Test
    fun expiredCallbackShowsRetryAndGuestEscapeWithoutOpeningAnAccount() {
        navController().navigate(
            R.id.authCallbackFragment,
            bundleOf(
                "callbackUri" to
                        "careerpathmate://auth-callback?error=access_denied&error_code=otp_expired"
            )
        )
        idle()

        assertEquals(
            activity.getString(R.string.auth_callback_expired_title),
            activity.findViewById<android.widget.TextView>(R.id.callbackTitle).text.toString()
        )
        assertTrue(activity.findViewById<View>(R.id.backToSignInButton).isVisible)
        assertTrue(activity.findViewById<View>(R.id.continueAsGuestButton).isVisible)

        activity.findViewById<View>(R.id.continueAsGuestButton).performClick()
        idle()
        assertEquals(R.id.jobsListFragment, navController().currentDestination?.id)
    }

    private fun navController() = (
            activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
                    as NavHostFragment
            ).navController

    private fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        activity.supportFragmentManager.executePendingTransactions()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}
