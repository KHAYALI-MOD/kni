package com.khayali.kni.net

import java.io.IOException

class ResolutionException(message: String, cause: Throwable? = null) : IOException(message, cause)

class UpstreamConnectException(
    hostname: String,
    port: Int,
    causes: List<Throwable>,
) : IOException(
    "Could not connect to $hostname:$port (${causes.size} address attempt(s))",
    causes.lastOrNull(),
)
