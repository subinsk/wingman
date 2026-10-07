package com.wingman.app.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Sunny

/** Ink snackbar with a sunny action ("Undo"). */
@Composable
fun WingmanSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        Snackbar(
            snackbarData = data,
            shape = RoundedCornerShape(16.dp),
            containerColor = Ink,
            contentColor = Color.White,
            actionColor = Sunny,
        )
    }
}
