package com.yohai.careerpathmate.local.workspace

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Identifies one isolated set of local tracker records.
 *
 * Guest data and every signed-in account live in the same Room database but never share a
 * [id]. The account part of the identifier is deliberately namespaced so a raw Supabase user
 * id can never collide with the guest workspace.
 */
data class Workspace(
    val id: String,
    val type: Type
) {
    val isGuest: Boolean
        get() = type == Type.Guest

    /** The verified account id for an account workspace; null for guest. */
    val accountId: String?
        get() = if (type == Type.Account) id.removePrefix(ACCOUNT_PREFIX) else null

    enum class Type {
        Guest,
        Account
    }

    companion object {
        const val GUEST_ID = "guest"

        val Guest = Workspace(GUEST_ID, Type.Guest)

        fun account(accountId: String): Workspace {
            require(accountId.isNotBlank()) { "An account id is required to open an account workspace" }
            return Workspace("$ACCOUNT_PREFIX$accountId", Type.Account)
        }

        private const val ACCOUNT_PREFIX = "account:"
    }
}

/**
 * A snapshot of the active workspace and the switch counter it belongs to.
 *
 * Repositories capture a token before doing asynchronous work and verify it is still active
 * before applying a write. A response produced for one workspace can therefore never be
 * written into a workspace that became active in the meantime.
 */
data class WorkspaceToken(
    val workspace: Workspace,
    val generation: Long
)

class StaleWorkspaceException :
    IllegalStateException("The workspace changed before the operation completed")

/**
 * Owns the single active workspace for this process.
 *
 * The active workspace starts as guest and is only changed by the account layer after a
 * verified sign-in, sign-out or user switch. In particular, the manager never restores an
 * account workspace from disk without an authenticated session.
 */
@Singleton
class WorkspaceManager @Inject constructor() {
    private val lock = Any()
    private var generation = 0L
    private val _active = MutableStateFlow(WorkspaceToken(Workspace.Guest, generation))

    val active: StateFlow<WorkspaceToken> = _active

    fun current(): WorkspaceToken = _active.value

    fun openAccount(accountId: String): WorkspaceToken = switchTo(Workspace.account(accountId))

    fun signOut(): WorkspaceToken = switchTo(Workspace.Guest)

    fun switchTo(workspace: Workspace): WorkspaceToken = synchronized(lock) {
        val current = _active.value
        if (current.workspace == workspace) return current

        generation += 1
        WorkspaceToken(workspace, generation).also { _active.value = it }
    }

    fun isActive(token: WorkspaceToken): Boolean = _active.value == token

    fun requireActive(token: WorkspaceToken) {
        if (!isActive(token)) throw StaleWorkspaceException()
    }
}
