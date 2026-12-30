package io.github.maxjchuang.agentpocket

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket

/** 一条会话 + 它属于哪台主机（v2.9：首页/会话是跨主机聚合视图）。 */
data class HostSession(val server: Server, val item: SessionItem) {
    val key: String get() = server.base + "|" + item.id
}

/** 全局状态：当前电脑、会话列表快照、当前页面。不引 ViewModel，够用且好懂。 */
class AppState(context: Context) {
    val store = Store(context)
    val appContext: Context = context.applicationContext

    /* ---------- 自更新：GitHub Releases ---------- */
    var update by mutableStateOf<UpdateInfo?>(null)
    var updateDialog by mutableStateOf(false)
    var updateChecking by mutableStateOf(false)
    var updateMessage by mutableStateOf<String?>(null)
    var updateError by mutableStateOf<String?>(null)
    var updateProgress by mutableStateOf<Float?>(null)
    var updateCheckedOk by mutableStateOf(false)

    /** 去 GitHub 查最新 release；有更新就弹对话框（manual=true 时会给「已是最新」之类的提示）。 */
    suspend fun checkUpdate(manual: Boolean = false) {
        if (updateChecking) return
        updateChecking = true
        if (manual) { updateMessage = null; updateError = null }
        android.util.Log.d("AgentPocketUpdate", "check start manual=$manual")
        try {
            val info = Updater.latestRelease()
            updateCheckedOk = true
            val cur = Updater.currentVersion(appContext)
            android.util.Log.d("AgentPocketUpdate", "latest=${info?.tag} current=$cur")
            if (info != null && Updater.isNewer(info.version, cur)) {
                update = info
                updateDialog = true
                updateMessage = null
            } else if (manual) {
                updateMessage = "已是最新版本（$cur）"
            }
        } catch (e: Exception) {
            updateCheckedOk = false
            android.util.Log.d("AgentPocketUpdate", "error: ${e.message}")
            if (manual) updateError = e.message ?: "检查更新失败"
        } finally {
            updateChecking = false
        }
    }

    /** 下载最新 APK → 拉起系统安装器（需要用户点一下系统弹的「安装」）。 */
    suspend fun downloadUpdate() {
        val info = update ?: return
        if (updateProgress != null) return
        updateError = null
        val cached = java.io.File(java.io.File(appContext.filesDir, "updates"), info.apkName.ifBlank { "agent-pocket.apk" })
        if (cached.exists() && (info.size <= 0 || cached.length() == info.size)) {
            updateDialog = false
            val started = Updater.install(appContext, cached)
            updateMessage = if (started) "已启动系统安装器…"
            else "已下载好；请在系统设置里允许 Agent Pocket「安装未知应用」后再点一次更新"
            return
        }
        updateProgress = 0f
        try {
            val f = Updater.download(info, appContext) { p -> updateProgress = p }
            updateProgress = null
            updateDialog = false
            val started = Updater.install(appContext, f)
            updateMessage = if (started) "已启动系统安装器…"
            else "已下载好；请在系统设置里允许 Agent Pocket「安装未知应用」后再点一次更新"
        } catch (e: Exception) {
            updateProgress = null
            updateError = e.message ?: "下载失败"
        }
    }

    /* ---------- 连接 / 会话 / 页面 ---------- */
    var server by mutableStateOf(store.current() ?: store.servers().firstOrNull())
    var state by mutableStateOf<StateData?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var updatedAt by mutableStateOf(0L)
    var tab by mutableStateOf(0)
    var threadId by mutableStateOf<String?>(null)
    var newThread by mutableStateOf(false)
    var pendingDraft by mutableStateOf<String?>(null)
    var toast by mutableStateOf<String?>(null)
    var paused by mutableStateOf(false)   // 我的 → 电脑与连接 →「断开」

    /* ---------- v2.9：主机范围 / 多主机聚合 ---------- */
    var hostScope by mutableStateOf(store.current()?.base ?: store.servers().firstOrNull()?.base ?: "all")
    var hostStates by mutableStateOf<Map<String, StateData>>(emptyMap())
    var hostOnline by mutableStateOf<Map<String, Boolean>>(emptyMap())
    var hostErrors by mutableStateOf<Map<String, String>>(emptyMap())

    /* ---------- v2.9：会话页偏好 ---------- */
    var group by mutableStateOf(store.group())
    var sort by mutableStateOf(store.sort())
    var searchOpen by mutableStateOf(false)
    var search by mutableStateOf("")

