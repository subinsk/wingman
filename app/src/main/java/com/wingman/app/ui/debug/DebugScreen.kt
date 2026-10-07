package com.wingman.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.ui.components.InfoRow
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Muted

/** Debug tools: sample data, reminder tests (M2); M4 adds the AI backend, timings and action log. */
@Composable
fun DebugScreen(
    onBack: () -> Unit,
    viewModel: DebugViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Scaffold(
        containerColor = Ground,
        topBar = { WingmanTopBar(title = "Debug", onBack = onBack) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                // Scroll behind the gesture bar, but let the last card clear it.
                .padding(bottom = innerPadding.calculateBottomPadding())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = "App") {
                InfoRow("Version", state.appVersion)
            }

            SectionCard(title = "Time", action = { RefreshButton(viewModel::refresh) }) {
                InfoRow("Local", state.device.localTime)
                InfoRow("Timezone", state.device.zone)
                InfoRow("Epoch millis", state.device.epochMillis.toString())
            }

            SectionCard(title = "Database") {
                InfoRow("Tasks", state.taskCount.toString())
                InfoRow("Completions", state.completionCount.toString())
                InfoRow("Action log", state.actionLogCount.toString())
                Row(
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(text = "Add sample tasks", onClick = viewModel::addSampleTasks, height = 44.dp)
                    PillButton(
                        text = "Clear tasks",
                        onClick = viewModel::clearTasks,
                        kind = PillKind.Outline,
                        height = 44.dp,
                    )
                }
            }

            SectionCard(title = "Reminders") {
                InfoRow("Exact alarms allowed", yesNo(state.device.exactAlarmsAllowed))
                InfoRow("Notifications enabled", yesNo(state.device.notificationsEnabled))
                FlowRow(
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(text = "Test reminder in 1 minute", onClick = viewModel::testReminder, height = 44.dp)
                    PillButton(
                        text = "Fire now: top task",
                        onClick = viewModel::fireTopNow,
                        kind = PillKind.Outline,
                        height = 44.dp,
                    )
                    PillButton(
                        text = "Reschedule all",
                        onClick = viewModel::rescheduleAll,
                        kind = PillKind.Outline,
                        height = 44.dp,
                    )
                    PillButton(
                        text = "Run daily sweep",
                        onClick = viewModel::runSweep,
                        kind = PillKind.Outline,
                        height = 44.dp,
                    )
                }
                state.message?.let { Note(it) }
            }

            SectionCard(title = "Next reminders") {
                if (state.planned.isEmpty()) Note("Nothing planned. Add a dated task.")
                state.planned.forEach { row ->
                    InfoRow(label = "${row.title} · ${row.slot}", value = row.time)
                }
                Note("From the same plan the alarms are armed with; catch-ups show as a minute from now.")
            }

            SectionCard(title = "AI") {
                InfoRow("Model imported", yesNo(state.device.modelImported))
                Note(state.device.modelPath)
                Note("Backend (GPU/CPU) and response times arrive in M4.")
            }
        }
    }
}

@Composable
private fun RefreshButton(onClick: () -> Unit) {
    PillButton(text = "Refresh", onClick = onClick, kind = PillKind.Soft, height = 36.dp)
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = Muted,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

private fun yesNo(value: Boolean) = if (value) "Yes" else "No"
