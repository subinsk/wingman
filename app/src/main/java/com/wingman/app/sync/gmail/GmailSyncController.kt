package com.wingman.app.sync.gmail

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.result.IntentSenderRequest
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** What Settings shows for Gmail. */
sealed interface GmailState {
    /** Gmail can't work on this install: no Play services, or the Cloud project doesn't know this build. */
    data class NotConfigured(val reason: String) : GmailState

    data object SignedOut : GmailState

    /** The account picker / consent screen is up, or the first token and profile are being fetched. */
    data object SigningIn : GmailState

    data class SignedIn(
        val email: String,
        /** The "Gmail sync" switch. */
        val enabled: Boolean,
        /** The start of the last successful sync (UTC millis), null if none yet. */
        val lastSync: Long?,
        val lastResult: SyncSummary?,
        /** A sync is running right now. */
        val syncing: Boolean,
    ) : GmailState

    /** Consent expired or was revoked (weekly in Testing mode): sync is paused until [GmailSyncController.signIn]. */
    data class NeedsReconsent(val email: String) : GmailState

    /** Signing in failed for a reason worth showing ("Couldn't reach Google"); signing in again is the way out. */
    data class Error(val message: String) : GmailState
}

/**
 * The UI's handle on Gmail sync. Sign-in from Settings:
 * ```
 * val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
 *     scope.launch { gmail.onAuthResult(result.data) }
 * }
 * Button(onClick = { scope.launch { gmail.signIn()?.let(launcher::launch) } }) { Text("Connect Gmail") }
 * ```
 * Everything else is one call: [syncNow], [setEnabled], [signOut]. [state] is the single source for the section.
 */
