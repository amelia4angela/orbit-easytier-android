package com.easytier.jni

import org.json.JSONObject

// 2.7.2 JNI 使用 preserve_proto_field_names，同时兼容标准 protobuf JSON。
internal fun JSONObject.myNodeInfo() = optJSONObject("my_node_info") ?: optJSONObject("myNodeInfo")
internal fun JSONObject.virtualIpv4() = optJSONObject("virtual_ipv4") ?: optJSONObject("virtualIpv4")
internal fun JSONObject.networkLength() = optInt("network_length", optInt("networkLength", 24))
internal fun JSONObject.peerId() = optInt("peer_id", optInt("peerId", 0))
internal fun JSONObject.stunInfo() = optJSONObject("stun_info") ?: optJSONObject("stunInfo")
internal fun JSONObject.tunnelType() = optString("tunnel_type", optString("tunnelType", ""))

// PeerConnStats 的 uint64 通常是十进制字符串。Android optLong 会经 Double 损失精度。
internal fun JSONObject.statLong(key: String, alias: String): Long =
    optString(key).toLongOrNull() ?: optString(alias).toLongOrNull() ?: 0L
