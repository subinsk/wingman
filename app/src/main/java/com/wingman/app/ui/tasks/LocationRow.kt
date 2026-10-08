package com.wingman.app.ui.tasks

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.location.LocationHelper
import com.wingman.app.location.LocationPermissionState
import com.wingman.app.ui.components.ChoiceChip
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.CardSurface
import com.wingman.app.ui.theme.ChipBorder
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet

// The task form's "Place" row (v3 location reminders): the editor under the row, the permission card, and the
// two-step permission requests. No maps and no network: the place is the phone's location or typed coordinates.

/** What the place's buttons do; the permission dialogs run through these. */
internal class LocationRequests(
    /** "Use my current location": asks for precise location first if it isn't allowed. */
    val useCurrentLocation: () -> Unit,
    /** The card's button: the next step (precise location, then "all the time"), or the app's settings. */
    val allow: () -> Unit,
)

/**
 * Two-step location permission: precise while in use ([LocationHelper.FOREGROUND], fine and coarse together), then
 * [LocationHelper.BACKGROUND] on its own. A step Android won't ask again (refused twice, or "Don't ask again") opens
 * the app's settings instead; the state is re-read on resume.
 */
@Composable
internal fun rememberLocationRequests(
    permission: LocationPermissionState?,
    onLocate: () -> Unit,
    onPermissionResult: (thenLocate: Boolean) -> Unit,
): LocationRequests {
    val context = LocalContext.current
    val currentPermission by rememberUpdatedState(permission)
    val currentOnLocate by rememberUpdatedState(onLocate)
    val currentOnResult by rememberUpdatedState(onPermissionResult)
    // Saved: the activity can be recreated while the system dialog is up.
    var locateAfterGrant by rememberSaveable { mutableStateOf(false) }
    var foregroundNeedsSettings by rememberSaveable { mutableStateOf(false) }
    var backgroundNeedsSettings by rememberSaveable { mutableStateOf(false) }

    val foreground = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val precise = result[android.Manifest.permission.ACCESS_FINE_LOCATION] == true
        foregroundNeedsSettings = !precise && context.findActivity()?.let { activity ->
            !activity.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)
        } == true
        currentOnResult(locateAfterGrant)
        locateAfterGrant = false
    }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        backgroundNeedsSettings = !granted && context.findActivity()?.let { activity ->
            !activity.shouldShowRequestPermissionRationale(LocationHelper.BACKGROUND)
        } == true
        currentOnResult(false)
    }

    return remember(context) {
        LocationRequests(
            useCurrentLocation = {
                when (currentPermission) {
                    // Not read yet: asking is harmless (granted permissions come straight back granted).
                    null, LocationPermissionState.NONE, LocationPermissionState.APPROXIMATE -> {
                        locateAfterGrant = true
                        foreground.launch(LocationHelper.FOREGROUND)
                    }
                    else -> currentOnLocate()
                }
            },
            allow = {
                when (currentPermission) {
                    null, LocationPermissionState.NONE, LocationPermissionState.APPROXIMATE ->
                        if (foregroundNeedsSettings) context.openAppSettings() else foreground.launch(LocationHelper.FOREGROUND)
                    LocationPermissionState.FOREGROUND ->
                        if (backgroundNeedsSettings) context.openAppSettings() else background.launch(LocationHelper.BACKGROUND)
                    LocationPermissionState.BACKGROUND -> Unit
                }
            },
        )
    }
}

/**
 * Under the Place row: name, "Use my current location", coordinates, radius, arrive/leave and Remove place.
 * [showErrorsNow] (after a Save tap) shows a bad coordinates error even while the field has focus.
 */