@Singleton
class GmailSyncController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: GmailPrefs,
    private val auth: GmailAuth,
    private val notifier: GmailNotifier,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** In-flight sign-in and its error; null when nothing is going on. */
    private val transient = MutableStateFlow<GmailState?>(null)
    private val signInLock = Mutex()

    // WorkManager is looked up when the flow starts (on Default), not here: the first call opens its database.
    private val syncing = flow {
        emitAll(
            WorkManager.getInstance(context).getWorkInfosFlow(
                WorkQuery.fromUniqueWorkNames(GmailSyncWorker.NAME_PERIODIC, GmailSyncWorker.NAME_NOW),
            ),
        )
    }
        .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } }
        .distinctUntilChanged()
        .onStart { emit(false) }
        .catch { emit(false) }

    val state: StateFlow<GmailState> = combine(prefs.snapshot, transient, syncing) { snapshot, pending, running ->
        stateOf(snapshot, pending, running, auth.playServicesAvailable())
    }.stateIn(scope, SharingStarted.Eagerly, stateOf(prefs.current, null, false, playServices = true))

    /**
     * Starts sign-in (or re-consent). Returns the request for the UI to launch with `StartIntentSenderForResult`,
     * then hand its data to [onAuthResult]; or null when no screen is needed (already granted: signed in now) or it
     * failed ([state] says why).
     */
    suspend fun signIn(): IntentSenderRequest? = signInLock.withLock {
        transient.value = GmailState.SigningIn
        // Re-consent asks for the same account; a first sign-in lets the user pick.
        val account = prefs.current.email
        when (val outcome = auth.authorize(account)) {
            is AuthOutcome.NeedsUser -> IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
            is AuthOutcome.Granted -> {
                finishSignIn(outcome.accessToken)
                null
            }
            is AuthOutcome.Failed -> {
                fail(outcome.failure)
                null
            }
        }
    }

    /** The consent screen's result ([data] from the ActivityResult; null when the user backed out). */
    suspend fun onAuthResult(data: Intent?): Unit = signInLock.withLock {
        when (val outcome = auth.resultFromIntent(data)) {
            is AuthOutcome.Granted -> finishSignIn(outcome.accessToken)
            is AuthOutcome.NeedsUser -> fail(AuthFailure.OTHER)
            is AuthOutcome.Failed -> fail(outcome.failure)
        }
    }

    /** A sync now (Settings → "Sync now"). Ignored unless signed in, switched on and consent is current. */
    fun syncNow() {
        val s = prefs.current
        if (s.email == null || !s.enabled || s.needsReconsent) return
        GmailSyncWorker.runNow(context)
    }

    /** The "Gmail sync" switch. Off cancels the daily run (and any run in progress); on schedules it and syncs. */
    fun setEnabled(on: Boolean) {
        prefs.setEnabled(on)
        if (on) {
            reconcileSchedule()
            syncNow()
        } else {
            GmailSyncWorker.cancelAll(context)
        }
    }

    /**
     * Sign out: stops sync, revokes Wingman's Gmail access with Google (best effort: offline, it's still forgotten
     * here, and the user can remove it at myaccount.google.com), and forgets the account and sync state.
     * Suggestions already in the inbox stay.
     */
    suspend fun signOut(): Unit = signInLock.withLock {
        GmailSyncWorker.cancelAll(context)
        val email = prefs.current.email
        if (email != null) {
            withContext(Dispatchers.IO) {
                // Clear the cached token too, so nothing in Play services' cache outlives the grant.
                (auth.authorize(email) as? AuthOutcome.Granted)?.let { auth.clearToken(it.accessToken) }
                auth.revoke(email)
            }
        }
        prefs.signedOut()
        notifier.cancelReconsent()
        transient.value = null
        Log.i(TAG, "Signed out of Gmail")
    }

    /** App start: the daily run exists exactly when it should (signed in, on, consent current). */
    fun reconcileSchedule() {
        val s = prefs.current
        if (s.email != null && s.enabled && !s.needsReconsent) {
            GmailSyncWorker.schedulePeriodic(context, ExistingPeriodicWorkPolicy.KEEP)
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(GmailSyncWorker.NAME_PERIODIC)
        }
    }

    private suspend fun finishSignIn(token: String) {
        val email = try {
            withContext(Dispatchers.IO) {
                GmailClient(UrlConnectionTransport(), OneTokenSource(token)).profile().emailAddress
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReconsentNeededException) {
            transient.value = GmailState.Error("Google didn't let me read Gmail. Try connecting again?")
            return
        } catch (e: IOException) {
            Log.w(TAG, "Profile call failed: ${e.javaClass.simpleName}")
            transient.value = GmailState.Error("Couldn't reach Gmail. Check your connection and try again.")
            return
        }
        prefs.signedIn(email)
        notifier.cancelReconsent()
        transient.value = null
        Log.i(TAG, "Gmail connected")
        reconcileSchedule()
        syncNow()
    }

    private fun fail(failure: AuthFailure) {
        Log.i(TAG, "Sign-in ended: $failure")
        when (failure) {
            AuthFailure.CANCELLED -> transient.value = null
            AuthFailure.NOT_CONFIGURED -> {
                prefs.setNotConfigured(true)
                transient.value = null
            }
            else -> transient.value = GmailState.Error(
                when (failure) {
                    AuthFailure.SCOPE_DENIED -> "I need the \"Read your email\" box ticked to look for bills. Try again?"
                    AuthFailure.NETWORK -> "Couldn't reach Google. Check your connection and try again."
                    AuthFailure.PLAY_SERVICES -> "Google Play services isn't available on this phone."
                    else -> "Google sign-in didn't work. Try again?"
                },
            )
        }
    }

    /** A token that was just granted, for the one profile call; a 401 on it means consent didn't stick. */
    private class OneTokenSource(private val token: String) : TokenSource {
        override suspend fun token() = token
        override suspend fun refresh(stale: String): String = throw ReconsentNeededException("Fresh token refused")
    }

    companion object {
        private const val TAG = "GmailSync"

        /**
         * The state for Settings (plain logic, unit tested). An in-flight sign-in or its error wins; then a missing
         * Play services or an unregistered build; then the stored account.
         */
        fun stateOf(snapshot: GmailSnapshot, pending: GmailState?, running: Boolean, playServices: Boolean): GmailState {
            if (pending != null) return pending
            if (!playServices) return GmailState.NotConfigured("Google Play services isn't available on this phone.")
            val email = snapshot.email
            if (email == null) {
                return if (snapshot.notConfigured) {
                    GmailState.NotConfigured(GmailSyncWorker.describe(AuthFailure.NOT_CONFIGURED) + ". See docs/GMAIL_SETUP.md.")
                } else {
                    GmailState.SignedOut
                }
            }
            if (snapshot.needsReconsent) return GmailState.NeedsReconsent(email)
            return GmailState.SignedIn(
                email = email,
                enabled = snapshot.enabled,
                lastSync = snapshot.lastSyncAt.takeIf { it > 0 },
                lastResult = snapshot.lastResult,
                syncing = running,
            )
        }
    }
}
