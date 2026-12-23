package io.github.maxjchuang.agentpocket

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class ApiException(message: String, val status: Int = 0) : Exception(message)

/**
 * 只剩 HTTP 的一个用途：devbox 上的「地址看门狗」（/lookup、/update）。
 * 会话数据已经不经过 codex_ctl 的 HTTP 桥了 —— 走 AppServerApi（codex app-server 的 WebSocket 协议）。
 */
object Api {

    private fun call(
        base: String,
        token: String?,
        method: String,
        path: String,
        body: JSONObject? = null,
        timeoutMs: Int = 15_000,
        connectMs: Int = 3_000,
    ): JSONObject {
        val url = URL(base.trimEnd('/') + path)
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = connectMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Accept", "application/json")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                conn.setFixedLengthStreamingMode(bytes.size)
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optString("error", "") } catch (_: Exception) { "" }
                throw ApiException(msg.ifBlank { "HTTP $code" }, code)
            }
            val json = JSONObject(text)
            if (!json.optBoolean("ok", true)) throw ApiException(json.optString("error", "请求失败"), code)
            return json
        } finally {
            conn.disconnect()
        }
    }

    /* ---------- devbox 上的「地址看门狗」：Mac 报 IP，手机查/改 ---------- */

    suspend fun watchdogLookup(watchdogUrl: String, token: String, name: String = "mac"): WatchdogRecord =
        withContext(Dispatchers.IO) {
            val j = call(watchdogUrl, token, "GET", "/lookup?name=$name", timeoutMs = 8000, connectMs = 3000)
            parseWatchdog(j)
        }

    suspend fun watchdogUpdate(watchdogUrl: String, token: String, ip: String, name: String = "mac"): WatchdogRecord =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("name", name).put("ip", ip.trim())
            val j = call(watchdogUrl, token, "POST", "/update", body, timeoutMs = 8000, connectMs = 3000)
            WatchdogRecord(ip = j.str("ip"), updatedAt = j.long("updatedAt"), source = "phone", ageSec = 0)
        }
}

/** devbox 看门狗返回的一条记录：Mac 现在的 IP + 它报告的服务端口（codex = app-server 的 WS 端口）。 */
data class WatchdogRecord(
    val ip: String = "",
    val hostname: String = "",
    val codexPort: Int = 3199,
    val sunshinePort: Int = 47990,
    val updatedAt: Long = 0,
    val ageSec: Long = 0,
    val source: String = "",
)

private fun parseWatchdog(j: JSONObject): WatchdogRecord {
    val ports = j.optJSONObject("ports")
    return WatchdogRecord(
        ip = j.str("ip"),
        hostname = j.str("hostname"),
        codexPort = ports?.optInt("codex", 3199) ?: 3199,
        sunshinePort = ports?.optInt("sunshine", 47990) ?: 47990,
        updatedAt = j.long("updatedAt"),
        ageSec = j.long("ageSec"),
        source = j.str("source"),
    )
}
