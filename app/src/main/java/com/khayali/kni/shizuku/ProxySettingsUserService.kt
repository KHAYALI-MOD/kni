package com.khayali.kni.shizuku

import android.os.RemoteException
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit

/**
 * Shizuku UserService. It runs with the shell identity and exposes only a
 * strict allow-list of Android global proxy settings. Caller input is never
 * interpreted as a shell command.
 */
@Keep
class ProxySettingsUserService : IProxySettingsUserService.Stub() {
    override fun getGlobal(key: String): String {
        validateKey(key)
        val output = execute("get", key)
        return if (output == "null") NULL_VALUE else output
    }

    override fun putGlobal(key: String, value: String) {
        validateKey(key)
        require(value.length <= MAX_VALUE_LENGTH && value.indexOf(0.toChar()) < 0) {
            "Proxy setting value is invalid or too long"
        }
        execute("put", key, value)
    }

    override fun deleteGlobal(key: String) {
        validateKey(key)
        execute("delete", key)
    }

    override fun destroy() {
        System.exit(0)
    }

    private fun validateKey(key: String) {
        if (key !in ALLOWED_KEYS) {
            throw SecurityException("Global setting is not in the proxy allow-list: " + key)
        }
    }

    private fun execute(operation: String, key: String, value: String? = null): String {
        require(operation == "get" || operation == "put" || operation == "delete")
        val command = mutableListOf(SETTINGS_BINARY, operation, "global", key)
        if (value != null) command += value
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw RemoteException("Android settings command timed out")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        if (process.exitValue() != 0) {
            throw RemoteException("Android settings command failed: " + output)
        }
        return output
    }

    companion object {
        private const val SETTINGS_BINARY = "/system/bin/settings"
        private const val COMMAND_TIMEOUT_SECONDS = 5L
        private const val MAX_VALUE_LENGTH = 1024
        const val NULL_VALUE = "__KNI_SETTING_NULL_4A6E__"
        private val ALLOWED_KEYS = setOf(
            "http_proxy",
            "global_http_proxy_host",
            "global_http_proxy_port",
            "global_http_proxy_exclusion_list",
            "global_proxy_pac_url",
        )
    }
}
