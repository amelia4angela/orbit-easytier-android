package com.easytier.ui.glass.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.glass.GlassLevel
import com.easytier.ui.glass.GlassRadius
import com.easytier.ui.glass.LocalGlassLevel
import com.easytier.ui.glass.backdrop.GlassMaterial
import com.easytier.ui.glass.backdrop.rememberGlassMaterialPaint
import com.easytier.ui.glass.effects.drawGlassMaterial
import com.easytier.ui.glass.effects.universalSurface
import com.easytier.ui.glass.glassShape
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode

/**
 * 「乳白玻璃」填充渐变 —— 全 App 的视觉基准由 [com.easytier.ui.ProxyLaunchCard] 定义。
 *
 *   浅色  白 78% → 56%（玻璃后面是亮色壁纸/渐变，必须够白，深色文字才站得住）
 *   深色  白 10% → 5%（只有一层薄白雾，面板仍是深色，白字依然可读）
 *
 * Phase 2 之后这条渐变**不再是材质本体**：`milkyGlass` 用 [GlassMaterial.Frosted] 的
 * 均匀底色（同样是从 0.78/0.10 这组数值来的）。保留这个函数是给那些需要在渐变底上
 * 直接画（不走 Backdrop）的地方用的，比如启动卡片自己的分层。
 */
@Composable
fun milkyFillBrush(isDark: Boolean): Brush = remember(isDark) {
    if (isDark) {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.05f))
        )
    } else {
        Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.78f), Color.White.copy(alpha = 0.56f))
        )
    }
}

/**
 * 乳白玻璃材质 = [GlassMaterial.Frosted]（16dp 模糊 / 6dp 透镜 / 厚白底）。
 *
 * 语义与旧版一致：给**采不到背景**的容器（Dialog / Popup 是独立窗口）用的厚白面板。
 * 区别是现在它走 Backdrop 的 `drawBackdrop`：
 *  - 有采样源（被放进主窗口的 Sheet / 悬浮面板）→ 真模糊 + 真折射；
 *  - 没有采样源 → 只剩底色 + 高光，等于旧版的「乳白 + specular + 描边」，不会黑底。
 *
 * @param intensity 0..1 的玻璃强度旋钮（只缩放底色 α 与高光）
 * @param shadowElevation 柔和外阴影（ambient 低透明），0 = 不投影
 * @param level 保留参数：乳白材质的强度由 [GlassMaterial.Frosted] 决定，
 *   不再随质量档变化（UNIVERSAL / LITE 仍然整条降级到 [universalSurface]）
 */
@Composable
fun Modifier.milkyGlass(
    radius: Dp = GlassRadius.lg,
    shape: Shape = glassShape(radius),
    intensity: Float = 1f,
    shadowElevation: Dp = 0.dp,
    level: GlassLevel = LocalGlassLevel.current
): Modifier {
    // UNIVERSAL：乳白半透明填充 + 高光全部换成不透明面板 + 0.8dp 描边 + 轻阴影（≤6dp）。
    if (LocalThemeMode.current == ThemeMode.UNIVERSAL) {
        return universalSurface(shape = shape, shadowElevation = shadowElevation)
    }
    val paint = rememberGlassMaterialPaint(
        material = GlassMaterial.Frosted,
        intensity = intensity
    )
    return drawGlassMaterial(paint = paint, shape = shape, shadowElevation = shadowElevation)
}
