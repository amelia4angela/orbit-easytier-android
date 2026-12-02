package com.easytier.ui.acl

import com.easytier.ui.AclAction
import com.easytier.ui.AclChain
import com.easytier.ui.AclChainType
import com.easytier.ui.AclConfig
import com.easytier.ui.AclGroup
import com.easytier.ui.AclGroupDeclare
import com.easytier.ui.AclProtocol
import com.easytier.ui.AclRule
import com.easytier.ui.AclToml
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 把各种 ACL 配置经 [AclToml.toToml] 生成真实的 TOML 文件，落到 `build/acl-samples/`。
 *
 * 这些文件接着会被拷到装了 easytier-core 2.7.1 的机器上跑
 * `easytier-core --check-config -c <file>` —— 由**核心自己的解析器**来判断我们生成的
 * 格式对不对。单测只能证明"我们自洽"，这一步才能证明"核心认"。
 *
 * 每个文件都补齐了核心要求的网络字段（instance_name/network_name/network_secret），
 * 否则会先因为缺字段失败，掩盖 ACL 部分的问题。
 */
class AclCoreSampleWriterTest {

    private val outDir = File("build/acl-samples").apply { mkdirs() }

    /** 核心解析配置文件时必须存在的网络字段。 */
    private val networkPreamble = """
        instance_name = "acl-sample"
        hostname = "acl-sample"
        network_name = "acl-check-only"
        network_secret = "check-only-secret"
    """.trimIndent()

    private fun write(name: String, acl: AclConfig) {
        val body = AclToml.toToml(acl)
        File(outDir, "$name.toml").writeText(
            networkPreamble + "\n\n" + body + if (body.endsWith("\n")) "" else "\n"
        )
    }

    @Test
    fun `write all samples`() {
        // ① 基础：入站链 + 一条放行规则 + 默认拒绝
        write(
            "01-basic-inbound",
            AclConfig(
                enabled = true,
                chains = listOf(
                    AclChain(
                        name = "inbound-protect",
                        description = "基本入站保护",
                        chainType = AclChainType.INBOUND,
                        enabled = true,
                        defaultAction = AclAction.DROP,
                        rules = listOf(
                            AclRule(
                                name = "allow-lan",
                                description = "放行局域网",
                                enabled = true,
                                priority = 1000,
                                protocol = AclProtocol.ANY,
                                sourceIps = listOf("10.144.144.0/24"),
                                action = AclAction.ALLOW,
                            )
                        ),
                    )
                ),
            )
        )

        // ② 全字段：15 个字段全部非默认值
        write(
            "02-all-fields",
            AclConfig(
                enabled = true,
                chains = listOf(
                    AclChain(
                        name = "forward-gate",
                        description = "转发链全字段",
                        chainType = AclChainType.FORWARD,
                        enabled = true,
                        defaultAction = AclAction.ALLOW,
                        rules = listOf(
                            AclRule(
                                name = "all-fields",
                                description = "所有字段都填",
                                enabled = true,
                                priority = 65535,
                                protocol = AclProtocol.TCP,
                                ports = listOf("80", "443", "8000-8100"),
                                sourceIps = listOf("10.0.0.0/24", "192.168.1.5/32"),
                                destinationIps = listOf("10.144.144.1/32"),
                                sourcePorts = listOf("1024-65535"),
                                sourceGroups = listOf("staff"),
                                destinationGroups = listOf("admin"),
                                action = AclAction.DROP,
                                rateLimit = 1000,
                                burstLimit = 200,
                                stateful = true,
                            )
                        ),
                    )
                ),
            )
        )

        // ③ 同类型多链（验证核心允许 chain_type 重复）
        write(
            "03-multi-chain-same-type",
            AclConfig(
                enabled = true,
                chains = listOf(
                    AclChain(
                        name = "inbound-a",
                        chainType = AclChainType.INBOUND,
                        defaultAction = AclAction.ALLOW,
                        rules = listOf(AclRule(name = "r-a", sourceIps = listOf("10.0.0.1/32"))),
                    ),
                    AclChain(
                        name = "inbound-b",
                        chainType = AclChainType.INBOUND,
                        defaultAction = AclAction.DROP,
                        rules = listOf(AclRule(name = "r-b", sourceIps = listOf("10.0.0.2/32"))),
                    ),
                    AclChain(
                        name = "outbound",
                        chainType = AclChainType.OUTBOUND,
                        defaultAction = AclAction.ALLOW,
                    ),
                ),
            )
        )

        // ④ 组：声明 + 加入 + 规则引用组
        write(
            "04-groups",
            AclConfig(
                enabled = true,
                chains = listOf(
                    AclChain(
                        name = "group-gate",
                        chainType = AclChainType.INBOUND,
                        defaultAction = AclAction.DROP,
                        rules = listOf(
                            AclRule(
                                name = "allow-staff",
                                sourceGroups = listOf("staff"),
                                action = AclAction.ALLOW,
                            ),
                            AclRule(
                                name = "deny-admin",
                                destinationGroups = listOf("admin"),
                                action = AclAction.DROP,
                            ),
                        ),
                    )
                ),
                group = AclGroup(
                    members = listOf("staff"),
                    declares = listOf(
                        AclGroupDeclare("staff", "staff-secret"),
                        AclGroupDeclare("admin", "admin-secret"),
                    ),
                ),
            )
        )

        // ⑤ 只有组、没有链（验证 group 单独存在时也合法）
        write(
            "05-group-only",
            AclConfig(
                enabled = true,
                chains = emptyList(),
                group = AclGroup(
                    members = emptyList(),
                    declares = listOf(AclGroupDeclare("solo", "solo-secret")),
                ),
            )
        )

        // ⑥ 六种协议全覆盖
        write(
            "06-all-protocols",
            AclConfig(
                enabled = true,
                chains = listOf(
                    AclChain(
                        name = "proto-cover",
                        chainType = AclChainType.INBOUND,
                        defaultAction = AclAction.ALLOW,
                        rules = listOf(
                            AclRule(name = "p-any", protocol = AclProtocol.ANY),
                            AclRule(name = "p-tcp", protocol = AclProtocol.TCP, ports = listOf("22")),
                            AclRule(name = "p-udp", protocol = AclProtocol.UDP, ports = listOf("53")),
                            AclRule(name = "p-icmp", protocol = AclProtocol.ICMP),
                            AclRule(name = "p-icmpv6", protocol = AclProtocol.ICMPV6),
                        ),
                    )
                ),
            )
        )

        // ⑦ 特殊字符：描述里带引号/反斜杠/中文，验证转义
        write(
            "07-escaping",
            AclConfig(
                enabled = true,
                chains = listOf(
                    AclChain(
                        name = """chain"with\quote""",
                        description = "中文描述 + 引号\" + 反斜杠\\",
                        chainType = AclChainType.OUTBOUND,
                        defaultAction = AclAction.ALLOW,
                        rules = listOf(
                            AclRule(name = """rule"1""", description = "含引号的规则")
                        ),
                    )
                ),
            )
        )

        val files = outDir.listFiles { f -> f.extension == "toml" } ?: emptyArray()
        assertTrue("应该写出 7 个样例，实际 ${files.size}", files.size == 7)
        files.forEach { f ->
            val t = f.readText()
            assertTrue("${f.name} 应含 acl 段", t.contains("[acl"))
            assertFalse("${f.name} 不该出现字符串枚举", t.contains("= \"Inbound\""))
        }
        println("样例目录: ${outDir.absolutePath}")
        files.sortedBy { it.name }.forEach {
            println("  ${it.name}  ${it.length()} B")
        }
    }
}
