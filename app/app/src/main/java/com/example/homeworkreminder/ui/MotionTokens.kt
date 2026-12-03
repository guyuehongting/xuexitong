package com.example.homeworkreminder.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.compositionLocalOf

/**
 * 全局动效参数。数值来自 FeelCurve「磁吸按钮」提示词的弹簧规格（stiffness 260、damping 20、mass 1），
 * 换算成 Compose 的阻尼比：0.62 = 20 / (2 * sqrt(260))。换成别的效果时沿用这一组，保证全 App 手感一致。
 */
internal fun <T> appSpring(): SpringSpec<T> = spring(dampingRatio = 0.62f, stiffness = 260f)

/** 弹簧参数的 Float 版；其余类型用 [appSpring]。 */
internal val AppSpring = appSpring<Float>()

/** 系统「动画时长缩放」被关掉（无障碍 / 开发者选项）时为 false，此时所有动效直接跳终态。 */
internal fun animatorsEnabled(): Boolean = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)

/** 用户在「我的」里关掉界面动效时为 false。默认开。 */
internal val LocalMotionEnabled = compositionLocalOf { true }

/** 动效能否播放：受设置页总开关与系统动画开关双重约束。 */
internal val motionAllowed: Boolean
    @androidx.compose.runtime.Composable
    @androidx.compose.runtime.ReadOnlyComposable
    get() = LocalMotionEnabled.current && animatorsEnabled()

/**
 * 基础反馈（按钮、格子按下、分段切换）：**不受设置页总开关影响**，
 * 只跟随系统动画开关。总开关关掉后，界面仍要能按下去有反应。
 */
internal val pressMotion: Boolean
    @androidx.compose.runtime.Composable
    @androidx.compose.runtime.ReadOnlyComposable
    get() = animatorsEnabled()