    /* ---------- v2.9：主题 / 置顶 / 弹层 ---------- */
    var themeMode by mutableStateOf(store.themeMode())
    var localPins by mutableStateOf(store.localPins())
    var agentSheet by mutableStateOf(false)
    /** 当前 Agent：codex / dsh（v2.9.1 只支持这两个）。 */
    var agent by mutableStateOf(store.agent())
    var lastSession by mutableStateOf(store.lastSession())
    var compTab by mutableStateOf("term")   // 电脑页：终端 / 屏幕
    var diff by mutableStateOf<Changes?>(null)   // 对话 → 全屏改动

    /** devbox 上的地址看门狗（Mac 报 IP，手机查/改）。默认值就是这台 devbox。 */
    var watchdogUrl by mutableStateOf(store.watchdogUrl().ifBlank { DEFAULT_WATCHDOG_URL })

    private var busy = false
    private var lastWatchdogTry = 0L

    fun showToast(msg: String) { toast = msg }

    fun disconnect() {
        paused = true
        Dsh.reset()
        AppServer.reset()
        error = "已断开"
        showToast("已断开连接")
    }

    fun reconnect() {
        paused = false
        error = null
        showToast("正在重新连接…")
    }

    fun setTheme(mode: String) { themeMode = mode; store.setThemeMode(mode) }

    fun agentTitle(): String = agentNameOf(agent)
    fun agentNameOf(a: String): String = if (a == "dsh") "DeepSeek Harness" else "Codex"
    /** 电脑页 AI 指令框要发到哪：从会话标题栏「电脑」入口带过来的那个会话（= 最近打开的会话）。 */
    fun computerTarget(): SessionRef? = lastSession

    fun chooseAgent(a: String) {
        if (agent == a) return
        agent = a
        store.setAgent(a)
        threadId = null
        diff = null
        newThread = false
        pendingDraft = null
        searchOpen = false
        search = ""
        if (a == "dsh") Dsh.ensureConnected(server ?: return)
    }
    fun chooseGroup(g: String) { group = g; store.setGroup(g) }
    fun toggleSort() { sort = if (sort == "new") "old" else "new"; store.setSort(sort) }

    fun servers(): List<Server> = store.servers()

    /** 当前 hostScope 覆盖的会话（合并各主机快照），顺序按置顶 + recency。 */
    fun scopeSessions(): List<HostSession> {
        if (agent == "dsh") return dshSessionsScope()
        val ss = store.servers().filter { hostScope == "all" || it.base == hostScope }
        val out = ArrayList<HostSession>()
        for (s in ss) hostStates[s.base]?.sessions?.forEach { out.add(HostSession(s, it)) }
        out.sortWith(compareByDescending<HostSession> { it.item.recencyAt })
        return out
    }

    fun waitingCount(): Int = scopeSessions().count { it.item.state == "waiting" }

    /** 当前 Agent 下的 Codex 会话数（Agent sheet 用）。 */
    fun codexSessionCount(): Int {
        var n = 0
        for (s in store.servers()) if (hostScope == "all" || s.base == hostScope) n += hostStates[s.base]?.sessions?.size ?: 0
        return n
    }

    /** DeepSeek Harness 的会话，映射成与 Codex 相同的行模型（Home / Sessions 共用）。 */
    fun dshSessionsScope(): List<HostSession> {
        val s = server ?: return emptyList()
        val now = System.currentTimeMillis() / 1000
        return Dsh.sessions.mapIndexed { idx, ds ->
            val st = Dsh.stateOf(ds.id)
            HostSession(s, SessionItem(
                id = ds.id,
                title = Dsh.titleFor(ds.id),
                project = ds.project,
                state = st,
                model = Dsh.modelFor(ds.id),
                cwd = ds.cwd,
                updatedAt = now - idx * 3600L,
                recencyAt = now - idx * 3600L,
                pinned = false,
                activityAgeSec = idx * 3600L,
                question = null,
                questions = emptyList(),
                lastAction = null,
            ))
        }
    }

    fun chooseHostScope(scope: String) {
        hostScope = scope
        store.setHostScope(scope)
        if (scope != "all") {
            val s = store.servers().firstOrNull { it.base == scope }
            if (s != null && server?.base != scope) {
                server = s
                store.setCurrent(scope)
            }
        }
        threadId = null
    }

