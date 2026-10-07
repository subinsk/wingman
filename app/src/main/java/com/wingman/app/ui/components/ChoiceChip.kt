package com.wingman.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.motion.PRESS_SCALE_SMALL
import com.wingman.app.ui.motion.pressScale
import com.wingman.app.ui.motion.rememberHaptics
import com.wingman.app.ui.motion.rememberPressSource
import com.wingman.app.ui.theme.LocalWingmanColors

/**
 * A pill-shaped choice, styled like the question chips on Home.html. Selected: soft violet with a
 * violet border (the colours cross-fade). [toggle] makes it a checkbox (weekday chips) instead of a radio
 * button. The chip is 40dp tall but its touch target is 48dp.
 */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    toggle: Boolean = false,
) {
    val c = LocalWingmanColors.current
    val source = rememberPressSource()
    val haptics = rememberHaptics()
    val click = { haptics.tick(); onClick() }
    val interaction = if (toggle) {
        Modifier.toggleable(
            value = selected,
            interactionSource = source,
            indication = ripple(),
            role = Role.Checkbox,
            onValueChange = { click() },
        )
    } else {
        Modifier.selectable(
            selected = selected,
            interactionSource = source,
            indication = ripple(),
            role = Role.RadioButton,
            onClick = click,
        )
    }
    val background by animateColorAsState(if (selected) c.softViolet else c.card, Motion.standard(Motion.SHORT), label = "chipBg")
    val border by animateColorAsState(if (selected) c.accent else c.chipBorder, Motion.standard(Motion.SHORT), label = "chipBorder")
    val content by animateColorAsState(if (selected) c.violetText else c.ink, Motion.standard(Motion.SHORT), label = "chipText")
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .pressScale(source, PRESS_SCALE_SMALL)
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .background(background)
            .border(if (selected) 1.5.dp else 1.dp, border, CircleShape)
            .then(interaction)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MaterialTheme.typography.labelMedium, color = content)
    }
}
