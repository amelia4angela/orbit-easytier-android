package com.easytier.jni

/** EasyTier JNI 接口类 */
object EasyTierJNI {
    init {
        System.loadLibrary("easytier_android_jni")
    }

    /** 设置 TUN 文件描述符 */
    @JvmStatic external fun setTunFd(instanceName: String, fd: Int): Int

    /** 解析配置字符串 (TOML) */
    @JvmStatic external fun parseConfig(config: String): Int

    /** 运行网络实例 */
    @JvmStatic external fun runNetworkInstance(config: String): Int

    /** 保留指定实例，停止其他 */
    @JvmStatic external fun retainNetworkInstance(instanceNames: Array<String>?): Int

    /** 收集网络信息 JSON */
    @JvmStatic external fun collectNetworkInfos(maxLength: Int): String?

    @JvmStatic external fun getLastError(): String?

    // ── RPC 调用（2.7.1 新增能力）────────────────────────────────────────
    /**
     * 调用 EasyTier 内部 RPC，请求/响应都是 protobuf 的 JSON 形式。
     *
     * 能拿到 [collectNetworkInfos] 给不了的细节：每个 peer 的隧道类型
     * （`PeerConnInfo.tunnel`）、丢包率（`loss_rate`）、连接级流量统计
     * （`stats`），以及本机的 NAT 类型（`NodeInfo.stun_info`）和核心版本
     * （`NodeInfo.version`）。
     *
     * @param serviceName 服务名，例如 `api.instance.PeerManageRpc`
     * @param methodName  方法名，例如 `ListPeer`（snake_case 也认）
     * @param domainName  仅 TcpProxyRpc 用，传 null 默认 tcp
     * @param payloadJson protobuf JSON 请求体，**必须自己带上 instance 选择器**
     * @return protobuf JSON 响应体；失败返回 null 并抛异常
     */
    @JvmStatic
    external fun callJsonRpc(
        serviceName: String,
        methodName: String,
        domainName: String?,
        payloadJson: String
    ): String?

    /** 便捷重载：不需要 domainName 的 RPC。 */
    @JvmStatic
    fun callJsonRpc(serviceName: String, methodName: String, payloadJson: String): String? =
        callJsonRpc(serviceName, methodName, null, payloadJson)

    // ── Convenience wrappers (official EasyTierManager pattern) ──

    /** 停止所有网络实例 */
    @JvmStatic
    fun stopAllInstances(): Int {
        return retainNetworkInstance(null)
    }

    /** 只保留一个实例（停止其他所有） */
    @JvmStatic
    fun retainSingleInstance(instanceName: String): Int {
        return retainNetworkInstance(arrayOf(instanceName))
    }
}
