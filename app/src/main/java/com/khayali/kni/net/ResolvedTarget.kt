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
    val resolverProfileId: Long? = null,
    val resolverProfileName: String? = null,
    val dnsTransport: String? = null,
)

data class OpenedConnection(
    val target: ResolvedTarget,
    val connectedIp: String,
    val socket: Socket,
)
