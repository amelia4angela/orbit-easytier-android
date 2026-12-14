package com.easytier.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/**
 * 大屏适配：把内容宽度收进一个舒适的阅读宽度并居中。
 *
 * 背景：全应用此前没有任何断点判断（无 WindowSizeClass、无 screenWidthDp 判断），
 * 所有内容都是 `fillMaxWidth()` + 固定 16dp 边距，在 13 寸平板（1752×1095dp）上
 * 会被拉伸成一行 1600dp 的超长文本、卡片横贯全屏 —— 这就是「挤」和「空」同时出现的原因。
 *
 * 规则（Material 3 断点，只做宽度约束，不改任何内容与间距语义）：
 *  - 紧凑 < 600dp：返回原 Modifier，手机表现与改动前完全一致
 *  - 中等 600–840dp：内容最宽 720dp
 *  - 扩展 ≥ 840dp：内容最宽 1280dp（1752dp 屏上左右各留 ~236dp）
 *
 * 用法：`Column(Modifier.fillMaxWidth().adaptiveContentWidth())`，
 * 外层父容器负责水平居中（`horizontalAlignment = Alignment.CenterHorizontally`）。
 */
@Composable
internal fun Modifier.adaptiveContentWidth(): Modifier {
    val widthDp = LocalConfiguration.current.screenWidthDp
    return when {
        widthDp < 600 -> this
        widthDp < 840 -> this.widthIn(max = 720.dp)
        else -> this.widthIn(max = 1280.dp)
    }
}

/**
 * 是否大屏（≥840dp）。供需要整块换布局的地方判断，跟 [adaptiveContentWidth] 同一套断点。
 *
 * 同时要求高度 ≥600dp：手机横屏时宽度也能到 840dp 以上，但高度只有 400dp 左右，
 * 拆成两栏会把内容压成一团，所以那种情况仍走单列。
 */
@Composable
internal fun isExpandedWidth(): Boolean {
    val c = LocalConfiguration.current
    return c.screenWidthDp >= 840 && c.screenHeightDp >= 600
}

/**
 * 悬浮导航栏在大屏上的宽度上限。4 个 tab 铺满 1752dp 会把图标和文字拉得东一块西一块，
 * 收进 640dp 居中更像一个「胶囊控制条」。手机上返回 null（保持原样）。
 */
@Composable
internal fun adaptiveNavBarWidth(): androidx.compose.ui.unit.Dp? {
    val widthDp = LocalConfiguration.current.screenWidthDp
    return when {
        widthDp < 600 -> null
        widthDp < 840 -> 560.dp
        else -> 640.dp
    }
}
