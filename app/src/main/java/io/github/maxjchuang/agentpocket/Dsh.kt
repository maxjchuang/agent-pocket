package io.github.maxjchuang.agentpocket

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** DeepSeek Harness（DSH）的一条持久会话；ACP session/list 只给 id/cwd。 */
data class DshSession(val id: String, val cwd: String) {
    val project: String get() = cwd.trimEnd('/').substringAfterLast('/').ifBlank { "会话" }
}

data class DshMessage(
    val id: String,
    val role: String,          // user / agent / thought / tool
    val text: String,
    val kind: String = "text",
    val detail: String = "",
    val status: String = "",
)

data class DshPermission(
    val requestId: Int,
    val sessionId: String,
    val toolCallId: String,
    val title: String,
    val options: List<Pair<String, String>>,   // optionId → 中文按钮名
)

data class DshConv(
    val messages: List<DshMessage> = emptyList(),
    val running: Boolean = false,
    val pending: List<DshPermission> = emptyList(),
    val error: String? = null,
    val usage: String? = null,
)

/**
 * DeepSeek Harness 的 ACP 客户端（v2.9.1）。
 * 宿主机的 `dsh --profile acp` 是随安装自带的标准 ACP stdio server；
 * 经由现有 Codex app-server 的 command/exec（非 tty、streamStdin/streamStdoutStderr）起子进程。
 */
object Dsh {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var connecting by mutableStateOf(false); private set
    var connected by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var loadingSessions by mutableStateOf(false); private set
    var modelLabel by mutableStateOf<String?>(null); private set
    var titlesLoading by mutableStateOf(false); private set

    var store: Store? = null

    val sessions = mutableStateListOf<DshSession>()
    val convs = mutableStateMapOf<String, DshConv>()
    val titles = mutableStateMapOf<String, String>()
    val historyLoading = mutableStateMapOf<String, Boolean>()
    val historyError = mutableStateMapOf<String, String>()
    private val hostRunning = mutableStateMapOf<String, Boolean>()

    private var serverRef: Server? = null
    private var serverKey: String? = null
    private var pid: String? = null
    private var nextReq = 0
    private var nextLocal = 0
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val active = mutableSetOf<String>()
    /** Sessions whose exclusive writer is the DSH desktop host (ACP resume failed with active write handle). */
    private val hostOwned = mutableSetOf<String>()
    private var lineBuf = StringBuilder()

    /** app-server 的 command/exec 不继承登录 shell 的 PATH；补上 pnpm / nvm 常见位置再 exec。 */
    private const val PATH_SETUP = "for d in \"\$HOME/Library/pnpm\" \"\$HOME/.local/share/pnpm\" \"\$HOME/.local/bin\" /opt/homebrew/bin /usr/local/bin /usr/local/share/nvm/current/bin \$HOME/.nvm/versions/node/*/bin; do [ -d \"\$d\" ] && PATH=\"\$d:\$PATH\"; done; export PATH;"

    private fun keyOf(s: Server) = s.base + "|" + s.token

    /** 切到 DeepSeek Harness 时调用；同一台主机重复调用是空操作。 */
    fun ensureConnected(s: Server) {
        val k = keyOf(s)
        if (serverKey == k && (connected || connecting)) return
        serverKey = k
        serverRef = s
        pid = null
        lineBuf = StringBuilder()
        connected = false
        error = null
        connecting = true
        active.clear()
        hostOwned.clear()
        hostRunning.clear()
        historyLoading.clear()
        historyError.clear()
        pending.values.forEach { it.cancel() }
        pending.clear()
        scope.launch { connect(s) }
    }

    /** AppServer 重连 / 切主机时丢掉旧 ACP 进程状态。 */
    fun reset() {
        serverKey = null
        serverRef = null
        pid = null
        connected = false
        connecting = false
        active.clear()
        hostOwned.clear()
        hostRunning.clear()
        historyLoading.clear()
        historyError.clear()
        pending.values.forEach { it.cancel() }
        pending.clear()
        lineBuf = StringBuilder()
    }

    private fun msg(e: Throwable) = e.message?.takeIf { it.isNotBlank() } ?: "DeepSeek Harness 连接失败"

