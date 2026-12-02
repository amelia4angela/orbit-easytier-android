/*
 * ACL 的业务层：把 UI 的结构化配置翻译成核心的 RPC，并负责热更新与回读。
 *
 * 为什么要这一层：UI 不该直接碰 EasyTierManager / JNI / 配置序列化。
 * 现在所有 ACL 的读写都过这里，测试也只测这里。
 *
 * ## 热更新链路的依据（已逐层核对核心源码）
 *
 *   PatchConfig RPC
 *     → config_patch.rs: patch_acl()
 *          acl.build()?                     校验
 *          config.set_acl(acl.acl)          写入配置对象
 *     → instance/mod.rs:970
 *          let reload_acl = snapshot().services.acl != config.services.acl;
 *          if reload_acl { ... }
 *     → peer_manager.rs: reload_acl()
 *          acl_filter.reload_rules(acl)     运行时重载，立即生效
 *
 * 所以改完规则不需要重启实例。
 *
 * ## JSON 编码格式的依据
 *
 * proto 用 pbjson 生成 serde（`acl.serde.rs` / `api.config.serde.rs`）：
 *  - 序列化输出 camelCase 键名 + 字符串枚举（"Allow"/"Drop"/"Inbound"…）
 *  - **反序列化同时接受 snake_case 键名 + 整数枚举**
 *    （生成的 visitor 里有 visit_i64 / visit_u64 → i32::try_from 分支）
 *
 * 这里统一用 snake_case + 整数：和内部模型（AclRule.action 就是 1/2）以及 TOML
 * 侧完全一致，省掉一层枚举名映射表，也就少一个出错点。
 */
package com.easytier.ui.acl

import com.easytier.ui.AclChain
import com.easytier.ui.AclConfig
import com.easytier.ui.AclGroup
import com.easytier.ui.AclRule
import com.easytier.jni.EasyTierManager
import org.json.JSONArray
import org.json.JSONObject

/** 热更新结果。 */
sealed interface AclApplyResult {
    /** 已推到运行中的实例，立即生效。 */
    data object Applied : AclApplyResult

    /** 实例没运行 —— 配置已存本地，下次启动生效。 */
    data object NotRunning : AclApplyResult

    /** 推给核心失败，带核心返回的错误原文。 */
    data class Failed(val message: String) : AclApplyResult
}

object AclRepository {

    // ═══════════════════════════════════════════════
    //  序列化（纯函数，可单测）
    // ═══════════════════════════════════════════════

    /** 单条规则 → acl.Rule 的 JSON。字段全写，避免依赖 proto 默认值。 */
    internal fun ruleToJson(rule: AclRule): JSONObject = JSONObject().apply {
        put("name", rule.name)
        put("description", rule.description)
        put("priority", rule.priority)
        put("enabled", rule.enabled)
        put("protocol", rule.protocol)
        put("ports", toArray(rule.ports))
        put("source_ips", toArray(rule.sourceIps))
        put("destination_ips", toArray(rule.destinationIps))
        put("source_ports", toArray(rule.sourcePorts))
        put("action", rule.action)
        put("rate_limit", rule.rateLimit)
        put("burst_limit", rule.burstLimit)
        put("stateful", rule.stateful)
        put("source_groups", toArray(rule.sourceGroups))
        put("destination_groups", toArray(rule.destinationGroups))
    }

    /** 单条链 → acl.Chain 的 JSON。 */
    internal fun chainToJson(chain: AclChain): JSONObject = JSONObject().apply {
        put("name", chain.name)
        put("description", chain.description)
        put("chain_type", chain.chainType)
        put("enabled", chain.enabled)
        put("default_action", chain.defaultAction)
        val rules = JSONArray()
        chain.rules.forEach { rules.put(ruleToJson(it)) }
        put("rules", rules)
    }

    /** 组 → acl.GroupInfo 的 JSON。 */
    internal fun groupToJson(group: AclGroup): JSONObject = JSONObject().apply {
        put("members", toArray(group.members))
        val declares = JSONArray()
        group.declares.forEach { d ->
            declares.put(
                JSONObject().apply {
                    put("group_name", d.groupName)
                    put("group_secret", d.groupSecret)
                }
            )
        }
        put("declares", declares)
    }

    /**
     * 整份 ACL → `acl.AclV1` 的 JSON。
     *
     * 注意这是**完整快照**：核心的 AclPatch 是整份替换（`acl.acl = Some(next)`），
     * 没有「追加一条规则」的接口，所以每次提交都必须带全量。
     */
    internal fun aclV1ToJson(acl: AclConfig): JSONObject = JSONObject().apply {
        val chains = JSONArray()
        acl.chains.forEach { chains.put(chainToJson(it)) }
        put("chains", chains)
        put("group", groupToJson(acl.group))
    }

    /** 构造 PatchConfig 请求体。 */
    fun buildPatchRequest(acl: AclConfig, instanceName: String): String {
        val aclMessage = JSONObject().put("acl_v1", aclV1ToJson(acl))
        val aclPatch = JSONObject().put("acl", aclMessage)
        val patch = JSONObject().put("acl", aclPatch)
        return JSONObject()
            .put("patch", patch)
            .put("instance", JSONObject().put("instance_selector", selector(instanceName)))
            .toString()
    }

    /** 构造 GetConfig 请求体。 */
    fun buildGetConfigRequest(instanceName: String): String =
        JSONObject().put("instance", JSONObject().put("instance_selector", selector(instanceName)))
            .toString()

    private fun selector(instanceName: String): JSONObject =
        JSONObject().put("name", instanceName)

    private fun toArray(values: List<String>): JSONArray {
        val arr = JSONArray()
        values.forEach { arr.put(it) }
        return arr
    }

    // ═══════════════════════════════════════════════
    //  与核心交互
    // ═══════════════════════════════════════════════

    /**
     * 把 ACL 推到运行中的实例。
     *
     * 调用方负责本地持久化（ConfigState 的变更本来就会落盘），这里只管热更新。
     * 顺序上先持久化再调这个：万一把核心改坏了，本地配置还在，重启能回到已知状态。
     */
    fun apply(acl: AclConfig): AclApplyResult {
        val mgr = EasyTierManager.getInstance()
        if (!mgr.isRunningInternal) return AclApplyResult.NotRunning
        val instance = mgr.currentInstanceNameInternal
        if (instance.isEmpty()) return AclApplyResult.NotRunning

        // enabled = false 表示「不启用 ACL」，此时必须推一份**空规则**，
        // 把核心中原本生效的规则清掉。
        //
        // 早先这里直接发 aclV1ToJson(acl)，不看 enabled —— 于是用户关掉 ACL 开关再
        // 点应用，核心里的旧规则照样留着继续过滤流量，UI 显示「已停用」但实际还在拦。
        // 这是最容易让人以为"规则删了"的坑。
        val effective = if (acl.enabled) acl else AclConfig(enabled = true)

        val payload = buildPatchRequest(effective, instance)
        val error = mgr.patchAcl(payload)
        return if (error == null) AclApplyResult.Applied else AclApplyResult.Failed(error)
    }
}
