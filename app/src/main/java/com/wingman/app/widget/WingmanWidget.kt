package com.wingman.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider as DayNight
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.wingman.app.MainActivity
import com.wingman.app.R
import com.wingman.app.domain.DueTone
import com.wingman.app.domain.WidgetRow
import com.wingman.app.domain.WidgetSummary
import com.wingman.app.reminders.ReminderIntents
import com.wingman.app.ui.theme.Palette
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.stateIn

/**
 * The home screen widget (Widget.html): Wingman's header with a "+" that opens Chat, then the top open tasks
 * by priority score, each with a tap-to-complete ring and a relative label.
 *
 * - Data comes from [WidgetData] through [WidgetEntryPoint] (Glance creates widget instances itself, so
 *   there's no constructor injection), and stays live while the session runs.
 * - [SizeMode.Responsive] with one layout per row count (see [WidgetLayout]), so a short widget shows fewer
 *   rows instead of clipping one.
 * - Day and night colours from [Palette] (Glance picks by the launcher's night mode; the ring drawables have
 *   `drawable-night` twins). System fonts: Glance can't use the bundled ones, so
 *   weights stand in (Bricolage 700 → bold, Figtree 600 → medium).
 * - The only image is a pre-scaled 128px avatar resource, drawn by the launcher, so no bitmap travels in the
 *   RemoteViews (Android 17 caps widget bitmap memory).
 */
class WingmanWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(SIZES)

    override val previewSizeMode = SizeMode.Responsive(SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = widgetEntryPoint(context).widgetData()
        // One shared flow for all the responsive sizes (the content below is composed once per size).
        coroutineScope {
            val summary = data.summaries().stateIn(this)
            provideContent {
                val current by summary.collectAsState()
                WidgetContent(current)
            }
        }
    }

    /** The picker's generated preview (Android 15+), with sample rows. */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { WidgetContent(PREVIEW, interactive = false) }
    }

    companion object {
        val SIZES: Set<DpSize> =
            WidgetLayout.responsiveHeights.map { DpSize(WidgetLayout.MIN_WIDTH.dp, it.dp) }.toSet()

        /** Matches the mockup's rows. */
        private val PREVIEW = WidgetSummary(
            status = "3 things need you",
            rows = listOf(
                WidgetRow(1, "Pay rent", "Overdue 2d", DueTone.OVERDUE, null),
                WidgetRow(2, "Curd expires", "Today", DueTone.SOON, null),
                WidgetRow(3, "Call the plumber", "Today 6 PM", DueTone.SOON, null),
                WidgetRow(4, "Electricity bill", "In 3 days", DueTone.LATER, null),
                WidgetRow(5, "Call mom", "In 5 days", DueTone.LATER, null),
            ),
            nextChangeAt = null,
        )
    }
}

/** A day/night pair from the light and dark schemes. */
private fun dayNight(pick: (com.wingman.app.ui.theme.Scheme) -> Long) =
    DayNight(day = Color(pick(Palette.Light)), night = Color(pick(Palette.Dark)))

private val CardFill = dayNight { it.card }
private val InkText = dayNight { it.ink }
private val MutedText = dayNight { it.muted }
private val VioletFill = dayNight { it.violet }
private val OverdueText = dayNight { it.overdue }
private val SoonText = dayNight { it.violetText }

/** The task id and the occurrence (`dueAt`) the row showed, for [CompleteTaskAction]. */
internal val TaskIdKey = ActionParameters.Key<Long>("taskId")
internal val ShownDueAtKey = ActionParameters.Key<Long>("dueAt")

/** [ShownDueAtKey] for an undated task (parameters can't hold null). */
internal const val NO_DUE = Long.MIN_VALUE

