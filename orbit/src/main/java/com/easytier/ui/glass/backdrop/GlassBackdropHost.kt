package com.easytier.ui.glass.backdrop

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * 玻璃采样源（Phase 2 —— Backdrop 2.0.1）。
 *
 * ── 结构 ────────────────────────────────────────────────────────────────────────────────────
 *   1. [GlassBackdropHost] 在 App 根（[com.easytier.ui.glass.GlassTheme] 内）创建**唯一**一个
 *      `LayerBackdrop`，通过 [LocalGlassBackdrop] 下发；
 *   2. 被采样的那一层（`GlassSky` 的背景 Canvas）挂 [Modifier.glassSampleSource]，
 *      把「屏幕上真实看到的背景」录进那个 `GraphicsLayer`；
 *   3. 所有玻璃面（`glassSurface` / `glassCard` / `milkyGlass` / `GlassSurface` …）只读
 *      [currentGlassBackdrop]，用 `Modifier.drawBackdrop` 采样。**组件里绝不再自己
 *      `rememberLayerBackdrop()`** —— 每个玻璃面各自录一层是纯浪费，也是旧实现
 *      （每个 pane 重画一遍背景再模糊）掉帧的根因。
 *
 * ── 跨窗口（Dialog / Popup）──
 * Dialog / Popup 是**独立的 Window**，但 Compose 会把 CompositionLocal 继承进去，所以
 * `LocalGlassBackdrop` 在里面**不是 null**。这很危险：layer 的坐标属于主窗口，拿到弹窗里
 * 去 `localPositionOf` 会算错（甚至绘制出主窗口的错位残影）。
 * 所以 [GlassBackdropSource] 记住宿主所在的 `View`，[currentGlassBackdrop] 只在
 * 「当前 composition 的 View 就是宿主那个 View」时才交出真采样源，否则给
 * [EmptyGlassBackdrop]（= 只有材质，无采样），与旧版没有 GlassSky 时的降级一致。
 */

/** 采样源 + 它所属的窗口（`View`）。 */
@Stable
class GlassBackdropSource internal constructor(
    val backdrop: LayerBackdrop,
    internal val view: View
)

/** 当前组合里的采样源。`null` = 这一棵子树没有宿主（见文件头）。 */
val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdropSource?> { null }

/**
 * 空采样源单例。`emptyBackdrop()` 返回库里的 `EmptyBackdrop` object，全局唯一，
 * 所以每次回退都不会让 `drawBackdrop` 认为参数变了（否则每帧都会 invalidate）。
 */
val EmptyGlassBackdrop: Backdrop = emptyBackdrop()

/**
 * App 根的采样源宿主。
 *
 * 放在 [com.easytier.ui.glass.GlassTheme] 里（MainActivity / ConfigEditActivity / MainScreen /
 * Showcase 四个入口都经过它），因此：
 *  - 每个 Activity 恰好一个 `LayerBackdrop`（跨 Activity 复用没有意义，窗口不同）；
 *  - 旋转 / 重组不会重建（`rememberLayerBackdrop` 内部按 `GraphicsLayer` remember）。
 */
@Composable
fun GlassBackdropHost(content: @Composable () -> Unit) {
    val backdrop = rememberLayerBackdrop()
    val view = LocalView.current
    val source = remember(backdrop, view) { GlassBackdropSource(backdrop, view) }
    CompositionLocalProvider(LocalGlassBackdrop provides source, content = content)
}

/**
 * 标记「被采样的内容层」。
 *
 * 挂在 `GlassSky` 的背景 Canvas 上（**不是**整页 Box）：只把背景录进 layer，
 * 页面内容留在 layer 之外，否则玻璃会采样到自己，出现自反馈糊成一片。
 *
 * 参数允许 `null`（= 没有宿主），此时原样返回，不产生任何节点。
 */
fun Modifier.glassSampleSource(source: GlassBackdropSource?): Modifier =
    if (source != null) this.layerBackdrop(source.backdrop) else this

/**
 * 当前窗口可用的采样源；跨窗口 / 无宿主时返回 [EmptyGlassBackdrop]（稳定单例）。
 */
@Composable
fun currentGlassBackdrop(): Backdrop {
    val source = LocalGlassBackdrop.current ?: return EmptyGlassBackdrop
    val view = LocalView.current
    return if (source.view === view) source.backdrop else EmptyGlassBackdrop
}
