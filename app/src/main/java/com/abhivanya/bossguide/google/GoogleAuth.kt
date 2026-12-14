package com.abhivanya.bossguide.google

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import com.abhivanya.bossguide.net.str
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.common.api.ApiException as GoogleApiException
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One Google authorization for the whole app: it opens the jobs sheet and sends mail from Gmail.
 * Google Play services manages access tokens for the Android OAuth client; no client secret or
 * refresh token is embedded in the app.
 */
class GoogleAuth(context: Context, private val store: Store, private val secrets: SecretStore) {
    private val appContext = context.applicationContext
    private val authorizationClient by lazy { Identity.getAuthorizationClient(appContext) }
    private var cachedToken: String? = null
    private var cachedUntil = 0L
    private val refreshLock = Mutex()
    private val signInLock = Mutex()

    private val _account = MutableStateFlow<String?>(null)
    /** The signed-in Gmail address, or null. */
    val account: StateFlow<String?> = _account.asStateFlow()

    private val _reconnect = MutableStateFlow<String?>(null)
    /** Set when Google ended the sign-in (Testing apps: after 7 days). The UI shows Reconnect. */
    val reconnect: StateFlow<String?> = _reconnect.asStateFlow()

    suspend fun load() {
        val savedEmail = store.kv(Store.KEY_GOOGLE_EMAIL)
        val nativeAuthorization = store.kv(KEY_NATIVE_AUTHORIZED) == "true"
        val legacyRefresh = secrets.has(SecretStore.GOOGLE_REFRESH)
        if (nativeAuthorization) {
            _account.value = savedEmail
            _reconnect.value = store.kv(Store.KEY_RECONNECT)
        } else if (legacyRefresh && !savedEmail.isNullOrBlank()) {
            _account.value = savedEmail
            store.putKv(Store.KEY_RECONNECT, MIGRATION_RECONNECT_MESSAGE)
            _reconnect.value = MIGRATION_RECONNECT_MESSAGE
        } else {
            _account.value = null
            _reconnect.value = null
        }
    }

    /** Starts native authorization. A result with a resolution must be launched by the UI. */
    suspend fun beginSignIn(): AuthorizationResult = signInLock.withLock {
        authorizationClient.authorize(authorizationRequest(selectAccount = true)).awaitResult()
    }

    suspend fun completeSignIn(intent: Intent?): String {
        val data = intent ?: throw ApiException("GOOGLE_AUTH_FAILED", "Google authorization did not return a result. Try again.")
        return saveAuthorization(authorizationClient.getAuthorizationResultFromIntent(data))
    }

    suspend fun completeSignIn(result: AuthorizationResult): String = saveAuthorization(result)

    private suspend fun saveAuthorization(result: AuthorizationResult): String {
        if (result.hasResolution()) {
            throw ApiException("GOOGLE_AUTH_FAILED", "Google authorization still needs your approval. Try signing in again.")
        }
        val access = result.accessToken
            ?: throw ApiException("GOOGLE_NO_ACCESS", "Google returned no access token.")
        val email = Http.getJson("https://www.googleapis.com/oauth2/v3/userinfo", access, "GOOGLE").str("email")
            ?: throw ApiException("GOOGLE_NO_EMAIL", "Google did not return the account email.")

        secrets.put(SecretStore.GOOGLE_REFRESH, null)
        store.putKv(KEY_NATIVE_AUTHORIZED, "true")
        store.putKv(Store.KEY_GOOGLE_EMAIL, email)
        store.putKv(Store.KEY_RECONNECT, null)
        cachedToken = access
        cachedUntil = System.currentTimeMillis() + ACCESS_TOKEN_CACHE_MS
        _account.value = email
        _reconnect.value = null
        val granted = result.grantedScopes.toSet()
        missingScopes = SCOPES.filterNot(granted::contains)
        return email
    }

    /** Scopes the person unticked on the consent page (Gmail send or Sheets). */
    var missingScopes: List<String> = emptyList()
        private set

