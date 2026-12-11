package com.example.homeworkreminder.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.homeworkreminder.MainActivity
import com.example.homeworkreminder.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal object TodayClassesWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val openApp = openWidgetPage(context, Intent.ACTION_MAIN)
        val openInbox = openWidgetPage(context, ACTION_WIDGET_NOTICES)
        val destinations = mapOf(
            SectionKind.CLASS to openWidgetPage(context, ACTION_WIDGET_SCHEDULE),
            SectionKind.HOMEWORK to openWidgetPage(context, ACTION_WIDGET_HOMEWORK),
            SectionKind.NOTICE to openInbox,
            SectionKind.EXAM to openInbox,
        )
        val loading = combinedWidgetDisplay(LocalDate.now())
        val title = context.getString(R.string.widget_combined_title)
        provideContent {
            val revision = currentState(widgetRevision)
            // 刷新仍在运行的 Glance 会话时，按版本号重新读取本地内容。
            val content by produceState(loading, revision) {
                value = withContext(Dispatchers.IO) { loadCombinedWidget(context) }
            }
            CombinedWidgetFrame(title, content, openApp, destinations)
        }
    }
}

internal fun openWidgetPage(context: Context, action: String): Action =
    actionStartActivity(Intent(context, MainActivity::class.java).apply {
        this.action = action
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    })

private val widgetText = ColorProvider(day = Color(0xFF1A2230), night = Color(0xFFE6EAF0))
// 磨砂底色会透出壁纸，次要文字用更深的日间色和更亮的夜间色，给 11sp 小字保留 4.5:1 对比度。
private val widgetSecondary = ColorProvider(day = Color(0xFF454F5C), night = Color(0xFFD5DBE4))
private val widgetAction = ColorProvider(day = Color(0xFF2563EB), night = Color(0xFF7FA7FF))
private val widgetHighlight = ColorProvider(day = Color(0x08000000), night = Color(0x10FFFFFF))
private val headingStyle = TextStyle(color = widgetSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
private val courseStyle = TextStyle(color = widgetText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
private val rowStyle = TextStyle(color = widgetText, fontSize = 12.sp)
private val detailStyle = TextStyle(color = widgetSecondary, fontSize = 11.sp)
private val linkStyle = TextStyle(color = widgetAction, fontSize = 11.sp)

@Composable
private fun CombinedWidgetFrame(
    title: String,
    content: CombinedWidgetDisplay,
    openApp: Action,
    destinations: Map<SectionKind, Action>,
) {
    Box(GlanceModifier.fillMaxSize().appWidgetBackground().padding(8.dp)) {
        Column(
            GlanceModifier.fillMaxSize().cornerRadius(24.dp)
                .background(ImageProvider(R.drawable.widget_background), contentScale = ContentScale.FillBounds)
                .padding(12.dp),
        ) {
            Box(GlanceModifier.fillMaxWidth().height(2.dp).background(widgetHighlight)) {}
            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                item {
                    Row(GlanceModifier.fillMaxWidth().clickable(openApp).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.Vertical.CenterVertically) {
                        Text(title, modifier = GlanceModifier.defaultWeight(), style = courseStyle, maxLines = 1)
                        Text(content.dateLabel, style = detailStyle, maxLines = 1)
                    }
                }
                items(content.emptyNotes) { note ->
                    Text(note, modifier = GlanceModifier.fillMaxWidth().clickable(openApp).padding(top = 4.dp),
                        style = rowStyle, maxLines = 1)
                }
                content.sections.forEach { section ->
                    item { SectionHeading(section.heading, destinations.getValue(section.kind)) }
                    items(section.rows) { row -> SectionRow(section.kind, row) }
                    items(section.footers) { footer ->
                        Text(footer, style = detailStyle, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(heading: String, open: Action) {
    Row(GlanceModifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Text(heading, modifier = GlanceModifier.defaultWeight(), style = headingStyle, maxLines = 1)
        Text("查看 ›", modifier = GlanceModifier.clickable(open).padding(start = 8.dp), style = linkStyle, maxLines = 1)
    }
}

private val courseRowStyles = mapOf(SectionKind.CLASS to courseStyle)

@Composable
private fun SectionRow(kind: SectionKind, row: WidgetRowDisplay) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
        row.details.forEach { _ ->
            Box(GlanceModifier.padding(end = 4.dp)) {
                Box(GlanceModifier.width(2.dp).height(22.dp).background(widgetAction)) {}
            }
        }
        Column(GlanceModifier.defaultWeight()) {
            Text(row.title, style = courseRowStyles.getOrDefault(kind, rowStyle), maxLines = 1)
            row.details.forEach { detail -> Text(detail, style = detailStyle, maxLines = 1) }
        }
    }
}
