package com.wingman.app.share

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.wingman.app.MainActivity
import java.util.concurrent.atomic.AtomicReference

/**
 * The share sheet's "Wingman" target: a trampoline with no UI. It reads only the shared *text*
 * (`EXTRA_TEXT`, `EXTRA_SUBJECT`), cleans it ([sharedMessage]), hands it to MainActivity, and finishes.
 *
 * Intent redirection guard: nothing from the incoming intent is forwarded. No extras, no URIs, no nested
 * intents (`EXTRA_INTENT`, `EXTRA_STREAM` are never read); MainActivity is started with a fresh explicit intent
 * that carries no text at all. The message itself waits in [ShareInbox] (in this process), so another app firing
 * [ShareIntents.ACTION_SHARED_TEXT] at the exported MainActivity directly gets nothing.
 */
class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recreated (e.g. after a config change mid-launch): the share was already handled.
        if (savedInstanceState == null) forward(intent)
        finish()
    }

    private fun forward(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND || incoming.type?.startsWith("text/") != true) return
        // A styled CharSequence is fine; anything that isn't text is ignored (a bad Parcelable throws here).
        val shared = runCatching {
            sharedMessage(incoming.getCharSequenceExtra(Intent.EXTRA_TEXT), incoming.getCharSequenceExtra(Intent.EXTRA_SUBJECT))
        }.onFailure { Log.w(TAG, "Couldn't read the shared text", it) }.getOrNull() ?: return
        ShareInbox.put(shared)
        Log.i(TAG, "Shared text (${shared.message.length} chars) → Chat")
        startActivity(ShareIntents.openChat(this))
    }

    private companion object {
        const val TAG = "WingmanShare"
    }
}

/** Holds the last shared message for MainActivity to take, once. In-process only, so it can't be injected. */
object ShareInbox {
    private val pending = AtomicReference<SharedMessage?>(null)

    fun put(message: SharedMessage) = pending.set(message)

    /** The message waiting, which is then gone; null if there isn't one. */
    fun take(): SharedMessage? = pending.getAndSet(null)
}

object ShareIntents {
    const val ACTION_SHARED_TEXT = "com.wingman.app.action.SHARED_TEXT"

    /** Opens MainActivity to pick up [ShareInbox]. Carries no text and no extras. */
    fun openChat(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_SHARED_TEXT)
            .setData(Uri.parse("wingman://shared-text"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /**
     * For MainActivity's `handleIntent`: the shared message when [intent] is [openChat]'s, else null. Ignored when
     * replayed from Recents (FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY), and only ever returns what [ShareActivity] put in
     * the inbox, never text from the intent.
     */
    fun takeSharedMessage(intent: Intent?): SharedMessage? {
        if (intent?.action != ACTION_SHARED_TEXT) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return ShareInbox.take()
    }
}
