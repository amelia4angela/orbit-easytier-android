import com.easytier.net.RecoveryPolicy
import kotlin.random.Random

/**
 * 退避曲线自测：直接编译仓库里的 net/RecoveryPolicy.kt（不复制逻辑），
 * 打印 1..8 档的实际返回值 + 每档的抖动区间。
 */
fun baseOf(attempt: Int): Long {
    val exp = (attempt - 1).coerceAtMost(20)
    return minOf(30_000L, 1_000L shl exp)
}

fun main() {
    println("== 固定种子 seed=42（可复现）==")
    val fixed = RecoveryPolicy(random = Random(42))
    for (i in 1..10) {
        println("nextDelay($i) = ${fixed.nextDelay(i)} ms   (base ${baseOf(i)} ms)")
    }
    println("exceeded(8) = ${fixed.exceeded(8)}   exceeded(9) = ${fixed.exceeded(9)}")

    println()
    println("== 每档抖动区间（各采样 200 次，±20%）==")
    println("attempt | base(ms) | min | max | avg")
    for (i in 1..8) {
        val p = RecoveryPolicy(random = Random(i * 7919))
        var min = Long.MAX_VALUE
        var max = 0L
        var sum = 0L
        repeat(200) {
            val d = p.nextDelay(i)
            if (d < min) min = d
            if (d > max) max = d
            sum += d
        }
        println("$i | ${baseOf(i)} | $min | $max | ${sum / 200}")
    }

    println()
    println("== 断线恢复总耗时估算（无抖动、无提前唤醒）==")
    var total = 0L
    for (i in 1..8) {
        total += baseOf(i)
        println("第 $i 次失败后等 ${baseOf(i)} ms，累计等待 $total ms")
    }
    println("8 次全部失败累计等待 ${total} ms ≈ ${total / 1000}s，之后转 CoreFailed 停止自动重试")

    println()
    println("== reset() 行为 ==")
    val r = RecoveryPolicy(random = Random(1))
    println("顺序取值 attempt1=${r.nextDelay()} attempt2=${r.nextDelay()}")
    r.reset()
    println("reset() 后再次顺序取值 attempt1=${r.nextDelay()}")
}
