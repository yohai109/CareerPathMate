package com.yohai.careerpathmate.screens.account

/**
 * Decides whether a restored navigation stack belongs to a workspace that is no longer active.
 *
 * An activity recreation must not replay account-specific screens from the previous user after
 * sign-out, session expiry, or an account switch. Keeping this pure makes the stale-navigation
 * rule testable without an Android lifecycle.
 */
object AccountNavigationPolicy {
    fun requiresReset(
        restoredWorkspaceId: String?,
        activeWorkspaceId: String
    ): Boolean = restoredWorkspaceId != null && restoredWorkspaceId != activeWorkspaceId
}
