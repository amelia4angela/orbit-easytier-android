package com.easytier.ui.glass.effects

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.glass.GlassColors
import com.easytier.ui.glass.GlassLevel
import com.easytier.ui.glass.LocalGlassLevel
import com.easytier.ui.glass.backdrop.GlassMaterial
import com.easytier.ui.glass.backdrop.GlassMaterialPaint
import com.easytier.ui.glass.backdrop.LocalGlassBackdrop
import com.easytier.ui.glass.backdrop.currentGlassBackdrop
import com.easytier.ui.glass.backdrop.glassSampleSource
import com.easytier.ui.glass.backdrop.rememberGlassMaterialPaint
import com.easytier.ui.glass.glassColors
import com.easytier.ui.theme.LocalThemeMode
import com.easytier.ui.theme.ThemeMode
import com.kyant.backdrop.drawBackdrop

/*
 * Glass rendering —— Phase 2：真背景采样（Kyant0 Backdrop 2.0.1）。
 *
 * ── 与旧实现的区别 ──────────────────────────────────────────────────────────────────────────
 * 旧：每个玻璃面自己重画一遍 `GlassSky` 的背景 → `Modifier.blur`（RenderEffect）→ 手工描边
 *     + 手绘色散。代价是 N 个 pane 就重画 N 次背景、N 个 RenderEffect，滚动的设置页就是
 *     N 次全屏绘制。
 * 新：背景只录进**一个** `GraphicsLayer`（`GlassBackdropHost` + `GlassSky`），每个玻璃面
 *     只做一次 `Modifier.drawBackdrop`：采样那块 layer → vibrancy → blur → lens（含色散）
 *     → 底色 → 内容。同一份采样源，GPU 侧只读一张纹理。
 *
 * ── 对外契约不变 ────────────────────────────────────────────────────────────────────────────
 * `Modifier.glassSurface(level, radius, intensity, shape, shadowElevation, specular,
 * refraction, paintFill)`、`GlassSurface(...)`、`glassCard`、`milkyGlass`、`glassStable`
 * 的签名与语义全部保留；参数映射到 [GlassMaterial] 预设（见 ui/glass/backdrop/GlassMaterial.kt）。
 *
 * ── 两条仍然存在的降级路径 ──────────────────────────────────────────────────────────────────
 *   UNIVERSAL（设置里关掉玻璃 / 设备不支持）→ `universalSurface`：实色底 + 0.8dp 描边 +
 *     ≤6dp 轻阴影，**零** RenderEffect、零采样；
 *   LITE（减动效 / 省电）→ 同 `universalSurface`。
 * 二者都不经过 Backdrop，所以「关掉玻璃＝真的不花钱」这条承诺没变。
 */

/** Draws the demo/generated backdrop the glass pans sample. Coordinates are in *canvas* space. */
fun DrawScope.drawGlassBackdrop(colors: GlassColors, canvasSize: Size) {
    if (canvasSize.width <= 0f || canvasSize.height <= 0f) return
    val w = canvasSize.width
    val h = canvasSize.height

    // Base vertical wash.
    drawRect(
        brush = Brush.verticalGradient(
            listOf(colors.backdropTop, colors.backdropBottom),
            startY = 0f,
            endY = h
        ),
        size = canvasSize
    )

    // Three off-centre colour blobs — cheap, and they make blur radius differences obvious.
    drawCircle(
        brush = Brush.radialGradient(
            listOf(colors.backdropBlobA, Color.Transparent),
            center = Offset(w * 0.18f, h * 0.14f),
            radius = w * 0.55f
        ),
        radius = w * 0.55f,
        center = Offset(w * 0.18f, h * 0.14f)
    )
    drawCircle(
        brush = Brush.radialGradient(
            listOf(colors.backdropBlobB, Color.Transparent),
            center = Offset(w * 0.86f, h * 0.30f),
            radius = w * 0.48f
        ),
        radius = w * 0.48f,
        center = Offset(w * 0.86f, h * 0.30f)
    )
    drawCircle(
        brush = Brush.radialGradient(
            listOf(colors.backdropBlobC, Color.Transparent),
            center = Offset(w * 0.35f, h * 0.86f),
            radius = w * 0.52f
        ),
        radius = w * 0.52f,
        center = Offset(w * 0.35f, h * 0.86f)
    )

    // Diagonal hairlines: fine detail is the clearest proof that a pane is really blurred.
    val step = 26f
    var x = -h
    while (x < w) {
        drawLine(
            color = colors.backdropStripe,
            start = Offset(x, h),
            end = Offset(x + h, 0f),
            strokeWidth = 1.2f
        )
        x += step
    }
}

