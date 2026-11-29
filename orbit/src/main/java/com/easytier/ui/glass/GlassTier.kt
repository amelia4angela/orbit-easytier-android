package com.easytier.ui.glass

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.easytier.glass.GlassMaterial

/**
 * 玻璃材质**层级**（语义层）。
 *
 * 与 [com.easytier.glass.GlassMaterial] 的分工：
 * - `GlassMaterial`（Clear / Regular / Frosted / …）描述的是**单个材质长什么样** —— 浓度、边框、高光的相对比例。
 * - `GlassTier` 描述的是**这张卡在页面里有多重要** —— 它挑一个材质 + 圆角 + 阴影档位，
 *   让「核心状态卡 / 业务信息卡 / 辅助容器 / 浮层」在同一页里自动拉开层次。
 *
 * 为什么不新增一套组件：项目已有 `orbitGlassCard` / `orbitGlass` 两个入口、覆盖 39 处，
 * 再造一套必然出现「新旧材质混用」。这里只做**参数映射**，调用方仍然走原入口，
 * 传 `tier = GlassTier.XXX` 即可。
 *
 * 层级原则（不是按尺寸/颜色分类，是按业务语义）：
 * - **PRIMARY**：页面的主角 —— 用户进这个页面就是来看它的（连接状态、核心操作）。
 * - **SECONDARY**：承载业务数据但本身不是主角（配置分组、节点列表、功能模块）。
 * - **SUBTLE**：为主角/数据做说明或收容的（设置项、内嵌详情、输入区、列表行容器）。
 *   嵌在 SECONDARY 里面的东西一律用这一档，避免「卡片套卡片」的厚重感。
 * - **POPUP**：脱离文档流的浮层（菜单、对话框、浮层面板），需要最强的分离感。
 */
enum class GlassTier(
    /** 中文名，给设置页/调试用 */
    val labelZh: String,
    val labelEn: String,
    /** 底层材质档位 */
    val material: GlassMaterial,
    /** 圆角：层级越高、越"外层"，圆角越大 */
    val radius: Dp,
    /** 阴影档位（dp）。浮层最大，轻量容器几乎不投影 */
    val shadowElevation: Dp
) {
    /** L1 主要卡片：不透明度最高、边缘高光最清楚、阴影柔和但有层次。 */
    PRIMARY(
        labelZh = "主要卡片",
        labelEn = "Primary",
        material = GlassMaterial.Frosted,
        radius = GlassRadius.lg,
        shadowElevation = 18.dp
    ),

    /** L2 次级卡片：比 PRIMARY 轻，保留适度边缘高光，形成明显但自然的层次差。 */
    SECONDARY(
        labelZh = "次级卡片",
        labelEn = "Secondary",
        material = GlassMaterial.Regular,
        radius = GlassRadius.md,
        shadowElevation = 10.dp
    ),

    /** L3 轻量容器：最薄、几乎不投影、边框存在感弱。用于卡片内部的嵌块和列表行。 */
    SUBTLE(
        labelZh = "轻量容器",
        labelEn = "Subtle",
        material = GlassMaterial.Clear,
        radius = GlassRadius.sm,
        shadowElevation = 2.dp
    ),

    /** L4 浮层卡片：脱离文档流，分离感最强、投影最明显。 */
    POPUP(
        labelZh = "浮层卡片",
        labelEn = "Popup",
        material = GlassMaterial.Frosted,
        radius = GlassRadius.lg,
        shadowElevation = 24.dp
    );

    /** 嵌在其他卡片内部时自动降一档 —— 避免「两层同材质」和阴影叠加。 */
    fun nested(): GlassTier = when (this) {
        PRIMARY -> SECONDARY
        SECONDARY -> SUBTLE
        SUBTLE -> SUBTLE
        POPUP -> POPUP   // 浮层不参与嵌套降档（它是独立窗口）
    }
}
