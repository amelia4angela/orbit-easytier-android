package com.easytier.net

import kotlin.random.Random

/**
 * 指数退避策略：1s → 2s → 4s → 8s → 16s → 30s（封顶），每档 ±20% 抖动。
 *
 * 规则（与 [NetworkLifecycleManager] 的恢复流程配合）：
 * - 抖动避免多台设备/多个实例在同一秒集中重连（家宽 NAT 表 + 服务端同时握手）。
 * - 第 [maxAttempts] 次之后 `exceeded()` 为真 → 上层转 `CoreFailed` **停止自动重试**，
 *   但保留用户手动启动入口（手动 start 会 `reset()`）。
 * - 纯 Kotlin、无 Android 依赖，方便单测（见 `tools/net-policy-selftest`）。
 */
class RecoveryPolicy(
    private val baseDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 30_000L,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val jitterRatio: Double = 0.2,
    private val random: Random = Random.Default
) {

    companion object {
        /** 重连次数上限：达上限后不再自动重试。 */
        const val DEFAULT_MAX_ATTEMPTS = 8

        /** 网络事件密集时的去抖窗口（与 NetworkMonitor 的窗口对齐）。 */
        const val DEBOUNCE_MS = 500L
    }

    /** 顺序取档用（只在恢复协程里单线程使用）。 */
    private var cursor = 0

    /** 第 [attempt] 次重试前应该等多久（含抖动）。attempt 从 1 开始。 */
    fun nextDelay(attempt: Int): Long {
        val n = attempt.coerceAtLeast(1)
        // 2 的指数：1,2,4,8,16,32…；shl 的位移量封顶避免溢出
        val exp = (n - 1).coerceAtMost(20)
        val base = minOf(maxDelayMs, baseDelayMs shl exp)
        val factor = 1.0 + (random.nextDouble() * 2.0 - 1.0) * jitterRatio
        // 上界仍受 maxDelayMs 约束：封顶档（30s）的抖动只向下（24s~30s），永不超封顶
        val low = base - (base * jitterRatio).toLong()
        val high = minOf(maxDelayMs, base + (base * jitterRatio).toLong())
        return (base * factor).toLong().coerceIn(low, high)
    }

    /** 顺序版本：取下一档（内部计数，1 → 2 → 3 …）。 */
    fun nextDelay(): Long = nextDelay(++cursor)

    /** 是否已超过重试上限（超了就该转 CoreFailed，停止自动重试）。 */
    fun exceeded(attempt: Int): Boolean = attempt > maxAttempts

    /** 一次成功连接 / 用户手动操作之后重置退避曲线。 */
    fun reset() {
        cursor = 0
    }

    /** 当前退避上限（恢复流程里「等网络」的单轮最长等待用）。 */
    val maxDelay: Long get() = maxDelayMs
}
