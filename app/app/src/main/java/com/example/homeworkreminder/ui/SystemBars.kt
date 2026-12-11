package com.example.homeworkreminder.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * 让状态栏颜色跟着 App 的 surface 走。
 *
 * 不设的话，系统会按主题里的深灰去画状态栏，白页面顶上就多出一条灰条，
 * 紧挨着我们的标题栏，看起来像两个标题栏。顺带把图标明暗也调对，
 * 否则浅色状态栏上配白图标就看不见了。
 */
@Composable
internal fun MatchStatusBarToSurface() {
    val view = LocalView.current
    val dark = isSystemInDarkTheme()
    val surface = MaterialTheme.colorScheme.surface
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        // Android 15 起强制全屏（edge-to-edge），statusBarColor 会被忽略，
        // 那时由 Surface 自己铺到状态栏下面，颜色本来就一致。
        @Suppress("DEPRECATION")
        window.statusBarColor = surface.toArgb()
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !dark
    }
}

private fun Context.findActivity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
