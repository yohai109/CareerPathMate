package com.yohai.careerpathmate.auth

interface AuthSessionStore {
    fun loadSession(): StoredSession?
    fun saveSession(session: StoredSession)
    fun clearSession()

    fun loadRecoverySession(): StoredRecoverySession?
    fun saveRecoverySession(recovery: StoredRecoverySession)
    fun clearRecoverySession()

    fun loadPendingFlow(): PendingAuthFlowState?
    fun savePendingFlow(flow: PendingAuthFlowState)
    fun clearPendingFlow()
}
