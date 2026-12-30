package io.github.maxjchuang.agentpocket

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AppServerException(message: String) : Exception(message)

/** App Server 发来的「提问」里的一道题。 */
data class ServerQuestion(
    val id: String,
    val header: String,
    val question: String,
    val options: List<String>,
)

/** App Server 发来的 server→client 请求（现在支持：requestUserInput 和几种审批）。 */
data class ServerRequestItem(
    val requestId: Any,
    val method: String,
    val threadId: String,
    val turnId: String,
    val itemId: String,
    val questions: List<ServerQuestion> = emptyList(),
    val command: String = "",
    val reason: String = "",
    val connKey: String = "",
    val at: Long = System.currentTimeMillis(),
    val amendment: List<String> = emptyList(),
) {
    val isQuestion: Boolean get() = method == "item/tool/requestUserInput"
    val isApproval: Boolean get() = method.endsWith("/requestApproval")
}

/**
 * 到一台电脑上 `codex app-server --listen ws://…` 的 WebSocket 连接（官方 App Server 协议）。
 *
 * 流程：连上（握手带 `Authorization: Bearer <token>`）→ 发 `initialize` → 收到回执 → 发 `initialized`
 * → 之后照常发 JSON-RPC 2.0 请求（`thread/list`、`thread/read`、`thread/turns/list`、`turn/start`…）。
 *
 * 这一层替代了以前读 `~/.codex` 下 SQLite 的 `codex_ctl.py app` HTTP 桥：
 * 不再碰 SQLite，也不猜状态——会话的 status、轮次、条目、待回答的问题都直接来自 Codex 自己。
 */
