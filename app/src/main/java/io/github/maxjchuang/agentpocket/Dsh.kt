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
    val images: List<String> = emptyList(),   // data:image/...;base64,...（ACP image block 或 host attachment）
)

data class DshHostOption(val label: String, val description: String = "")

data class DshHostQuestion(
    val id: String,
    val question: String,
    val detail: String = "",
    val multiSelect: Boolean = false,
    val options: List<DshHostOption> = emptyList(),
)

/** A live approval/question waterfall forwarded by the DSH desktop owner stream (via dsh_remote_events.py). */
data class DshHostPending(
    val eventId: String,
    val kind: String,                 // approval / question
    val title: String,
    val detail: String = "",
    val outcomes: List<Pair<String, String>> = emptyList(),   // label → ApprovalOutcome
    val questions: List<DshHostQuestion> = emptyList(),
)

data class DshModelOption(
    val value: String = "",        // ACP opaque option value; empty for host catalog entries
    val name: String,
    val provider: String,
    val model: String,
)

data class DshPermission(
    val requestId: Int,
    val sessionId: String,
    val toolCallId: String,
    val title: String,
    val options: List<Pair<String, String>>,   // optionId → 中文按钮名
    val detail: String = "",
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
    val historyHasMore = mutableStateMapOf<String, Boolean>()
    val historyOldestSeq = mutableStateMapOf<String, Long>()
    val historyLoadingOlder = mutableStateMapOf<String, Boolean>()
    val historyCursor = mutableStateMapOf<String, Long>()
    val hostPending = mutableStateMapOf<String, String>()
    val hostPendingEvents = mutableStateMapOf<String, List<DshHostPending>>()
    val modelBySession = mutableStateMapOf<String, String>()
    val modelProviderBySession = mutableStateMapOf<String, String>()
    val modelIdBySession = mutableStateMapOf<String, String>()
    val modelOptions = mutableStateMapOf<String, List<DshModelOption>>()
    val modelCatalog = mutableStateListOf<DshModelOption>()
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
        hostPending.clear()
        hostPendingEvents.clear()
        historyLoading.clear()
        historyError.clear()
        historyHasMore.clear()
        historyOldestSeq.clear()
        historyLoadingOlder.clear()
        historyCursor.clear()
        modelBySession.clear()
        modelProviderBySession.clear()
        modelIdBySession.clear()
        modelOptions.clear()
        modelCatalog.clear()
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
        hostPending.clear()
        hostPendingEvents.clear()
        historyLoading.clear()
        historyError.clear()
        historyHasMore.clear()
        historyOldestSeq.clear()
        historyLoadingOlder.clear()
        historyCursor.clear()
        modelBySession.clear()
        convs.clear()
        sessions.clear()
        titles.clear()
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
        val wasConnected = connected
        if (connected || connecting) error = reason
        connected = false
        active.clear()
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val en = it.next()
            en.value.cancel()
            it.remove()
        }
        // Unexpected ACP exit: clear session ownership and retry once after a short delay.
        if (wasConnected) {
            scope.launch {
                delay(2000)
                val s = serverRef
                if (s != null && !connected && !connecting) ensureConnected(s)
            }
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
            val list = ArrayList<DshSession>()
            val seen = HashSet<String>()
            var cursor: String? = null
            var pages = 0
            do {
                val params = JSONObject()
                if (cursor != null) params.put("cursor", cursor)
                val res = request("session/list", params, 20_000)
                val arr = res.optJSONArray("sessions") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("sessionId", "")
                    if (id.isEmpty() || !seen.add(id)) continue
                    list.add(DshSession(id, o.optString("cwd", "")))
                }
                val next = res.optString("nextCursor", "")
                cursor = next.takeIf { it.isNotBlank() && it != cursor }
                pages++
            } while (cursor != null && pages < 20)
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
    private fun historyMessages(j: JSONObject): List<DshMessage> {
        val arr = j.optJSONArray("messages") ?: return emptyList()
        val hist = ArrayList<DshMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            val role = o.optString("role", "")
            val text = o.optString("text", "")
            val detail = o.optString("detail", "")
            if (id.isBlank() || role.isBlank() || (text.isBlank() && detail.isBlank())) continue
            val imgs = ArrayList<String>()
            o.optJSONArray("images")?.let { ia ->
                for (k in 0 until ia.length()) ia.optString(k, "").takeIf { it.isNotBlank() }?.let { imgs.add(it) }
            }
            hist.add(DshMessage(id, role, text, detail = detail, status = o.optString("status", ""), images = imgs))
        }
        return hist
    }

    private fun prettyModel(id: String): String {
        if (id.isBlank()) return ""
        return when {
            id.contains("deepseek-v4.1-flash") -> "DeepSeek-V4.1-Flash"
            id.contains("deepseek-v4") -> "DeepSeek-V4"
            else -> id
        }
    }

    private fun applyHistoryInfo(sessionId: String, j: JSONObject) {
        val usage = j.optString("usage", "")
        val rawModel = j.optString("model", "")
        val model = prettyModel(rawModel)
        if (model.isNotBlank()) modelBySession[sessionId] = model
        if (rawModel.isNotBlank()) modelIdBySession[sessionId] = rawModel
        val provider = j.optString("provider", "")
        if (provider.isNotBlank()) modelProviderBySession[sessionId] = provider
        if (usage.isNotBlank()) updateConv(sessionId) { it.copy(usage = usage) }
    }

    /** Load the DSH host model catalog (provider-grouped) for the picker; works for desktop-owned sessions too. */
    suspend fun loadModelCatalog(server: Server) {
        try {
            val j = HostGuard.dshCatalog(server)
            if (!j.optBoolean("ok", false)) return
            val cat = j.optJSONObject("catalog") ?: return
            val groups = cat.optJSONArray("groups") ?: return
            val out = ArrayList<DshModelOption>()
            for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                val provider = g.optString("id", "")
                val models = g.optJSONArray("models") ?: continue
                for (k in 0 until models.length()) {
                    val m = models.optJSONObject(k) ?: continue
                    val mid = m.optString("id", "")
                    val name = m.optString("name", mid)
                    if (mid.isNotBlank()) out.add(DshModelOption(name = name, provider = provider, model = mid))
                }
            }
            if (out.isNotEmpty()) {
                modelCatalog.clear(); modelCatalog.addAll(out)
            }
        } catch (_: Exception) { }
    }

    private fun parseModelValue(value: String): Pair<String, String> {
        return try {
            val a = JSONArray(value)
            a.optString(0, "") to a.optString(1, "")
        } catch (_: Exception) { "" to "" }
    }

    /** Switch this session's model: ACP active sessions use set_config_option; host-owned sessions use session/selectModel. */
    fun setModel(server: Server, sessionId: String, opt: DshModelOption) {
        scope.launch {
            try {
                if (active.contains(sessionId)) {
                    val local = modelOptions[sessionId].orEmpty().firstOrNull {
                        it.provider == opt.provider && it.model == opt.model
                    } ?: throw Exception("该模型不在当前 ACP 选项里")
                    request("session/set_config_option", JSONObject().put("sessionId", sessionId)
                        .put("configId", "model").put("value", local.value), 15_000)
                } else {
                    val r = HostGuard.dshSelectModel(server, sessionId, opt.provider, opt.model)
                    if (!r.optBoolean("ok", false)) throw Exception(r.optString("error", "unknown"))
                }
                modelBySession[sessionId] = opt.name
                modelProviderBySession[sessionId] = opt.provider
                modelIdBySession[sessionId] = opt.model
                modelLabel = opt.name
            } catch (e: Exception) {
                updateConv(sessionId) { it.copy(error = "切换模型失败：${msg(e)}") }
            }
        }
    }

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
            val hist = historyMessages(j)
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
            historyHasMore[sessionId] = j.optBoolean("hasMore", false)
            historyOldestSeq[sessionId] = j.optLong("oldestSeq", -1L)
            historyCursor[sessionId] = j.optLong("cursor", -1L)
            applyHistoryInfo(sessionId, j)
        } catch (e: Exception) {
            historyError[sessionId] = msg(e)
        } finally {
            historyLoading[sessionId] = false
        }
    }

    /** 向上翻页加载更早的历史消息（session/events beforeSeq）。 */
    suspend fun loadOlderHistory(server: Server, sessionId: String) {
        if (historyLoadingOlder[sessionId] == true) return
        if (historyHasMore[sessionId] != true) return
        val before = historyOldestSeq[sessionId] ?: return
        if (before <= 0L) return
        historyLoadingOlder[sessionId] = true
        try {
            val j = HostGuard.dshHistory(server, sessionId, 200, before)
            if (!j.optBoolean("ok", false)) {
                historyError[sessionId] = j.optString("error", "").ifBlank { "读取更早历史失败" }
                return
            }
            val hist = historyMessages(j)
            val cur = convs[sessionId]?.messages ?: emptyList()
            val ids = cur.map { it.id }.toSet()
            val older = hist.filter { it.id !in ids }
            updateConv(sessionId) { it.copy(messages = older + cur) }
            historyHasMore[sessionId] = j.optBoolean("hasMore", false)
            val old = j.optLong("oldestSeq", -1L)
            if (old > 0L) historyOldestSeq[sessionId] = old
            historyError.remove(sessionId)
            applyHistoryInfo(sessionId, j)
        } catch (e: Exception) {
            historyError[sessionId] = msg(e)
        } finally {
            historyLoadingOlder[sessionId] = false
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
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isBlank()) continue
                val cwd = o.optString("cwd", "")
                host.add(DshSession(id, cwd)); hostIds.add(id)
                val title = o.optString("title", "")
                if (title.isNotBlank()) titles[id] = title
                val model = o.optString("model", "")
                if (model.isNotBlank()) modelBySession[id] = prettyModel(model)
                if (model.isNotBlank()) modelIdBySession[id] = model
                val provider = o.optString("provider", "")
                if (provider.isNotBlank()) modelProviderBySession[id] = provider
                hostRunning[id] = o.optBoolean("running", false)
            }
            if (host.isEmpty()) return
            val merged = ArrayList<DshSession>()
            merged.addAll(host)
            for (a in acpList) if (!hostIds.contains(a.id)) merged.add(a)
            // startNew() may have inserted a session after this refresh's ACP snapshot; keep it.
            val acpIds = acpList.map { it.id }.toSet()
            for (c in sessions.toList()) {
                if (!hostIds.contains(c.id) && !acpIds.contains(c.id) && merged.none { it.id == c.id }) merged.add(c)
            }
            sessions.clear(); sessions.addAll(merged)
            try { store?.setDshTitles(titles.toMap()) } catch (_: Exception) { }
        } catch (_: Exception) {
        }
    }

    private suspend fun fetchTitles(s: Server, list: List<DshSession>) {
        if (list.isEmpty()) return
        titlesLoading = true
        try {
            val ids = list.take(80).joinToString(",") { it.id }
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
                    if ((id.startsWith("session-") || id.length > 20) && title.isNotEmpty() && titles[id].isNullOrBlank()) titles[id] = title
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

    fun isRunning(sessionId: String): Boolean =
        convs[sessionId]?.running == true || hostRunning[sessionId] == true

    fun stateOf(sessionId: String): String = when {
        !convs[sessionId]?.pending.isNullOrEmpty() || !hostPending[sessionId].isNullOrBlank() || !hostPendingEvents[sessionId].isNullOrEmpty() -> "waiting"
        isRunning(sessionId) -> "running"
        else -> "done"
    }

    fun modelFor(sessionId: String): String =
        modelBySession[sessionId]?.takeIf { it.isNotBlank() } ?: modelLabel ?: "DeepSeek-V4-Pro"

    fun pendingTextFor(sessionId: String): String {
        val raw = hostPending[sessionId].orEmpty()
        if (raw.isBlank()) return ""
        return raw.split("|").joinToString("、") {
            when (it) {
                "approval" -> "批准操作"
                "question" -> "回答问题"
                "other" -> "处理输入"
                else -> it
            }
        }
    }

    fun usageOf(sessionId: String): String? = convs[sessionId]?.usage

    fun activeCached(sessionId: String): Boolean = active.contains(sessionId)

    fun toolTitle(sessionId: String, toolCallId: String): String {
        val m = convs[sessionId]?.messages?.firstOrNull { it.id == "tool:$toolCallId" }
        return m?.text?.takeIf { it.isNotBlank() } ?: "工具调用"
    }

    /* ---------------- 发送 / 停止 ---------------- */

    private fun parseImageDataUrl(url: String): Pair<String, String>? {
        if (!url.startsWith("data:") || !url.contains(";base64,")) return null
        val mime = url.substringAfter("data:").substringBefore(";base64,")
        val data = url.substringAfter(";base64,")
        if (mime.isBlank() || data.isBlank()) return null
        return mime to data
    }

    private fun promptContent(text: String, images: List<String>): JSONArray {
        val arr = JSONArray()
        if (text.isNotBlank()) arr.put(JSONObject().put("type", "text").put("text", text))
        for (url in images) {
            val (mime, data) = parseImageDataUrl(url) ?: continue
            arr.put(JSONObject().put("type", "image").put("mimeType", mime).put("data", data))
        }
        return arr
    }

    fun send(server: Server, sessionId: String, text: String, images: List<String> = emptyList()) {
        if (text.isBlank() && images.isEmpty()) return
        if (isRunning(sessionId)) return
        val se = sessions.firstOrNull { it.id == sessionId }
        addUserMessage(sessionId, text, images)
        updateConv(sessionId) { it.copy(running = true, error = null) }
        scope.launch {
            try {
                if (!active.contains(sessionId)) {
                    if (hostOwned.contains(sessionId)) {
                        // Already routed through the DSH desktop host in an earlier send.
                        sendViaHost(server, sessionId, text, images)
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
                        sendViaHost(server, sessionId, text, images)
                        return@launch
                    }
                }
                val res = request("session/prompt", JSONObject().put("sessionId", sessionId)
                    .put("prompt", promptContent(text, images)), 1_800_000)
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

    private suspend fun sendViaHost(server: Server, sessionId: String, text: String, images: List<String> = emptyList()) {
        val st = HostGuard.dshState(server, sessionId)
        if (!st.optBoolean("ok", false)) {
            hostOwned.remove(sessionId)
            throw Exception("DSH 桌面版：${st.optString("error", "状态读取失败")}")
        }
        val start = st.optLong("cursor", 0)
        val pr = HostGuard.dshPrompt(server, sessionId, text, images)
        if (!pr.optBoolean("ok", false)) throw Exception("DSH 桌面版发送失败：${pr.optString("error", "unknown")}")
        pollHostSession(server, sessionId, start)
    }

    private fun updateHostPending(sessionId: String, st: JSONObject) {
        val arr = st.optJSONArray("pending")
        val parts = ArrayList<String>()
        if (arr != null) for (i in 0 until arr.length()) {
            val p = arr.optString(i, "")
            if (p.isNotBlank()) parts.add(p)
        }
        if (parts.isEmpty()) hostPending.remove(sessionId) else hostPending[sessionId] = parts.joinToString("|")

        val events = ArrayList<DshHostPending>()
        val remote = st.optJSONArray("remotePending")
        if (remote != null) for (i in 0 until remote.length()) {
            val e = remote.optJSONObject(i) ?: continue
            val eid = e.optString("eventId", "")
            val event = e.optString("event", "")
            val req = e.optJSONObject("request") ?: JSONObject()
            if (eid.isBlank()) continue
            when (event) {
                "approval/request" -> {
                    var detail = req.optString("reason", "")
                    val dr = req.optJSONObject("displayReason")
                    if (dr != null) detail = dr.optString("zh", "").ifBlank { dr.optString("en", "") }.ifBlank { detail }
                    events.add(DshHostPending(
                        eventId = eid, kind = "approval",
                        title = req.optString("toolName", "").ifBlank { "桌面版请求批准" },
                        detail = detail,
                        outcomes = listOf("允许一次" to "allowed-once", "拒绝" to "rejected"),
                    ))
                }
                "user-questions/request" -> {
                    val qs = ArrayList<DshHostQuestion>()
                    req.optJSONArray("questions")?.let { qa ->
                        for (k in 0 until qa.length()) {
                            val q = qa.optJSONObject(k) ?: continue
                            val opts = ArrayList<DshHostOption>()
                            q.optJSONArray("options")?.let { oa ->
                                for (j in 0 until oa.length()) {
                                    val o = oa.optJSONObject(j) ?: continue
                                    opts.add(DshHostOption(o.optString("label", ""), o.optString("description", "")))
                                }
                            }
                            qs.add(DshHostQuestion(q.optString("id", ""), q.optString("question", ""),
                                q.optString("detail", ""), q.optBoolean("multiSelect", false), opts))
                        }
                    }
                    events.add(DshHostPending(eid, "question", "桌面版想问你", questions = qs))
                }
                else -> events.add(DshHostPending(eid, "other", event))
            }
        }
        if (events.isEmpty()) hostPendingEvents.remove(sessionId) else hostPendingEvents[sessionId] = events
    }

    /** Apply mirrored host events; shared by send polling and the open-session host watcher. */
    private fun applyHostMessages(sessionId: String, arr: JSONArray?): Boolean {
        if (arr == null) return false
        val existing = convs[sessionId]?.messages ?: emptyList()
        val cur = existing.toMutableList()
        var changed = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            val text = o.optString("text", "")
            val detail = o.optString("detail", "")
            if (id.isEmpty() || (text.isEmpty() && detail.isEmpty())) continue
            val status = o.optString("status", "")
            val imgs = ArrayList<String>()
            o.optJSONArray("images")?.let { ia ->
                for (k in 0 until ia.length()) ia.optString(k, "").takeIf { it.isNotBlank() }?.let { imgs.add(it) }
            }
            val idx = cur.indexOfLast { it.id == id }
            if (idx >= 0) {
                val old = cur[idx]
                val next = old.copy(text = text.ifBlank { old.text },
                    detail = detail.ifBlank { old.detail }, status = status.ifBlank { old.status },
                    images = if (imgs.isEmpty()) old.images else (old.images + imgs).distinct())
                if (next != old) { cur[idx] = next; changed = true }
            } else {
                cur.add(DshMessage(id, o.optString("role", "agent"), text, detail = detail, status = status, images = imgs))
                changed = true
            }
        }
        if (changed) updateConv(sessionId) { it.copy(messages = cur) }
        return changed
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
                if (applyHostMessages(sessionId, arr)) sawActivity = true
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
            hostRunning[sessionId] = running
            updateHostPending(sessionId, st)
            updateConv(sessionId) { it.copy(running = running) }
            if (!running && sawActivity) break
            if (!running && !sawActivity && System.currentTimeMillis() - started > 30_000) {
                updateConv(sessionId) { it.copy(error = "DSH 桌面版没有开始处理这条消息") }
                break
            }
            delay(1000)
        }
    }

    /**
     * Open-session live watcher for desktop-owned sessions. Unlike sendViaHost's poll,
     * this keeps mirroring events and running/pending state for as long as the chat screen is visible.
     */
    suspend fun watchHost(server: Server, sessionId: String) {
        if (active.contains(sessionId)) return
        var cursor = historyCursor[sessionId] ?: -1L
        var failures = 0
        while (scope.isActive) {
            val st = HostGuard.dshState(server, sessionId)
            if (!st.optBoolean("ok", false)) {
                failures++
                if (failures >= 3) break
                delay(1500)
                continue
            }
            failures = 0
            val running = st.optBoolean("running", false)
            hostRunning[sessionId] = running
            updateHostPending(sessionId, st)
            if (cursor < 0) cursor = st.optLong("cursor", 0)
            val ev = HostGuard.dshEvents(server, sessionId, cursor)
            if (ev.optBoolean("ok", false)) {
                applyHostMessages(sessionId, ev.optJSONArray("messages"))
                val cur = ev.optLong("cursor", cursor)
                if (cur > cursor) cursor = cur
            }
            updateConv(sessionId) { it.copy(running = running) }
            delay(1000)
        }
    }

    private fun addUserMessage(sessionId: String, text: String, images: List<String> = emptyList()) {
        val uid = "u" + (++nextLocal)
        updateConv(sessionId) { it.copy(messages = it.messages + DshMessage(uid, "user", text, images = images)) }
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

    fun respondHostPending(sessionId: String, eventId: String, valueJson: String) {
        scope.launch {
            try {
                val s = serverRef ?: throw Exception("DeepSeek Harness 尚未连接")
                val r = HostGuard.dshRespond(s, eventId, valueJson)
                if (!r.optBoolean("ok", false)) throw Exception(r.optString("error", "unknown"))
            } catch (e: Exception) {
                updateConv(sessionId) { it.copy(error = "回复桌面版请求失败：${msg(e)}") }
            }
        }
    }

    fun cancel(sessionId: String) {
        scope.launch {
            try {
                if (hostOwned.contains(sessionId) || hostRunning[sessionId] == true || !hostPending[sessionId].isNullOrBlank()) {
                    val s = serverRef ?: return@launch
                    val r = HostGuard.dshCancel(s, sessionId)
                    if (!r.optBoolean("ok", false)) {
                        updateConv(sessionId) { it.copy(error = "停止失败：${r.optString("error", "unknown")}") }
                    } else {
                        hostRunning[sessionId] = false
                        hostPending.remove(sessionId)
                        updateConv(sessionId) { it.copy(running = false) }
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
        var chosenProvider = ""
        var chosenModel = ""
        var current: String? = null
        var currentName: String? = null
        var currentProvider = ""
        var currentModel = ""
        val opts = ArrayList<DshModelOption>()
        for (i in 0 until configOptions.length()) {
            val c = configOptions.optJSONObject(i) ?: continue
            if (c.optString("id") != "model") continue
            val cur = c.optString("currentValue", "")
            val groups = c.optJSONArray("options") ?: continue
            for (g in 0 until groups.length()) {
                val grp = groups.optJSONObject(g) ?: continue
                val list = grp.optJSONArray("options") ?: continue
                for (j in 0 until list.length()) {
                    val o = list.optJSONObject(j) ?: continue
                    val v = o.optString("value", "")
                    val n = o.optString("name", "")
                    val (prov, mod) = parseModelValue(v)
                    if (v.isNotBlank()) opts.add(DshModelOption(v, n, prov, mod))
                    if (cur.isNotBlank() && v == cur) {
                        current = v; currentName = n; currentProvider = prov; currentModel = mod
                    }
                    if (prov.contains("deepseek-account")) {
                        if (chosen == null) { chosen = v; chosenName = n; chosenProvider = prov; chosenModel = mod }
                        if (n.contains("Pro", ignoreCase = true)) { chosen = v; chosenName = n; chosenProvider = prov; chosenModel = mod }
                    }
                }
            }
        }
        if (opts.isNotEmpty()) modelOptions[sessionId] = opts
        // 尊重用户/桌面版当前选择；只有没有 currentValue 时才回退到原来的 Pro 选择。
        if (current != null) { chosen = current; chosenName = currentName; chosenProvider = currentProvider; chosenModel = currentModel }
        if (chosen == null) return
        if (chosen != current) {
            try {
                request("session/set_config_option", JSONObject().put("sessionId", sessionId)
                    .put("configId", "model").put("value", chosen), 15_000)
            } catch (_: Exception) { }
        }
        val label = chosenName?.takeIf { it.isNotBlank() } ?: prettyModel(chosen)
        if (label.isNotBlank()) {
            modelBySession[sessionId] = label
            modelLabel = label
            if (chosenProvider.isNotBlank()) modelProviderBySession[sessionId] = chosenProvider
            if (chosenModel.isNotBlank()) modelIdBySession[sessionId] = chosenModel
        }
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
                val mid = up.optString("messageId", "msg")
                when (content.optString("type")) {
                    "text" -> {
                        val text = content.optString("text", "")
                        if (text.isNotEmpty()) appendChunk(sid, mid, "agent", text)
                    }
                    "image" -> {
                        val data = content.optString("data", "")
                        val mime = content.optString("mimeType", "image/png")
                        if (data.isNotEmpty()) appendImage(sid, mid, "agent", "data:$mime;base64,$data")
                    }
                }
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
                val imgs = ArrayList<String>()
                if (content != null) for (i in 0 until content.length()) {
                    val c = content.optJSONObject(i) ?: continue
                    val inner = c.optJSONObject("content") ?: continue
                    when (inner.optString("type")) {
                        "text" -> {
                            val text = inner.optString("text", "")
                            if (text.isNotEmpty()) {
                                if (sb.isNotEmpty()) sb.append("\n")
                                sb.append(text)
                            }
                        }
                        "image" -> {
                            val data = inner.optString("data", "")
                            val mime = inner.optString("mimeType", "image/png")
                            if (data.isNotEmpty()) imgs.add("data:$mime;base64,$data")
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
                            images = if (imgs.isEmpty()) old.images else (old.images + imgs).distinct(),
                        )
                        c.copy(messages = msgs)
                    } else if (title.isNotBlank() || detail.isNotBlank() || imgs.isNotEmpty()) {
                        c.copy(messages = c.messages + DshMessage(key, "tool", title.ifBlank { "工具" }, "tool", detail = detail, status = status, images = imgs))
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

    private fun appendImage(sessionId: String, mid: String, role: String, dataUrl: String) {
        updateConv(sessionId) { c ->
            val idx = c.messages.indexOfLast { it.id == mid && it.role == role }
            if (idx >= 0) {
                val msgs = c.messages.toMutableList()
                val old = msgs[idx]
                msgs[idx] = old.copy(images = (old.images + dataUrl).distinct())
                c.copy(messages = msgs)
            } else {
                c.copy(messages = c.messages + DshMessage(mid, role, "", images = listOf(dataUrl)))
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
        val raw = toolCall?.opt("rawInput") ?: toolCall?.opt("content")
        val detail = if (raw == null || raw == JSONObject.NULL) "" else raw.toString()
        updateConv(sid) { c ->
            c.copy(pending = c.pending + DshPermission(rid, sid, callId, title, options, detail))
        }
    }

    fun respondPermission(perm: DshPermission, optionId: String) {
        if (!connected) {
            updateConv(perm.sessionId) { it.copy(error = "DeepSeek Harness 未连接，无法回复权限请求") }
            return
        }
        updateConv(perm.sessionId) { c -> c.copy(pending = c.pending.filterNot { it.requestId == perm.requestId }) }
        sendRaw(JSONObject().put("jsonrpc", "2.0").put("id", perm.requestId)
            .put("result", JSONObject().put("outcome", JSONObject().put("outcome", "selected").put("optionId", optionId))))
    }
}