/**
 * 背景层 —— 玻璃采样源（Backdrop `LayerBackdrop` 的录制点）。
 *
 * 只在**背景 Canvas** 上挂 [glassSampleSource]，页面内容留在 layer 之外：
 * 玻璃采样的是「屏幕上真实看到的背景」，而不是另一块玻璃（否则玻璃叠玻璃会自反馈糊成一片）。
 *
 * 采样源来自 [LocalGlassBackdrop]（由 `GlassTheme` 里的 `GlassBackdropHost` 提供一次）。
 * 宿主缺失时（极端情况：GlassSky 被单独放进一个没有 GlassTheme 的窗口）这一层不录制，
 * 玻璃自动退化成「只有材质」—— 与旧版没有 GlassSky 时的行为一致，不会崩。
 */
@Composable
fun GlassSky(
    modifier: Modifier = Modifier,
    colors: GlassColors = glassColors(),
    backdrop: DrawScope.(Size) -> Unit = { size -> drawGlassBackdrop(colors, size) },
    content: @Composable BoxScope.() -> Unit
) {
    val source = LocalGlassBackdrop.current
    // 主题切换 / 换壁纸时 backdrop lambda 会变；rememberUpdatedState 让 Canvas 用最新的那个
    // 重绘（并重新录制 layer），而不用重组整棵子树。
    val currentBackdrop = rememberUpdatedState(backdrop)
    Box(modifier = modifier) {
        Canvas(
            Modifier
                .matchParentSize()
                .glassSampleSource(source)
        ) {
            currentBackdrop.value(this, size)
        }
        content()
    }
}

/** Universal UI 材质常量：0.8dp 清晰描边、2–6dp 轻阴影。 */
private val UniversalBorder = 0.8.dp
private val UniversalMinShadow = 2.dp
private val UniversalMaxShadow = 6.dp

/**
 * Universal UI（玻璃关闭）的**唯一**材质：极浅竖向渐变底 + 0.8dp 清晰描边 + ≤6dp 轻阴影。
 *
 * 整条链路只有 `background` / `border` / `shadow` 三样：
 * **不含 blur、不含 RenderEffect、不含 RuntimeShader**，也不碰 Backdrop ——
 * 这就是 UNIVERSAL 模式下「零高成本渲染」的落点。
 *
 * @param paintFill false = 调用方已经在下面铺了品牌色（CTA / 危险按钮 / 状态胶囊），
 *   这里只补描边和阴影，不能把语义色盖成白底。
 */
@Composable
fun Modifier.universalSurface(
    shape: Shape,
    shadowElevation: Dp = UniversalMinShadow,
    paintFill: Boolean = true
): Modifier {
    val colors = glassColors()
    val elevation = shadowElevation.coerceIn(0.dp, UniversalMaxShadow)
    var result = this
    if (elevation > 0.dp) {
        result = result.shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = colors.universalShadow,
            spotColor = colors.universalShadow
        )
    }
    var layers = result.clip(shape)
    if (paintFill) {
        layers = layers.background(colors.universalBrush, shape)
    }
    return layers.border(UniversalBorder, colors.universalBorder, shape)
}

/** 默认折射强度（`GlassShaderSpec.refractionStrength` 的默认值），用于把旋钮归一化成 1.0×。 */
private const val DefaultRefractionStrength = 0.55f

/**
 * 玻璃材质（Backdrop 版）的**唯一实现**。
 *
 * 分层（自下而上）：
 *  1. 采样背景：`drawBackdrop` 读 [LocalGlassBackdrop] 录制的背景纹理；
 *  2. 光学：vibrancy → blur → lens（[GlassMaterial] 预设给数值）；
 *  3. 底色：`onDrawSurface` 画 tint（α 由 intensity / boost 缩放）；
 *  4. 高光 / 内阴影：Backdrop 的 Highlight / InnerShadow；
 *  5. 调用方内容。
 *
 * 投影仍然用 Compose 的 `Modifier.shadow(elevation)`：Backdrop 的 `Shadow` 是画在 pane
 * 自己的绘制域里的，与 `Modifier.clip(shape)` 一起用会被裁掉；而 `shadowElevation` 这个
 * 参数在所有调用点已经被当作「浮起来多高」在用（14–24dp），换实现会改变现有观感。
 *
 * @param blurOverride 覆盖预设模糊半径（`GlassSurface(blurRadius=)` 用）
 */