object AppServer {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)     // WebSocket：不设读超时（靠 ping 保活）
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private class Conn(val server: Server) {
        val key: String = server.base + "|" + server.token
        val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
        val ids = AtomicInteger(0)
        @Volatile var ws: WebSocket? = null
        @Volatile var ready = false
        val connectLock = Mutex()
    }

    private val conns = ConcurrentHashMap<String, Conn>()

    /** threadId → 最近一次 thread/tokenUsage/updated 的 tokenUsage。 */
    val tokenUsage = ConcurrentHashMap<String, JSONObject>()

    /** 待处理的 server→client 请求（提问 / 审批），界面上直接展示。 */
    val serverRequests = mutableStateListOf<ServerRequestItem>()

    /**
     * 关键通知（轮次开始 / 结束、线程状态变化、改名…）到达时 +1。
     * 界面把它当刷新信号：一有变化就立刻拉一次，而不是干等轮询的 5s / 2.5s。
     * 流式的 delta 通知不触发（太频繁，仍靠轮询）。
     */
    val eventTick = mutableIntStateOf(0)

    /** 流式输出：key = "$threadId|$itemId" → 已收到的 agentMessage 文本（item/agentMessage/delta 累加）。 */
    val streaming = mutableStateMapOf<String, String>()

    private fun conn(server: Server): Conn = conns.getOrPut(server.base + "|" + server.token) { Conn(server) }

    /** v2.9 终端：command/exec（tty）的输出缓冲，key = 客户端给的 processId。 */
    val execOutput = mutableStateMapOf<String, String>()
    private val execBuf = ConcurrentHashMap<String, java.io.ByteArrayOutputStream>()
    private val execDecoder = ConcurrentHashMap<String, java.nio.charset.CharsetDecoder>()

    /** 换电脑 / 忘记电脑时把旧连接都扔掉，下次用会重连。 */
    fun reset() {
        for (c in conns.values) {
            c.ready = false
            try { c.ws?.cancel() } catch (_: Exception) {}
        }
        conns.clear()
    }

    private fun failAll(c: Conn, e: Exception) {
        val it = c.pending.entries.iterator()
        while (it.hasNext()) {
            val en = it.next()
            it.remove()
            en.value.completeExceptionally(e)
        }
    }

    private fun onMessage(c: Conn, text: String) {
        val m = try { JSONObject(text) } catch (_: Exception) { return }
        val idObj = m.opt("id")
        if (m.has("method")) {
            val method = m.str("method")
            val params = m.optJSONObject("params") ?: JSONObject()
            if (idObj == null || idObj === JSONObject.NULL) {
                // 通知
                when {
                    method == "thread/tokenUsage/updated" -> {
                        val tid = params.str("threadId")
                        val tu = params.optJSONObject("tokenUsage")
                        if (tid.isNotEmpty() && tu != null) tokenUsage[tid] = tu
                    }
                    method == "command/exec/outputDelta" -> {
                        val pid = params.str("processId")
                        val b64 = params.str("deltaBase64")
                        if (pid.isNotEmpty() && b64.isNotEmpty()) {
                            try {
                                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                                if (bytes.isNotEmpty()) {
                                    val buf = execBuf.getOrPut(pid) { java.io.ByteArrayOutputStream() }
                                    synchronized(buf) { buf.write(bytes) }
                                    execOutput[pid] = String(synchronized(buf) { buf.toByteArray() }, Charsets.UTF_8)
                                }
                            } catch (_: Exception) {
                            }
                        }
                    }
                    method == "item/agentMessage/delta" -> {
                        val tid = params.str("threadId")
                        val iid = params.str("itemId")
                        val d = params.str("delta")
                        if (tid.isNotEmpty() && iid.isNotEmpty() && d.isNotEmpty()) {
                            val k = tid + "|" + iid
                            val wasEmpty = streaming[k].isNullOrEmpty()
                            streaming[k] = (streaming[k] ?: "") + d
                            if (wasEmpty) android.util.Log.d("CodexStream", "first delta $iid")
                        }
                    }
                    method == "item/started" -> {
                        val it = params.optJSONObject("item")
                        if (it != null && it.str("type") == "agentMessage") {
                            streaming.putIfAbsent(params.str("threadId") + "|" + it.str("id"), "")
                        }
                    }
                    method == "item/completed" -> {
                        val it = params.optJSONObject("item")
                        if (it != null && it.str("type") == "agentMessage") {
                            // 这条回复说完了：去掉流式草稿，并立刻刷新一次拿到完整条目
                            val tid = params.str("threadId")
                            val k = tid + "|" + it.str("id")
                            android.util.Log.d("CodexStream", "agentMessage completed, streamed chars=" + (streaming[k]?.length ?: -1))
                            streaming.remove(k)
                            eventTick.intValue += 1
                        }
                    }
                    method == "turn/completed" -> {
                        val tid = params.str("threadId")
                        if (tid.isNotEmpty()) {
                            for (k in streaming.keys.filter { it.startsWith("$tid|") }) streaming.remove(k)
                        }
                        eventTick.intValue += 1
                    }
                    method == "turn/started" ||
                        method == "thread/status/changed" || method == "thread/name/updated" ||
                        method == "thread/archived" || method == "thread/unarchived" ||
                        method == "thread/created" || method == "thread/deleted" ||
                        method == "thread/started" -> eventTick.intValue += 1
                }
                return
            }
            handleServerRequest(c, idObj, method, params)
            return
        }
        if (idObj == null || idObj === JSONObject.NULL) return
        val id = when (idObj) {
            is Number -> idObj.toInt()
            is String -> idObj.toIntOrNull() ?: -1
            else -> -1
        }
        val fut = c.pending.remove(id) ?: return
        val err = m.optJSONObject("error")
        if (err != null) fut.completeExceptionally(AppServerException(err.optString("message", "请求失败")))
        else fut.complete(m.optJSONObject("result") ?: JSONObject())
    }

    private fun dropRequests(c: Conn) {
        serverRequests.removeAll { it.connKey == c.key }
    }

    private fun handleServerRequest(c: Conn, idObj: Any, method: String, params: JSONObject) {
        when (method) {
            "item/tool/requestUserInput" -> {
                val qs = params.optJSONArray("questions") ?: JSONArray()
                val list = ArrayList<ServerQuestion>()
                for (i in 0 until qs.length()) {
                    val q = qs.optJSONObject(i) ?: continue
                    val opts = ArrayList<String>()
                    val oa = q.optJSONArray("options")
                    if (oa != null) for (j in 0 until oa.length()) {
                        val o = oa.optJSONObject(j) ?: continue
                        opts.add(o.str("label"))
                    }
                    list.add(ServerQuestion(q.str("id"), q.str("header"), q.str("question"), opts))
                }
                serverRequests.add(
                    ServerRequestItem(
                        requestId = idObj, method = method,
                        threadId = params.str("threadId"), turnId = params.str("turnId"), itemId = params.str("itemId"),
                        questions = list, connKey = c.key,
                    )
                )
            }
            "item/commandExecution/requestApproval", "item/fileChange/requestApproval" -> {
                val amendments = ArrayList<String>()
                val am = params.optJSONArray("proposedExecpolicyAmendment")
                if (am != null) for (i in 0 until am.length()) {
                    val v = am.optString(i, "")
                    if (v.isNotBlank()) amendments.add(v)
                }
                serverRequests.add(
                    ServerRequestItem(
                        requestId = idObj, method = method,
                        threadId = params.str("threadId"), turnId = params.str("turnId"), itemId = params.str("itemId"),
                        command = params.str("command"), reason = params.str("reason"), connKey = c.key,
                        amendment = amendments,
                    )
                )
            }
            else -> {
                // 其它（permissions / elicitation / tool call…）暂不支持，回错误别让对面一直等
                val err = JSONObject().put("jsonrpc", "2.0").put("id", idObj)
                    .put("error", JSONObject().put("code", -32601).put("message", "not supported by agent-pocket"))
                try { c.ws?.send(err.toString()) } catch (_: Exception) {}
            }
        }
    }

    /** 回一个 server→client 请求。 */
    fun respond(item: ServerRequestItem, result: JSONObject) {
        val c = conns[item.connKey] ?: run { serverRequests.remove(item); return }
        val msg = JSONObject().put("jsonrpc", "2.0").put("id", item.requestId).put("result", result)
        try { c.ws?.send(msg.toString()) } catch (_: Exception) {}
        serverRequests.remove(item)
    }

    /** 回答 requestUserInput（每个 question 的 answers 是字符串数组）。 */
    fun answerQuestion(item: ServerRequestItem, text: String) {
        val answers = JSONObject()
        for (q in item.questions) {
            answers.put(q.id, JSONObject().put("answers", JSONArray().put(text)))
        }
        respond(item, JSONObject().put("answers", answers))
    }

    /** 回审批：decision = accept / acceptForSession / decline / cancel。 */
    fun answerApproval(item: ServerRequestItem, decision: String) {
        respond(item, JSONObject().put("decision", decision))
    }

    private suspend fun rawCall(c: Conn, method: String, params: JSONObject, timeoutMs: Long): JSONObject {
        val id = c.ids.incrementAndGet()
        val fut = CompletableDeferred<JSONObject>()
        c.pending[id] = fut
        val msg = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params)
        val sent = try { c.ws?.send(msg.toString()) ?: false } catch (_: Exception) { false }
        if (!sent) {
            c.pending.remove(id)
            throw AppServerException("连接已断开")
        }
        return try {
            withTimeout(timeoutMs) { fut.await() }
        } catch (e: TimeoutCancellationException) {
            c.pending.remove(id)
            throw AppServerException("$method 超时")
        }
    }

    private suspend fun ensureReady(c: Conn, timeoutMs: Long = 8_000) {
        if (c.ready && c.ws != null) return
        c.connectLock.withLock {
            if (c.ready && c.ws != null) return
            val opened = CompletableDeferred<Unit>()
            val req = Request.Builder().url(c.server.base)
                .header("Authorization", "Bearer ${c.server.token}")
                .build()
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
                override fun onMessage(webSocket: WebSocket, text: String) { onMessage(c, text) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val what = if (response != null) "连接失败（HTTP ${response.code}）"
                    else "连不上：${t.message ?: t.javaClass.simpleName}"
                    if (!opened.isCompleted) opened.completeExceptionally(AppServerException(what))
                    failAll(c, AppServerException(what))
                    dropRequests(c)
                    if (c.ws === webSocket) { c.ready = false; c.ws = null }
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!opened.isCompleted) opened.completeExceptionally(AppServerException("连接被关闭（$code）"))
                    failAll(c, AppServerException("连接已关闭"))
                    dropRequests(c)
                    if (c.ws === webSocket) { c.ready = false; c.ws = null }
                }
            }
            val socket = http.newWebSocket(req, listener)
            c.ws = socket
            try {
                withTimeout(timeoutMs) { opened.await() }
                val init = rawCall(c, "initialize",
                    JSONObject().put("clientInfo", JSONObject().put("name", "agent-pocket").put("version", "2.2.0")),
                    timeoutMs)
                val platformOs = init.optString("platformOs")
                if (platformOs.isNotBlank()) StoreHolder.store?.autoName(c.server, platformOs)
                try {
                    socket.send(JSONObject().put("jsonrpc", "2.0").put("method", "initialized").put("params", JSONObject()).toString())
                } catch (_: Exception) {}
                c.ready = true
            } catch (e: Exception) {
                try { socket.cancel() } catch (_: Exception) {}
                if (c.ws === socket) { c.ready = false; c.ws = null }
                throw if (e is AppServerException) e else AppServerException("连接失败：${e.message}")
            }
        }
    }

    suspend fun call(server: Server, method: String, params: JSONObject = JSONObject(), timeoutMs: Long = 30_000): JSONObject {
        val c = conn(server)
        ensureReady(c)
        return rawCall(c, method, params, timeoutMs)
    }

    /* ---------- v2.9 终端：command/exec（PTY）＋ write / resize / terminate ---------- */

    /** 启动一个交互式 shell（PTY）。挂起直到进程退出（timeout 足够长）；返回 exitCode。 */
    suspend fun startTty(server: Server, processId: String, shell: String = "/bin/bash", cwd: String? = null): Int {
        execOutput[processId] = ""
        execBuf.remove(processId)
        val params = JSONObject()
            .put("command", JSONArray().put(shell).put("-i"))
            .put("processId", processId)
            .put("tty", true)
            .put("streamStdin", true)
            .put("streamStdoutStderr", true)
            .put("disableTimeout", true)
            .put("size", JSONObject().put("cols", 76).put("rows", 24))
            .put("sandboxPolicy", JSONObject().put("type", "dangerFullAccess"))
        if (!cwd.isNullOrBlank()) params.put("cwd", cwd)
        val res = call(server, "command/exec", params, 86_400_000L)
        return res.optInt("exitCode", 0)
    }

    /** 非 tty 的流式管道进程（DSH ACP：stdio JSON-RPC）。挂起直到进程退出；输出在 execOutput。 */
    suspend fun startPipe(server: Server, processId: String, command: List<String>, cwd: String? = null): Int {
        execOutput[processId] = ""
        execBuf.remove(processId)
        val params = JSONObject()
            .put("command", JSONArray(command))
            .put("processId", processId)
            .put("streamStdin", true)
            .put("streamStdoutStderr", true)
            .put("disableTimeout", true)
            .put("sandboxPolicy", JSONObject().put("type", "dangerFullAccess"))
        if (!cwd.isNullOrBlank()) params.put("cwd", cwd)
        val res = call(server, "command/exec", params, 86_400_000L)
        return res.optInt("exitCode", 0)
    }

    suspend fun writeTty(server: Server, processId: String, text: String) {
        if (text.isEmpty()) return
        val b64 = android.util.Base64.encodeToString(text.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        call(server, "command/exec/write", JSONObject().put("processId", processId).put("deltaBase64", b64), 10_000)
    }

    suspend fun resizeTty(server: Server, processId: String, cols: Int, rows: Int) {
        try {
            call(server, "command/exec/resize",
                JSONObject().put("processId", processId).put("size", JSONObject().put("cols", cols).put("rows", rows)), 5_000)
        } catch (_: Exception) {
        }
    }

    suspend fun terminateTty(server: Server, processId: String) {
        try {
            call(server, "command/exec/terminate", JSONObject().put("processId", processId), 5_000)
        } catch (_: Exception) {
        }
    }
}

