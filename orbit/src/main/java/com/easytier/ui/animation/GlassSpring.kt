package com.easytier.ui.animation

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import com.easytier.ui.glass.GlassMotion

/**
 * 玻璃层的弹簧常量的**唯一出口**。
 *
 * 数值不在这里重新调：全部转发 [GlassMotion]（press 780/0.42、release 460/0.62、
 * appear 中低刚度、indicator 0.88 阻尼），因为那一组是配合 [com.easytier.ui.HarmonyEasing]
 * 的页面转场一起调出来的。本对象的价值是「按交互角色命名」：组件里写
 * `GlassSpring.press` / `GlassSpring.settle()`，而不是各自 `spring(dampingRatio = …)`。
 */
object GlassSpring {

    /** 按下：快、略欠阻尼。 */
    val press: SpringSpec<Float> = GlassMotion.pressSpring

    /** 松手：阻尼更大，不再二次回弹。 */
    val release: SpringSpec<Float> = GlassMotion.releaseSpring

    /** 浮层入场（Dialog / Sheet）：可见过冲。 */
    val appear: SpringSpec<Float> = GlassMotion.appearSpring

    /** 指示器 / 选中胶囊移动：近临界阻尼，不抖。 */
    val settle: SpringSpec<Float> = GlassMotion.indicatorSpring

    /**
     * 材质形变（按压时 lens 强度 / tint 的插值）。
     *
     * 比 [press] 软、比 [release] 快：材质的「变厚」应该跟在缩放之后一点点，
     * 阻尼 0.7 保证不会把透镜推过头再弹回来（那会出现一圈亮边闪动）。
     */
    val lens: SpringSpec<Float> = spring(
        dampingRatio = 0.70f,
        stiffness = 620f,
        visibilityThreshold = 0.001f
    )

    /** 任意类型的临界阻尼回收（底栏胶囊回位、thumb 落位）。 */
    fun <T> settleSpring(): SpringSpec<T> = GlassMotion.settleSpring()

    /** 任意类型的过冲入场。 */
    fun <T> appearSpring(): SpringSpec<T> = GlassMotion.appear()

    /** 减动效（系统 animator scale = 0 / 省电）时换成 80ms 线性。 */
    fun <T> adapt(spec: AnimationSpec<T>, reducedMotion: Boolean): AnimationSpec<T> =
        GlassMotion.adapt(spec, reducedMotion)
}