    /**
     * 刷新每台主机的快照（并发）。首页/会话是 all 聚合视图，能力更强的多主机版本：
     * 失败的主机保留上一次数据、并记进 hostErrors；hostOnline 只反映这次是否连上。
     */
    suspend fun refreshState() {
        if (busy || paused) return
        busy = true
        loading = true
        try {
            val list = store.servers()
            val ok = LinkedHashMap<String, StateData>()
            val errs = LinkedHashMap<String, String>()
            coroutineScope {
                list.map { s ->
                    async {
                        try {
                            val d = withTimeoutOrNull(25_000L) { AppServerApi.state(s) }
                            if (d != null) ok[s.base] = d else errs[s.base] = "连接超时"
                        } catch (e: Exception) {
                            errs[s.base] = e.message ?: "连接失败"
                        }
                    }
                }.awaitAll()
            }
            // 自动选一台能连上的机器：当前机器优先，否则用保存的其他机器；不需要用户记 IP。
            var cur = server
            if (cur == null || !ok.containsKey(cur.base)) {
                val fallback = list.firstOrNull { ok.containsKey(it.base) }
                if (fallback != null) {
                    AppServer.reset()
                    store.setCurrent(fallback.base)
                    server = fallback
                    hostScope = fallback.base
                    store.setHostScope(fallback.base)
                    cur = fallback
                    state = ok[fallback.base]
                    error = null
                } else if (cur != null) {
                    // 保存的地址都不通：再问 devbox 看门狗有没有这台 Mac 的新地址。
                    maybeWatchdogRecover(cur)
                    cur = server
                }
            }
            // 同一 token 的历史 IP 已由 Store 合并；再清掉其他确认连不上的旧记录。
            val keep = server?.base
            for (s in list) {
                if (!ok.containsKey(s.base) && s.base != keep) store.remove(s.base)
            }
            // 刷新当前机器名字（initialize 可能刚自动命名 Mac/Devbox），并固定单机范围。
            val fresh = store.servers()
            cur = server?.let { now -> fresh.firstOrNull { it.base == now.base } } ?: cur
            if (cur != null) {
                server = cur
                if (hostScope != cur.base) {
                    hostScope = cur.base
                    store.setHostScope(cur.base)
                }
            }
            hostStates = ok
            hostOnline = fresh.associate { it.base to ok.containsKey(it.base) }
            hostErrors = errs
            updatedAt = System.currentTimeMillis()
            state = cur?.let { ok[it.base] }
            error = if (cur == null) null else if (ok.containsKey(cur.base)) null else errs[cur.base]
        } finally {
            loading = false
            busy = false
        }
    }

    /** 连不上 Mac 时去 devbox 看门狗查最新 IP，变了就切过去（30 秒最多试一次）。 */
    private suspend fun maybeWatchdogRecover(s: Server) {
        val url = watchdogUrl.trim().trimEnd('/')
        if (url.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastWatchdogTry < 30_000) return
        lastWatchdogTry = now
        try {
            for (rec in watchdogRecords(url, s.token)) {
                val base = "ws://${rec.ip}:${rec.codexPort}"
                if (rec.ip.isBlank() || base == s.base) continue
                // 手机飞连全局模式会把热点网段（10.214.x）也接管进 tun0，此时只有 VPN IP 可达；
                // 反之手机没开 VPN 时热点 IP 可达而 VPN IP 不可达。TCP 探测后再切，避免来回跳。
                if (!portReachable(rec.ip, rec.codexPort)) continue
                val ns = s.copy(base = base)
                store.add(ns)
                server = ns
                hostScope = base
                store.setHostScope(base)
                state = null
                error = null
                loading = false
                busy = false
                lastWatchdogTry = System.currentTimeMillis()
                break
            }
        } catch (_: Exception) {
        }
    }

    /** 看门狗同时记录 mac（en0 热点/办公网 IP）和 mac-vpn（飞连 utun IP）；VPN 记录只接受 3 分钟内的。 */
    private suspend fun watchdogRecords(url: String, token: String): List<WatchdogRecord> {
        val out = ArrayList<WatchdogRecord>()
        val primary = try { Api.watchdogLookup(url, token, "mac") } catch (_: Exception) { null }
        if (primary != null && primary.ip.isNotBlank()) out.add(primary)
        val vpn = try { Api.watchdogLookup(url, token, "mac-vpn") } catch (_: Exception) { null }
        if (vpn != null && vpn.ip.isNotBlank() && vpn.ageSec <= 180) out.add(vpn)
        return out
    }

