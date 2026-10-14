package com.wingman.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.R
import com.wingman.app.ai.ImportState
import com.wingman.app.ai.ModelCheck
import com.wingman.app.ai.embed.EmbeddingState
import com.wingman.app.ai.gb
import com.wingman.app.ui.components.InfoRow
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.components.SectionCard
import com.wingman.app.ui.navigation.SettingsSection
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Overdue
import com.wingman.app.ui.theme.SoftViolet

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenDebug: () -> Unit,
    /** A [com.wingman.app.ui.navigation.SettingsSection] to scroll to once (the Gmail notification). */
    scrollTo: String? = null,
    onScrolled: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val model by viewModel.model.collectAsStateWithLifecycle()
    val embeddingState by viewModel.embeddingState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    // The system file picker. A .litertlm file has no registered MIME type, so any file can be picked.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.import(uri)
    }
    // Opened from Gmail's "sign in again" notification: bring its section into view, once, with its heading at the
    // top. The sections above fill in a moment later (model rows, permission states), so wait for the layout to
    // settle first (at most about a second), or the section ends up half below the fold.
    val scroll = rememberScrollState()
    val gmailInView = remember { BringIntoViewRequester() }
    val currentOnScrolled by rememberUpdatedState(onScrolled)
    LaunchedEffect(scrollTo) {
        if (scrollTo == SettingsSection.GMAIL) {
            var last = -1
            for (attempt in 0 until 10) {
                withFrameNanos { }
                delay(100)
                if (scroll.maxValue == last) break
                last = scroll.maxValue
            }
            // Taller than the screen, so the scroll lines its top edge up with the top (see BringIntoViewSpec).
            gmailInView.bringIntoView(Rect(0f, 0f, 1f, BRING_TO_TOP_HEIGHT))
            currentOnScrolled()
        }
    }
    // The id of the model whose removal is being confirmed.
    var confirmingRemove by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = Ground,
        topBar = { WingmanTopBar(title = "Settings", onBack = onBack) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .verticalScroll(scroll)
                .padding(bottom = innerPadding.calculateBottomPadding())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = "AI model") {
                val busy = model.import is ImportState.Copying || model.import is ImportState.Working
                model.rows.forEach { row ->
                    ModelRow(
                        row = row,
                        enabled = !busy,
                        onUse = { viewModel.activate(row.spec) },
                        onRemove = { confirmingRemove = row.spec.id },
                    )
                }
                model.embedding?.let { row ->
                    EmbeddingRow(
                        row = row,
                        state = embeddingState,
                        enabled = !busy,
                        onRemove = { confirmingRemove = row.spec.id },
                        onReset = viewModel::resetEmbedding,
                    )
                }
                ImportSection(
                    model = model,
                    onImport = { picker.launch(arrayOf("*/*")) },
                    onCancel = viewModel::cancelImport,
                    onUseAnyway = viewModel::useAnyway,
                    onDiscard = viewModel::discard,
                )
            }
            SourcesSection()
            BriefSection(viewModel)
            BackupSection()
            AppLockSection(viewModel)
            GmailSection(Modifier.bringIntoViewRequester(gmailInView))
            SectionCard(title = "Developer") {
                NavRow(label = "Debug", onClick = onOpenDebug)
            }
        }
    }

    val removing = (model.rows + listOfNotNull(model.embedding)).firstOrNull { it.spec.id == confirmingRemove }
    if (removing != null) {
        val others = model.rows.any { it.present && it.spec != removing.spec }
        AlertDialog(
            onDismissRequest = { confirmingRemove = null },
            title = { Text("Remove ${removing.spec.label}?") },
            text = {
                Text(
                    "That frees ${removing.size ?: "the space it uses"}. Your tasks stay. " +
                        when {
                            removing == model.embedding -> "\"When did I last…\" goes back to matching titles."
                            others -> "I'll use the other model."
                            else -> "I can't read sentences until you import one again."
                        },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemove = null
                    viewModel.remove(removing.spec)
                }) { Text("Remove", color = Overdue) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemove = null }) { Text("Keep it", color = Ink) }
            },
        )
    }
}

/** "Search by meaning" (EmbeddingGemma 2, v3): on the phone or not, its engine state, Remove, and Reset after a crash. */
@Composable
private fun EmbeddingRow(
    row: ModelRowUi,
    state: EmbeddingState,
    enabled: Boolean,
    onRemove: () -> Unit,
    onReset: () -> Unit,
) {
    InfoRow(label = "Search by meaning", value = if (row.present) "On the phone · ${row.size}" else "Not imported")
    Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Note(
            if (row.present) {
                "EmbeddingGemma 2 helps \"when did I last…\" find things by meaning. ${row.spec.fileName}, ${checkLabel(row.check)}."
            } else {
                "Optional: import embeddinggemma-2 (about 165 MB) and \"when did I last…\" also finds things by meaning, " +
                    "not just by title."
            },
        )
        if (state is EmbeddingState.Off) {
            Text("Switched off after a crash: ${state.reason}", style = MaterialTheme.typography.bodySmall, color = Overdue)
        }
        if (row.present) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state is EmbeddingState.Off) PillButton(text = "Reset", onClick = onReset, height = 40.dp, enabled = enabled)
                PillButton(text = "Remove", onClick = onRemove, kind = PillKind.Outline, height = 40.dp, enabled = enabled)
            }
        }
    }
}

