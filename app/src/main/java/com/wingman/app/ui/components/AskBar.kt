package com.wingman.app.ui.components

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.PRESS_SCALE
import com.wingman.app.ui.motion.PRESS_SCALE_SMALL
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.CardSurface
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
 * [onMic] shows the mockups' mic button (voice input, v2); [micEnabled] greys it out. [focusRequester] lets a screen focus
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
    onMic: (() -> Unit)? = null,
    micEnabled: Boolean = true,
    /** A line above the field, e.g. "From voice, check it before sending." */
    hint: String? = null,
    /** While a chat reply is coming: Send becomes Stop, which calls this. */
    onStop: (() -> Unit)? = null,
) {
    val canSend = enabled && sendEnabled && value.isNotBlank()
    // The field keeps its own cursor; when the text is changed from outside (a voice transcript, a cleared draft) the
    // cursor goes to the end, so the user can carry on typing or fix the last word.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    AskBarFrame(modifier, top = hint?.let { text -> { AskHint(text) } }) {
        BasicTextField(
            value = field,
            onValueChange = { next ->
                val capped = if (next.text.length > maxLength) next.copy(text = next.text.take(maxLength)) else next
                field = capped
                if (capped.text != value) onValueChange(capped.text)
            },
            enabled = enabled,
            // Up to four lines, so a longer (or spoken) message can be read and checked before it's sent.
            singleLine = false,
            maxLines = 4,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
            modifier = Modifier
                .weight(1f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            decorationBox = { innerTextField ->
                FieldShell {
                    if (value.isEmpty()) {
                        Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    innerTextField()
                }
            },
        )
        if (onMic != null) MicButton(enabled = enabled && micEnabled, onClick = onMic)
        if (onStop != null) StopButton(onClick = onStop) else SendButton(enabled = canSend, onClick = onSend)
    }
}

/** Stop in Send's place while a chat reply streams in: a violet button with a square. */
@Composable
private fun StopButton(onClick: () -> Unit) {
    val source = rememberPressSource()
    val haptics = rememberHaptics()
    IconButton(
        onClick = {
            haptics.tick()
            onClick()
        },
        modifier = Modifier.pressScale(source, PRESS_SCALE_SMALL).size(48.dp),
        interactionSource = source,
        colors = IconButtonDefaults.iconButtonColors(containerColor = Violet, contentColor = Color.White),
    ) {
        Icon(painterResource(R.drawable.ic_stop), contentDescription = "Stop")
    }
}

/** The outlined mic next to Send (Home.html): opens voice input. */
@Composable
private fun MicButton(enabled: Boolean, onClick: () -> Unit) {
    val source = rememberPressSource()
    val haptics = rememberHaptics()
    IconButton(
        onClick = {
            haptics.tick()
            onClick()
        },
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier
            .pressScale(source, PRESS_SCALE_SMALL)
            .size(48.dp)
            .border(1.dp, ChipBorder, CircleShape),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = CardSurface,
            contentColor = Accent,
            disabledContainerColor = CardSurface,
            disabledContentColor = ChipBorder,
        ),
    ) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = "Speak to Wingman")
    }
}

/** A tap target styled like [AskBar], for screens where tapping should open the chat instead. */
@Composable
fun AskBarLauncher(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = ASK_PLACEHOLDER,
) {
    val source = rememberPressSource()
    AskBarFrame(modifier) {
        Box(
            Modifier
                .weight(1f)
                .pressScale(source, PRESS_SCALE)
                .clip(CircleShape)
                .clickable(
                    interactionSource = source,
                    indication = ripple(),
                    role = Role.Button,
                    onClickLabel = "Open chat",
                    onClick = onClick,
                ),
        ) {
            FieldShell {
                Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun AskBarFrame(
    modifier: Modifier,
    top: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().background(CardSurface)) {
        HorizontalDivider(thickness = 1.dp, color = Hairline)
        if (top != null) {
            Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 10.dp)) { top() }
        }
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
            // Grows with very large text instead of clipping it.
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Ground)
            .border(1.dp, ChipBorder, RoundedCornerShape(24.dp))
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        content()
    }
}

@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    val source = rememberPressSource()
    val haptics = rememberHaptics()
    // The button lights up violet as soon as there's something to send.
    val container by animateColorAsState(if (enabled) Violet else ChipBorder, Motion.standard(Motion.SHORT), label = "send")
    IconButton(
        onClick = {
            haptics.tick()
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.pressScale(source, PRESS_SCALE_SMALL).size(48.dp),
        interactionSource = source,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = container,
            contentColor = Color.White,
            disabledContainerColor = container,
            disabledContentColor = Color.White,
        ),
    ) {
        Icon(painterResource(R.drawable.ic_send), contentDescription = "Send")
    }
}

/** The small line above the field: a mic and "From voice, check it before sending." */
@Composable
private fun AskHint(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Icon(painterResource(R.drawable.ic_mic), contentDescription = null, tint = Accent, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = Muted)
    }
}