/** 把 App Server 协议的返回映射成界面用的模型（SessionItem / StatusData / …）。 */
object AppServerApi {

    private fun nowSec(): Long = System.currentTimeMillis() / 1000

    private fun projectOf(cwd: String?): String {
        val c = cwd?.trimEnd('/') ?: return ""
        return if (c.isEmpty()) "" else c.substringAfterLast('/')
    }

    private fun hasWaitingFlag(flags: JSONArray?): Boolean {
        if (flags == null) return false
        for (i in 0 until flags.length()) {
            val f = flags.optString(i, "")
            if (f == "waitingOnUserInput" || f == "waitingOnApproval") return true
        }
        return false
    }

    private fun stateOfThread(t: JSONObject, lastTurn: JSONObject?): String {
        val st = t.optJSONObject("status") ?: JSONObject()
        return when (st.str("type")) {
            "active" -> if (hasWaitingFlag(st.optJSONArray("activeFlags"))) "waiting" else "running"
            "systemError" -> "failed"
            else -> when (lastTurn?.str("status")) {
                "inProgress" -> "running"
                "failed" -> "failed"
                "interrupted" -> "stopped"
                "completed" -> "done"
                else -> "idle"
            }
        }
    }

    private fun questionsOfAgentMessage(item: JSONObject): List<Question> {
        val qs = item.optJSONArray("questions") ?: return emptyList()
        val out = ArrayList<Question>()
        for (j in 0 until qs.length()) {
            val q = qs.optJSONObject(j) ?: continue
            val opts = ArrayList<String>()
            val oa = q.optJSONArray("options")
            if (oa != null) for (k in 0 until oa.length()) {
                val s = oa.optString(k, "")
                if (s.isNotBlank()) opts.add(s)
            }
            out.add(Question(q.str("title"), opts))
        }
        return out
    }

