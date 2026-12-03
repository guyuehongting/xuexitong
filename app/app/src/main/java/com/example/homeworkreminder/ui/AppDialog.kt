package com.example.homeworkreminder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch

private val ScrimColor = Color.Black
private const val ScrimAlpha = 0.32f

/** 退场比进场快：进场要看清「从哪来」，退场只需交代「已经走了」。 */
private const val ExitMillis = 110

/**
 * 带进出场的浮层底座：遮罩淡入，内容 0.96 → 1 放大并淡入，用全 App 统一的弹簧。
 * 退场反向，动画结束后才真正 dismiss，避免内容硬切成空。
 *
 * 只在 [motionAllowed] 时播放；总开关关掉或系统关动画时直接呈现终态。
 */
@Composable
internal fun AnimatedDialog(
    onDismiss: () -> Unit,
    alignment: Alignment = Alignment.Center,
    horizontalPadding: Dp = 20.dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = motionAllowed
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }

    fun close() {
        if (closing) return
        closing = true
        if (!motion) return onDismiss()
        scope.launch {
            progress.animateTo(0f, tween(ExitMillis))
            onDismiss()
        }
    }

    LaunchedEffect(Unit) {
        if (motion) progress.animateTo(1f, AppSpring)
    }

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Dialog 窗口自带一层约 60% 的变暗，叠上自己的遮罩会黑成一片；
        // 遮罩统一由下面的 Box 负责，这样才能跟着进场一起淡入。
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { alpha = progress.value }
                    .background(ScrimColor.copy(alpha = ScrimAlpha))
                    .clickable(remember { MutableInteractionSource() }, null, onClick = ::close)
                    .clearAndSetSemantics { },
            )
            Surface(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding)
                    .graphicsLayer {
                        val t = progress.value
                        scaleX = 0.96f + 0.04f * t
                        scaleY = 0.96f + 0.04f * t
                        alpha = t
                    },
                shape = CardShape,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = 8.dp,
            ) {
                Column(content = content)
            }
        }
    }
}

/**
 * 确认/说明类浮层，用法对齐 `AlertDialog`，但换成 [AnimatedDialog] 的进出场。
 * 按钮顺序固定「取消在左、确认在右」，和系统一致。
 */
@Composable
internal fun AnimatedConfirmDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    dismissLabel: String? = null,
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    AnimatedDialog(onDismiss = onDismiss) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            ) { content() }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (dismissLabel != null) {
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(dismissLabel)
                    }
                }
                TextButton(onClick = onConfirm, enabled = confirmEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(confirmLabel)
                }
            }
        }
    }
}