    /** A fresh access token, refreshing with the stored refresh token when needed. */
    suspend fun accessToken(forceRefresh: Boolean = false): String {
        if (!forceRefresh) cachedToken?.takeIf { cachedUntil > System.currentTimeMillis() + 60_000 }?.let { return it }
        return refreshLock.withLock {
            if (!forceRefresh) cachedToken?.takeIf { cachedUntil > System.currentTimeMillis() + 60_000 }?.let { return@withLock it }
            if (_account.value == null) {
                throw ApiException("GOOGLE_NOT_CONNECTED", "Sign in with Google first (Settings → Google account).")
            }
            if (forceRefresh) {
                cachedToken?.let { token ->
                    authorizationClient.clearToken(ClearTokenRequest.builder().setToken(token).build()).awaitResult()
                }
                cachedToken = null
            }
            val result = try {
                authorizationClient.authorize(authorizationRequest()).awaitResult()
            } catch (e: GoogleApiException) {
                if (e.statusCode == CommonStatusCodes.SIGN_IN_REQUIRED) {
                    markReconnect()
                    throw ApiException("GOOGLE_RECONNECT", RECONNECT_MESSAGE, retryable = true)
                }
                throw e
            }
            if (result.hasResolution()) {
                markReconnect()
                throw ApiException("GOOGLE_RECONNECT", RECONNECT_MESSAGE, retryable = true)
            }
            val token = result.accessToken
                ?: throw ApiException("GOOGLE_TOKEN_FAILED", "Google returned no access token.")
            cachedToken = token
            cachedUntil = System.currentTimeMillis() + ACCESS_TOKEN_CACHE_MS
            if (_reconnect.value != null) {
                store.putKv(Store.KEY_RECONNECT, null)
                _reconnect.value = null
            }
            token
        }
    }

    suspend fun disconnect() {
        var revokeFailure: Exception? = null
        val email = store.kv(Store.KEY_GOOGLE_EMAIL)
        if (!email.isNullOrBlank()) {
            try {
                authorizationClient.revokeAccess(
                    RevokeAccessRequest.builder()
                        .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                        .setScopes(requestedScopes())
                        .build(),
                ).awaitResult()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                revokeFailure = e
            }
        }
        secrets.put(SecretStore.GOOGLE_REFRESH, null)
        store.putKv(Store.KEY_GOOGLE_EMAIL, null)
        store.putKv(Store.KEY_RECONNECT, null)
        store.putKv(KEY_NATIVE_AUTHORIZED, null)
        cachedToken = null
        _account.value = null
        _reconnect.value = null
        revokeFailure?.let {
            throw ApiException("GOOGLE_REVOKE_FAILED", "Signed out on this phone, but Google access could not be revoked: ${it.message ?: "try again in Google account settings"}.")
        }
    }

    private suspend fun markReconnect() {
        store.putKv(Store.KEY_RECONNECT, RECONNECT_MESSAGE)
        _reconnect.value = RECONNECT_MESSAGE
    }

    private fun authorizationRequest(selectAccount: Boolean = false): AuthorizationRequest {
        val builder = AuthorizationRequest.builder().setRequestedScopes(requestedScopes())
        if (selectAccount) builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        return builder.build()
    }

    private fun requestedScopes() = SCOPES.map(::Scope)

    companion object {
        private const val KEY_NATIVE_AUTHORIZED = "google_native_authorized"
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"
        private const val ACCESS_TOKEN_CACHE_MS = 50 * 60_000L

        const val RECONNECT_MESSAGE = "Google needs you to reconnect. Open Settings → Google account and sign in again."
        private const val MIGRATION_RECONNECT_MESSAGE =
            "Google sign-in needs to be renewed for this version. Tap Reconnect to continue."

        const val SCOPE_SHEETS = "https://www.googleapis.com/auth/spreadsheets"
        const val SCOPE_GMAIL_SEND = "https://www.googleapis.com/auth/gmail.send"

        /** Read and write the sheet, send mail (it cannot read mail), and know the address. */
        val SCOPES = listOf(
            SCOPE_SHEETS,
            SCOPE_GMAIL_SEND,
            "https://www.googleapis.com/auth/userinfo.email",
            "openid",
        )
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (!continuation.isActive) return@addOnCompleteListener
        if (task.isSuccessful) {
            continuation.resume(task.result)
        } else {
            continuation.resumeWithException(task.exception ?: IllegalStateException("Google authorization failed."))
        }
    }
}
