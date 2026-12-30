package io.github.maxjchuang.agentpocket

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class Server(val base: String, val token: String, val name: String = "") {
    val displayName: String get() = name.ifBlank {
        // 没有起名时用主机名（不带端口），短一点；完整 base 仍在「我的 → 电脑与连接」里显示
        runCatching { Uri.parse(base).host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: base.removePrefix("ws://").removePrefix("wss://").removePrefix("http://").removePrefix("https://").trimEnd('/')
    }
    val host: String get() = Uri.parse(base).host ?: base
    /** 同一台机器的稳定身份：token 不随 IP 变化；没有 token 时才退回名字/地址。 */
    val machineKey: String get() = token.ifBlank { name.ifBlank { base } }
}

/** 屏幕串流（内嵌 Moonlight）画质设置。bitrateKbps 与 Moonlight 一致用 kbps；codec = auto/h264/hevc。 */
data class MlConfig(
    val width: Int = 1280,
    val height: Int = 720,
    val fps: Int = 60,
    val bitrateKbps: Int = 15000,
    val codec: String = "auto",
) {
    val bitrateMbps: Int get() = bitrateKbps / 1000
}

/** 指向某个 Agent 某个主机上的一条会话。 */
data class SessionRef(val agent: String, val base: String, val sessionId: String)

/** 电脑页 AI 指令框的绑定：mode = current（跟随最近会话）或 bound（设置里指定）。 */
data class ComputerBind(val mode: String = "current", val agent: String = "", val base: String = "", val sessionId: String = "")

/** 电脑地址 + 口令的本地存储（SharedPreferences，JSON 数组）。 */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("codex_monitor", Context.MODE_PRIVATE)

    init {
        migrateLegacyHttp()
        collapseMachines()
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

    /**
     * 同一台机器（同一个 token）只保留一个地址；历史 IP 不再堆积。
     * 当前地址若在这组旧记录里，优先保留当前地址，否则保留第一条。
     */
    private fun collapseMachines() {
        val list = servers()
        if (list.size <= 1) return
        val curBase = prefs.getString("current", null)
        val groups = LinkedHashMap<String, Server>()
        for (s in list) {
            val key = s.machineKey
            val old = groups[key]
            if (old == null) {
                groups[key] = s
            } else {
                val chosen = if (s.base == curBase && old.base != curBase) s else old
                groups[key] = chosen.copy(name = old.name.ifBlank { s.name })
            }
        }
        val collapsed = groups.values.toList()
        if (collapsed.size != list.size) save(collapsed)
        if (!curBase.isNullOrBlank() && collapsed.none { it.base == curBase }) {
            val first = collapsed.firstOrNull()
            if (first != null) prefs.edit().putString("current", first.base).apply()
        }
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
        val key = s.machineKey
        val same = list.filter { it.machineKey == key }
        val name = s.name.ifBlank { same.firstOrNull { it.name.isNotBlank() }?.name ?: "" }
        // 同一台机器换 IP：替换旧地址，而不是再追加一条历史 IP。
        list.removeAll { it.machineKey == key }
        list.add(0, s.copy(name = name))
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
        val list = servers().map { if (it.machineKey == s.machineKey) it.copy(name = name) else it }
        save(list)
    }

    /** app-server 的 initialize 带 platformOs；只给没起名的机器一个默认称呼（Mac / Devbox / Windows）。 */
    fun autoName(s: Server, platformOs: String) {
        val label = when (platformOs.lowercase()) {
            "macos" -> "Mac"
            "linux" -> "Devbox"
            "windows" -> "Windows"
            else -> return
        }
        val list = servers().map {
            if (it.machineKey == s.machineKey && it.name.isBlank()) it.copy(name = label) else it
        }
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

    /* ---------- v2.9 的 UI 偏好 ---------- */

    /** 主机范围：`all` 或 Server.base。 */
    fun hostScope(): String = prefs.getString("host_scope", "all") ?: "all"
    fun setHostScope(v: String) { prefs.edit().putString("host_scope", v).apply() }

    /** 会话分组：time / project / workspace。 */
    fun group(): String = prefs.getString("sessions_group", "time") ?: "time"
    fun setGroup(v: String) { prefs.edit().putString("sessions_group", v).apply() }

    /** 会话排序：new / old。 */
    fun sort(): String = prefs.getString("sessions_sort", "new") ?: "new"
    fun setSort(v: String) { prefs.edit().putString("sessions_sort", v).apply() }

    /** 屏幕串流画质（分辨率/帧率/码率/编码）。 */
    fun mlConfig(): MlConfig = MlConfig(
        width = prefs.getInt("ml_width", 1280),
        height = prefs.getInt("ml_height", 720),
        fps = prefs.getInt("ml_fps", 60),
        bitrateKbps = prefs.getInt("ml_bitrate_kbps", 15000),
        codec = prefs.getString("ml_codec", "auto") ?: "auto",
    )
    fun setMlConfig(c: MlConfig) {
        prefs.edit().putInt("ml_width", c.width).putInt("ml_height", c.height).putInt("ml_fps", c.fps)
            .putInt("ml_bitrate_kbps", c.bitrateKbps).putString("ml_codec", c.codec).apply()
    }

    /** 电脑页 AI 指令框的绑定。 */
    fun computerBind(): ComputerBind {
        val raw = prefs.getString("computer_bind", null) ?: return ComputerBind()
        return try {
            val o = JSONObject(raw)
            ComputerBind(o.optString("mode", "current"), o.optString("agent", ""), o.optString("base", ""), o.optString("sessionId", ""))
        } catch (_: Exception) { ComputerBind() }
    }
    fun setComputerBind(b: ComputerBind) {
        prefs.edit().putString("computer_bind", JSONObject()
            .put("mode", b.mode).put("agent", b.agent).put("base", b.base).put("sessionId", b.sessionId).toString()).apply()
    }

    /** 最近正在聊的会话（电脑页「跟随当前会话」用）。 */
    fun lastSession(): SessionRef? {
        val raw = prefs.getString("last_session", null) ?: return null
        return try {
            val o = JSONObject(raw)
            val id = o.optString("sessionId", "")
            if (id.isBlank()) null else SessionRef(o.optString("agent", "codex"), o.optString("base", ""), id)
        } catch (_: Exception) { null }
    }
    fun setLastSession(r: SessionRef) {
        prefs.edit().putString("last_session", JSONObject()
            .put("agent", r.agent).put("base", r.base).put("sessionId", r.sessionId).toString()).apply()
    }

    /** 外观：system / light / dark。 */
    fun themeMode(): String = prefs.getString("theme_mode", "system") ?: "system"
    fun setThemeMode(v: String) { prefs.edit().putString("theme_mode", v).apply() }

    /** 当前 Agent：codex / dsh（本期只支持这两个）。 */
    fun agent(): String = prefs.getString("agent", "codex") ?: "codex"
    fun setAgent(v: String) { prefs.edit().putString("agent", v).apply() }

    /** 宿主机的 macOS 登录密码，用于手机指纹验证通过后在登录窗口自动输入解锁。仅存本机私有 SharedPreferences。 */
    fun hostPassword(): String = prefs.getString("host_password", "") ?: ""
    fun setHostPassword(v: String) { prefs.edit().putString("host_password", v).apply() }

    /** Moonlight 配对得到的 Sunshine 服务器证书（base64 的 X.509）。 */
    fun mlCert(base: String): String? = prefs.getString("ml_cert_$base", null)
    fun setMlCert(base: String, v: String) { prefs.edit().putString("ml_cert_$base", v).apply() }

    /** DSH 会话的本地标题（ACP session/list 不带标题）。 */
    fun dshTitles(): Map<String, String> {
        val raw = prefs.getString("dsh_titles", "{}") ?: "{}"
        return try {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { o.optString(it, "") }
        } catch (_: Exception) { emptyMap() }
    }
    fun setDshTitles(v: Map<String, String>) {
        val o = JSONObject()
        v.forEach { (k, value) -> o.put(k, value) }
        prefs.edit().putString("dsh_titles", o.toString()).apply()
    }

    /** 本地置顶（app-server 没有 section 或 section 不可用时兜底）。 */
    fun localPins(): Set<String> {
        val raw = prefs.getString("local_pins", "") ?: ""
        return raw.split(',').filter { it.isNotBlank() }.toSet()
    }
    fun setLocalPins(ids: Set<String>) {
        prefs.edit().putString("local_pins", ids.joinToString(",")).apply()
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
    return Server("$scheme://$host:$port", token, uri.getQueryParameter("name") ?: "")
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
