package com.wingman.app.ui.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.backup.BackupException
import com.wingman.app.backup.BackupManager
import com.wingman.app.backup.BackupStep
import com.wingman.app.data.RestoreMode
import com.wingman.app.domain.formatClock
import com.wingman.app.security.AuthResult
import com.wingman.app.security.LockAvailability
import com.wingman.app.sync.gmail.GmailState
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.components.SettingsNote
import com.wingman.app.ui.components.SwitchRow
import com.wingman.app.ui.components.TimePickDialog
import com.wingman.app.ui.components.ValueRow
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.CardSurface
import com.wingman.app.ui.theme.ChipBorder
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.VioletPressed
import com.wingman.app.ui.motion.Motion
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

// ---------------------------------------------------------------------------------------------------------------
// Morning brief

@Composable
fun BriefSection(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val enabled by viewModel.briefEnabled.collectAsStateWithLifecycle()
    val time by viewModel.briefTime.collectAsStateWithLifecycle()
    val notificationsOn by viewModel.notificationsOn.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    SectionCard(title = "Morning brief", modifier = modifier) {
        SettingsNote("A quiet note each morning with what's on today. No sound, no buzz.", Modifier.padding(bottom = 4.dp))
        SwitchRow(title = "Morning brief", checked = enabled, onCheckedChange = viewModel::setBriefEnabled)
        ValueRow(label = "Time", value = formatClock(time), onClick = { picking = true }, enabled = enabled)
        if (enabled && !notificationsOn) {
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Notifications are off, so the brief can't show up.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Overdue,
                )
                PillButton(
                    text = "Turn on notifications",
                    onClick = { context.startActivitySafely(viewModel.notificationSettingsIntent()) },
                    kind = PillKind.Soft,
                    height = 40.dp,
                )
            }
        }
        Row(Modifier.height(4.dp)) {}
    }
    if (picking) {
        TimePickDialog(
            title = "Brief me at",
            initial = time,
            onPick = { viewModel.setBriefTime(it); picking = false },
            onDismiss = { picking = false },
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// App lock

@Composable
fun AppLockSection(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val enabled by viewModel.lockEnabled.collectAsStateWithLifecycle()
    val availability by viewModel.lockAvailability.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    SectionCard(title = "App lock", modifier = modifier) {
        SwitchRow(
            title = "Lock Wingman",
            subtitle = "Ask for your fingerprint or PIN when opening Wingman. Reminders and the widget still show.",
            checked = enabled,
            enabled = availability != LockAvailability.UNAVAILABLE,
            onCheckedChange = { on ->
                message = null
                if (on && availability == LockAvailability.NO_SCREEN_LOCK) {
                    message = "Set up a screen lock (PIN, pattern or fingerprint) first; Wingman uses the same one."
                    return@SwitchRow
                }
                val activity = context.findActivity() as? FragmentActivity ?: return@SwitchRow
                // Prove it's you before turning it on or off.
                scope.launch {
                    when (val result = viewModel.appLock.authenticate(activity)) {
                        AuthResult.Success -> if (!viewModel.appLock.setEnabled(on)) {
                            message = "Couldn't turn it on: there's no screen lock on this phone."
                        }
                        AuthResult.Cancelled -> Unit
                        is AuthResult.Failed -> message = result.message
                    }
                }
            },
        )
        when {
            availability == LockAvailability.NO_SCREEN_LOCK -> Column(
                Modifier.padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsNote("This phone has no screen lock yet, so there's nothing to unlock Wingman with.")
                PillButton(
                    text = "Set up a screen lock",
                    onClick = { context.startActivitySafely(viewModel.appLock.enrollIntent()) },
                    kind = PillKind.Soft,
                    height = 40.dp,
                )
            }
            availability == LockAvailability.UNAVAILABLE ->
                SettingsNote("This phone can't lock apps with a fingerprint or PIN.", Modifier.padding(bottom = 10.dp))
        }
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = Overdue,
                modifier = Modifier.padding(bottom = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Backup & restore

@Composable
fun BackupSection(modifier: Modifier = Modifier, viewModel: BackupViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val step by viewModel.progress.collectAsStateWithLifecycle()
    val exportEncrypted = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupManager.MIME_ENCRYPTED),
    ) { uri -> viewModel.exportTo(uri) }
    val exportPlain = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupManager.MIME_PLAIN),
    ) { uri -> viewModel.exportTo(uri) }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.restoreFrom(uri)
    }
    val working = ui is BackupUi.Working
    SectionCard(title = "Backup & restore", modifier = modifier) {
        SettingsNote(
            "Your tasks and their history in one file you keep (Downloads, Drive, a USB stick). Lock it with a " +
                "passphrase and only you can open it.",
            Modifier.padding(bottom = 12.dp),
        )
        AnimatedContent(
            targetState = ui.statusKey(),
            transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
            label = "backupStatus",
        ) { _ ->
            when (val state = ui) {
                is BackupUi.Working -> Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The manager's own step when it has one ("Encrypting…"), else what was started.
                    Text(step?.let(::stepLabel) ?: state.what, style = MaterialTheme.typography.bodyMedium, color = Ink)
                    LinearProgressIndicator(
                        color = Accent,
                        trackColor = SoftViolet,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    )
                }
                is BackupUi.Done -> Text(
                    state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = VioletPressed,
                    modifier = Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                is BackupUi.Failed -> Text(
                    state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Overdue,
                    modifier = Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
                else -> Row {}
            }
        }
        FlowRow(
            modifier = Modifier.padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(text = "Export a backup", onClick = viewModel::startExport, enabled = !working, height = 44.dp)
            PillButton(
                text = "Restore",
                onClick = { restorePicker.launch(arrayOf("application/octet-stream", "application/json", "*/*")) },
                kind = PillKind.Outline,
                enabled = !working,
                height = 44.dp,
            )
        }
    }

    when (val state = ui) {
        BackupUi.ChoosingExport -> ExportDialog(
            onEncrypted = { pass, log -> exportEncrypted.launch(viewModel.chooseExport(pass, log)) },
            onPlain = { log -> exportPlain.launch(viewModel.chooseExport(null, log)) },
            onDismiss = viewModel::dismiss,
        )
        is BackupUi.NeedsPassphrase -> UnlockBackupDialog(
            error = state.error,
            onUnlock = { viewModel.unlockBackup(state.uri, it) },
            onDismiss = viewModel::dismiss,
        )
        is BackupUi.ConfirmRestore -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            containerColor = CardSurface,
            title = { Text("Restore this backup?", style = MaterialTheme.typography.headlineSmall, color = Ink) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(state.description, style = MaterialTheme.typography.bodyLarge, color = Ink)
                    Text(
                        "Merge adds what's missing and keeps everything you have. Replace swaps your tasks for the " +
                            "backup's.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Muted,
                    )
                }
            },
            // Three choices, stacked (side by side they don't fit), the recommended one first.
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = { viewModel.apply(state.backup, RestoreMode.MERGE) }) {
                        Text("Merge (recommended)", style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(onClick = { viewModel.askReplace(state.backup) }) {
                        Text("Replace everything", style = MaterialTheme.typography.labelLarge, color = Overdue)
                    }
                    TextButton(onClick = viewModel::dismiss) {
                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                    }
                }
            },
        )
        is BackupUi.ConfirmReplace -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            containerColor = CardSurface,
            title = { Text("Replace everything?", style = MaterialTheme.typography.headlineSmall, color = Ink) },
            text = {
                Text(
                    "This deletes your current tasks and their history, then puts the backup's in. It can't be undone.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.apply(state.backup, RestoreMode.REPLACE) }) {
                    Text("Replace", style = MaterialTheme.typography.labelLarge, color = Overdue)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismiss) { Text("Keep mine", style = MaterialTheme.typography.labelLarge) }
            },
        )
        else -> Unit
    }
}