    /** 最近一轮里 agentMessage 带的待回答选项（Codex 的“提问”）。 */
    private fun questionsOfTurn(turn: JSONObject?): List<Question> {
        if (turn == null) return emptyList()
        val items = turn.optJSONArray("items") ?: return emptyList()
        for (i in items.length() - 1 downTo 0) {
            val it = items.optJSONObject(i) ?: continue
            if (it.str("type") != "agentMessage") continue
            val qs = questionsOfAgentMessage(it)
            if (qs.isNotEmpty()) return qs
        }
        return emptyList()
    }

    private fun lastActionOfTurn(turn: JSONObject?): LastAction? {
        val items = turn?.optJSONArray("items") ?: return null
        for (i in items.length() - 1 downTo 0) {
            val it = items.optJSONObject(i) ?: continue
            when (it.str("type")) {
                "agentMessage" -> if (it.str("text").isNotBlank()) return LastAction("回复", it.str("text").take(80))
                "commandExecution" -> {
                    val cmd = it.str("command").lineSequence().firstOrNull()?.take(90) ?: ""
                    return LastAction("运行", cmd)
                }
                "mcpToolCall" -> return LastAction(it.str("tool").ifBlank { "工具" }, it.str("server"))
                "webSearch" -> return LastAction("搜索", it.str("query"))
                "fileChange" -> return LastAction("改文件", "")
                "reasoning" -> return LastAction("思考", "")
                else -> {}
            }
        }
        return null
    }

