package com.easytier.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.ui.theme.currentColors

/**
 * 图标尺寸阶梯 —— 全 App 只允许用这四档。
 *
 * 之所以定成枚举而不是让调用方随便传 dp：图标系统的「统一」靠的就是**可选值有限**。
 * 一旦允许 `size = 19.dp`，三个月后就会冒出 17/19/21/23 四种尺寸，视觉重量又散了。
 */
enum class AppIconSize(val dp: Dp) {
    /** 底部导航栏（与标签文字的字重匹配） */
    Nav(24.dp),

    /** 设置行左侧图标位（对应 SettingsIconBoxSize） */
    Row(20.dp),

    /** 行内小图标：菜单项、按钮内嵌、chip */
    Inline(16.dp),

    /** 空状态 / 引导页的视觉主体 */
    Hero(28.dp)
}

/**
 * 统一图标组件 —— 全 App 功能图标的**唯一**入口。
 *
 * ## 设计语言（对应 iOS 26 SF Symbols 的"线性 + 圆润"取向）
 *
 * - **线性优先**：默认用 `Icons.Outlined.*`；只有「选中态」才换 `Icons.Rounded.*`，
 *   让"已选"这件事靠**填充**而不是颜色来表达（颜色另有职责）。
 * - **尺寸来自 [AppIconSize]**，不接受任意 dp。
 * - **颜色自动**：`tint = null` 时取当前主题的 `textSecondary`，深浅色自动适配。
 * - **禁用态统一**：38% 透明度（Material 的 standard disabled alpha），
 *   不用各页面自己挑 0.3 / 0.4 / 0.5。
 *
 * ## 什么时候该显式传 tint
 *
 * - 选中态 → `colors.accent`
 * - 危险操作 → `colors.statusBad`
 * - 状态指示（正常/异常）→ `colors.statusGood` / `statusWarn`
 *
 * 其余一律不传，交给默认值 —— 这是"不同页面的同一功能看起来一样"的保证。
 */
@Composable
fun AppIcon(
    icon: ImageVector,
    contentDescription: String? = null,
    size: AppIconSize = AppIconSize.Row,
    tint: Color? = null,
    enabled: Boolean = true
) {
    val colors = currentColors()
    val base = tint ?: colors.textSecondary
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        modifier = Modifier.size(size.dp),
        tint = if (enabled) base else base.copy(alpha = 0.38f)
    )
}
