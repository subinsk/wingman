package com.wingman.app.sync.gmail

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.wingman.app.MainActivity
import com.wingman.app.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one Gmail notification: "Gmail needs you to sign in again", posted when a background sync finds the consent
 * expired (weekly while the Cloud project is in Testing mode). Low importance: no sound, no heads-up. A tap opens
 * the app with [ACTION_OPEN_GMAIL_SETTINGS] (MainActivity can route it to Settings → Gmail).
 */
@Singleton
class GmailNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    @SuppressLint("MissingPermission") // Checked first.
    fun showReconsent() {
        if (!manager.areNotificationsEnabled() || !hasPostPermission()) return
        ensureChannel()
        val open = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_GMAIL_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.violet))
            .setContentTitle("Gmail needs you to sign in again")
            .setContentText("Google asks every so often. Tap and I'll pick up where I left off.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Google asks every so often. Tap and I'll pick up where I left off."),
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, REQUEST_CODE, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()
        manager.notify(TAG, ID, notification)
    }

    fun cancelReconsent() = manager.cancel(TAG, ID)

    private fun ensureChannel() {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        if (system.getNotificationChannel(CHANNEL) != null) return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, "Gmail sync", NotificationManager.IMPORTANCE_LOW).apply {
                description = "When Gmail needs you to sign in again"
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun hasPostPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        /** MainActivity intent action: open Settings at the Gmail section (wired by the UI integrator). */
        const val ACTION_OPEN_GMAIL_SETTINGS = "com.wingman.app.action.OPEN_GMAIL_SETTINGS"
        const val CHANNEL = "gmail"
        private const val TAG = "gmail"
        private const val ID = 1
        private const val REQUEST_CODE = 4_301
    }
}
