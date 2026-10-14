package com.wingman.app.suggest

import android.content.Context
import androidx.core.content.edit
import com.wingman.app.domain.suggest.NotificationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's switches for "Wingman noticed" (prefs `suggestions`). Each source also needs its Android permission
 * (notification access, SMS, calendar); the switch lets the user pause a source without revoking it. All on by
 * default: granting the permission is the opt-in.
 */
@Singleton
class SuggestSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _notificationScope = MutableStateFlow(
        prefs.getString(KEY_SCOPE, null)?.let { name -> NotificationScope.entries.firstOrNull { it.name == name } }
            ?: NotificationScope.DEFAULT_APPS,
    )
    val notificationScope: StateFlow<NotificationScope> = _notificationScope.asStateFlow()

    private val _notificationsOn = MutableStateFlow(prefs.getBoolean(KEY_NOTIFICATIONS, true))
    val notificationsOn: StateFlow<Boolean> = _notificationsOn.asStateFlow()

    private val _smsOn = MutableStateFlow(prefs.getBoolean(KEY_SMS, true))
    val smsOn: StateFlow<Boolean> = _smsOn.asStateFlow()

    private val _calendarOn = MutableStateFlow(prefs.getBoolean(KEY_CALENDAR, true))
    val calendarOn: StateFlow<Boolean> = _calendarOn.asStateFlow()

    fun setNotificationScope(scope: NotificationScope) {
        prefs.edit { putString(KEY_SCOPE, scope.name) }
        _notificationScope.value = scope
    }

    fun setNotificationsOn(on: Boolean) {
        prefs.edit { putBoolean(KEY_NOTIFICATIONS, on) }
        _notificationsOn.value = on
    }

    fun setSmsOn(on: Boolean) {
        prefs.edit { putBoolean(KEY_SMS, on) }
        _smsOn.value = on
    }

    fun setCalendarOn(on: Boolean) {
        prefs.edit { putBoolean(KEY_CALENDAR, on) }
        _calendarOn.value = on
    }

    /** When the inbox was last scanned (0 = never: the first scan reads the last 30 days). */
    var lastSmsScanAt: Long
        get() = prefs.getLong(KEY_LAST_SMS_SCAN, 0L)
        set(value) = prefs.edit { putLong(KEY_LAST_SMS_SCAN, value) }

    var lastCalendarScanAt: Long
        get() = prefs.getLong(KEY_LAST_CALENDAR_SCAN, 0L)
        set(value) = prefs.edit { putLong(KEY_LAST_CALENDAR_SCAN, value) }

    companion object {
        private const val PREFS = "suggestions"

        /** The last SMS and calendar scan times, read straight from prefs (for the start-up check, no injection). */
        fun lastScans(context: Context): Pair<Long, Long> {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getLong(KEY_LAST_SMS_SCAN, 0L) to prefs.getLong(KEY_LAST_CALENDAR_SCAN, 0L)
        }

        /** Whether the SMS and calendar switches are on (start-up check: a paused source doesn't count as due). */
        fun sourcesOn(context: Context): Pair<Boolean, Boolean> {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_SMS, true) to prefs.getBoolean(KEY_CALENDAR, true)
        }

        private const val KEY_SCOPE = "notification_scope"
        private const val KEY_NOTIFICATIONS = "notifications_on"
        private const val KEY_SMS = "sms_on"
        private const val KEY_CALENDAR = "calendar_on"
        private const val KEY_LAST_SMS_SCAN = "last_sms_scan"
        private const val KEY_LAST_CALENDAR_SCAN = "last_calendar_scan"
    }
}
