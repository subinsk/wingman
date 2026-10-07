package com.wingman.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ui.theme.ChipBorder
import com.wingman.app.ui.theme.Ground
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.Violet

const val ASK_PLACEHOLDER = "Ask Wingman anything…"
const val NO_MODEL_PLACEHOLDER = "Import model to enable AI"

/**
 * The chat-style input bar pinned to the bottom of Home and Chat.
 * The mic button from the mockups is hidden until voice input lands (v2). [focusRequester] lets a screen focus
 * the field (Chat does when opened from the widget's "+"). Without a model, Home shows [AskBarLauncher] instead.
 */
@Composable
fun AskBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String = ASK_PLACEHOLDER,
    focusRequester: FocusRequester? = null,
    /** False while a message is with the model: the field stays usable, sending waits. */
    sendEnabled: Boolean = true,
    /** Longer input is cut off (a pasted wall of text would overflow the model's context). */
    maxLength: Int = MAX_INPUT_CHARS,
) {
    val canSend = enabled && sendEnabled && value.isNotBlank()
    AskBarFrame(modifier) {
        BasicTextField(
            value = value,
            onValueChange = { onValueChange(it.take(maxLength)) },
            enabled = enabled,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink),
            cursorBrush = SolidColor(Violet),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
            modifier = Modifier
                .weight(1f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            decorationBox = { innerTextField ->
                FieldShell {
                    if (value.isEmpty()) {
                        Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Muted)
                    }
                    innerTextField()
                }
            },
        )
        SendButton(enabled = canSend, onClick = onSend)
    }
}

/** A tap target styled like [AskBar], for screens where tapping should open the chat instead. */
@Composable
fun AskBarLauncher(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = ASK_PLACEHOLDER,
) {
    AskBarFrame(modifier) {
        Box(
            Modifier
                .weight(1f)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Open chat", onClick = onClick),
        ) {
            FieldShell {
                Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Muted)
            }
        }
    }
}

@Composable
private fun AskBarFrame(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(Color.White)) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun FieldShell(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(CircleShape)
            .background(Ground)
            .border(1.dp, ChipBorder, CircleShape)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        content()
    }
}

@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Violet,
            contentColor = Color.White,
            disabledContainerColor = ChipBorder,
            disabledContentColor = Color.White,
        ),
    ) {
        Icon(painterResource(R.drawable.ic_send), contentDescription = "Send")
    }
}