@Composable
internal fun PlaceEditor(
    form: TaskForm,
    error: PlaceError?,
    locate: LocateStatus,
    showErrorsNow: Boolean,
    onLabel: (String) -> Unit,
    onCoordinates: (String) -> Unit,
    onUseCurrentLocation: () -> Unit,
    onRadius: (Int) -> Unit,
    onTrigger: (LocationTrigger) -> Unit,
    onRemove: () -> Unit,
) {
    PlaceField(
        label = "Name",
        value = form.locationLabel.orEmpty(),
        placeholder = "Home, DMart, the gym",
        onValueChange = onLabel,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
    )

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PillButton(
            text = "Use my current location",
            onClick = onUseCurrentLocation,
            kind = PillKind.Soft,
            enabled = locate != LocateStatus.FINDING,
        )
        LocateLine(locate)
    }

    // A bad pair is red once the field is left (or after Save), not on every keystroke.
    var focused by remember { mutableStateOf(false) }
    val shownError = error?.takeIf {
        it == PlaceError.NEEDS_COORDINATES || !focused || showErrorsNow
    }
    PlaceField(
        label = "Coordinates",
        value = form.coordinatesText,
        placeholder = "12.9716, 77.5946",
        onValueChange = onCoordinates,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
        errorText = shownError?.message(),
        hint = "Paste them from a maps app, or type latitude, longitude.",
        onFocus = { focused = it },
    )

    SubLabel("Within")
    ChipRow {
        (RADIUS_OPTIONS + form.placeRadius).distinct().sorted().forEach { meters ->
            ChoiceChip("$meters m", form.placeRadius == meters, { onRadius(meters) })
        }
    }

    SubLabel("Remind me")
    ChipRow {
        ChoiceChip("When I arrive", form.placeTrigger == LocationTrigger.ARRIVE, { onTrigger(LocationTrigger.ARRIVE) })
        ChoiceChip("When I leave", form.placeTrigger == LocationTrigger.LEAVE, { onTrigger(LocationTrigger.LEAVE) })
    }

    if (form.hasPlace || !form.locationLabel.isNullOrEmpty() || form.coordinatesText.isNotEmpty()) {
        TextButton(
            onClick = onRemove,
            colors = ButtonDefaults.textButtonColors(contentColor = Overdue),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) {
            Text("Remove place", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** "Finding you…" with a small spinner, or why it didn't work. Read out by TalkBack as it changes. */
@Composable
private fun LocateLine(status: LocateStatus) {
    val text = when (status) {
        LocateStatus.IDLE -> null
        LocateStatus.FINDING -> "Finding you…"
        LocateStatus.NO_FIX -> "Couldn't get a fix. Try again near a window, or type coordinates."
        LocateStatus.LOCATION_OFF -> "Location is switched off on the phone. Turn it on in quick settings, or type coordinates."
        LocateStatus.APPROXIMATE_ONLY ->
            "Android only shares your approximate location, which is too rough for a place. Allow precise location, or type coordinates."
        LocateStatus.DENIED -> "I can't see where you are without location access. Type the coordinates instead."
    }
    AnimatedVisibility(
        visible = text != null,
        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
    ) {
        Row(
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (status == LocateStatus.FINDING) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
            }
            Text(
                text = text.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (status == LocateStatus.FINDING) Muted else Overdue,
            )
        }
    }
}

/**
 * Shown under the Place row while a place is set but location isn't allowed all the time: the reminder is paused,
 * why, and the button for the next step.
 */
@Composable
internal fun PlacePermissionCard(
    permission: LocationPermissionState,
    backgroundOptionLabel: String,
    onAllow: () -> Unit,
) {
    if (permission == LocationPermissionState.BACKGROUND) return
    val (body, button) = when (permission) {
        LocationPermissionState.FOREGROUND ->
            "To remind you when you get there, Android needs location set to ‘$backgroundOptionLabel’. Wingman only " +
                "checks the places you set; nothing leaves the phone." to "Allow"
        LocationPermissionState.APPROXIMATE ->
            "Android only shares your approximate location, which is too rough for a place. Allow precise location " +
                "first. Wingman only checks the places you set; nothing leaves the phone." to "Allow precise location"
        else ->
            "To remind you when you get there, Wingman needs your location. It only checks the places you set; " +
                "nothing leaves the phone." to "Allow location"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SoftViolet)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                painterResource(R.drawable.ic_place),
                contentDescription = null,
                tint = Ink,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
            )
            Text(
                text = "Location reminders are paused until location is allowed all the time.",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Ink,
            )
        }
        Text(body, style = MaterialTheme.typography.bodySmall, color = Ink)
        PillButton(text = button, onClick = onAllow)
    }
}

@Composable
private fun SubLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Normal),
        color = Muted,
    )
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    // Chips are 40dp tall in 48dp touch targets, which already space the rows apart.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** A small label over a bordered field, with a hint or an error (red border) under it. */
@Composable
private fun PlaceField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    keyboardOptions: KeyboardOptions,
    errorText: String? = null,
    hint: String? = null,
    onFocus: (Boolean) -> Unit = {},
) {
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SubLabel(label)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = keyboardOptions,
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocus(it.isFocused) }
                .semantics {
                    contentDescription = label
                    if (errorText != null) error(errorText)
                },
            decorationBox = { inner ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(shape)
                        .background(CardSurface)
                        .border(if (errorText != null) 1.5.dp else 1.dp, if (errorText != null) Overdue else ChipBorder, shape)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        if (value.isEmpty()) {
                            Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Muted)
                        }
                        inner()
                    }
                }
            },
        )
        when {
            errorText != null -> Text(errorText, style = MaterialTheme.typography.bodySmall, color = Overdue)
            hint != null -> Text(hint, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun Context.openAppSettings() {
    try {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (e: ActivityNotFoundException) {
        // No settings app to open (very unusual); the card stays and explains.
    }
}