    private suspend fun portReachable(ip: String, port: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { it.connect(InetSocketAddress(ip, port), 800); true }
        } catch (_: Exception) {
            false
        }
    }

    /** 手动「查询 Mac 地址」用：优先返回当前手机网络实际可达的看门狗记录（热点 IP 或 VPN IP）。 */
    suspend fun bestWatchdogRecord(): WatchdogRecord? {
        val url = watchdogUrl.trim().trimEnd('/')
        if (url.isEmpty()) return null
        val s = server ?: return null
        val recs = watchdogRecords(url, s.token)
        return recs.firstOrNull { portReachable(it.ip, it.codexPort) } ?: recs.firstOrNull()
    }

    /** 把当前电脑的地址改成看门狗记录里的 IP（同一台 Mac，token 不变）。 */
    fun applyWatchdog(rec: WatchdogRecord): Boolean {
        val s = server ?: return false
        val base = "ws://${rec.ip}:${rec.codexPort}"
        if (base == s.base) return false
        val ns = s.copy(base = base)
        store.add(ns)
        server = ns
        hostScope = base
        store.setHostScope(base)
        state = null
        error = null
        loading = false
        busy = false
        lastWatchdogTry = System.currentTimeMillis()
        return true
    }

    fun updateWatchdogUrl(url: String) {
        val v = url.trim().trimEnd('/')
        watchdogUrl = v
        store.setWatchdogUrl(v)
    }

    fun connect(s: Server) {
        AppServer.reset()
        store.add(s)
        server = s
        hostScope = s.base
        store.setHostScope(s.base)
        state = null
        error = null
        loading = false
        busy = false
        paused = false
        tab = 0
        threadId = null
        newThread = false
    }

    fun switchTo(base: String) {
        val s = store.servers().firstOrNull { it.base == base } ?: return
        AppServer.reset()
        store.setCurrent(base)
        server = s
        hostScope = base
        store.setHostScope(base)
        state = null
        error = null
        loading = false
        busy = false
        threadId = null
    }

    fun forget(base: String) {
        store.remove(base)
        if (hostScope == base) {
            hostScope = "all"
            store.setHostScope("all")
        }
        if (server?.base == base) {
            server = store.current()
            state = null
            error = null
        }
    }

    /** 给一台机器起名；同一 token 的所有地址共享这个名字。 */
    fun renameMachine(base: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        val target = store.servers().firstOrNull { it.base == base } ?: return
        store.rename(target, n)
        val updated = store.servers().firstOrNull { it.base == base } ?: return
        if (server?.base == base) server = updated
    }

    /** 打开对话；hostBase 用来从聚合列表里打开别的主机的会话。 */
    fun openThread(id: String, draft: String? = null, hostBase: String? = null) {
        if (hostBase != null) {
            val s = store.servers().firstOrNull { it.base == hostBase }
            if (s != null && server?.base != hostBase) {
                server = s
                store.setCurrent(hostBase)
                state = hostStates[hostBase]
            }
        }
        pendingDraft = draft
        threadId = id
        val ref = SessionRef(agent, server?.base ?: "", id)
        lastSession = ref
        store.setLastSession(ref)
    }

    fun newThreadScreen() {
        newThread = true
    }

    /** 置顶 / 取消置顶（优先走 app-server 的 section；失败再退回本地置顶）。 */
    suspend fun togglePin(hs: HostSession) {
        val pinnedNow = hs.item.pinned || localPins.contains(hs.key)
        try {
            AppServerApi.setPinned(hs.server, hs.item.id, !pinnedNow)
            // 服务器置顶成功后，把对应的本地兜底清掉，避免取消置顶后还“本地置顶”
            if (localPins.contains(hs.key)) {
                localPins = localPins - hs.key
                store.setLocalPins(localPins)
            }
            showToast(if (!pinnedNow) "已置顶" else "已取消置顶")
        } catch (e: Exception) {
            if (!pinnedNow) {
                localPins = localPins + hs.key
                store.setLocalPins(localPins)
                showToast("已置顶（仅本机）")
            } else {
                showToast("取消置顶失败：${e.message}")
            }
        }
        refreshState()
    }

    companion object {
        const val DEFAULT_WATCHDOG_URL = "http://10.37.79.129:3090"
    }
}

