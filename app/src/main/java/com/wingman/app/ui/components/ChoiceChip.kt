package com.wingman.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.theme.ChipBorder
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.SoftViolet
import com.wingman.app.ui.theme.Violet
import com.wingman.app.ui.theme.VioletPressed

/**
 * A pill-shaped choice, styled like the question chips on Home.html. Selected: soft violet with a
 * violet border. [toggle] makes it a checkbox (weekday chips) instead of a radio button.
 */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    toggle: Boolean = false,
) {
    val interaction = if (toggle) {
        Modifier.clickable(role = Role.Checkbox, onClick = onClick)
    } else {
        Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .background(if (selected) SoftViolet else Color.White)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Violet else ChipBorder, CircleShape)
            .then(interaction)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) VioletPressed else Ink,
        )
    }
}