    private fun contentText(arr: JSONArray?): String {
        if (arr == null) return ""
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.str("type") == "text") sb.append(o.str("text"))
        }
        return sb.toString()
    }

    private fun arrayText(arr: JSONArray?): String {
        if (arr == null) return ""
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val v = arr.opt(i)
            val s = when (v) {
                is String -> v
                is JSONObject -> v.str("text").ifBlank { v.str("summary") }
                else -> ""
            }
            if (s.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append(s)
            }
        }
        return sb.toString()
    }

    /** Codex 会把附件说明拼进 userMessage 文本；界面只显示真正的 My request，附件用图片/文件 chip 展示。 */
    private fun cleanUserText(text: String): String {
        val marker = "## My request:"
        val idx = text.indexOf(marker)
        if (idx >= 0 && text.contains("# Files mentioned by the user:")) {
            return text.substring(idx + marker.length).trim()
        }
        // 用户消息常以换行结尾；不 trim 会让 Text 多出一整行，气泡底部出现空白。
        return text.trim()
    }

    private fun userFileMentions(text: String): List<String> {
        val marker = text.indexOf("## My request:")
        val head = if (marker >= 0) text.substring(0, marker) else return emptyList()
        val out = ArrayList<String>()
        val re = Regex("^## (.+?): (.+)$")
        for (line in head.lines()) {
            val m = re.matchEntire(line.trim()) ?: continue
            val name = m.groupValues[1].trim()
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext == "png" || ext == "jpg" || ext == "jpeg" || ext == "webp" || ext == "gif") continue
            if (name.isNotBlank()) out.add(name)
        }
        return out
    }

    private fun changesOfFileChange(item: JSONObject): Changes? {
        val arr = item.optJSONArray("changes") ?: return null
        val files = ArrayList<FileChange>()
        var totalA = 0
        var totalD = 0
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val kind = c.optJSONObject("kind")?.str("type") ?: c.str("kind")
            val diff = c.str("diff")
            var add = 0
            var del = 0
            for (line in diff.lineSequence()) {
                if (line.startsWith("+") && !line.startsWith("+++")) add++
                else if (line.startsWith("-") && !line.startsWith("---")) del++
            }
            totalA += add
            totalD += del
            files.add(FileChange(c.str("path"), kind, add, del, diff))
        }
        if (files.isEmpty()) return null
        return Changes(files, totalA, totalD)
    }

    private fun workEntryOf(item: JSONObject): WorkEntry? {
        val typ = item.str("type")
        val ms = item.long("startedAtMs")
        val at = if (ms > 0) ms / 1000.0 else 0.0
        return when (typ) {
            "reasoning" -> {
                val text = arrayText(item.optJSONArray("summary")).ifBlank { arrayText(item.optJSONArray("content")) }
                WorkEntry(role = "text", label = "思考", text = text, at = at)
            }
            "commandExecution" -> {
                val st = item.str("status")
                val label = when (st) {
                    "inProgress" -> "运行中"
                    "failed" -> "运行失败"
                    else -> "运行"
                }
                val exit = item.opt("exitCode")?.let { if (it == JSONObject.NULL) null else (it as? Number)?.toInt() }
                WorkEntry(
                    role = "action", label = label, text = item.str("command"), at = at,
                    output = item.str("aggregatedOutput"), status = st,
                    exitCode = exit, durationMs = item.longOrNull("durationMs"),
                )
            }
            "mcpToolCall" -> {
                val lbl = (item.str("server") + "/" + item.str("tool")).trim('/')
                val args = item.opt("arguments")?.toString() ?: ""
                val result = item.optJSONObject("result")?.let { arrayText(it.optJSONArray("content")) } ?: ""
                val err = item.opt("error")?.let { if (it == JSONObject.NULL) "" else it.toString() } ?: ""
                val output = listOf(result, err).filter { it.isNotBlank() }.joinToString("\n")
                WorkEntry(
                    role = "action", label = lbl.ifBlank { "工具" }, text = args.take(400), at = at,
                    output = output, status = item.str("status"), durationMs = item.longOrNull("durationMs"),
                )
            }
            "webSearch" -> WorkEntry(role = "action", label = "搜索", text = item.str("query"), at = at)
            "imageView" -> WorkEntry(role = "action", label = "看图", text = item.str("path"), at = at)
            "fileChange" -> {
                val ch = changesOfFileChange(item)
                WorkEntry(
                    role = "action", label = "改文件",
                    text = ch?.files?.joinToString(", ") { it.path.substringAfterLast('/') } ?: "",
                    at = at, changes = ch,
                )
            }
            "plan" -> WorkEntry(role = "text", label = "计划", text = item.str("text"), at = at)
            "subAgentActivity" -> WorkEntry(role = "action", label = "子 agent", text = (item.str("kind") + " " + item.str("agentPath")).trim(), at = at)
            "sleep" -> WorkEntry(role = "action", label = "等待", text = "", at = at)
            "contextCompaction" -> WorkEntry(role = "action", label = "压缩上下文", text = "", at = at)
            "collabAgentToolCall" -> WorkEntry(role = "action", label = "协作", text = (item.str("tool") + " " + item.str("prompt")).take(160), at = at)
            "dynamicToolCall" -> WorkEntry(role = "action", label = (item.str("namespace") + "/" + item.str("tool")).trim('/'), text = "", at = at)
            else -> null
        }
    }

    /** 一轮 turn 的 items → 界面条目：用户气泡 → 过程块 → Codex 回复。 */
    private fun transcriptOfTurn(turn: JSONObject): List<TranscriptEntry> {
        val items = turn.optJSONArray("items") ?: return emptyList()
        val users = ArrayList<TranscriptEntry>()
        val works = ArrayList<WorkEntry>()
        val agents = ArrayList<TranscriptEntry>()
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            when (it.str("type")) {
                "userMessage" -> {
                    val rawText = contentText(it.optJSONArray("content"))
                    val text = cleanUserText(rawText)
                    val files = userFileMentions(rawText)
                    val imgs = ArrayList<String>()
                    val c = it.optJSONArray("content")
                    if (c != null) for (j in 0 until c.length()) {
                        val o = c.optJSONObject(j) ?: continue
                        when (val typ = o.str("type")) {
                            "text" -> { }
                            "localImage" -> {
                                val p = o.str("path")
                                imgs.add(if (p.isNotBlank()) "local:$p" else "localImage")
                            }
                            "image" -> {
                                val u = o.str("url")
                                imgs.add(if (u.isNotBlank()) "url:$u" else "image")
                            }
                            else -> imgs.add(typ)
                        }
                    }
                    if (text.isNotBlank() || imgs.isNotEmpty()) {
                        val ms = it.long("startedAtMs")
                        users.add(TranscriptEntry(role = "user", at = if (ms > 0) ms / 1000.0 else 0.0, text = text,
                            images = imgs, files = files, id = it.str("id").ifBlank { null }))
                    }
                }
                "agentMessage" -> {
                    val ms = it.long("startedAtMs")
                    val at = if (ms > 0) ms / 1000.0 else 0.0
                    val phase = it.str("phase")
                    val text = it.str("text")
                    if (phase == "commentary") {
                        // Codex 桌面版把过程里的 commentary 回复和工具调用一起折叠在「用时 X 秒」里；
                        // 只有 final_answer 留在外面。之前全部当成 agent 顶层消息，导致折叠失效。
                        if (text.isNotBlank()) works.add(WorkEntry(role = "text", text = text, at = at))
                    } else {
                        agents.add(TranscriptEntry(role = "agent", at = at, text = text, final = true,
                            id = it.str("id").ifBlank { null }, questions = questionsOfAgentMessage(it)))
                    }
                }
                else -> workEntryOf(it)?.let { works.add(it) }
            }
        }
        val out = ArrayList<TranscriptEntry>()
        out.addAll(users)
        if (works.isNotEmpty()) {
            val allFiles = ArrayList<FileChange>()
            var a = 0
            var d = 0
            for (w in works) {
                w.changes?.let { ch ->
                    allFiles.addAll(ch.files)
                    a += ch.added
                    d += ch.deleted
                }
            }
            val tms = turn.long("startedAtMs")
            out.add(
                TranscriptEntry(
                    role = "work",
                    at = if (tms > 0) tms / 1000.0 else 0.0,
                    entries = works,
                    durationMs = turn.longOrNull("durationMs"),
                    changes = if (allFiles.isEmpty()) null else Changes(allFiles, a, d),
                    id = "turn-" + turn.str("id"),
                )
            )
        }
        out.addAll(agents)
        return out
    }

    private fun transcriptOfDescTurns(turnsDesc: JSONArray): List<TranscriptEntry> {
        val out = ArrayList<TranscriptEntry>()
        for (i in turnsDesc.length() - 1 downTo 0) {
            turnsDesc.optJSONObject(i)?.let { out.addAll(transcriptOfTurn(it)) }
        }
        return out
    }

    private fun cursorOf(o: JSONObject): String? =
        if (o.isNull("nextCursor")) null else o.str("nextCursor").ifBlank { null }

    private val usageTriedAt = ConcurrentHashMap<String, Long>()
    /** threadId → 最近一次从 rollout 读取 token 统计的时间（用于刷新桌面版打开会话）。 */
    private val rolloutStatsAt = ConcurrentHashMap<String, Long>()

    /**
     * 统计行（tokens / 上下文 / 缓存）靠 thread/tokenUsage/updated 通知 —— 线程得先在 app-server 里
     * 载入（thread/resume）才会推。每个线程最多 60 秒试一次。
     */
    private suspend fun ensureUsage(server: Server, threadId: String) {
        if (AppServer.tokenUsage.containsKey(threadId)) return
        val now = System.currentTimeMillis()
        val last = usageTriedAt[threadId] ?: 0L
        if (now - last < 60_000) return
        usageTriedAt[threadId] = now
        try {
            AppServer.call(server, "thread/resume", JSONObject().put("threadId", threadId), 30_000)
        } catch (_: Exception) {
        }
    }

    /**
     * 桌面版打开的 thread 无法 thread/resume，因此收不到 thread/tokenUsage/updated 通知。
     * 改从该 thread 的 rollout JSONL 尾部读最后一个 token_count（宿主 helper），
     * 转换成与通知相同的 tokenUsage 结构；普通 thread 仍优先用通知。
     */
    private suspend fun maybeRolloutStats(server: Server, threadId: String) {
        val now = System.currentTimeMillis()
        val last = rolloutStatsAt[threadId] ?: 0L
        val hasUsage = AppServer.tokenUsage.containsKey(threadId)
        val tracked = rolloutStatsAt.containsKey(threadId)
        val need = (!hasUsage && now - last >= 5_000) || (tracked && now - last >= 10_000)
        if (!need) return
        rolloutStatsAt[threadId] = now
        try {
            val j = HostGuard.codexStats(server, threadId)
            if (j.optBoolean("ok", false)) {
                j.optJSONObject("tokenUsage")?.let { AppServer.tokenUsage[threadId] = it }
            }
        } catch (_: Exception) {
        }
    }

    private fun statsOf(threadId: String): Stats? {
        val tu = AppServer.tokenUsage[threadId] ?: return null
        val total = tu.optJSONObject("total") ?: return null
        val last = tu.optJSONObject("last") ?: JSONObject()
        val ctx = tu.longOrNull("modelContextWindow")
        val inTok = total.long("inputTokens")
        val cached = total.long("cachedInputTokens")
        val contextPercent = if (ctx != null && ctx > 0) last.long("totalTokens") * 100.0 / ctx else null
        val cacheHit = if (inTok > 0) cached * 100.0 / inTok else null
        return Stats(
            tokensUsed = total.long("totalTokens"),
            turns = 0,          // app-server 不直接给总轮次/步数，先不显示（UI 会跳过 0）
            steps = 0,
            contextPercent = contextPercent,
            cacheHitPercent = cacheHit,
        )
    }

    /* ---------- 对外：和界面直接说话的几个函数 ---------- */

    /** 只验证能不能连上（扫码连接时用）。 */
    suspend fun ping(server: Server) {
        withContext(Dispatchers.IO) {
            AppServer.call(server, "thread/list", JSONObject().put("limit", 1).put("archived", false), 10_000)
        }
    }

    suspend fun state(server: Server): StateData = withContext(Dispatchers.IO) {
        val res = AppServer.call(server, "thread/list",
            JSONObject().put("limit", 60).put("archived", false), 20_000)
        val arr = res.optJSONArray("data") ?: JSONArray()
        val list = ArrayList<SessionItem>()
        val now = nowSec()
        // app-server 的 thread/list 偶尔会把同一个 thread 返回两次（置顶/分组切换后见过）。
        // 直接拿去当 LazyColumn 的 key 会崩：Key "…" was already used。这里按 id 去重。
        val seenIds = HashSet<String>()
        val threads = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val id = t.str("id")
            if (id.isBlank() || !seenIds.add(id)) continue
            threads.add(t)
        }
        // 高延迟 VPN（如飞连）下逐个取 turns 很容易超过外层 25s 超时；限制并发 6 路并行取。
        val lastTurns = arrayOfNulls<JSONObject>(threads.size)
        val sem = Semaphore(6)
        coroutineScope {
            threads.forEachIndexed { idx, t ->
                launch {
                    sem.withPermit {
                        try {
                            // 首页只需要最后一轮的状态/提问/最后动作；itemsView=summary 不展开全部工具项，
                            // 对超大/卡住的历史 thread（如「富文本复制粘贴」）也能秒回，避免整页 state 超时。
                            val tl = AppServer.call(server, "thread/turns/list",
                                JSONObject().put("threadId", t.str("id")).put("limit", 1)
                                    .put("sortDirection", "desc").put("itemsView", "summary"), 8_000)
                            lastTurns[idx] = tl.optJSONArray("data")?.optJSONObject(0)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }
        for (i in threads.indices) {
            val t = threads[i]
            val id = t.str("id")
            val lastTurn = lastTurns[i]
            val cwd = t.strOrNull("cwd")
            val rec = t.long("recencyAt").let { if (it > 0) it else t.long("updatedAt") }
            val qs = questionsOfTurn(lastTurn)
            list.add(
                SessionItem(
                    id = id,
                    title = t.str("name").ifBlank { t.str("preview") }.ifBlank { "(无标题)" },
                    project = projectOf(cwd),
                    state = stateOfThread(t, lastTurn),
                    model = t.strOrNull("model"),
                    cwd = cwd,
                    updatedAt = t.long("updatedAt"),
                    recencyAt = rec,
                    pinned = !t.isNull("section"),
                    activityAgeSec = (now - rec).coerceAtLeast(0),
                    question = qs.firstOrNull()?.title,
                    questions = qs,
                    lastAction = lastActionOfTurn(lastTurn),
                )
            )
        }
        StateData(
            counts = Counts(list.size, list.count { it.state == "running" }, list.count { it.state == "waiting" }),
            sessions = list,
            generatedAt = now,
        )
    }

    suspend fun status(server: Server, threadId: String, items: Int = 12): StatusData = withContext(Dispatchers.IO) {
        ensureUsage(server, threadId)
        maybeRolloutStats(server, threadId)
        val rd = AppServer.call(server, "thread/read", JSONObject().put("threadId", threadId), 20_000)
        val t = rd.optJSONObject("thread") ?: JSONObject()
        val tl = AppServer.call(server, "thread/turns/list",
            JSONObject().put("threadId", threadId).put("limit", 6)
                .put("sortDirection", "desc").put("itemsView", "full"), 30_000)
        val desc = tl.optJSONArray("data") ?: JSONArray()
        val lastTurn = desc.optJSONObject(0)
        val nc = cursorOf(tl)
        StatusData(
            id = threadId,
            title = t.str("name").ifBlank { t.str("preview") }.ifBlank { "(无标题)" },
            project = projectOf(t.strOrNull("cwd")),
            state = stateOfThread(t, lastTurn),
            model = t.strOrNull("model"),
            reasoningEffort = t.strOrNull("reasoningEffort"),
            cwd = t.strOrNull("cwd"),
            questions = questionsOfTurn(lastTurn),
            transcript = transcriptOfDescTurns(desc),
            transcriptHasMore = nc != null,
            transcriptBefore = nc,
            dispatch = "direct",
            locked = false,
            turn = lastTurn?.let {
                TurnInfo(it.str("status"), it.longOrNull("startedAt"), it.longOrNull("durationMs"))
            },
            turnId = lastTurn?.str("id")?.ifBlank { null },
            stats = statsOf(threadId),
        )
    }

    /** 往更早的轮次翻一页。cursor 是 app-server 给的 nextCursor。 */
    suspend fun more(server: Server, threadId: String, cursor: String?, limit: Int = 6): MoreData = withContext(Dispatchers.IO) {
        val params = JSONObject().put("threadId", threadId).put("limit", limit)
            .put("sortDirection", "desc").put("itemsView", "full")
        if (!cursor.isNullOrBlank()) params.put("cursor", cursor)
        val tl = AppServer.call(server, "thread/turns/list", params, 30_000)
        val desc = tl.optJSONArray("data") ?: JSONArray()
        val nc = cursorOf(tl)
        MoreData(entries = transcriptOfDescTurns(desc), hasMore = nc != null, before = nc)
    }

    suspend fun send(server: Server, threadId: String, message: String, model: String?, effort: String?, resume: Boolean = true): String =
        withContext(Dispatchers.IO) {
            // 先把会话载入这台 app-server（和官方客户端一样），再发起一轮。
            // 刚 thread/start 出来的新会话还没有 rollout：thread/resume 会报 no rollout，必须跳过。
            if (resume) {
                try {
                    AppServer.call(server, "thread/resume", JSONObject().put("threadId", threadId), 60_000)
                } catch (e: Exception) {
                    val msg = e.message ?: ""
                    // Codex 桌面版正打开着这个会话：桌面 app-server 持有 writer，别的 app-server 无法 resume。
                    // 这种情况改走桌面版自己的 composer（CDP 调试端口）提交；消息仍落在同一个 thread。
                    if (msg.contains("active writer", true) || msg.contains("thread-store conflict", true)) {
                        return@withContext try {
                            HostGuard.desktopSend(server, threadId, message)
                        } catch (ce: Exception) {
                            throw AppServerException(ce.message ?: "桌面版发送失败")
                        }
                    }
                    throw AppServerException("加载会话失败：${e.message}")
                }
            }
            val text = JSONObject().put("type", "text").put("text", message).put("text_elements", JSONArray())
            val params = JSONObject().put("threadId", threadId).put("input", JSONArray().put(text))
            if (!model.isNullOrBlank()) params.put("model", model)
            if (!effort.isNullOrBlank()) params.put("effort", effort)
            AppServer.call(server, "turn/start", params, 90_000)
            "已发送"
        }

    suspend fun models(server: Server): ModelCatalog = withContext(Dispatchers.IO) {
        val res = AppServer.call(server, "model/list", JSONObject(), 20_000)
        val arr = res.optJSONArray("data") ?: JSONArray()
        val list = ArrayList<ModelInfo>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (m.optBoolean("hidden", false)) continue
            val id = m.str("model").ifBlank { m.str("id") }
            if (id.isBlank()) continue
            val efforts = ArrayList<String>()
            val ea = m.optJSONArray("supportedReasoningEfforts")
            if (ea != null) for (j in 0 until ea.length()) {
                val e = ea.opt(j)
                val v = when (e) {
                    is JSONObject -> e.str("reasoningEffort")
                    is String -> e
                    else -> ""
                }
                if (v.isNotBlank() && !efforts.contains(v)) efforts.add(v)
            }
            var images = false
            val mods = m.optJSONArray("inputModalities")
            if (mods != null) for (j in 0 until mods.length()) if (mods.optString(j) == "image") images = true
            list.add(
                ModelInfo(
                    id = id,
                    name = m.str("displayName").ifBlank { id },
                    description = m.str("description"),
                    default = m.optBoolean("isDefault", false),
                    defaultEffort = m.strOrNull("defaultReasoningEffort"),
                    efforts = efforts,
                    images = images,
                )
            )
        }
        val def = list.firstOrNull { it.default }?.id ?: list.firstOrNull()?.id
        ModelCatalog(list, def)
    }
    /** 置顶 / 取消置顶：把 thread 放进名字叫「置顶」的 section（没有就创建）；取消时移出 section。 */
    suspend fun setPinned(server: Server, threadId: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        if (!pinned) {
            AppServer.call(server, "thread/section/move",
                JSONObject().put("threadId", threadId).put("sectionId", JSONObject.NULL), 15_000)
            return@withContext
        }
        val res = AppServer.call(server, "thread/section/list", JSONObject().put("limit", 50), 15_000)
        val arr = res.optJSONArray("data")
        var sid: String? = null
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.str("name") == "置顶") { sid = o.str("id"); break }
        }
        if (sid == null) {
            val c = AppServer.call(server, "thread/section/create", JSONObject().put("name", "置顶"), 15_000)
            sid = c.optJSONObject("section")?.str("id")
        }
        if (sid.isNullOrBlank()) throw AppServerException("没能创建置顶分组")
        AppServer.call(server, "thread/section/move",
            JSONObject().put("threadId", threadId).put("sectionId", sid), 15_000)
    }

    suspend fun renameThread(server: Server, threadId: String, name: String) = withContext(Dispatchers.IO) {
        AppServer.call(server, "thread/name/set", JSONObject().put("threadId", threadId).put("name", name), 15_000)
    }

    suspend fun archiveThread(server: Server, threadId: String) = withContext(Dispatchers.IO) {
        AppServer.call(server, "thread/archive", JSONObject().put("threadId", threadId), 15_000)
    }

    /** v2.9 新会话：thread/start（cwd / model 可选）→ 返回 thread id。 */
    suspend fun startThread(server: Server, cwd: String?, model: String?): String = withContext(Dispatchers.IO) {
        val params = JSONObject()
        if (!cwd.isNullOrBlank()) params.put("cwd", cwd)
        if (!model.isNullOrBlank()) params.put("model", model)
        val res = AppServer.call(server, "thread/start", params, 30_000)
        val id = res.optJSONObject("thread")?.str("id") ?: ""
        if (id.isBlank()) throw AppServerException("thread/start 没有返回会话 id")
        id
    }

    /** v2.9 对话：引导当前回合（turn/steer）。 */
    suspend fun steer(server: Server, threadId: String, turnId: String, message: String) = withContext(Dispatchers.IO) {
        val text = JSONObject().put("type", "text").put("text", message).put("text_elements", JSONArray())
        AppServer.call(server, "turn/steer",
            JSONObject().put("threadId", threadId).put("expectedTurnId", turnId).put("input", JSONArray().put(text)), 30_000)
    }

    /** v2.9 对话：停止当前回合（turn/interrupt）。 */
    suspend fun interrupt(server: Server, threadId: String, turnId: String) = withContext(Dispatchers.IO) {
        AppServer.call(server, "turn/interrupt", JSONObject().put("threadId", threadId).put("turnId", turnId), 15_000)
    }

}
