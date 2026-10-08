package com.wingman.app.ui.tasks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.wingman.app.R
import com.wingman.app.ui.components.EmptyState
import com.wingman.app.ui.components.LocalAppMessages
import com.wingman.app.ui.components.SkeletonBlock
import com.wingman.app.ui.components.SkeletonColumn
import com.wingman.app.ui.components.WingmanSnackbarHost
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.CardSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.location.LocationPermissionState
import com.wingman.app.domain.ALL_DAY_TIME
import com.wingman.app.domain.Category
import com.wingman.app.domain.DraftError
import com.wingman.app.domain.DraftWarning
import com.wingman.app.domain.Importance
import com.wingman.app.domain.LEAD_OPTIONS
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.describeLead
import com.wingman.app.domain.formatClock
import com.wingman.app.domain.formatDay
import com.wingman.app.ui.components.ChoiceChip
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet
import kotlinx.coroutines.flow.first
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

/** Which label/value row has its choices open. One at a time, like an accordion. */
private enum class Section { KIND, CATEGORY, IMPORTANCE, REPEATS, REMIND, PLACE }

@Composable
fun TaskEditScreen(
    onBack: () -> Unit,
    onResult: (TaskEditResult) -> Unit = {},
    viewModel: TaskEditViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val messages = LocalAppMessages.current
    val haptics = rememberHaptics()
    // Close once, on the first result (reported first, while the screen below is still the previous entry).
    // The ViewModel posts "Saved." (with Undo) to the app's snackbar queue, so it shows on the screen underneath.
    LaunchedEffect(viewModel) {
        onResult(viewModel.results.first())
        onBack()
    }

    var open by rememberSaveable { mutableStateOf<Section?>(null) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    /** Save was tapped: a bad place shows its error even while its field has focus. */
    var saveTapped by rememberSaveable { mutableStateOf(false) }

    val today = state.today
    val form = state.form

    // Location permission can change in Settings while the form is open (and the "all the time" step is a page there).
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshLocationPermission()
        onPauseOrDispose { }
    }
    val locationRequests = rememberLocationRequests(
        permission = state.locationPermission,
        onLocate = viewModel::useCurrentLocation,
        onPermissionResult = viewModel::onLocationPermissionResult,
    )

    Scaffold(
        containerColor = Ground,
        topBar = { WingmanTopBar(title = if (state.isNew) "New task" else "Edit task", onBack = onBack) },
        snackbarHost = { WingmanSnackbarHost(messages.hostState) },
    ) { innerPadding ->
        if (!state.loaded) {
            FormSkeleton(Modifier.padding(top = innerPadding.calculateTopPadding()))
            return@Scaffold
        }
        if (state.missing) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                EmptyState(
                    title = "This one's gone",
                    body = "It may have been deleted somewhere else. Nothing to do here.",
                    action = "Back",
                    onAction = onBack,
                )
            }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                // Scrolls behind the gesture bar; the last item still clears it and the keyboard.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            state.doneLabel?.let { label ->
                DoneBanner(label = label, onReopen = viewModel::reopen)
            }

            FormCard {
                TitleField(
                    value = form.title,
                    onValueChange = { title -> viewModel.edit { it.copy(title = title) } },
                    autofocus = state.isNew,
                    error = if (DraftError.TITLE_REQUIRED in state.errors) "Give it a name first." else null,
                )

                FormRow(
                    label = "Type",
                    value = form.kind.label(),
                    expanded = open == Section.KIND,
                    onClick = { open = open.toggle(Section.KIND) },
                ) {
                    Chips {
                        TaskKind.entries.forEach { kind ->
                            ChoiceChip(kind.label(), form.kind == kind, { viewModel.edit { it.withKind(kind) } })
                        }
                    }
                }
                FormRow(
                    label = "Category",
                    value = form.category.label(),
                    expanded = open == Section.CATEGORY,
                    onClick = { open = open.toggle(Section.CATEGORY) },
                ) {
                    Chips {
                        Category.entries.forEach { category ->
                            ChoiceChip(
                                category.label(),
                                form.category == category,
                                { viewModel.edit { it.withCategory(category) } },
                            )
                        }
                    }
                }
                FormRow(
                    label = "Importance",
                    value = importanceLabel(form.importance),
                    expanded = open == Section.IMPORTANCE,
                    onClick = { open = open.toggle(Section.IMPORTANCE) },
                ) {
                    Chips {
                        (Importance.LOW..Importance.HIGH).forEach { level ->
                            ChoiceChip(
                                importanceLabel(level),
                                form.importance == level,
                                { viewModel.edit { it.copy(importance = level) } },
                            )
                        }
                    }
                }
                FormRow(
                    label = "Due",
                    value = form.dueDate?.let { formatDay(it, today) } ?: "No date",
                    onClick = { open = null; pickingDate = true },
                )
                if (form.dueDate != null) {
                    FormRow(
                        label = "Time",
                        value = form.dueTime?.let(::formatClock) ?: "All day",
                        onClick = { open = null; pickingTime = true },
                    )
                }
                FormRow(
                    label = "Repeats",
                    value = form.recurrence?.describe() ?: "Doesn't repeat",
                    expanded = open == Section.REPEATS,
                    onClick = { open = open.toggle(Section.REPEATS) },
                ) {
                    RepeatChoices(
                        form = form,
                        today = today,
                        onRepeat = viewModel::setRepeat,
                        onToggleDay = viewModel::toggleWeekday,
                        onMonthlyLast = viewModel::setMonthlyLast,
                    )
                }
                if (form.dueDate != null) {
                    FormRow(
                        label = "Remind me",
                        value = describeLead(form.leadMinutes),
                        expanded = open == Section.REMIND,
                        onClick = { open = open.toggle(Section.REMIND) },
                    ) {
                        Chips {
                            val options = (LEAD_OPTIONS + form.leadMinutes).distinct().sorted()
                            options.forEach { minutes ->
                                ChoiceChip(
                                    describeLead(minutes).removeSuffix(" before"),
                                    form.leadMinutes == minutes,
                                    { viewModel.edit { it.withLead(minutes) } },
                                )
                            }
                        }
                    }
                }
                FormRow(
                    label = "Place",
                    value = form.placeSummary ?: if (form.locationLabel.isNullOrBlank()) "None" else "Not set yet",
                    expanded = open == Section.PLACE,
                    onClick = { open = open.toggle(Section.PLACE) },
                ) {
                    PlaceEditor(
                        form = form,
                        error = state.placeError,
                        locate = state.locate,
                        showErrorsNow = saveTapped,
                        onLabel = viewModel::setPlaceLabel,
                        onCoordinates = viewModel::setCoordinatesText,
                        onUseCurrentLocation = locationRequests.useCurrentLocation,
                        onRadius = viewModel::setRadius,
                        onTrigger = viewModel::setTrigger,
                        onRemove = viewModel::removePlace,
                    )
                }
                // A place that can't fire yet says so, open or not, with the next permission step.
                AnimatedVisibility(
                    visible = form.hasPlace && state.locationPermission.let { it != null && it != LocationPermissionState.BACKGROUND },
                    enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                    exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
                ) {
                    PlacePermissionCard(
                        permission = state.locationPermission ?: LocationPermissionState.NONE,
                        backgroundOptionLabel = state.backgroundOptionLabel,
                        onAllow = locationRequests.allow,
                    )
                }
                NotesField(form.notes) { notes -> viewModel.edit { it.copy(notes = notes) } }

                // A finished task being in the past is expected; don't nag about it.
                FormMessages(
                    errors = state.errors,
                    warnings = if (state.doneLabel != null) emptySet() else state.warnings,
                    conflict = state.conflict,
                )

                // Wraps under very large text instead of squeezing the labels.
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(
                        text = if (state.isNew) "Save task" else "Save changes",
                        onClick = {
                            haptics.confirm()
                            saveTapped = true
                            // An unfinished place opens its row, where the error is.
                            if (form.placeError != null) open = Section.PLACE
                            viewModel.save()
                        },
                        loading = state.busy,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(text = "Cancel", onClick = onBack, kind = PillKind.Outline)
                }
            }

            if (!state.isNew) {
                if (state.history.isNotEmpty()) {
                    SectionCard(title = "History") {
                        state.history.take(HISTORY_ROWS).forEach { line ->
                            HorizontalDivider(thickness = 1.dp, color = Hairline)
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Ink,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                }
                TextButton(
                    onClick = { confirmingDelete = true },
                    enabled = !state.busy,
                    colors = ButtonDefaults.textButtonColors(contentColor = Overdue),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Delete task", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    if (pickingDate) {
        DueDateDialog(
            initial = form.dueDate,
            today = today,
            onPick = { date -> viewModel.edit { it.withDueDate(date) }; pickingDate = false },
            onDismiss = { pickingDate = false },
        )
    }
    if (pickingTime) {
        DueTimeDialog(
            initial = form.dueTime,
            onPick = { time -> viewModel.edit { it.withDueTime(time) }; pickingTime = false },
            onDismiss = { pickingTime = false },
        )
    }
    if (confirmingDelete) {
        DeleteDialog(
            title = form.title.trim(),
            onConfirm = {
                confirmingDelete = false
                haptics.reject()
                viewModel.delete()
            },
            onDismiss = { confirmingDelete = false },
        )
    }
}

private const val HISTORY_ROWS = 12

private fun Section?.toggle(section: Section): Section? = if (this == section) null else section

private fun Enum<*>.label(): String = name.lowercase().replaceFirstChar { it.uppercase() }

private fun importanceLabel(level: Int) = when (level) {
    Importance.LOW -> "Low"
    Importance.HIGH -> "High"
    else -> "Normal"
}

/** "Done Wed 7 Oct" with a Reopen button, above the form of a finished task. */
@Composable
private fun DoneBanner(label: String, onReopen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SoftViolet)
            .padding(start = 18.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Ink, modifier = Modifier.weight(1f))
        PillButton(text = "Reopen", onClick = onReopen, kind = PillKind.Outline, height = 40.dp)
    }
}

