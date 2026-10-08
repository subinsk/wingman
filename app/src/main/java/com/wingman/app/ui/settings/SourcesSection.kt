package com.wingman.app.ui.settings

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.domain.suggest.NotificationScope
import com.wingman.app.suggest.NotificationAccess
import com.wingman.app.suggest.SuggestPermissions
import com.wingman.app.suggest.SuggestSettings
import com.wingman.app.suggest.SuggestionScanWorker
import com.wingman.app.ui.components.ChoiceChip
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.components.SettingsNote
import com.wingman.app.ui.components.SwitchRow
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.VioletPressed
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/** What Android lets Wingman read right now. Re-checked on every resume (the user may change it in system settings). */
data class SourceAccess(val notifications: Boolean, val sms: Boolean, val calendar: Boolean)

@HiltViewModel
class SourcesViewModel @Inject constructor(
    private val app: Application,
    val settings: SuggestSettings,
) : AndroidViewModel(app) {

    private val _access = MutableStateFlow(read())
    val access: StateFlow<SourceAccess> = _access.asStateFlow()

    private fun read() = SourceAccess(
        notifications = NotificationAccess.isGranted(app),
        sms = SuggestPermissions.smsGranted(app),
        calendar = SuggestPermissions.calendarGranted(app),
    )

    fun refresh() {
        _access.value = read()
    }

    /** After a grant, or "Scan now": the SMS and calendar scan, once, now. */
    fun scanNow() = SuggestionScanWorker.runNow(app)
}

private const val RESTRICTED_EXPLAINER =
    "Android blocks this for apps installed from a file. Open App info, tap ⋮, Allow restricted settings, then try " +
        "again here."

/**
 * Settings → "Wingman noticed" sources (v3): notification access, SMS and the calendar, each with its permission
 * flow and a switch, the notification app scope, and Scan now. A refusal without a dialog is Android's "restricted
 * setting" for a sideloaded APK: explained, with a button to App info.
 */
@Composable
fun SourcesSection(modifier: Modifier = Modifier, viewModel: SourcesViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val access by viewModel.access.collectAsStateWithLifecycle()
    val notificationsOn by viewModel.settings.notificationsOn.collectAsStateWithLifecycle()
    val smsOn by viewModel.settings.smsOn.collectAsStateWithLifecycle()
    val calendarOn by viewModel.settings.calendarOn.collectAsStateWithLifecycle()
    val scope by viewModel.settings.notificationScope.collectAsStateWithLifecycle()
    var restricted by rememberSaveable { mutableStateOf<String?>(null) }
    var scanNote by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    val smsRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        viewModel.refresh()
        if (result.values.all { it }) {
            restricted = null
            viewModel.settings.setSmsOn(true)
            viewModel.scanNow()
        } else {
            // No dialog came up at all, or it was refused: either way App info is where it's fixed.
            restricted = "SMS: $RESTRICTED_EXPLAINER"
        }
    }
    val calendarRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.refresh()
        if (granted) {
            viewModel.settings.setCalendarOn(true)
            viewModel.scanNow()
        } else {
            restricted = "Calendar: Android didn't allow it. You can turn it on in App info → Permissions."
        }
    }

    SectionCard(title = "What Wingman notices", modifier = modifier) {
        SettingsNote(
            "Wingman can spot bills, renewals and appointments in your notifications, SMS and calendar. Everything stays " +
                "on this phone, and nothing is added until you tap Add on Home.",
            Modifier.padding(bottom = 4.dp),
        )

        // Notifications
        SwitchRow(
            title = "Notifications",
            subtitle = if (access.notifications) "From the apps you pick below." else "Needs notification access.",
            checked = notificationsOn && access.notifications,
            enabled = access.notifications,
            onCheckedChange = viewModel.settings::setNotificationsOn,
        )
        if (!access.notifications) {
            Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsNote(
                    "Installed from a file? First: Settings → Apps → Wingman → ⋮ → Allow restricted settings.",
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "Turn on access",
                        onClick = { context.startActivitySafely(NotificationAccess.settingsIntent(context)) },
                        kind = PillKind.Soft,
                        height = 40.dp,
                    )
                    PillButton(
                        text = "App info",
                        onClick = { context.startActivitySafely(SuggestPermissions.appDetailsIntent(context)) },
                        kind = PillKind.Outline,
                        height = 40.dp,
                    )
                }
            }
        } else {
            FlowRow(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(
                    text = "Banks, bills and wallets",
                    selected = scope == NotificationScope.DEFAULT_APPS,
                    onClick = { viewModel.settings.setNotificationScope(NotificationScope.DEFAULT_APPS) },
                )
                ChoiceChip(
                    text = "All apps except chats",
                    selected = scope == NotificationScope.ALL_EXCEPT_MESSAGING,
                    onClick = { viewModel.settings.setNotificationScope(NotificationScope.ALL_EXCEPT_MESSAGING) },
                )
            }
        }

        // SMS
        SwitchRow(
            title = "SMS",
            subtitle = if (access.sms) "Bills and due dates from texts; OTPs and offers are skipped." else "Needs SMS permission.",
            checked = smsOn && access.sms,
            onCheckedChange = { on ->
                if (on && !access.sms) smsRequest.launch(SuggestPermissions.SMS) else viewModel.settings.setSmsOn(on)
            },
        )

        // Calendar
        SwitchRow(
            title = "Calendar",
            subtitle = if (access.calendar) "One-off events in the next two weeks." else "Needs calendar permission.",
            checked = calendarOn && access.calendar,
            onCheckedChange = { on ->
                if (on && !access.calendar) {
                    calendarRequest.launch(SuggestPermissions.CALENDAR)
                } else {
                    viewModel.settings.setCalendarOn(on)
                }
            },
        )

        restricted?.let { text ->
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Overdue,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                PillButton(
                    text = "Open App info",
                    onClick = { context.startActivitySafely(SuggestPermissions.appDetailsIntent(context)) },
                    kind = PillKind.Soft,
                    height = 40.dp,
                )
            }
        }

        Column(Modifier.padding(top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                text = "Scan now",
                onClick = {
                    viewModel.scanNow()
                    scanNote = "Looking now. Anything new shows up on Home."
                },
                kind = PillKind.Outline,
                enabled = access.sms || access.calendar,
                height = 44.dp,
            )
            scanNote?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = VioletPressed,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}
