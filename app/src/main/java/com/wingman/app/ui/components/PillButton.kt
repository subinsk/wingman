package com.wingman.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.theme.ChipBorder
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.Sunny
import com.wingman.app.ui.theme.Violet
import com.wingman.app.ui.theme.VioletPressed

enum class PillKind {
    /** Violet fill, white text: the main action ("Save task"). */
    Primary,

    /** Sunny fill, ink text: the one action that matters right now ("Done"). */
    Sunny,

    /** White with a soft border: secondary actions and question chips. */
    Outline,

    /** Soft violet fill: small inline actions ("Add"). */
    Soft,

    /** White outline on the violet briefing card, white text: the second action ("Remind me tonight"). */
    OnViolet,
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PillKind = PillKind.Primary,
    height: Dp = 48.dp,
    enabled: Boolean = true,
    textStyle: TextStyle = MaterialTheme.typography.labelLarge,
) {
    val (container, content) = when (kind) {
        PillKind.Primary -> Violet to Color.White
        PillKind.Sunny -> Sunny to Ink
        PillKind.Outline -> Color.White to Ink
        PillKind.Soft -> SoftViolet to VioletPressed
        PillKind.OnViolet -> Color.Transparent to Color.White
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(height),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = container.copy(alpha = 0.5f),
            disabledContentColor = content.copy(alpha = 0.6f),
        ),
        border = when (kind) {
            PillKind.Outline -> BorderStroke(1.dp, ChipBorder)
            PillKind.OnViolet -> BorderStroke(1.dp, Color.White.copy(alpha = 0.55f))
            else -> null
        },
        contentPadding = PaddingValues(horizontal = 18.dp),
        elevation = null,
    ) {
        Text(text = text, style = textStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
