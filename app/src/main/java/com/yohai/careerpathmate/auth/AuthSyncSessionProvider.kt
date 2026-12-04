package com.yohai.careerpathmate.auth

import com.yohai.careerpathmate.local.workspace.WorkspaceManager
import com.yohai.careerpathmate.sync.SyncAuthExpiredException
import com.yohai.careerpathmate.sync.SyncSession
import com.yohai.careerpathmate.sync.SyncSessionProvider
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges the verified Auth session to the durable sync engine.
 *
 * The active account workspace must match the stored, verified user before the access token
 * is exposed. This prevents a run for one workspace from ever using another account's token.
 * The encrypted store is also the fallback while [AuthRepository] is restoring a session, so
 * a sync triggered immediately after [WorkspaceManager.openAccount] cannot race the state
 * publication and lose a run.
 */
@Singleton
class AuthSyncSessionProvider @Inject constructor(
    private val repository: AuthRepository,
    private val store: AuthSessionStore,
    private val workspaceManager: WorkspaceManager
) : SyncSessionProvider {

    override suspend fun session(): SyncSession {
        val session = repository.currentSession()
            ?: store.loadSession()?.toAuthSession()
            ?: throw SyncAuthExpiredException("No verified account session")
        if (!session.user.emailVerified || session.accessToken.isBlank()) {
            throw SyncAuthExpiredException("The account session is not verified")
        }

        val active = workspaceManager.current().workspace
        if (active.accountId != session.user.id) {
            throw SyncAuthExpiredException("The active workspace does not match the session")
        }

        return SyncSession(
            accountId = session.user.id,
            accessToken = session.accessToken
        )
    }
}