@Composable
internal fun Modifier.glassPane(
    level: GlassLevel,
    intensity: Float,
    shape: Shape,
    shadowElevation: Dp,
    specular: Boolean,
    refraction: GlassShaderSpec,
    paintFill: Boolean,
    blurOverride: Dp?
): Modifier {
    // ── Universal UI 分叉（最先返回：后面一行 Backdrop 代码都不会被走到）──
    if (LocalThemeMode.current == ThemeMode.UNIVERSAL) {
        return universalSurface(
            shape = shape,
            shadowElevation = shadowElevation,
            paintFill = paintFill
        )
    }
    val colors = glassColors()
    val perf = rememberGlassPerformance(level)

    // Android 13 以下 / 手动 LITE / 省电模式：不开启玻璃质感，直接落到 Universal 材质。
    // minSdk 33 之后第一条基本不会出现，但保留分支 = 只有一套「无模糊外观」。
    if (perf.effective == GlassLevel.LITE) {
        return universalSurface(
            shape = shape,
            shadowElevation = shadowElevation,
            paintFill = paintFill
        )
    }

    // 折射旋钮（Showcase 的滑块）映射到 lens 强度倍数：默认 0.55 → 1.0×，关掉 → 无透镜。
    val lensScale = if (refraction.enabled) {
        (refraction.refractionStrength / DefaultRefractionStrength).coerceIn(0.5f, 1.6f)
    } else {
        0f
    }
    val paint = rememberGlassMaterialPaint(
        material = GlassMaterial.fromLevel(perf.effective),
        intensity = intensity,
        blurOverride = blurOverride,
        lensScale = lensScale,
        colors = colors,
        specular = specular
    )

    // 投影 + clip + drawBackdrop 的挂载统一在 drawGlassMaterial 里（见该函数注释）。
    return this.drawGlassMaterial(
        paint = paint,
        shape = shape,
        shadowElevation = shadowElevation
    )
}

/**
 * 把一份编译好的材质挂到一个 Modifier 上（clip → 采样 → 光学 → 底色 → 高光）。
 *
 * `glassPane` / `glassCard` / `milkyGlass` / `GlassButton` 共用这一处挂载逻辑：
 * 材质怎么来的（预设 / 内容卡专用底色 / 按压插值）由调用方决定，**怎么画只有一份实现**。
 */
@Composable
internal fun Modifier.drawGlassMaterial(
    paint: GlassMaterialPaint,
    shape: Shape,
    shadowElevation: Dp = 0.dp
): Modifier {
    val colors = glassColors()
    var result = this
    if (shadowElevation > 0.dp) {
        result = result.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = colors.shadow,
            spotColor = colors.shadow
        )
    }
    return result
        .clip(shape)
        .drawBackdrop(
            // 跨窗口（Dialog / Popup）时 currentGlassBackdrop() 返回 stable 的空实现，
            // 于是这里只剩「材质」——不会把主窗口的 layer 错位画到弹窗里。
            backdrop = currentGlassBackdrop(),
            shape = { shape },
            effects = paint.effects,
            highlight = paint.highlight,
            shadow = null,
            innerShadow = if (paint.spec.innerShadow != null) paint.innerShadow else null,
            onDrawSurface = paint.drawSurface
        )
}

/**
 * The glass *material* — 采样背景 + 光学 + 底色 + 高光/内阴影。
 *
 * 签名与语义保持不变（88 处调用点零改动）：任意 pane 直接挂这个 Modifier 就有真玻璃；
 * 需要 padding/内容槽的用 [com.easytier.ui.glass.components.GlassSurface]。
 *
 * @param level 质量档：HIGH → [GlassMaterial.Regular]，BALANCED → [GlassMaterial.Clear]
 * @param radius 圆角；未给 [shape] 时用连续圆角近似
 * @param intensity 0..1 旋钮：只缩放底色 α 与高光强度（不改模糊/折射）
 * @param shape 覆盖形状（Capsule / 自定义圆角）
 * @param shadowElevation 柔和外投影；0 = 不投影
 * @param specular false = 不画高光层（旧 API 语义）
 * @param refraction 折射强度旋钮（Backdrop 的 lens 参数由它缩放；`enabled = false` 关透镜）
 * @param paintFill 仅对 UNIVERSAL 生效（见 [universalSurface]）；玻璃模式无效果
 */
@Composable
fun Modifier.glassSurface(
    level: GlassLevel = LocalGlassLevel.current,
    radius: Dp = 20.dp,
    intensity: Float = 1f,
    shape: Shape = com.easytier.ui.glass.glassShape(radius),
    shadowElevation: Dp = 0.dp,
    specular: Boolean = true,
    refraction: GlassShaderSpec = LocalGlassRefraction.current,
    paintFill: Boolean = true
): Modifier = glassPane(
    level = level,
    intensity = intensity,
    shape = shape,
    shadowElevation = shadowElevation,
    specular = specular,
    refraction = refraction,
    paintFill = paintFill,
    blurOverride = null
)

/** Soft radial glow used behind floating elements (dialog/sheet scrims). */
internal fun Modifier.glassGlow(color: Color, alpha: Float = 0.25f): Modifier = drawBehind {
    drawCircle(
        brush = Brush.radialGradient(
            listOf(color.copy(alpha = alpha), Color.Transparent),
            center = center,
            radius = size.minDimension * 0.75f
        ),
        radius = size.minDimension * 0.75f,
        center = center
    )
}