private fun stepLabel(step: BackupStep): String = when (step) {
    BackupStep.READING -> "Reading your tasks…"
    BackupStep.ENCRYPTING -> "Encrypting…"
    BackupStep.WRITING -> "Writing the file…"
    BackupStep.DECRYPTING -> "Unlocking the backup…"
    BackupStep.CHECKING -> "Checking every task in it…"
    BackupStep.RESTORING -> "Restoring…"
}

/** A stable key per kind of status, so the status line cross-fades between kinds, not on every progress tick. */
private fun BackupUi.statusKey(): String = when (this) {
    is BackupUi.Working -> "working:$what"
    is BackupUi.Done -> "done:$message"
    is BackupUi.Failed -> "failed:$message"
    else -> "idle"
}

@Composable
private fun PassphraseField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Accent,
            unfocusedBorderColor = ChipBorder,
            focusedLabelColor = Accent,
            cursorColor = Accent,
            focusedTextColor = Ink,
            unfocusedTextColor = Ink,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Passphrase twice with a strength hint, the AI log checkbox, or a plain export after a warning. */
@Composable
private fun ExportDialog(
    onEncrypted: (CharArray, Boolean) -> Unit,
    onPlain: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    // Not saveable on purpose: a passphrase shouldn't land in the saved instance state.
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var includeLog by remember { mutableStateOf(false) }
    var plainWarning by remember { mutableStateOf(false) }
    val strength = passphraseStrength(pass)
    val mismatch = again.isNotEmpty() && again != pass
    val ready = strength != PassphraseStrength.TOO_SHORT && again == pass
    if (plainWarning) {
        AlertDialog(
            onDismissRequest = { plainWarning = false },
            containerColor = CardSurface,
            title = { Text("Save without a passphrase?", style = MaterialTheme.typography.headlineSmall, color = Ink) },
            text = {
                Text(
                    "Anyone who gets the file can read your tasks and notes. Fine for a copy you keep somewhere safe.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { plainWarning = false; onPlain(includeLog) }) {
                    Text("Save it readable", style = MaterialTheme.typography.labelLarge)
                }
            },
            dismissButton = {
                TextButton(onClick = { plainWarning = false }) { Text("Back", style = MaterialTheme.typography.labelLarge) }
            },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        title = { Text("Lock your backup", style = MaterialTheme.typography.headlineSmall, color = Ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PassphraseField(pass, { pass = it }, "Passphrase")
                Text(
                    strength.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (strength == PassphraseStrength.TOO_SHORT || strength == PassphraseStrength.WEAK) Muted else VioletPressed,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                PassphraseField(again, { again = it }, "Same again", isError = mismatch)
                if (mismatch) Text("Those don't match yet.", style = MaterialTheme.typography.bodySmall, color = Overdue)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = includeLog,
                        onCheckedChange = { includeLog = it },
                        colors = CheckboxDefaults.colors(checkedColor = Accent),
                    )
                    Text("Include the AI log (what you said to Wingman)", style = MaterialTheme.typography.bodyMedium, color = Ink)
                }
                TextButton(onClick = { plainWarning = true }, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Export without a passphrase", style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onEncrypted(pass.toCharArray(), includeLog); pass = ""; again = "" }, enabled = ready) {
                Text("Choose where to save", style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = MaterialTheme.typography.labelLarge) } },
    )
}

@Composable
private fun UnlockBackupDialog(error: String?, onUnlock: (CharArray) -> Unit, onDismiss: () -> Unit) {
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        title = { Text("This backup is locked", style = MaterialTheme.typography.headlineSmall, color = Ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter the passphrase you chose when you saved it.", style = MaterialTheme.typography.bodyLarge, color = Muted)
                PassphraseField(pass, { pass = it }, "Passphrase", isError = error != null)
                if (error != null) {
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = Overdue,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onUnlock(pass.toCharArray()); pass = "" },
                enabled = pass.length >= BackupException.MIN_PASSPHRASE_LENGTH,
            ) { Text("Open", style = MaterialTheme.typography.labelLarge) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = MaterialTheme.typography.labelLarge) } },
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Gmail (v4)

private const val GMAIL_PRIVACY =
    "Wingman can read your Gmail (read-only) to spot bills, renewals and appointments. It looks at new mail outside " +
        "Promotions and Social, skips OTPs, receipts and newsletters, and only ever suggests, so nothing's added " +
        "until you say so. Your mail stays on this phone; the only thing that goes out is the request to Gmail itself."

@Composable
fun GmailSection(modifier: Modifier = Modifier, viewModel: GmailViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onAuthResult(result.data)
    }
    val signIn = { viewModel.signIn(launcher::launch) }
    var confirmingSignOut by rememberSaveable { mutableStateOf(false) }
    SectionCard(title = "Gmail", modifier = modifier) {
        SettingsNote(GMAIL_PRIVACY, Modifier.padding(bottom = 4.dp))
        SettingsNote("Google asks you to sign in again about once a week.", Modifier.padding(bottom = 12.dp))
        AnimatedContent(
            targetState = state,
            contentKey = { it::class },
            transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
            label = "gmail",
        ) { shown ->
            Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (shown) {
                    is GmailState.NotConfigured -> {
                        Text(shown.reason, style = MaterialTheme.typography.bodyMedium, color = Overdue)
                        SettingsNote("Setup steps are in docs/GMAIL_SETUP.md.")
                        PillButton(text = "Try again", onClick = signIn, kind = PillKind.Outline, height = 44.dp)
                    }
                    GmailState.SignedOut ->
                        PillButton(text = "Connect Gmail", onClick = signIn, height = 44.dp)
                    GmailState.SigningIn -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = Accent, strokeWidth = 2.dp)
                        Text("Waiting for Google…", style = MaterialTheme.typography.bodyMedium, color = Ink)
                    }
                    is GmailState.SignedIn -> SignedInGmail(
                        state = shown,
                        onToggle = viewModel::setEnabled,
                        onSyncNow = viewModel::syncNow,
                        onSignOut = { confirmingSignOut = true },
                    )
                    is GmailState.NeedsReconsent -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(shown.email, style = MaterialTheme.typography.labelLarge, color = Ink)
                            Text(
                                "Google wants you to sign in again to keep Gmail sync going.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Overdue,
                            )
                            PillButton(text = "Sign in again", onClick = signIn, height = 44.dp)
                        }
                    }
                    is GmailState.Error -> {
                        Text(shown.message, style = MaterialTheme.typography.bodyMedium, color = Overdue)
                        PillButton(text = "Try again", onClick = signIn, kind = PillKind.Outline, height = 44.dp)
                    }
                }
            }
        }
    }
    if (confirmingSignOut) {
        AlertDialog(
            onDismissRequest = { confirmingSignOut = false },
            containerColor = CardSurface,
            title = { Text("Sign out of Gmail?", style = MaterialTheme.typography.headlineSmall, color = Ink) },
            text = {
                Text(
                    "Stop reading Gmail and remove Wingman's access? Suggestions you've added stay.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmingSignOut = false; viewModel.signOut() }) {
                    Text("Sign out", style = MaterialTheme.typography.labelLarge, color = Overdue)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingSignOut = false }) { Text("Keep it", style = MaterialTheme.typography.labelLarge) }
            },
        )
    }
}

@Composable
private fun SignedInGmail(
    state: GmailState.SignedIn,
    onToggle: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
) {
    Text("Connected as ${state.email}", style = MaterialTheme.typography.labelLarge, color = Ink)
    SwitchRow(title = "Gmail sync", subtitle = "Daily while charging on Wi-Fi.", checked = state.enabled, onCheckedChange = onToggle)
    Text(
        gmailStatusLine(state.lastSync, state.lastResult, Instant.now(), ZoneId.systemDefault()),
        style = MaterialTheme.typography.bodySmall,
        color = Muted,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(
            text = if (state.syncing) "Checking…" else "Sync now",
            onClick = onSyncNow,
            loading = state.syncing,
            enabled = state.enabled,
            height = 44.dp,
        )
        PillButton(text = "Sign out", onClick = onSignOut, kind = PillKind.Outline, height = 44.dp)
    }
}

// ---------------------------------------------------------------------------------------------------------------

internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/** Settings screens differ between Android builds; never crash over one that's missing. */
internal fun Context.startActivitySafely(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:$packageName")),
        )
    }
}
