package com.wingman.app.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wingman.app.ui.components.WingmanTopBar
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted

@Composable
fun TaskEditScreen(
    onBack: () -> Unit,
    viewModel: TaskEditViewModel = hiltViewModel(),
) {
    val task by viewModel.task.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = Ground,
        topBar = {
            WingmanTopBar(title = if (viewModel.isNew) "New task" else "Edit task", onBack = onBack)
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            task?.let { Text(it.title, style = MaterialTheme.typography.headlineSmall, color = Ink) }
            Text(
                text = "The add/edit form arrives in M1.",
                style = MaterialTheme.typography.bodyLarge,
                color = Muted,
            )
        }
    }
}