    private suspend fun connect(s: Server) {
        val myPid = "dsh-" + UUID.randomUUID().toString().take(8)
        try {
            pid = myPid
            store?.dshTitles()?.let { saved -> saved.forEach { (k, v) -> if (v.isNotBlank()) titles[k] = v } }
            lineBuf = StringBuilder()
            scope.launch { readerLoop(s, myPid) }
            scope.launch {
                try {
                    AppServer.startPipe(s, myPid, listOf("/bin/bash", "-lc", PATH_SETUP + " exec dsh --profile acp"))
                    if (pid == myPid) onProcessExit("DSH ACP 已退出")
                } catch (e: Exception) {
                    if (pid == myPid) onProcessExit(msg(e))
                }
            }
            delay(700)
            val init = request("initialize", JSONObject()
                .put("protocolVersion", 1)
                .put("clientCapabilities", JSONObject()
                    .put("fs", JSONObject().put("readTextFile", false).put("writeTextFile", false))
                    .put("terminal", false))
                .put("clientInfo", JSONObject().put("name", "agent-pocket").put("version", "2.9.1")), 20_000)
            val info = init.optJSONObject("agentInfo")
            if (info == null || !init.has("protocolVersion")) throw Exception("DSH ACP 握手失败")
            connected = true
            refreshSessions()
        } catch (e: Exception) {
            if (pid == myPid) { error = msg(e); connected = false }
            try { AppServer.terminateTty(s, myPid) } catch (_: Exception) {}
        } finally {
            connecting = false
        }
    }

