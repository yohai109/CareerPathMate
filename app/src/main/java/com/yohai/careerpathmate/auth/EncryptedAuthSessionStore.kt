package com.yohai.careerpathmate.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * App-private Auth storage.
 *
 * Tokens and PKCE verifiers are encrypted with an AES-GCM key held by Android Keystore. The
 * containing preferences file is excluded from backup and device transfer, so a session or
 * pending flow can never follow a user to another device or account.
 */
class EncryptedAuthSessionStore(context: Context) : AuthSessionStore {

    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    override fun loadSession(): StoredSession? = read(KEY_SESSION)?.let(::parseSession)

    override fun saveSession(session: StoredSession) {
        write(KEY_SESSION, sessionJson(session).toString())
    }

    override fun clearSession() {
        remove(KEY_SESSION)
    }

    override fun loadRecoverySession(): StoredRecoverySession? =
        read(KEY_RECOVERY_SESSION)?.let { raw ->
            runCatching {
                val json = JSONObject(raw)
                val session = parseSession(json.getJSONObject("session").toString())
                    ?: return@runCatching null
                StoredRecoverySession(
                    session = session,
                    createdAtMillis = json.optLong("createdAtMillis")
                )
            }.getOrNull()
        }

    override fun saveRecoverySession(recovery: StoredRecoverySession) {
        val json = JSONObject()
            .put("session", sessionJson(recovery.session))
            .put("createdAtMillis", recovery.createdAtMillis)
        write(KEY_RECOVERY_SESSION, json.toString())
    }

    override fun clearRecoverySession() {
        remove(KEY_RECOVERY_SESSION)
    }

    override fun loadPendingFlow(): PendingAuthFlowState? =
        read(KEY_PENDING_FLOW)?.let { raw ->
            runCatching {
                val json = JSONObject(raw)
                PendingAuthFlowState(
                    verifier = json.getString("verifier"),
                    state = json.optString("state").takeIf { it.isNotBlank() },
                    purpose = PendingAuthFlow.valueOf(json.getString("purpose")),
                    email = json.optString("email").takeIf { it.isNotBlank() },
                    createdAtMillis = json.optLong("createdAtMillis")
                )
            }.getOrNull()
        }

    override fun savePendingFlow(flow: PendingAuthFlowState) {
        val json = JSONObject()
            .put("verifier", flow.verifier)
            .put("state", flow.state ?: "")
            .put("purpose", flow.purpose.name)
            .put("email", flow.email ?: "")
            .put("createdAtMillis", flow.createdAtMillis)
        write(KEY_PENDING_FLOW, json.toString())
    }

    override fun clearPendingFlow() {
        remove(KEY_PENDING_FLOW)
    }

    private fun sessionJson(session: StoredSession): JSONObject = JSONObject()
        .put("accessToken", session.accessToken)
        .put("refreshToken", session.refreshToken)
        .put("userId", session.userId)
        .put("email", session.email ?: "")
        .put("emailVerified", session.emailVerified)
        .put("providers", JSONArray(session.providers.toList()))
        .put("displayName", session.displayName)

    private fun parseSession(raw: String): StoredSession? = runCatching {
        val json = JSONObject(raw)
        val providers = mutableSetOf<String>()
        val array = json.optJSONArray("providers")
        if (array != null) {
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotBlank() }?.let(providers::add)
            }
        }
        StoredSession(
            accessToken = json.getString("accessToken"),
            refreshToken = json.getString("refreshToken"),
            userId = json.getString("userId"),
            email = json.optString("email").takeIf { it.isNotBlank() },
            emailVerified = json.optBoolean("emailVerified"),
            providers = providers,
            displayName = json.optString("displayName")
        )
    }.getOrNull()

    private fun read(key: String): String? = synchronized(lock) {
        val stored = preferences.getString(key, null) ?: return null
        runCatching { decrypt(stored) }.getOrElse {
            // Corrupt or undecryptable values are discarded rather than retried forever.
            preferences.edit { remove(key) }
            null
        }
    }

    private fun write(key: String, value: String) = synchronized(lock) {
        val encrypted = runCatching { encrypt(value) }.getOrNull() ?: return
        preferences.edit { putString(key, encrypted) }
    }

    private fun remove(key: String) = synchronized(lock) {
        preferences.edit { remove(key) }
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + encrypted
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > IV_BYTES)
        val iv = payload.copyOfRange(0, IV_BYTES)
        val encrypted = payload.copyOfRange(IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFERENCES_NAME = "auth_secure"
        const val KEY_SESSION = "session"
        const val KEY_RECOVERY_SESSION = "recovery_session"
        const val KEY_PENDING_FLOW = "pending_flow"
        const val KEY_ALIAS = "careerpathmate_auth"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