/** Card (white, or deep violet at night) with a hairline border, like the confirmation card in Chat.html. */
@Composable
private fun FormCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardSurface)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp))
            .padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 16.dp),
        content = content,
    )
}

@Composable
private fun TitleField(value: String, onValueChange: (String) -> Unit, autofocus: Boolean, error: String?) {
    val focusRequester = remember { FocusRequester() }
    // Once per screen, so rotating doesn't pop the keyboard back up.
    var focusedOnce by rememberSaveable { mutableStateOf(false) }
    if (autofocus && !focusedOnce) {
        LaunchedEffect(Unit) {
            focusRequester.requestFocus()
            focusedOnce = true
        }
    }
    Column(Modifier.padding(bottom = 8.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = MaterialTheme.typography.headlineSmall.copy(color = Ink),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text("What needs doing?", style = MaterialTheme.typography.headlineSmall, color = Muted)
                }
                inner()
            },
        )
        AnimatedVisibility(
            visible = error != null,
            enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
            exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
        ) {
            Text(
                text = error.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = Overdue,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Label on the left, value on the right, hairline on top; tapping opens [content] underneath. */
@Composable
private fun FormRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    expanded: Boolean = false,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val chevron by animateFloatAsState(if (expanded) 90f else 0f, Motion.standard(), label = "chevron")
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Change $label", onClick = onClick)
                .defaultMinSize(minHeight = 48.dp)
                .padding(vertical = 10.dp)
                .semantics {
                    if (content != null) stateDescription = if (expanded) "Expanded" else "Collapsed"
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Normal),
                color = Muted,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = Ink,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
            // Rows that open choices underneath get a chevron that turns as they open.
            if (content != null) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = Muted,
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = chevron },
                )
            }
        }
        if (content != null) {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                exit = shrinkVertically(Motion.exit(Motion.MEDIUM)) + fadeOut(Motion.exit()),
            ) {
                Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun Chips(content: @Composable () -> Unit) {
    // Chips are 40dp tall in 48dp touch targets, which already space the rows apart.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun RepeatChoices(
    form: TaskForm,
    today: LocalDate,
    onRepeat: (RepeatKind) -> Unit,
    onToggleDay: (DayOfWeek) -> Unit,
    onMonthlyLast: (Boolean) -> Unit,
) {
    Chips {
        RepeatKind.entries.forEach { kind ->
            ChoiceChip(kind.label, form.repeatKind == kind, { onRepeat(kind) })
        }
    }
    when (val rule = form.recurrence) {
        is Recurrence.Weekly -> Chips {
            DayOfWeek.entries.forEach { day ->
                ChoiceChip(
                    text = day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
                    selected = day in rule.days,
                    onClick = { onToggleDay(day) },
                    toggle = true,
                )
            }
        }
        is Recurrence.Monthly, Recurrence.MonthlyLast -> {
            val day = (form.dueDate ?: today).dayOfMonth
            Chips {
                ChoiceChip("On the ${Recurrence.ordinal(day)}", rule is Recurrence.Monthly, { onMonthlyLast(false) })
                ChoiceChip("Last day", rule == Recurrence.MonthlyLast, { onMonthlyLast(true) })
            }
            if (rule is Recurrence.Monthly && rule.day >= 29) {
                Hint("Shorter months use their last day.")
            }
            if (rule is Recurrence.Monthly) Hint("Change the due date to pick another day.")
        }
        is Recurrence.Yearly -> {
            if (rule.monthDay.monthValue == 2 && rule.monthDay.dayOfMonth == 29) {
                Hint("28 Feb in years without a 29th.")
            } else {
                Hint("Follows the due date.")
            }
        }
        else -> Unit
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Muted)
}

@Composable
private fun NotesField(value: String, onValueChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        Text(
            text = "Notes",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Normal),
            color = Muted,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 2,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text("Anything worth remembering", style = MaterialTheme.typography.bodyLarge, color = Muted)
                }
                inner()
            },
        )
    }
}

