package com.example.homeworkreminder.widget

import android.content.Context
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.material3.ColorProviders
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.homeworkreminder.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val ACTION_WIDGET_SCHEDULE = "com.example.homeworkreminder.widget.SCHEDULE"
internal const val ACTION_WIDGET_HOMEWORK = "com.example.homeworkreminder.widget.HOMEWORK"
internal const val ACTION_WIDGET_NOTICES = "com.example.homeworkreminder.widget.NOTICES"

internal val widgetRevision = intPreferencesKey("content_revision")
private val widgetColors = ColorProviders(light = lightColorScheme(), dark = darkColorScheme())

class TodayClassesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayClassesWidget
}

@Deprecated("已合并到 TodayClassesWidget")
@Suppress("DEPRECATION")
class PendingHomeworkWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PendingHomeworkWidget
}

@Deprecated("已合并到 TodayClassesWidget")
@Suppress("DEPRECATION")
class UnreadNoticesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = UnreadNoticesWidget
}

@Deprecated("已合并到 TodayClassesWidget")
internal object PendingHomeworkWidget : HomeWidget(R.string.widget_pending_homework, ACTION_WIDGET_HOMEWORK, ::loadPendingHomework)
@Deprecated("已合并到 TodayClassesWidget")
internal object UnreadNoticesWidget : HomeWidget(R.string.widget_unread_notices, ACTION_WIDGET_NOTICES, ::loadUnreadNotices)

internal abstract class HomeWidget(
    private val titleRes: Int,
    private val activityAction: String,
    private val load: suspend (Context) -> WidgetContent,
) : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val open = openWidgetPage(context, activityAction)
        val title = context.getString(titleRes)
        provideContent {
            val revision = currentState(widgetRevision)
            // updateAll can reuse an active Glance session. Reload disk data when its revision changes.
            val content by produceState<WidgetContent?>(null, revision) {
                value = withContext(Dispatchers.IO) { load(context) }
            }
            GlanceTheme(colors = widgetColors) { WidgetFrame(title, content, open) }
        }
    }
}

@Composable
private fun WidgetFrame(title: String, content: WidgetContent?, open: Action) {
    val colors = GlanceTheme.colors
    val detailStyle = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp)
    Column(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground()
            .background(colors.widgetBackground).clickable(open).padding(8.dp),
    ) {
        Text(
            content?.heading ?: title,
            style = TextStyle(color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        if (content == null) return@Column
        if (content.rows.isEmpty()) {
            Text(content.emptyMessage, modifier = GlanceModifier.padding(top = 8.dp), style = detailStyle)
        } else {
            Column(GlanceModifier.fillMaxWidth()) {
                content.rows.forEach { row ->
                    Column(GlanceModifier.fillMaxWidth().clickable(open).padding(vertical = 2.dp)) {
                        val color = if (row.urgent) colors.error else colors.onSurface
                        Text(row.title, style = TextStyle(color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold), maxLines = 2)
                        val detailColor = if (row.urgent) colors.error else colors.onSurfaceVariant
                        Text(row.detail, style = TextStyle(color = detailColor, fontSize = 11.sp), maxLines = 2)
                    }
                }
            }
            content.footer?.let { Text(it, style = detailStyle, maxLines = 1) }
        }
    }
}