    private fun onProcessExit(reason: String) {
        if (connected || connecting) error = reason
        connected = false
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val en = it.next()
            en.value.cancel()
            it.remove()
        }
    }

    private suspend fun readerLoop(s: Server, myPid: String) {
        var pos = 0
        while (scope.isActive && pid == myPid) {
            val out = AppServer.execOutput[myPid] ?: ""
            if (out.length > pos) {
                val chunk = out.substring(pos)
                pos = out.length
                lineBuf.append(chunk)
                var nl = lineBuf.indexOf("\n")
                while (nl >= 0) {
                    val line = lineBuf.substring(0, nl)
                    lineBuf.delete(0, nl + 1)
                    processLine(line)
                    nl = lineBuf.indexOf("\n")
                }
            }
            delay(50)
        }
    }

    private fun processLine(raw: String) {
        val t = raw.trim()
        if (!t.startsWith("{")) return
        val m = try { JSONObject(t) } catch (_: Exception) { return }
        val method = m.optString("method", "")
        val idVal = m.opt("id")
        if (method.isNotEmpty()) {
            val params = m.optJSONObject("params") ?: JSONObject()
            if (idVal != null && idVal != JSONObject.NULL) {
                when (method) {
                    "session/request_permission" -> handlePermission(idVal, params)
                    else -> sendRaw(JSONObject().put("jsonrpc", "2.0").put("id", idVal)
                        .put("error", JSONObject().put("code", -32601).put("message", "not supported")))
                }
            } else if (method == "session/update") {
                handleUpdate(params)
            }
            return
        }
        val idNum = (idVal as? Number)?.toInt() ?: -1
        pending.remove(idNum)?.complete(m)
    }

    private fun sendRaw(o: JSONObject) {
        val s = serverRef ?: return
        val p = pid ?: return
        scope.launch { try { AppServer.writeTty(s, p, o.toString() + "\n") } catch (_: Exception) { } }
    }

    private suspend fun request(method: String, params: JSONObject, timeoutMs: Long = 30_000): JSONObject {
        val id = synchronized(this) { ++nextReq }
        val fut = CompletableDeferred<JSONObject>()
        pending[id] = fut
        sendRaw(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params))
        val m = try {
            withTimeout(timeoutMs) { fut.await() }
        } catch (e: TimeoutCancellationException) {
            pending.remove(id)
            throw Exception("$method 超时")
        }
        val err = m.optJSONObject("error")
        if (err != null) {
            val detail = err.optJSONObject("data")?.optString("details", "") ?: ""
            val base = err.optString("message", "$method 失败")
            throw Exception(if (detail.isNotBlank()) "$base：$detail" else base)
        }
        return m.optJSONObject("result") ?: JSONObject()
    }

    /* ---------------- 会话列表 ---------------- */

    suspend fun refreshSessions() {
        if (!connected) return
        loadingSessions = true
        try {
            val res = request("session/list", JSONObject(), 20_000)
            val arr = res.optJSONArray("sessions") ?: JSONArray()
            val list = ArrayList<DshSession>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("sessionId", "")
                if (id.isEmpty()) continue
                list.add(DshSession(id, o.optString("cwd", "")))
            }
            sessions.clear(); sessions.addAll(list)
            // ACP session/list 会过滤掉 DSH 桌面版当前已加载/活跃的会话；
            // 通过桌面版 host API 的 session/list 补上（含“CodeX 桌面版监控插件”这类当前会话）。
            val srv = serverRef
            if (srv != null) scope.launch { mergeHostSessions(srv, list) }
            // 标题（DSH 持久日志里有 session/title，ACP 不暴露；在宿主机只读扫一遍）
            scope.launch { fetchTitles(serverRef ?: return@launch, list) }
        } catch (e: Exception) {
            error = msg(e)
        } finally {
            loadingSessions = false
        }
    }

    /**
     * 打开会话时回放历史：DSH ACP 没有 session/load，只能通过桌面版 host 的
     * session/events 读取最近消息（包含 user/assistant/tool/thought）。
     */
    suspend fun loadHistory(server: Server, sessionId: String) {
        if (historyLoading[sessionId] == true) return
        if (!convs[sessionId]?.messages.isNullOrEmpty()) return
        historyLoading[sessionId] = true
        historyError.remove(sessionId)
        try {
            val j = HostGuard.dshHistory(server, sessionId)
            if (!j.optBoolean("ok", false)) {
                historyError[sessionId] = j.optString("error", "").ifBlank { "读取历史失败" }
                return
            }
            val arr = j.optJSONArray("messages") ?: JSONArray()
            val hist = ArrayList<DshMessage>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val role = o.optString("role", "")
                val text = o.optString("text", "")
                val detail = o.optString("detail", "")
                if (id.isBlank() || role.isBlank() || (text.isBlank() && detail.isBlank())) continue
                hist.add(DshMessage(id, role, text, detail = detail, status = o.optString("status", "")))
            }
            if (hist.isEmpty()) {
                historyError[sessionId] = "没有可显示的历史消息"
                return
            }
            val cur = convs[sessionId]?.messages ?: emptyList()
            val ids = cur.map { it.id }.toSet()
            val merged = ArrayList<DshMessage>()
            for (m in hist) if (m.id !in ids) merged.add(m)
            merged.addAll(cur)
            updateConv(sessionId) { it.copy(messages = merged, error = null) }
        } catch (e: Exception) {
            historyError[sessionId] = msg(e)
        } finally {
            historyLoading[sessionId] = false
        }
    }

    /** 把 DSH 桌面版顶层未归档会话（含活跃/被独占的）合并进 Agent Pocket 的 DSH 列表。 */
    private suspend fun mergeHostSessions(s: Server, acpList: List<DshSession>) {
        try {
            val j = HostGuard.dshSessions(s)
            if (!j.optBoolean("ok", false)) return
            val arr = j.optJSONArray("sessions") ?: return
            if (arr.length() == 0) return
            val host = ArrayList<DshSession>()
            val hostIds = HashSet<String>()
            hostRunning.clear()
        historyLoading.clear()
        historyError.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isBlank()) continue
                val cwd = o.optString("cwd", "")
                host.add(DshSession(id, cwd)); hostIds.add(id)
                val title = o.optString("title", "")
                if (title.isNotBlank()) titles[id] = title
                hostRunning[id] = o.optBoolean("running", false)
            }
            if (host.isEmpty()) return
            val merged = ArrayList<DshSession>()
            merged.addAll(host)
            for (a in acpList) if (!hostIds.contains(a.id)) merged.add(a)
            sessions.clear(); sessions.addAll(merged)
            try { store?.setDshTitles(titles.toMap()) } catch (_: Exception) { }
        } catch (_: Exception) {
        }
    }

    private suspend fun fetchTitles(s: Server, list: List<DshSession>) {
        if (list.isEmpty()) return
        titlesLoading = true
        try {
            val ids = list.take(30).joinToString(",") { it.id }
            val script = "python3 - <<'PY'\n" +
                "import os,glob,subprocess,json\n" +
                "ids = '$ids'.split(',')\n" +
                "for sid in ids:\n" +
                "    fs = glob.glob(os.path.expanduser('~/.dsh/sessions/*/' + sid + '/session.v4.jsonl.zstd'))\n" +
                "    if not fs: continue\n" +
                "    try:\n" +
                "        p = subprocess.Popen(['zstd','-dc',fs[0]], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)\n" +
                "        title = ''\n" +
                "        for line in p.stdout:\n" +
                "            if b'\"session/title\"' in line:\n" +
                "                try: title = json.loads(line.decode('utf-8','ignore')).get('data',{}).get('title','')\n" +
                "                except Exception: pass\n" +
                "                if title: break\n" +
                "        p.terminate()\n" +
                "        if title: print(sid + '\\t' + title.replace('\\n',' '))\n" +
                "    except Exception: pass\n" +
                "PY"
            val tmp = "dsh-titles-" + UUID.randomUUID().toString().take(6)
            try {
                AppServer.startPipe(s, tmp, listOf("/bin/bash", "-lc", PATH_SETUP + " " + script))
                val out = AppServer.execOutput[tmp] ?: ""
                for (line in out.lines()) {
                    val tab = line.indexOf('\t')
                    if (tab <= 0) continue
                    val id = line.substring(0, tab).trim()
                    val title = line.substring(tab + 1).trim()
                    if (id.startsWith("session-") || id.length > 20) if (title.isNotEmpty()) titles[id] = title
                }
                AppServer.execOutput.remove(tmp)
                try { store?.setDshTitles(titles.toMap()) } catch (_: Exception) { }
            } catch (_: Exception) { }
        } finally {
            titlesLoading = false
        }
    }

    fun titleFor(sessionId: String): String {
        titles[sessionId]?.takeIf { it.isNotBlank() }?.let { return it }
        val se = sessions.firstOrNull { it.id == sessionId }
        return if (se != null) se.project + " · " + se.id.take(8) else sessionId.take(12)
    }

    fun stateOf(sessionId: String): String = when {
        convs[sessionId]?.running == true || hostRunning[sessionId] == true -> "running"
        !convs[sessionId]?.pending.isNullOrEmpty() -> "waiting"
        else -> "done"
    }

    fun usageOf(sessionId: String): String? = convs[sessionId]?.usage

    fun activeCached(sessionId: String): Boolean = active.contains(sessionId)

    fun toolTitle(sessionId: String, toolCallId: String): String {
        val m = convs[sessionId]?.messages?.firstOrNull { it.id == "tool:$toolCallId" }
        return m?.text?.takeIf { it.isNotBlank() } ?: "工具调用"
    }

    /* ---------------- 发送 / 停止 ---------------- */

    fun send(server: Server, sessionId: String, text: String) {
        if (text.isBlank()) return
        if (convs[sessionId]?.running == true) return
        val se = sessions.firstOrNull { it.id == sessionId }
        addUserMessage(sessionId, text)
        updateConv(sessionId) { it.copy(running = true, error = null) }
        scope.launch {
            try {
                if (!active.contains(sessionId)) {
                    if (hostOwned.contains(sessionId)) {
                        // Already routed through the DSH desktop host in an earlier send.
                        sendViaHost(server, sessionId, text)
                        return@launch
                    }
                    try {
                        resume(server, sessionId, se?.cwd ?: "")
                    } catch (e: Exception) {
                        if (!isActiveWriter(e)) throw e
                        // DSH desktop already owns this session's exclusive write handle.
                        // Its own host API can prompt the live session and we can mirror
                        // the resulting events back; ACP resume cannot join it.
                        hostOwned.add(sessionId)
                        sendViaHost(server, sessionId, text)
                        return@launch
                    }
                }
                val res = request("session/prompt", JSONObject().put("sessionId", sessionId)
                    .put("prompt", JSONArray().put(JSONObject().put("type", "text").put("text", text))), 1_800_000)
                if (res.optString("stopReason") == "cancelled") { /* done */ }
            } catch (e: Exception) {
                updateConv(sessionId) { it.copy(error = msg(e)) }
            } finally {
                updateConv(sessionId) { it.copy(running = false) }
            }
        }
    }

    private fun isActiveWriter(e: Exception): Boolean {
        val m = e.message ?: ""
        return m.contains("active write handle", true) || m.contains("already owned by an active write", true)
    }

    private suspend fun sendViaHost(server: Server, sessionId: String, text: String) {
        val st = HostGuard.dshState(server, sessionId)
        if (!st.optBoolean("ok", false)) {
            hostOwned.remove(sessionId)
            throw Exception("DSH 桌面版：${st.optString("error", "状态读取失败")}")
        }
        val start = st.optLong("cursor", 0)
        val pr = HostGuard.dshPrompt(server, sessionId, text)
        if (!pr.optBoolean("ok", false)) throw Exception("DSH 桌面版发送失败：${pr.optString("error", "unknown")}")
        pollHostSession(server, sessionId, start)
    }

    /** Mirror a host-owned turn back into the Android conversation via session/events polling. */
    private suspend fun pollHostSession(server: Server, sessionId: String, startSeq: Long) {
        var after = startSeq
        var sawActivity = false
        val started = System.currentTimeMillis()
        while (scope.isActive) {
            val ev = HostGuard.dshEvents(server, sessionId, after)
            if (ev.optBoolean("ok", false)) {
                val arr = ev.optJSONArray("messages") ?: JSONArray()
                val existing = convs[sessionId]?.messages ?: emptyList()
                val cur = existing.toMutableList()
                var changed = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val text = o.optString("text", "")
                    if (id.isEmpty() || text.isEmpty()) continue
                    val detail = o.optString("detail", "")
                    val status = o.optString("status", "")
                    val idx = cur.indexOfLast { it.id == id }
                    if (idx >= 0) {
                        val old = cur[idx]
                        val next = old.copy(text = text.ifBlank { old.text },
                            detail = detail.ifBlank { old.detail }, status = status.ifBlank { old.status })
                        if (next != old) { cur[idx] = next; changed = true }
                    } else {
                        cur.add(DshMessage(id, o.optString("role", "agent"), text, detail = detail, status = status))
                        changed = true
                    }
                }
                if (changed) {
                    updateConv(sessionId) { it.copy(messages = cur) }
                    sawActivity = true
                }
                val curSeq = ev.optLong("cursor", after)
                if (curSeq > after) after = curSeq
            }
            val st = HostGuard.dshState(server, sessionId)
            if (!st.optBoolean("ok", false)) {
                updateConv(sessionId) { it.copy(error = "DSH 桌面版状态读取失败：${st.optString("error", "unknown")}") }
                break
            }
            val running = st.optBoolean("running", false)
            if (running) sawActivity = true
            updateConv(sessionId) { it.copy(running = running) }
            if (!running && sawActivity) break
            if (!running && !sawActivity && System.currentTimeMillis() - started > 30_000) {
                updateConv(sessionId) { it.copy(error = "DSH 桌面版没有开始处理这条消息") }
                break
            }
            delay(1000)
        }
    }

    private fun addUserMessage(sessionId: String, text: String) {
        val uid = "u" + (++nextLocal)
        updateConv(sessionId) { it.copy(messages = it.messages + DshMessage(uid, "user", text)) }
    }

    private suspend fun resume(server: Server, sessionId: String, cwd: String) {
        if (active.contains(sessionId)) return
        val res = request("session/resume", JSONObject().put("sessionId", sessionId)
            .put("cwd", cwd).put("mcpServers", JSONArray()), 30_000)
        applyModel(sessionId, res.optJSONArray("configOptions"))
        active.add(sessionId)
    }

    /** 新建 DSH 会话并立刻发第一条消息；返回 sessionId。 */
    suspend fun startNew(server: Server, cwd: String, text: String): String {
        if (!connected) throw Exception(error ?: "DeepSeek Harness 还没连上")
        val res = request("session/new", JSONObject().put("cwd", cwd).put("mcpServers", JSONArray()), 30_000)
        val sid = res.optString("sessionId")
        if (sid.isEmpty()) throw Exception("session/new 没有返回会话 id")
        applyModel(sid, res.optJSONArray("configOptions"))
        active.add(sid)
        if (sessions.none { it.id == sid }) sessions.add(0, DshSession(sid, cwd))
        titles[sid] = text.trim().replace('\n', ' ').take(24).ifBlank { "新会话" }
        try { store?.setDshTitles(titles.toMap()) } catch (_: Exception) { }
        addUserMessage(sid, text)
        updateConv(sid) { it.copy(running = true, error = null) }
        scope.launch {
            try {
                request("session/prompt", JSONObject().put("sessionId", sid)
                    .put("prompt", JSONArray().put(JSONObject().put("type", "text").put("text", text))), 1_800_000)
            } catch (e: Exception) {
                updateConv(sid) { it.copy(error = msg(e)) }
            } finally {
                updateConv(sid) { it.copy(running = false) }
            }
        }
        return sid
    }

    fun cancel(sessionId: String) {
        scope.launch {
            try {
                if (hostOwned.contains(sessionId)) {
                    val s = serverRef ?: return@launch
                    val r = HostGuard.dshCancel(s, sessionId)
                    if (!r.optBoolean("ok", false)) {
                        updateConv(sessionId) { it.copy(error = "停止失败：${r.optString("error", "unknown")}") }
                    }
                    return@launch
                }
                request("session/cancel", JSONObject().put("sessionId", sessionId), 10_000)
            } catch (_: Exception) { }
        }
    }

    private suspend fun applyModel(sessionId: String, configOptions: JSONArray?) {
        if (configOptions == null) return
        var chosen: String? = null
        var chosenName: String? = null
        for (i in 0 until configOptions.length()) {
            val c = configOptions.optJSONObject(i) ?: continue
            if (c.optString("id") != "model") continue
            val groups = c.optJSONArray("options") ?: continue
            for (g in 0 until groups.length()) {
                val grp = groups.optJSONObject(g) ?: continue
                val opts = grp.optJSONArray("options") ?: continue
                for (j in 0 until opts.length()) {
                    val o = opts.optJSONObject(j) ?: continue
                    val v = o.optString("value", "")
                    val n = o.optString("name", "")
                    if (v.contains("deepseek-account")) {
                        if (chosen == null) { chosen = v; chosenName = n }
                        if (n.contains("Pro", ignoreCase = true)) { chosen = v; chosenName = n }
                    }
                }
            }
        }
        if (chosen == null) return
        try {
            request("session/set_config_option", JSONObject().put("sessionId", sessionId)
                .put("configId", "model").put("value", chosen), 15_000)
            modelLabel = chosenName
        } catch (_: Exception) { }
    }

    private fun updateConv(sessionId: String, f: (DshConv) -> DshConv) {
        val cur = convs[sessionId] ?: DshConv()
        convs[sessionId] = f(cur)
    }

    /* ---------------- ACP 通知 ---------------- */

    private fun handleUpdate(params: JSONObject) {
        val sid = params.optString("sessionId")
        val up = params.optJSONObject("update") ?: return
        when (up.optString("sessionUpdate")) {
            "agent_message_chunk" -> {
                val content = up.optJSONObject("content") ?: return
                if (content.optString("type") != "text") return
                val text = content.optString("text", "")
                if (text.isEmpty()) return
                appendChunk(sid, up.optString("messageId", "msg"), "agent", text)
            }
            "agent_thought_chunk" -> {
                val content = up.optJSONObject("content") ?: return
                val text = content.optString("text", "")
                if (text.isNotEmpty()) appendChunk(sid, "t:" + up.optString("messageId", "msg"), "thought", text)
            }
            "tool_call" -> {
                val id = up.optString("toolCallId", "")
                if (id.isEmpty()) return
                val title = up.optString("title", "工具")
                val raw = up.opt("rawInput")
                val detail = if (raw == null || raw == JSONObject.NULL) "" else raw.toString()
                updateConv(sid) { c ->
                    val key = "tool:$id"
                    val idx = c.messages.indexOfLast { it.id == key }
                    if (idx >= 0) {
                        val msgs = c.messages.toMutableList()
                        val old = msgs[idx]
                        msgs[idx] = old.copy(text = title.ifBlank { old.text }, detail = detail.ifBlank { old.detail }, status = up.optString("status", old.status))
                        c.copy(messages = msgs)
                    } else {
                        c.copy(messages = c.messages + DshMessage(key, "tool", title, "tool", detail = detail, status = up.optString("status", "")))
                    }
                }
            }
            "tool_call_update" -> {
                val id = up.optString("toolCallId", "")
                if (id.isEmpty()) return
                val content = up.optJSONArray("content")
                val sb = StringBuilder()
                if (content != null) for (i in 0 until content.length()) {
                    val c = content.optJSONObject(i) ?: continue
                    val inner = c.optJSONObject("content") ?: continue
                    if (inner.optString("type") == "text") {
                        val text = inner.optString("text", "")
                        if (text.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append("\n")
                            sb.append(text)
                        }
                    }
                }
                val rawOut = up.opt("rawOutput")
                val detail = sb.toString().ifBlank { if (rawOut == null || rawOut == JSONObject.NULL) "" else rawOut.toString() }
                val status = up.optString("status", "")
                val title = up.optString("title", "")
                updateConv(sid) { c ->
                    val key = "tool:$id"
                    val idx = c.messages.indexOfLast { it.id == key }
                    if (idx >= 0) {
                        val msgs = c.messages.toMutableList()
                        val old = msgs[idx]
                        msgs[idx] = old.copy(
                            text = title.ifBlank { old.text },
                            detail = detail.ifBlank { old.detail },
                            status = status.ifBlank { old.status },
                        )
                        c.copy(messages = msgs)
                    } else if (title.isNotBlank() || detail.isNotBlank()) {
                        c.copy(messages = c.messages + DshMessage(key, "tool", title.ifBlank { "工具" }, "tool", detail = detail, status = status))
                    } else c
                }
            }
            "usage_update" -> {
                val used = up.optLong("used", 0)
                val size = up.optLong("size", 0)
                if (size > 0) updateConv(sid) { it.copy(usage = "$used/$size") }
            }
        }
    }

    private fun appendChunk(sessionId: String, mid: String, role: String, text: String) {
        updateConv(sessionId) { c ->
            val idx = c.messages.indexOfLast { it.id == mid && it.role == role }
            if (idx >= 0) {
                val msgs = c.messages.toMutableList()
                val old = msgs[idx]
                msgs[idx] = old.copy(text = old.text + text)
                c.copy(messages = msgs)
            } else {
                c.copy(messages = c.messages + DshMessage(mid, role, text))
            }
        }
    }

    private fun handlePermission(idVal: Any, params: JSONObject) {
        val sid = params.optString("sessionId")
        val toolCall = params.optJSONObject("toolCall")
        val callId = toolCall?.optString("toolCallId", "") ?: ""
        val title = toolTitle(sid, callId)
        val arr = params.optJSONArray("options") ?: JSONArray()
        val options = ArrayList<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val oid = o.optString("optionId", "")
            val kind = o.optString("kind", "")
            val label = when (kind) {
                "allow_once" -> "允许一次"
                "reject_once" -> "拒绝"
                else -> o.optString("name", oid)
            }
            if (oid.isNotEmpty()) options.add(oid to label)
        }
        val rid = (idVal as? Number)?.toInt() ?: -1
        updateConv(sid) { c ->
            c.copy(pending = c.pending + DshPermission(rid, sid, callId, title, options))
        }
    }

    fun respondPermission(perm: DshPermission, optionId: String) {
        updateConv(perm.sessionId) { c -> c.copy(pending = c.pending.filterNot { it.requestId == perm.requestId }) }
        sendRaw(JSONObject().put("jsonrpc", "2.0").put("id", perm.requestId)
            .put("result", JSONObject().put("outcome", JSONObject().put("outcome", "selected").put("optionId", optionId))))
    }
}
