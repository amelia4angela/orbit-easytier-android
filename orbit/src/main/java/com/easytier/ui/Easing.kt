package com.easytier.ui

import androidx.compose.animation.core.CubicBezierEasing

/**
 * 全局统一的「Harmony」缓动曲线 —— 项目所有动画的默认 easing。
 *
 * 迁movement 说明：原定义在 `FlClashDashboard.kt` 里，该文件作为死代码删除时
 * 一并被删掉了，但 `GlassAnimations` / `ConfigForm` / `HmDropdown` /
 * `LiquidGlassNavigationBar` / `MainScreen` 都在引用它，导致编译失败。
 * 现提取到独立文件 —— 一个全局动画常量本来就不该寄生在某个页面的文件里。
 *
 * 曲线 `cubic-bezier(0.2, 0, 0, 1)`：起步快、收尾慢，无回弹。
 */
val HarmonyEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
