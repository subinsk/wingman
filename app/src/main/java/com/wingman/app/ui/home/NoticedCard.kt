package com.wingman.app.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wingman.app.R
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.ui.components.PillButton
import com.wingman.app.ui.components.PillKind
import com.wingman.app.ui.motion.Motion
import com.wingman.app.ui.theme.Accent
import com.wingman.app.ui.theme.Ink
import com.wingman.app.ui.theme.Muted
import com.wingman.app.ui.theme.SoftViolet

/**
 * One "Wingman noticed" row (Home.html): the source's icon tile, the title, "From Gmail · Airtel · Due Sun 18 Oct ·
 * ₹499", **Add** and a dismiss. Tapping the row shows the source text (the email's subject and preview, the SMS) and
 * **Edit before adding**.
 */
@Composable
fun NoticedRowView(
    row: NoticedRowUi,
    expanded: Boolean,
    onToggle: () -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = if (expanded) "Hide the message" else "Show the message", onClick = onToggle)
            .animateContentSize(Motion.standard()),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 64.dp).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(SoftViolet),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(row.source.icon()), contentDescription = null, tint = Accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleSmall, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(row.meta, style = MaterialTheme.typography.bodyMedium, color = Muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            PillButton(text = "Add", onClick = onAdd, kind = PillKind.Soft, height = 40.dp)
            IconButton(onClick = onDismiss) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Not this one: ${row.title}", tint = Muted)
            }
        }
        // Expanded: the text it was noticed in, and Edit (the form, prefilled, to fix the date or title first).
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 52.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (row.snippet.isNotBlank()) {
                    Text(text = row.snippet, style = MaterialTheme.typography.bodySmall, color = Muted)
                }
                PillButton(text = "Edit before adding", onClick = onEdit, kind = PillKind.Outline, height = 40.dp)
            }
        }
    }
}

private fun SuggestionSource.icon(): Int = when (this) {
    SuggestionSource.GMAIL -> R.drawable.ic_mail
    SuggestionSource.SMS -> R.drawable.ic_sms
    SuggestionSource.NOTIFICATION -> R.drawable.ic_bell
    SuggestionSource.CALENDAR -> R.drawable.ic_calendar
}
