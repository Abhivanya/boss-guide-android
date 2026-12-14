package com.abhivanya.bossguide.google

import android.net.Uri
import android.util.Base64
import com.abhivanya.bossguide.BuildConfig
import com.abhivanya.bossguide.data.SecretStore
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.net.ApiException
import com.abhivanya.bossguide.net.Http
import com.abhivanya.bossguide.net.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * One Google sign-in for the whole app: it opens the jobs sheet AND sends mail from Gmail.
 *
 * Uses the same OAuth client as AutoVid. During sign-in the phone listens on the registered
 * redirect (http://localhost:4000/…) itself ([LoopbackServer]), so nothing new is registered in
 * Google Cloud. PKCE is added on top of the client secret. The refresh token is kept encrypted.
 */
class GoogleAuth(private val store: Store, private val secrets: SecretStore) {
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

    val isConfigured: Boolean
        get() = BuildConfig.GOOGLE_CLIENT_ID.isNotBlank() && BuildConfig.GOOGLE_CLIENT_SECRET.isNotBlank()

    suspend fun load() {
        _account.value = store.kv(Store.KEY_GOOGLE_EMAIL)?.takeIf { secrets.has(SecretStore.GOOGLE_REFRESH) }
        _reconnect.value = store.kv(Store.KEY_RECONNECT)
    }

    /** Runs the whole sign-in: listens on the redirect, opens the consent page, stores the tokens. */
    suspend fun connect(loginHint: String?, openBrowser: (Uri) -> Unit): String = signInLock.withLock {
        if (!isConfigured) {
            throw ApiException(
                "GOOGLE_NOT_CONFIGURED",
                "This build has no Google client. Add GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET (the same ones AutoVid uses) to local.properties and rebuild.",
            )
        }
        val redirect = Uri.parse(BuildConfig.GOOGLE_REDIRECT_URI)
        val verifier = randomToken(48)
        val state = randomToken(16)
        val url = Uri.parse(AUTH_URL).buildUpon()
            .appendQueryParameter("client_id", BuildConfig.GOOGLE_CLIENT_ID)
            .appendQueryParameter("redirect_uri", redirect.toString())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent select_account")
            .appendQueryParameter("include_granted_scopes", "true")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge", challenge(verifier))
            .appendQueryParameter("code_challenge_method", "S256")
            .apply { if (!loginHint.isNullOrBlank()) appendQueryParameter("login_hint", loginHint) }
            .build()

        val reply = LoopbackServer.http(redirect).use { server ->
            openBrowser(url)
            server.await(SIGN_IN_TIMEOUT_MS)
        } ?: throw ApiException("GOOGLE_CANCELLED", "Google sign-in timed out. Try again.")

        reply["error"]?.let { throw ApiException("GOOGLE_AUTH_FAILED", "Google sign-in failed: $it") }
        if (reply["state"] != state) throw ApiException("GOOGLE_AUTH_FAILED", "The Google reply didn't match. Try again.")
        val code = reply["code"] ?: throw ApiException("GOOGLE_CANCELLED", "Google sign-in was cancelled.")
        val granted = reply["scope"].orEmpty()

        val tokens = Http.postForm(
            TOKEN_URL,
            mapOf(
                "code" to code,
                "client_id" to BuildConfig.GOOGLE_CLIENT_ID,
                "client_secret" to BuildConfig.GOOGLE_CLIENT_SECRET,
                "redirect_uri" to redirect.toString(),
                "grant_type" to "authorization_code",
                "code_verifier" to verifier,
            ),
            provider = "GOOGLE",
        )
        val refresh = tokens.str("refresh_token")
            ?: throw ApiException("GOOGLE_NO_REFRESH", "Google did not return a refresh token. Remove Boss Guide's access at myaccount.google.com/permissions and sign in again.")
        val access = tokens.str("access_token") ?: throw ApiException("GOOGLE_NO_ACCESS", "Google did not return an access token.")
        val expiresIn = tokens.str("expires_in")?.toLongOrNull() ?: 3600

        secrets.put(SecretStore.GOOGLE_REFRESH, refresh)
        cachedToken = access
        cachedUntil = System.currentTimeMillis() + expiresIn * 1000

        val email = Http.getJson("https://www.googleapis.com/oauth2/v3/userinfo", access, "GOOGLE").str("email") ?: "Google account"
        store.putKv(Store.KEY_GOOGLE_EMAIL, email)
        store.putKv(Store.KEY_RECONNECT, null)
        _account.value = email
        _reconnect.value = null
        val scopes = (tokens.str("scope") ?: granted)
        missingScopes = SCOPES.filter { it.contains("auth/") && !scopes.contains(it) }
        email
    }

    /** Scopes the person unticked on the consent page (Gmail send or Sheets). */
    var missingScopes: List<String> = emptyList()
        private set

    /** A fresh access token, refreshing with the stored refresh token when needed. */
    suspend fun accessToken(forceRefresh: Boolean = false): String {
        if (!forceRefresh) cachedToken?.takeIf { cachedUntil > System.currentTimeMillis() + 60_000 }?.let { return it }
        return refreshLock.withLock {
            if (!forceRefresh) cachedToken?.takeIf { cachedUntil > System.currentTimeMillis() + 60_000 }?.let { return@withLock it }
            val refresh = secrets.get(SecretStore.GOOGLE_REFRESH)
                ?: throw ApiException("GOOGLE_NOT_CONNECTED", "Sign in with Google first (Settings → Google account).")
            val json = try {
                Http.postForm(
                    TOKEN_URL,
                    mapOf(
                        "client_id" to BuildConfig.GOOGLE_CLIENT_ID,
                        "client_secret" to BuildConfig.GOOGLE_CLIENT_SECRET,
                        "grant_type" to "refresh_token",
                        "refresh_token" to refresh,
                    ),
                    provider = "GOOGLE",
                )
            } catch (e: ApiException) {
                if (e.httpStatus == 400 || e.httpStatus == 401) {
                    store.putKv(Store.KEY_RECONNECT, RECONNECT_MESSAGE)
                    _reconnect.value = RECONNECT_MESSAGE
                    throw ApiException("GOOGLE_RECONNECT", RECONNECT_MESSAGE, e.httpStatus)
                }
                throw e
            }
            val token = json.str("access_token") ?: throw ApiException("GOOGLE_TOKEN_FAILED", "Google returned no access token.")
            cachedToken = token
            cachedUntil = System.currentTimeMillis() + (json.str("expires_in")?.toLongOrNull() ?: 3600) * 1000
            if (_reconnect.value != null) {
                store.putKv(Store.KEY_RECONNECT, null)
                _reconnect.value = null
            }
            token
        }
    }

    suspend fun disconnect() {
        secrets.get(SecretStore.GOOGLE_REFRESH)?.let { token ->
            runCatching { Http.postForm("https://oauth2.googleapis.com/revoke", mapOf("token" to token), provider = "GOOGLE") }
        }
        secrets.put(SecretStore.GOOGLE_REFRESH, null)
        store.putKv(Store.KEY_GOOGLE_EMAIL, null)
        store.putKv(Store.KEY_RECONNECT, null)
        cachedToken = null
        _account.value = null
        _reconnect.value = null
    }

    private fun randomToken(bytes: Int): String =
        Base64.encodeToString(ByteArray(bytes).also(SecureRandom()::nextBytes), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun challenge(verifier: String): String =
        Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )

    companion object {
        private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val SIGN_IN_TIMEOUT_MS = 5 * 60_000L

        const val RECONNECT_MESSAGE =
            "Google ended the sign-in. While the Google Cloud app is in Testing, Google ends sign-ins after 7 days. " +
                "Tap Reconnect to continue."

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
