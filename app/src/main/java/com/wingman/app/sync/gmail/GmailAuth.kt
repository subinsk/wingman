package com.wingman.app.sync.gmail

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Why authorization didn't give a token. */
enum class AuthFailure {
    /** DEVELOPER_ERROR: no Android OAuth client for this package and signing certificate (see docs/GMAIL_SETUP.md). */
    NOT_CONFIGURED,

    /** The user backed out of the account picker or the consent screen. */
    CANCELLED,

    /** The user unticked "Read your email" on the consent screen. */
    SCOPE_DENIED,
    NETWORK,
    PLAY_SERVICES,
    OTHER,
}

/** Maps a Play services status code to an [AuthFailure] (plain Kotlin, unit tested). */
fun authFailureFor(statusCode: Int): AuthFailure = when (statusCode) {
    10 -> AuthFailure.NOT_CONFIGURED // CommonStatusCodes.DEVELOPER_ERROR
    16, 12501 -> AuthFailure.CANCELLED // CommonStatusCodes.CANCELED, GoogleSignInStatusCodes.SIGN_IN_CANCELLED
    7, 15 -> AuthFailure.NETWORK // NETWORK_ERROR, TIMEOUT
    // API_NOT_CONNECTED, DEAD_CLIENT, REMOTE_EXCEPTION, CONNECTION_SUSPENDED_DURING_CALL
    17, 18, 19, 20 -> AuthFailure.PLAY_SERVICES
    else -> AuthFailure.OTHER
}

sealed interface AuthOutcome {
    /** A short-lived access token (about an hour). Held in memory only. */
    data class Granted(val accessToken: String) : AuthOutcome

    /** The user has to pick an account or consent: launch [pendingIntent] from the UI. */
    data class NeedsUser(val pendingIntent: PendingIntent) : AuthOutcome

    data class Failed(val failure: AuthFailure, val statusCode: Int? = null) : AuthOutcome
}

/**
 * Google Identity Services `AuthorizationClient` for the `gmail.readonly` scope (play-services-auth 22). No Google
 * Sign-In, no Credential Manager, no client ID in the app: Google matches the package name and signing
 * certificate against the Android OAuth client in the Cloud project. The first [authorize] needs the user (account
 * picker, consent); after that it returns a token silently, also from a worker. Tokens are never stored.
 */
@Singleton
class GmailAuth @Inject constructor(@ApplicationContext private val context: Context) {

    private val client get() = Identity.getAuthorizationClient(context)

    fun playServicesAvailable(): Boolean =
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    /** [email]: the account to authorize (the signed-in one), or null to let the user pick. */
    suspend fun authorize(email: String?): AuthOutcome {
        if (!playServicesAvailable()) return AuthOutcome.Failed(AuthFailure.PLAY_SERVICES)
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE)))
            .apply { if (email != null) setAccount(Account(email, ACCOUNT_TYPE)) }
            .build()
        return try {
            outcomeOf(client.authorize(request).await())
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Log.w(TAG, "authorize failed: status ${e.statusCode}")
            AuthOutcome.Failed(authFailureFor(e.statusCode), e.statusCode)
        } catch (e: Exception) {
            Log.w(TAG, "authorize failed: ${e.javaClass.simpleName}")
            AuthOutcome.Failed(AuthFailure.OTHER)
        }
    }

    /** The result the consent activity sent back ([data] null or an error: cancelled). */
    fun resultFromIntent(data: Intent?): AuthOutcome {
        if (data == null) return AuthOutcome.Failed(AuthFailure.CANCELLED)
        return try {
            outcomeOf(client.getAuthorizationResultFromIntent(data))
        } catch (e: ApiException) {
            Log.w(TAG, "consent result: status ${e.statusCode}")
            AuthOutcome.Failed(authFailureFor(e.statusCode), e.statusCode)
        } catch (e: Exception) {
            AuthOutcome.Failed(AuthFailure.OTHER)
        }
    }

    private fun outcomeOf(result: AuthorizationResult): AuthOutcome {
        if (result.hasResolution()) {
            val pending = result.pendingIntent ?: return AuthOutcome.Failed(AuthFailure.OTHER)
            return AuthOutcome.NeedsUser(pending)
        }
        val token = result.accessToken ?: return AuthOutcome.Failed(AuthFailure.OTHER)
        // Granular consent: the user can untick the Gmail box and still "Continue".
        if (result.grantedScopes.isNotEmpty() && SCOPE !in result.grantedScopes) {
            return AuthOutcome.Failed(AuthFailure.SCOPE_DENIED)
        }
        return AuthOutcome.Granted(token)
    }

    /** Drops a refused token from Play services' cache, so the next [authorize] mints a new one. */
    suspend fun clearToken(token: String) {
        try {
            client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "clearToken failed: ${e.javaClass.simpleName}")
        }
    }

    /** Sign out: revokes Wingman's Gmail grant for [email] (the user can also do it at myaccount.google.com). */
    suspend fun revoke(email: String): Boolean = try {
        val request = RevokeAccessRequest.builder()
            .setAccount(Account(email, ACCOUNT_TYPE))
            .setScopes(listOf(Scope(SCOPE)))
            .build()
        client.revokeAccess(request).await()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "revokeAccess failed: ${e.javaClass.simpleName}")
        false
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
        private const val ACCOUNT_TYPE = "com.google"
        private const val TAG = "GmailSync"
    }
}

/** A [TokenSource] for one run, from [GmailAuth]: a resolution means the user must sign in again. */
class AuthTokenSource(private val auth: GmailAuth, private val email: String) : TokenSource {
    override suspend fun token(): String = when (val r = auth.authorize(email)) {
        is AuthOutcome.Granted -> r.accessToken
        is AuthOutcome.NeedsUser -> throw ReconsentNeededException("Consent needed")
        is AuthOutcome.Failed -> when (r.failure) {
            AuthFailure.NETWORK -> throw java.io.IOException("Authorization: no connection")
            AuthFailure.SCOPE_DENIED, AuthFailure.CANCELLED -> throw ReconsentNeededException("Gmail access not granted")
            else -> throw AuthUnavailableException(r.failure)
        }
    }

    override suspend fun refresh(stale: String): String {
        auth.clearToken(stale)
        return token()
    }
}

/** Authorization failed for a reason the user can't fix by signing in again right now (not configured, no Play services). */
class AuthUnavailableException(val failure: AuthFailure) : Exception("Authorization unavailable: $failure")

/** Awaits a Play services task without the kotlinx-coroutines-play-services dependency. */
private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        val e = task.exception
        when {
            e != null -> cont.resumeWithException(e)
            task.isCanceled -> cont.cancel()
            else -> cont.resume(task.result)
        }
    }
}
