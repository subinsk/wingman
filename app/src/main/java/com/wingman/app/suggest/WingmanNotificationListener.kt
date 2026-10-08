package com.wingman.app.suggest

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.BundleCompat
import com.wingman.app.domain.suggest.NotificationContent
import com.wingman.app.domain.suggest.NotificationScope
import com.wingman.app.domain.suggest.NotificationText
import com.wingman.app.domain.suggest.SourceApps
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Reads posted notifications from bank, card, telecom, utility, insurance and wallet apps (or every app except
 * messaging and social ones, [NotificationScope]) and offers what the extractor finds to "Wingman noticed".
 *
 * - Off until the user grants notification access in system settings ([NotificationAccess.settingsIntent]); on a
 *   sideloaded APK, Android 13+ first wants App info → ⋮ → Allow restricted settings.
 * - Skips Wingman's own, ongoing, group-summary, chat/email/call notifications and messaging-style ones.
 * - Android 15+ hides the text of notifications it thinks hold an OTP from untrusted listeners ("Sensitive notification
 *   content hidden"): those are skipped; OTPs are ignored anyway.
 * - Work runs off the main thread; nothing here creates a task.
 */
@AndroidEntryPoint
class WingmanNotificationListener : NotificationListenerService() {

    @Inject lateinit var ingest: SuggestionIngest
    @Inject lateinit var settings: SuggestSettings

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.w(TAG, "Notification handling failed", e) },
    )

    override fun onListenerConnected() {
        Log.i(TAG, "Notification access is on")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Cheap checks on the binder thread; reading the text and the database work happen on [scope].
        if (!settings.notificationsOn.value) return
        val pkg = sbn.packageName ?: return
        val mode = settings.notificationScope.value
        if (mode == NotificationScope.DEFAULT_APPS && pkg !in SourceApps.DEFAULT) return
        scope.launch { handle(sbn, pkg, mode) }
    }

    private suspend fun handle(sbn: StatusBarNotification, pkg: String, mode: NotificationScope) {
        val n = sbn.notification ?: return
        // Package visibility (API 30+) hides other apps from getApplicationInfo(); the notification carries the
        // poster's ApplicationInfo instead.
        val appInfo = postingApp(n)
        // Only "all apps" mode needs the category (the default list is fixed).
        val social = mode == NotificationScope.ALL_EXCEPT_MESSAGING && appInfo?.category == ApplicationInfo.CATEGORY_SOCIAL
        if (!SourceApps.allowed(pkg, mode, packageName, socialCategory = social)) return
        if (sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.category in SKIPPED_CATEGORIES || n.extras.containsKey(Notification.EXTRA_MESSAGES)) return
        val extras = n.extras
        val content = NotificationText(
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty(),
        )
        if (NotificationContent.isRedacted(content)) {
            Log.i(TAG, "Skipped a hidden notification from $pkg")
            return
        }
        val text = NotificationContent.combined(content) ?: return
        val trusted = pkg in SourceApps.DEFAULT
        ingest.fromNotification(pkg, appLabel(appInfo), text, sbn.postTime, trusted)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** The posting app's ApplicationInfo, which the system puts in every notification's extras ("android.appInfo"). */
    private fun postingApp(n: Notification): ApplicationInfo? = runCatching {
        BundleCompat.getParcelable(n.extras, EXTRA_APP_INFO, ApplicationInfo::class.java)
    }.getOrNull()

    /** The app's name from its ApplicationInfo (its resources load from that, no visibility needed), else null. */
    private fun appLabel(info: ApplicationInfo?): String? = info?.let {
        runCatching { it.loadLabel(packageManager).toString() }.getOrNull()?.takeIf { label -> label.isNotBlank() }
    }

    private companion object {
        const val TAG = "Suggestions"

        /** `Notification.EXTRA_BUILDER_APPLICATION_INFO` (hidden in the SDK). */
        const val EXTRA_APP_INFO = "android.appInfo"
        val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_MESSAGE, Notification.CATEGORY_EMAIL, Notification.CATEGORY_CALL,
            Notification.CATEGORY_SOCIAL, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SYSTEM,
        )
    }
}

/** For the UI: whether notification access is granted, and where to grant it. */
object NotificationAccess {
    fun component(context: Context) = ComponentName(context, WingmanNotificationListener::class.java)

    fun isGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** Wingman's page in notification-access settings, or the list on phones without the detail page. */
    fun settingsIntent(context: Context): Intent {
        val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val handles = context.packageManager.resolveActivity(detail, PackageManager.MATCH_DEFAULT_ONLY) != null
        return if (handles) detail else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