@Composable
fun CodexApp() {
    val context = LocalContext.current
    val app = remember { AppState(context) }
    Dsh.store = app.store
    StoreHolder.store = app.store
    val dark = when (app.themeMode) {
        "dark" -> true
        "light" -> false
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    CodexTheme(dark) { AppRoot(app) }
}

@Composable
private fun AppRoot(app: AppState) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val eventTick = AppServer.eventTick.intValue
    LaunchedEffect(app.server?.base, app.server?.token, app.hostScope, eventTick) {
        if (app.server == null) return@LaunchedEffect
        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                app.refreshState()
            }
            delay(5000)
        }
    }

    LaunchedEffect(app.agent, app.server?.base, app.server?.token, app.paused) {
        val s = app.server
        if (app.agent == "dsh" && s != null && !app.paused) Dsh.ensureConnected(s)
    }

    LaunchedEffect(Unit) {
        var attempt = 0
        while (attempt < 3) {
            app.checkUpdate(manual = false)
            attempt++
            if (app.update != null || app.updateCheckedOk) break
            if (attempt < 3) delay(15_000)
        }
    }

    LaunchedEffect(app.toast) {
        val m = app.toast ?: return@LaunchedEffect
        delay(2100)
        if (app.toast == m) app.toast = null
    }

    val server = app.server
    Box(Modifier.fillMaxSize()) {
        when {
            server == null -> ConnectScreen(app)
            app.diff != null -> DiffScreen(app, app.diff!!)
            app.agent == "dsh" && app.threadId != null -> DshChatScreen(app, app.threadId!!)
            app.threadId != null -> ChatScreen(app, app.threadId!!)
            app.newThread -> NewThreadScreen(app)
            else -> MainScaffold(app)
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp)) {
            ToastOverlay(app.toast)
        }
    }

    if (app.updateDialog && app.update != null) UpdateDialog(app)
}

