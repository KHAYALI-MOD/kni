package com.khayali.kni.net

import java.net.Socket

data class ResolvedTarget(
    val originalHostname: String,
    val port: Int,
    val resolvedIp: String,
    val allIps: List<String>,
    val source: ResolutionSource,
    val winningRuleId: Long? = null,
    val resolutionReason: String,
)

data class OpenedConnection(
    val target: ResolvedTarget,
    val connectedIp: String,
    val socket: Socket,
)
