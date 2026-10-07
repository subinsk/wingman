package com.wingman.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.wingman.app.MainActivity

/** The widget's "+": opens the app on Chat with the input bar focused. */
object WidgetIntents {
    const val ACTION_QUICK_ADD = "com.wingman.app.action.QUICK_ADD"

    fun quickAdd(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_QUICK_ADD)
            .setData(Uri.parse("wingman://quick-add"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Whether [intent] is a "+" tap; not when it's replayed by a relaunch from Recents. */
    fun isQuickAdd(intent: Intent?): Boolean =
        intent?.action == ACTION_QUICK_ADD && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
}
