package com.wingman.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wingman.app.ui.theme.CardSurface
import com.wingman.app.ui.theme.Hairline
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted

/** Rounded card (white, or deep violet at night) with a Bricolage heading, like "Up next" on Home.html. */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardSurface)
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            action()
        }
        content()
    }
}

/** Label on the left, value on the right, hairline on top: the confirmation-card row. */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, divider: Boolean = true) {
    val labelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Normal)
    // With very large text the value goes under the label, so neither is squeezed into broken words.
    val stacked = LocalDensity.current.fontScale >= 1.5f
    Column(modifier.fillMaxWidth()) {
        if (divider) HorizontalDivider(thickness = 1.dp, color = Hairline)
        if (stacked) {
            Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).padding(vertical = 10.dp)) {
                Text(text = label, style = labelStyle, color = Muted)
                Text(text = value, style = MaterialTheme.typography.labelLarge, color = Ink)
            }
            return@Column
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = label, style = labelStyle, color = Muted)
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = Ink,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
