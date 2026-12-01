package com.khayali.kni.dns

data class DnsQueryResult(
    val queryName: String,
    val queryType: Int,
    val responseCode: Int,
    val answers: List<DnsResourceRecord>,
    val ttlSeconds: Long?,
    val profileId: Long?,
    val profileName: String,
    val resolverAddress: String,
    val transport: String,
    val elapsedMs: Long,
    val cacheHit: Boolean,
    val authenticatedData: Boolean,
    val validationStatus: String,
    val failureReason: String? = null,
) {
    val successful: Boolean get() = failureReason == null && responseCode == 0

    fun formattedAnswers(): String =
        answers.joinToString("\n") { "\${it.name} \${it.ttlSeconds} \${it.typeName} \${it.value}" }
}
