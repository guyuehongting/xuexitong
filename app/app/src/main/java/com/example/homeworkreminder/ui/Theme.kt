package com.example.homeworkreminder.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Light = lightColorScheme(
    primary = Color(0xFF155EEF), onPrimary = Color.White,
    primaryContainer = Color(0xFFEAF1FF), onPrimaryContainer = Color(0xFF173B70),
    inversePrimary = Color(0xFF84ADFF), surfaceTint = Color(0xFF155EEF),
    secondary = Color(0xFF475569), onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAF1FF), onSecondaryContainer = Color(0xFF173B70),
    tertiary = Color(0xFFA15C07), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF4E5), onTertiaryContainer = Color(0xFF663D03),
    error = Color(0xFFD92D20), onError = Color.White,
    errorContainer = Color(0xFFFEE4E2), onErrorContainer = Color(0xFF821B14),
    background = Color(0xFFF7F8FA), onBackground = Color(0xFF182230),
    surface = Color(0xFFF7F8FA), onSurface = Color(0xFF182230),
    surfaceVariant = Color(0xFFE4E7EC), onSurfaceVariant = Color(0xFF667085),
    outline = Color(0xFF667085), outlineVariant = Color(0xFFE4E7EC),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF0F2F5), surfaceContainerHigh = Color(0xFFEDF0F4),
    surfaceContainerHighest = Color(0xFFE4E7EC), surfaceBright = Color.White,
    surfaceDim = Color(0xFFE4E7EC), inverseSurface = Color(0xFF252B33), inverseOnSurface = Color(0xFFF7F8FA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF84ADFF), onPrimary = Color(0xFF072454),
    primaryContainer = Color(0xFF17345F), onPrimaryContainer = Color(0xFFD6E4FF),
    inversePrimary = Color(0xFF155EEF), surfaceTint = Color(0xFF84ADFF),
    secondary = Color(0xFFADBACB), onSecondary = Color(0xFF182230),
    secondaryContainer = Color(0xFF17345F), onSecondaryContainer = Color(0xFFD6E4FF),
    tertiary = Color(0xFFFDB022), onTertiary = Color(0xFF3A2B15),
    tertiaryContainer = Color(0xFF3A2B15), onTertiaryContainer = Color(0xFFFFE2B8),
    error = Color(0xFFFDA29B), onError = Color(0xFF44201F),
    errorContainer = Color(0xFF44201F), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111418), onBackground = Color(0xFFE5EAF0),
    surface = Color(0xFF111418), onSurface = Color(0xFFE5EAF0),
    surfaceVariant = Color(0xFF30363D), onSurfaceVariant = Color(0xFF98A2B3),
    outline = Color(0xFF98A2B3), outlineVariant = Color(0xFF30363D),
    surfaceContainerLowest = Color(0xFF0C0E12), surfaceContainerLow = Color(0xFF1B2026),
    surfaceContainer = Color(0xFF20262D), surfaceContainerHigh = Color(0xFF252B33),
    surfaceContainerHighest = Color(0xFF30363D), surfaceBright = Color(0xFF30363D),
    surfaceDim = Color(0xFF111418), inverseSurface = Color(0xFFE5EAF0), inverseOnSurface = Color(0xFF182230),
)

private val DefaultType = Typography()
private val AppType = Typography(
    headlineSmall = DefaultType.headlineSmall.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = DefaultType.titleMedium.copy(fontWeight = FontWeight.SemiBold),
)
internal val ControlShape = RoundedCornerShape(12.dp)
internal val CardShape = RoundedCornerShape(16.dp)

@Composable
internal fun HomeworkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = AppType,
        shapes = Shapes(small = ControlShape, medium = CardShape, extraLarge = CardShape),
        content = content,
    )
}

@Composable
internal fun WebHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回作业")
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}
