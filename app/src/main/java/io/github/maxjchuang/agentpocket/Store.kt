package io.github.maxjchuang.agentpocket

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class Server(val base: String, val token: String, val name: String = "") {
    val displayName: String get() = name.ifBlank {
        base.removePrefix("ws://").removePrefix("wss://").removePrefix("http://").removePrefix("https://").trimEnd('/')
    }
    val host: String get() = Uri.parse(base).host ?: base
}

/** 电脑地址 + 口令的本地存储（SharedPreferences，JSON 数组）。 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("codex_monitor", Context.MODE_PRIVATE)

    init {
        migrateLegacyHttp()
        // 从旧版 WebView App 迁过来：它把上次地址存在 last_url 里（带 ?token=）。
        // 同一个 prefs 名、同一个包名，覆盖安装后直接沿用，不用重新扫码。
        if (servers().isEmpty()) {
            val last = prefs.getString("last_url", null)
            if (!last.isNullOrBlank()) {
                parseServerUrl(last)?.let { add(it) }
            }
        }
    }

    fun servers(): List<Server> {
        val raw = prefs.getString("servers", null) ?: return emptyList()
        val out = ArrayList<Server>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val base = o.optString("base", "")
                if (base.isNotEmpty()) out.add(Server(base, o.optString("token", ""), o.optString("name", "")))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun save(list: List<Server>) {
        val arr = JSONArray()
        for (s in list) arr.put(JSONObject().put("base", s.base).put("token", s.token).put("name", s.name))
        prefs.edit().putString("servers", arr.toString()).apply()
    }

    fun current(): Server? {
        val base = prefs.getString("current", null) ?: return null
        return servers().firstOrNull { it.base == base }
    }

    fun add(s: Server) {
        val list = servers().toMutableList()
        val idx = list.indexOfFirst { it.base == s.base }
        if (idx >= 0) {
            list[idx] = s.copy(name = s.name.ifBlank { list[idx].name })
        } else {
            list.add(0, s)
        }
        save(list)
        prefs.edit().putString("current", s.base).apply()
    }

    fun setCurrent(base: String) {
        prefs.edit().putString("current", base).apply()
    }

    fun remove(base: String) {
        val list = servers().filter { it.base != base }
        save(list)
        if (prefs.getString("current", null) == base) {
            prefs.edit().putString("current", list.firstOrNull()?.base ?: "").apply()
        }
    }

    fun rename(s: Server, name: String) {
        val list = servers().map { if (it.base == s.base) it.copy(name = name) else it }
        save(list)
    }

    /**
     * 旧版存的是 codex_ctl 的 HTTP 桥（http://…:3082）；现在直连 app-server 的 WebSocket（ws://…:3199）。
     * 覆盖安装后自动把保存的地址改过去，token 不变。
     */
    private fun migrateLegacyHttp() {
        val list = servers()
        if (list.isEmpty()) return
        var changed = false
        val next = list.map { s ->
            if (s.base.startsWith("http://") || s.base.startsWith("https://")) {
                val host = try { Uri.parse(s.base).host } catch (_: Exception) { null }
                if (host != null) {
                    changed = true
                    return@map s.copy(base = "ws://$host:3199")
                }
            }
            s
        }
        if (changed) save(next)
        val cur = prefs.getString("current", null)
        if (cur != null && (cur.startsWith("http://") || cur.startsWith("https://"))) {
            val host = try { Uri.parse(cur).host } catch (_: Exception) { null }
            if (host != null) prefs.edit().putString("current", "ws://$host:3199").apply()
        }
    }

    fun watchdogUrl(): String = prefs.getString("watchdog_url", "") ?: ""

    fun setWatchdogUrl(url: String) {
        prefs.edit().putString("watchdog_url", url).apply()
    }
}

/** 扫码 / 粘贴来的地址：`ws://ip:3199/?token=xxx` → Server；旧的 http://…:3082 也认。 */
fun parseServerUrl(raw: String): Server? {
    var v = raw.trim()
    if (v.isEmpty()) return null
    if (!Regex("^[a-zA-Z]+://").containsMatchIn(v)) v = "ws://$v"
    val uri = try { Uri.parse(v) } catch (_: Exception) { return null }
    val host = uri.host ?: return null
    val scheme = if (uri.scheme == "wss" || uri.scheme == "https") "wss" else "ws"
    val port = if (uri.port > 0) uri.port else 3199
    val token = uri.getQueryParameter("token") ?: ""
    if (token.isEmpty()) return null
    return Server("$scheme://$host:$port", token)
}

/** 把只有 host 的地址（不带 token）规范成 base。 */
fun normalizeBase(raw: String): String? {
    var v = raw.trim()
    if (v.isEmpty()) return null
    if (!Regex("^[a-zA-Z]+://").containsMatchIn(v)) v = "ws://$v"
    val uri = try { Uri.parse(v) } catch (_: Exception) { return null }
    val host = uri.host ?: return null
    val scheme = if (uri.scheme == "wss" || uri.scheme == "https") "wss" else "ws"
    val port = if (uri.port > 0) uri.port else 3199
    return "$scheme://$host:$port"
}
