// 自测桩：TomlUtils / ConfigState 生产代码引用了 Android 与 UI 层的少量符号，
// 脱离 App 编译时必须给出最小替身，否则 tools/toml-selftest 编不过（曾经因此长期失效）。
package com.easytier

/** AppLogger 在 Android 上写 logcat + 环形缓冲；自测里只要签名存在即可。 */
object AppLogger {
    fun d(tag: String, msg: String) {}
    fun i(tag: String, msg: String) {}
    fun w(tag: String, msg: String) {}
    fun e(tag: String, msg: String) {}
}
