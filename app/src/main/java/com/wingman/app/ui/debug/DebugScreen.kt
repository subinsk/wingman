package com.wingman.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.ai.AiBackend
import com.wingman.app.ai.EngineState
import com.wingman.app.ui.components.InfoRow
import com.wingman.app.reminders.MorningBriefWorker
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.VioletPressed
import java.util.Locale

/** Debug tools: sample data, reminder tests (M2), and the AI engine, timings, action log and test sentences (M4). */
@Composable
fun DebugScreen(
    onBack: () -> Unit,
    viewModel: DebugViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val ai by viewModel.aiState.collectAsStateWithLifecycle()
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
                FlowRow(
                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
                    // v2: the morning brief through its worker, now (ignores "already sent today").
                    val context = LocalContext.current
                    PillButton(
                        text = "Post morning brief now",
                        onClick = { MorningBriefWorker.runNow(context) },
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

            AiSection(
                ai = ai,
                modelImported = state.device.modelImported,
                modelName = state.device.modelName,
                modelPath = state.device.modelPath,
                onLoad = viewModel::loadModel,
                onUnload = viewModel::unloadModel,
                onForceCpu = viewModel::setForceCpu,
                onResetGpu = viewModel::resetGpu,
                onUseFakeAi = viewModel::setUseFakeAi,
                onRunSmoke = viewModel::runSmoke,
                onStopSmoke = viewModel::stopSmoke,
            )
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

@Composable
private fun AiSection(
    ai: AiDebugUi,
    modelImported: Boolean,
    modelName: String,
    modelPath: String,
    onLoad: () -> Unit,
    onUnload: () -> Unit,
    onForceCpu: (Boolean) -> Unit,
    onResetGpu: () -> Unit,
    onUseFakeAi: (Boolean) -> Unit,
    onRunSmoke: () -> Unit,
    onStopSmoke: () -> Unit,
) {
    SectionCard(title = "AI") {
        InfoRow("Active model", modelName)
        Note(modelPath)
        ai.stats.model?.takeIf { it != modelName }?.let { InfoRow("Engine has", it) }
        InfoRow("Model state", engineLabel(ai.engine))
        ai.stats.gpuNote?.let { Note(it) }
        if (ai.gpuOffAfterCrash.isNotEmpty()) {
            InfoRow("GPU off after a crash", ai.gpuOffAfterCrash.joinToString())
        }
        AiBackend.entries.forEach { backend ->
            val load = ai.stats.loadMs[backend]
            val first = ai.stats.firstResponseMs[backend]
            val last = ai.stats.lastResponseMs[backend]
            if (load != null || first != null || last != null) {
                InfoRow("$backend load · first · last", "${ms(load)} · ${ms(first)} · ${ms(last)}")
            }
        }
        InfoRow("App memory (PSS)", ai.stats.pssKb?.let { "%,d MB".format(Locale.ENGLISH, it / 1024) } ?: "—")
        ai.stats.lastSpeed?.let { InfoRow("Last reply", it) }
        FlowRow(
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(text = "Load now", onClick = onLoad, height = 44.dp, enabled = modelImported)
            PillButton(text = "Unload", onClick = onUnload, kind = PillKind.Outline, height = 44.dp)
            PillButton(text = "Reset GPU", onClick = onResetGpu, kind = PillKind.Outline, height = 44.dp)
            PillButton(
                text = if (ai.forceCpu) "Force CPU: on" else "Force CPU: off",
                onClick = { onForceCpu(!ai.forceCpu) },
                kind = if (ai.forceCpu) PillKind.Soft else PillKind.Outline,
                height = 44.dp,
            )
            if (ai.fakeAllowed) {
                PillButton(
                    text = if (ai.useFakeAi) "Use fake AI: on" else "Use fake AI: off",
                    onClick = { onUseFakeAi(!ai.useFakeAi) },
                    kind = if (ai.useFakeAi) PillKind.Soft else PillKind.Outline,
                    height = 44.dp,
                )
            }
        }
        ai.message?.let { Note(it) }
        ai.stats.lastRawOutput?.let {
            Text("Last raw output", style = MaterialTheme.typography.labelLarge, color = Ink)
            Mono(it)
        }
    }

    SectionCard(
        title = "Test sentences",
        action = {
            if (ai.smoke.running) {
                PillButton(text = "Stop", onClick = onStopSmoke, kind = PillKind.Outline, height = 36.dp)
            } else {
                PillButton(
                    text = "Run test sentences",
                    onClick = onRunSmoke,
                    kind = PillKind.Soft,
                    height = 36.dp,
                    enabled = modelImported,
                )
            }
        },
    ) {
        Note(
            "15 sentences from the laptop test set, through the real model (never the fake). Scored on the " +
                "action type and key fields; \"safe\" means it asked or fell back to the form.",
        )
        ai.smoke.summary?.let { InfoRow("Result", it) }
        ai.smoke.rows.forEach { row ->
            val verdict = row.verdict
            val (label, color) = when (verdict?.outcome) {
                null -> (if (ai.smoke.running) "…" else "—") to Muted
                SmokeOutcome.PASS -> "pass" to VioletPressed
                SmokeOutcome.SAFE -> "safe" to Muted
                SmokeOutcome.WRONG -> "WRONG" to Overdue
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${row.id} $label", style = MaterialTheme.typography.labelMedium, color = color)
                    Text(
                        text = row.input + (row.ms?.let { " · ${ms(it)}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink,
                        modifier = Modifier.weight(1f),
                    )
                }
                verdict?.why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Muted) }
            }
        }
    }

    SectionCard(title = "Action log (last 20)") {
        if (ai.log.isEmpty()) Note("Nothing yet. Send Wingman a sentence from Chat.")
        ai.log.forEach { row ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    text = "${row.time} · ${if (row.parsedOk) "parsed" else "not parsed"} · ${row.finalAction}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (row.parsedOk) Muted else Overdue,
                )
                Text(row.input, style = MaterialTheme.typography.bodyMedium, color = Ink)
                Mono(row.output, maxLines = 4)
            }
        }
    }
}

private fun engineLabel(state: EngineState) = when (state) {
    EngineState.NotLoaded -> "Not loaded"
    is EngineState.Loading -> "Loading on ${state.backend}…"
    is EngineState.Ready -> "Ready on ${state.backend}"
    is EngineState.Failed -> "Failed: ${state.reason}"
    EngineState.Stuck -> "Stuck: restart the app"
}

private fun ms(value: Long?) = when {
    value == null -> "—"
    value < 10_000 -> "$value ms"
    else -> "%.1f s".format(Locale.ENGLISH, value / 1000.0)
}

@Composable
private fun Mono(text: String, maxLines: Int = 12) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = Muted,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
    )
}