@Composable
private fun FormMessages(errors: Set<DraftError>, warnings: Set<DraftWarning>, conflict: Boolean) {
    val lines = buildList {
        if (conflict) {
            add("This changed while it was open (a reminder, maybe). I kept your edits on top of the latest version; check it and save again.")
        }
        if (DraftError.RECURRING_NEEDS_DUE_DATE in errors) add("Repeating tasks need a first due date.")
        if (DraftError.INVALID_RECURRENCE in errors) add("That repeat rule doesn't look right. Pick it again?")
        if (DraftWarning.DUE_IN_PAST in warnings) add("That's already in the past, so it'll show as overdue.")
    }
    Column(Modifier.animateContentSize(Motion.standard())) {
        lines.forEach {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = Overdue,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

// Material3's date picker works in UTC millis at midnight.
private fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.fromPickerMillis(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DueDateDialog(
    initial: LocalDate?,
    today: LocalDate,
    onPick: (LocalDate?) -> Unit,
    onDismiss: () -> Unit,
) {
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = (initial ?: today).toPickerMillis())
    val colors = DatePickerDefaults.colors(containerColor = CardSurface)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = colors,
        confirmButton = {
            TextButton(onClick = { pickerState.selectedDateMillis?.let { onPick(it.fromPickerMillis()) } ?: onDismiss() }) {
                Text("OK", style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            Row {
                if (initial != null) {
                    TextButton(onClick = { onPick(null) }) {
                        Text("No date", style = MaterialTheme.typography.labelLarge)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    ) {
        DatePicker(state = pickerState, colors = colors)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DueTimeDialog(initial: LocalTime?, onPick: (LocalTime?) -> Unit, onDismiss: () -> Unit) {
    val start = initial ?: ALL_DAY_TIME
    val pickerState = rememberTimePickerState(initialHour = start.hour, initialMinute = start.minute, is24Hour = false)
    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = CardSurface) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Pick a time",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                )
                TimePicker(
                    state = pickerState,
                    colors = TimePickerDefaults.colors(clockDialColor = Ground, timeSelectorUnselectedContainerColor = Ground),
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onPick(null) }) {
                        Text("All day", style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(onClick = { onPick(LocalTime.of(pickerState.hour, pickerState.minute)) }) {
                        Text("OK", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        title = {
            Text("Delete “$title”?", style = MaterialTheme.typography.headlineSmall, color = Ink)
        },
        text = { Text("This can't be undone.", style = MaterialTheme.typography.bodyLarge, color = Muted) },
        confirmButton = {
            TextButton(onClick = onConfirm, colors = ButtonDefaults.textButtonColors(contentColor = Overdue)) {
                Text("Delete", style = MaterialTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Keep it", style = MaterialTheme.typography.labelLarge)
            }
        },
    )
}

/** The form's shape while an existing task loads: a title line and a few label/value rows. */
@Composable
private fun FormSkeleton(modifier: Modifier = Modifier) {
    SkeletonColumn(modifier.fillMaxSize().padding(16.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(CardSurface)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            SkeletonBlock(Modifier.fillMaxWidth(0.7f), height = 24.dp)
            repeat(6) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkeletonBlock(width = 72.dp, height = 14.dp)
                    Spacer(Modifier.weight(1f))
                    SkeletonBlock(width = 96.dp, height = 14.dp)
                }
            }
            SkeletonBlock(height = 48.dp, shape = CircleShape)
        }
    }
}
