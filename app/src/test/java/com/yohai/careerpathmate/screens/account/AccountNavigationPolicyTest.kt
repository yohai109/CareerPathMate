package com.yohai.careerpathmate.screens.account

import com.yohai.careerpathmate.local.workspace.Workspace
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountNavigationPolicyTest {

    @Test
    fun sameUserRestoredWorkspaceKeepsItsBackStack() {
        val account = Workspace.account("user-a").id

        assertFalse(AccountNavigationPolicy.requiresReset(account, account))
    }

    @Test
    fun signedOutOrExpiredRestoreDropsThePreviousAccountStack() {
        assertTrue(
            AccountNavigationPolicy.requiresReset(
                Workspace.account("user-a").id,
                Workspace.GUEST_ID
            )
        )
    }

    @Test
    fun accountSwitchDropsThePreviousAccountStack() {
        assertTrue(
            AccountNavigationPolicy.requiresReset(
                Workspace.account("user-a").id,
                Workspace.account("user-b").id
            )
        )
    }

    @Test
    fun freshLaunchHasNoRestoredStackToReset() {
        assertFalse(AccountNavigationPolicy.requiresReset(null, Workspace.GUEST_ID))
    }
}