@Composable
private fun WidgetContent(summary: WidgetSummary, interactive: Boolean = true) {
    val rows = WidgetLayout.rowsFitting(LocalSize.current.height.value)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(CardFill)
            .cornerRadius(28.dp)
            .padding(
                start = WidgetLayout.PADDING_START.dp,
                top = WidgetLayout.PADDING_TOP.dp,
                end = WidgetLayout.PADDING_END.dp,
                bottom = WidgetLayout.PADDING_BOTTOM.dp,
            ),
    ) {
        Header(summary.status, interactive)
        Spacer(GlanceModifier.height(WidgetLayout.HEADER_GAP.dp))
        if (summary.rows.isEmpty()) {
            Text(
                text = "Nothing on your plate. Tap + to add something.",
                style = TextStyle(color = MutedText, fontSize = 14.sp),
                modifier = GlanceModifier.padding(start = 8.dp, top = 8.dp, end = 8.dp),
            )
        } else {
            summary.rows.take(rows).forEach { TaskRow(it, interactive) }
        }
    }
}

@Composable
private fun Header(status: String, interactive: Boolean) {
    val context = LocalContext.current
    val openApp = if (interactive) GlanceModifier.clickable(actionStartActivity<MainActivity>()) else GlanceModifier
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(WidgetLayout.HEADER_HEIGHT.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier.defaultWeight().then(openApp).padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The avatar with its 2dp sunny ring is one pre-cropped image.
            Image(
                provider = ImageProvider(R.drawable.widget_avatar),
                contentDescription = null,
                modifier = GlanceModifier.size(32.dp),
            )
            Spacer(GlanceModifier.width(10.dp))
            Column {
                Text(
                    text = "Wingman",
                    style = TextStyle(color = InkText, fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
                Text(text = status, style = TextStyle(color = MutedText, fontSize = 13.sp), maxLines = 1)
            }
        }
        val add = if (interactive) {
            GlanceModifier.clickable(actionStartActivity(WidgetIntents.quickAdd(context)))
        } else {
            GlanceModifier
        }
        Box(
            modifier = GlanceModifier.size(44.dp).background(VioletFill).cornerRadius(22.dp).then(add),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_plus),
                contentDescription = "Add something",
                modifier = GlanceModifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun TaskRow(row: WidgetRow, interactive: Boolean) {
    val context = LocalContext.current
    val complete = if (interactive) {
        GlanceModifier.clickable(
            actionRunCallback<CompleteTaskAction>(
                actionParametersOf(TaskIdKey to row.taskId, ShownDueAtKey to (row.dueAt ?: NO_DUE)),
            ),
        )
    } else {
        GlanceModifier
    }
    val open = if (interactive) {
        GlanceModifier.clickable(actionStartActivity(ReminderIntents.openTaskIntent(context, row.taskId)))
    } else {
        GlanceModifier
    }
    val (ring, labelColor, labelWeight) = when (row.tone) {
        DueTone.OVERDUE -> Triple(R.drawable.ic_widget_ring_overdue, OverdueText, FontWeight.Medium)
        DueTone.SOON -> Triple(R.drawable.ic_widget_ring_soon, SoonText, FontWeight.Medium)
        DueTone.LATER -> Triple(R.drawable.ic_widget_ring_later, MutedText, FontWeight.Normal)
    }
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(WidgetLayout.ROW_HEIGHT.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = GlanceModifier.size(44.dp).cornerRadius(22.dp).then(complete),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(ring),
                contentDescription = "Mark ${row.title} done",
                modifier = GlanceModifier.size(20.dp),
            )
        }
        Spacer(GlanceModifier.width(4.dp))
        // Title and label together open the task, for a bigger target than the title alone.
        Row(
            modifier = GlanceModifier.defaultWeight().height(WidgetLayout.ROW_HEIGHT.dp).then(open),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = row.title,
                style = TextStyle(color = InkText, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            if (row.label.isNotEmpty()) {
                Spacer(GlanceModifier.width(4.dp))
                Text(
                    text = row.label,
                    style = TextStyle(color = labelColor, fontSize = 14.sp, fontWeight = labelWeight),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(end = 8.dp),
                )
            }
        }
    }
}
