package com.example.homeworkreminder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * 设置类页面的统一分组：小标题 + 一张卡片，卡片里是一行行列表项。
 * 「我的」和课表「更多」共用这一套，避免两处各长各的。
 */
@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title, Modifier.padding(horizontal = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(Modifier.fillMaxWidth(), shape = CardShape) { Column(content = content) }
    }
}

/**
 * 一行设置项。有 [onClick] 时整行可点，右侧默认给一个箭头。
 * [trailing] 用来放开关、状态文字或次要操作按钮。
 */
@Composable
internal fun SettingsRow(
    title: String,
    summary: String? = null,
    icon: Pair<ImageVector, Color>? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = icon?.let { (image, tint) -> { Icon(image, contentDescription = null, tint = tint) } },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = trailing ?: onClick?.let { { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) } },
        modifier = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier,
    )
}
