package com.wingman.app.ui.settings

import android.content.Intent
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.ViewModel
import com.wingman.app.sync.gmail.GmailState
import com.wingman.app.sync.gmail.GmailSyncController
import com.wingman.app.ui.AppScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Settings → Gmail (v4's [GmailSyncController]). Signing in and out run in the app scope, so a rotation while
 * Google's consent screen is up doesn't lose the result.
 */
@HiltViewModel
class GmailViewModel @Inject constructor(
    private val controller: GmailSyncController,
    private val appScope: AppScope,
) : ViewModel() {

    val state: StateFlow<GmailState> = controller.state

    /** [launch] gets Google's account/consent screen when one is needed (null: done without one, or failed). */
    fun signIn(launch: (IntentSenderRequest) -> Unit) {
        appScope.launch { controller.signIn()?.let(launch) }
    }

    fun onAuthResult(data: Intent?) {
        appScope.launch { controller.onAuthResult(data) }
    }

    fun syncNow() = controller.syncNow()

    fun setEnabled(on: Boolean) = controller.setEnabled(on)

    fun signOut() {
        appScope.launch { controller.signOut() }
    }
}