/** 「发现新版本 vX」对话框：下载进度 + 下载并安装。 */
@Composable
private fun UpdateDialog(app: AppState) {
    val info = app.update ?: return
    val scope = rememberCoroutineScope()
    val p = app.updateProgress
    AlertDialog(
        onDismissRequest = { if (p == null) app.updateDialog = false },
        title = { Text("发现新版本 ${info.tag}") },
        text = {
            Column {
                if (info.notes.isNotBlank()) {
                    Text(info.notes.take(800), style = MaterialTheme.typography.bodySmall)
                }
                if (p != null) {
                    LinearProgressIndicator(
                        progress = { p },
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                    Text("正在下载… ${(p * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                }
                app.updateError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { scope.launch { app.downloadUpdate() } },
                enabled = p == null,
            ) { Text(if (p != null) "正在下载…" else "下载并安装") }
        },
        dismissButton = {
            TextButton(onClick = { app.updateDialog = false }, enabled = p == null) { Text("稍后") }
        },
    )
}

private data class TabItem(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val iconSelected: androidx.compose.ui.graphics.vector.ImageVector,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(app: AppState) {
    val tabs = listOf(
        TabItem("首页", Icons.Outlined.Home, Icons.Filled.Home),
        TabItem("会话", Icons.Outlined.Chat, Icons.Filled.Chat),
        TabItem("电脑", Icons.Outlined.Computer, Icons.Filled.Computer),
        TabItem("我的", Icons.Outlined.Person, Icons.Filled.Person),
    )
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val openDrawer: () -> Unit = { scope.launch { drawerState.open() } }
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = { DrawerContent(app, closeDrawer) },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    tabs.forEachIndexed { index, item ->
                        val waiting = if (index == 0) app.waitingCount() else 0
                        NavigationBarItem(
                            selected = app.tab == index,
                            onClick = { app.tab = index },
                            icon = {
                                if (waiting > 0) {
                                    BadgedBox(badge = {
                                        Badge(containerColor = StateColors.waiting) {
                                            Text(waiting.toString(), color = Color.White, fontSize = 10.sp)
                                        }
                                    }) {
                                        Icon(if (app.tab == index) item.iconSelected else item.icon, contentDescription = item.label)
                                    }
                                } else {
                                    Icon(if (app.tab == index) item.iconSelected else item.icon, contentDescription = item.label)
                                }
                            },
                            label = { Text(item.label, fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onSurface,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            },
        ) { inner ->
            Box(Modifier.padding(inner)) {
                // 串流进行中时，即使切到首页/会话/我的，也让「电脑」页留在组合里（透明且垫在下面），
                // 这样它的 SurfaceView 不会被销毁，Moonlight 解码与串流保持不断。
                val keepComputer = app.tab == 2 || MoonlightStream.state != "idle"
                if (keepComputer) {
                    Box(
                        Modifier.fillMaxSize().then(if (app.tab == 2) Modifier else Modifier.alpha(0f)),
                    ) { ComputerScreen(app, openDrawer) }
                }
                if (app.tab != 2) {
                    when (app.tab) {
                        0 -> HomeScreen(app, openDrawer)
                        1 -> SessionsScreen(app, openDrawer)
                        else -> MeScreen(app)
                    }
                }
            }
        }
    }

    if (app.agentSheet) AgentSheet(app)
}

/* ---------------- 抽屉 ---------------- */

@Composable
private fun DrawerContent(app: AppState, onClose: () -> Unit) {
    val servers = app.store.servers()
    val onlineCount = servers.count { app.hostOnline[it.base] == true }
    val themeLabel = when (app.themeMode) {
        "light" -> "浅色"
        "dark" -> "深色"
        else -> "跟随系统"
    }
    Surface(
        modifier = Modifier.fillMaxHeight().width(300.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 76.dp, bottom = 18.dp)) {
            Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.onSurface),
                    contentAlignment = Alignment.Center,
                ) { Text("AP", color = MaterialTheme.colorScheme.surface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp) }
                Spacer(Modifier.width(11.dp))
                Column {
                    Text("Agent Pocket", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text("本地直连 · $onlineCount 台电脑在线", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
            DrawerSectionLabel("电脑")

            servers.forEach { s ->
                val on = app.hostOnline[s.base]
                DrawerHostRow(
                    selected = app.hostScope == s.base,
                    title = s.displayName,
                    online = on,
                    sub = if (on == false) "离线" else "在线",
                    onClick = { app.chooseHostScope(s.base); app.showToast("已切到 ${s.displayName}"); onClose() },
                )
            }

            DrawerSectionLabel("其他")
            DrawerActionRow("设置", icon = Icons.Rounded.Settings) { app.tab = 3; onClose() }
            DrawerActionRow("外观", trailing = "$themeLabel ›", icon = Icons.Rounded.DarkMode) {
                val next = when (app.themeMode) {
                    "system" -> "light"
                    "light" -> "dark"
                    else -> "system"
                }
                app.setTheme(next)
                app.showToast("外观：" + when (next) {
                    "light" -> "浅色"
                    "dark" -> "深色"
                    else -> "跟随系统"
                })
            }
            DrawerActionRow("帮助与反馈", trailing = "›", icon = Icons.Rounded.HelpOutline) {
                app.showToast("帮助与反馈：github.com/maxjchuang/agent-pocket/issues")
                onClose()
            }
            DrawerActionRow("关于 Agent Pocket", trailing = "›", icon = Icons.Rounded.Info) { app.tab = 3; onClose() }

            Spacer(Modifier.height(22.dp))
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("当前 AGENT", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text("Codex", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text("在顶部切换 Agent，不在这个菜单里", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun DrawerHostRow(
    selected: Boolean,
    title: String,
    online: Boolean?,
    onClick: () -> Unit,
    sub: String? = null,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Icon(leadingIcon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(8.dp))
        } else if (online != null) {
            Box(
                Modifier.size(7.dp).clip(CircleShape).background(
                    if (online) StateColors.online else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                )
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            title,
            fontSize = 14.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = "当前", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp))
        } else if (sub != null) {
            Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DrawerActionRow(
    title: String,
    trailing: String = "›",
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        Text(title, fontSize = 14.5.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(trailing, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/* ---------------- Agent 切换 ---------------- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentSheet(app: AppState) {
    ModalBottomSheet(onDismissRequest = { app.agentSheet = false }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 24.dp)) {
            Text("切换 Agent", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = 8.dp))
            Text("切换后，首页、会话、新建都只属于这个 Agent", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 10.dp))
            val codexWaiting = app.hostStates.values.sumOf { st -> st.sessions.count { it.state == "waiting" } }
            val rows = listOf(
                Triple("codex", "Codex", "${app.codexSessionCount()} 个会话 · $codexWaiting 个在等你"),
                Triple("dsh", "DeepSeek Harness",
                    if (Dsh.connected) "${Dsh.sessions.size} 个会话 · ACP" else if (Dsh.connecting) "正在连接…" else (Dsh.error ?: "尚未连接")),
            )
            for ((id, name, sub) in rows) {
                val on = app.agent == id
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                        .background(if (on) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable { app.chooseAgent(id); app.agentSheet = false }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
                            .background(if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) { Text("✦", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, fontSize = 14.5.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface)
                        Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (on) Icon(Icons.Rounded.Check, contentDescription = "当前 Agent", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp))
                }
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { app.agentSheet = false }.padding(vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) { Text("取消", fontSize = 14.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface) }
        }
    }
}