private fun checkLabel(check: ModelCheck) = when (check) {
    ModelCheck.MATCH -> "checksum matches the release"
    ModelCheck.MISMATCH_USED_ANYWAY -> "not the release I know (used anyway)"
    ModelCheck.UNKNOWN -> "not checked"
}

/** "Gemma 4 E2B · In use · 2.4 GB" with "Use this one" and "Remove" when it's on the phone. */
@Composable
private fun ModelRow(row: ModelRowUi, enabled: Boolean, onUse: () -> Unit, onRemove: () -> Unit) {
    InfoRow(
        label = row.spec.label,
        value = when {
            row.active -> "In use · ${row.size}"
            row.present -> "On the phone · ${row.size}"
            else -> "Not imported"
        },
    )
    if (row.present) {
        Column(
            modifier = Modifier.padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Note("${row.spec.fileName}, ${checkLabel(row.check)}.")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!row.active) {
                    PillButton(text = "Use this one", onClick = onUse, height = 40.dp, enabled = enabled)
                }
                PillButton(text = "Remove", onClick = onRemove, kind = PillKind.Outline, height = 40.dp, enabled = enabled)
            }
        }
    }
}

@Composable
private fun ImportSection(
    model: ModelUi,
    onImport: () -> Unit,
    onCancel: () -> Unit,
    onUseAnyway: () -> Unit,
    onDiscard: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (val import = model.import) {
            is ImportState.Copying -> {
                val total = import.total
                Text(
                    text = if (total != null) {
                        "Copying the model… ${gb(import.copied)} of ${gb(total)}"
                    } else {
                        "Copying the model… ${gb(import.copied)}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink,
                )
                val progress = if (total != null && total > 0) import.copied.toFloat() / total else null
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        color = Accent,
                        trackColor = SoftViolet,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    )
                } else {
                    LinearProgressIndicator(
                        color = Accent,
                        trackColor = SoftViolet,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    )
                }
                Note("Keep Wingman open until it's done; it takes a minute or two.")
                PillButton(text = "Cancel", onClick = onCancel, kind = PillKind.Outline, height = 44.dp)
            }
            is ImportState.Working -> {
                Text(import.what, style = MaterialTheme.typography.bodyMedium, color = Ink)
                LinearProgressIndicator(
                    color = Accent,
                    trackColor = SoftViolet,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                )
            }
            is ImportState.Mismatch -> {
                val guess = import.guess
                val expectedSize = guess.size
                val expectedSha = guess.sha256
                Text(
                    text = if (expectedSize != null && expectedSha != null) {
                        "This file isn't a release I know (${gb(import.size)}, checksum ${import.sha256.take(12)}…). " +
                            "${guess.label} is ${gb(expectedSize)}, ${expectedSha.take(12)}…. It may not work, or " +
                            "may answer badly. If you use it, it goes in as ${guess.label}."
                    } else {
                        "I can't check this file yet: I don't have the reference checksum for ${guess.label} " +
                            "(this one is ${gb(import.size)}, ${import.sha256.take(12)}…). Use it if it's the file " +
                            "you meant."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Overdue,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(text = "Use anyway", onClick = onUseAnyway, height = 44.dp)
                    PillButton(text = "Discard", onClick = onDiscard, kind = PillKind.Outline, height = 44.dp)
                }
            }
            else -> {
                when (import) {
                    is ImportState.Done -> Note(
                        if (import.check == ModelCheck.MATCH) {
                            "${import.model.label} imported and checked, and in use. Ask me anything from Home."
                        } else {
                            "${import.model.label} imported and in use. If answers look odd, import the official file."
                        },
                    )
                    is ImportState.Failed -> Text(import.message, style = MaterialTheme.typography.bodyMedium, color = Overdue)
                    is ImportState.Idle -> import.note?.let { Note(it) }
                }
                if (!model.anyPresent) {
                    Note(
                        "Pick gemma-4-E2B-it.litertlm (about 2.4 GB) or gemma-4-E4B-it.litertlm (about 3.4 GB), " +
                            "from Hugging Face. I copy it into the app; you can delete the original afterwards.",
                    )
                }
                PillButton(
                    text = "Import a model",
                    onClick = onImport,
                    kind = if (model.anyPresent) PillKind.Outline else PillKind.Primary,
                    height = 44.dp,
                )
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = Muted)
}

@Composable
private fun NavRow(label: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .defaultMinSize(minHeight = 48.dp)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = Ink, modifier = Modifier.weight(1f))
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = Muted)
        }
    }
}

/** A height no screen reaches: bringing a rect this tall into view aligns its top with the top of the viewport. */
private const val BRING_TO_TOP_HEIGHT = 100_000f
