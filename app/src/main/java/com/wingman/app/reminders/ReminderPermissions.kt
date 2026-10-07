package com.wingman.app.reminders

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Whether reminders can actually reach the user, and the settings screens that fix it when they can't. */
@Singleton
class ReminderPermissions @Inject constructor(@ApplicationContext private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** False if POST_NOTIFICATIONS is denied (Android 13+) or the app's notifications are turned off. */
    fun notificationsEnabled(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Always true with USE_EXACT_ALARM (Android 13+); on 12 it depends on SCHEDULE_EXACT_ALARM. */
    fun exactAlarmsAllowed(): Boolean =
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    fun hasPostPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * What the "Turn on" button should do: false shows the system prompt; true opens the app's notification
     * settings, because the permission is granted but notifications are off, or the user has said no and
     * the system won't ask again.
     */
    fun shouldOpenSettingsInstead(activity: Activity): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasPostPermission()) return true
        val askedBefore = prefs.getBoolean(KEY_ASKED, false)
        return askedBefore && !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun markAskedForNotifications() = prefs.edit { putBoolean(KEY_ASKED, true) }

    fun notificationSettingsIntent(): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    fun exactAlarmSettingsIntent(): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))

    private companion object {
        const val PREFS = "reminders"
        const val KEY_ASKED = "askedForNotifications"
    }
}
