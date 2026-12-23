package io.github.maxjchuang.agentpocket

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    var updateProgress by mutableStateOf<Float?>(null)   // 非 null = 正在下载
    var updateCheckedOk by mutableStateOf(false)          // 这次 checkUpdate 是否真的连上了 GitHub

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
        // 上次下好了但当时还没给「安装未知应用」权限？直接复用这个 APK，不用再下一遍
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

    var server by mutableStateOf(store.current())
    var state by mutableStateOf<StateData?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var updatedAt by mutableStateOf(0L)
    var tab by mutableStateOf(0)
    var threadId by mutableStateOf<String?>(null)
    var pendingDraft by mutableStateOf<String?>(null)

    /** devbox 上的地址看门狗（Mac 报 IP，手机查/改）。默认值就是这台 devbox。 */
    var watchdogUrl by mutableStateOf(store.watchdogUrl().ifBlank { DEFAULT_WATCHDOG_URL })

    private var busy = false
    private var lastWatchdogTry = 0L

    suspend fun refreshState() {
        val s = server ?: return
        if (busy) return
        busy = true
        loading = true
        try {
            val data = AppServerApi.state(s)
            if (server != s) return          // 请求期间已经切了电脑：旧结果不要
            state = data
            error = null
            updatedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            if (server != s) return
            error = e.message ?: "连接失败"
            // 网络层失败（不是 401/500 这种 HTTP 错误）→ 去 devbox 看门狗问一下 Mac 现在的 IP
            maybeWatchdogRecover(s)
        } finally {
            if (server == s) {
                loading = false
                busy = false
            }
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
            val rec = Api.watchdogLookup(url, s.token)
            val base = "ws://${rec.ip}:${rec.codexPort}"
            if (rec.ip.isNotBlank() && base != s.base) {
                val ns = s.copy(base = base)
                store.add(ns)
                server = ns
                state = null
                error = null
                loading = false
                busy = false
            }
        } catch (_: Exception) {
            // 看门狗也连不上（比如在家没 VPN）：算了，等下一次
        }
    }

    /** 把当前电脑的地址改成看门狗记录里的 IP（同一台 Mac，token 不变）。 */
    fun applyWatchdog(rec: WatchdogRecord): Boolean {
        val s = server ?: return false
        val base = "ws://${rec.ip}:${rec.codexPort}"
        if (base == s.base) return false
        val ns = s.copy(base = base)
        store.add(ns)
        server = ns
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
        state = null
        error = null
        loading = false
        busy = false
        tab = 0
        threadId = null
    }

    fun switchTo(base: String) {
        val s = store.servers().firstOrNull { it.base == base } ?: return
        AppServer.reset()
        store.setCurrent(base)
        server = s
        state = null
        error = null
        loading = false
        busy = false
        tab = 0
        threadId = null
    }

    fun forget(base: String) {
        store.remove(base)
        if (server?.base == base) {
            server = store.current()
            state = null
            error = null
        }
    }

    fun openThread(id: String, draft: String? = null) {
        pendingDraft = draft
        threadId = id
    }

    companion object {
        const val DEFAULT_WATCHDOG_URL = "http://10.37.79.129:3090"
    }
}

@Composable
fun CodexApp() {
    val context = LocalContext.current
    val app = remember { AppState(context) }
    val lifecycleOwner = LocalLifecycleOwner.current

    val eventTick = AppServer.eventTick.intValue
    LaunchedEffect(app.server?.base, app.server?.token, eventTick) {
        if (app.server == null) return@LaunchedEffect
        while (isActive) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                app.refreshState()
            }
            delay(5000)
        }
    }

    // 启动时自动看一眼 GitHub 有没有新版本；没连上（网络抖动）就隔 15s 再试，最多 3 次
    LaunchedEffect(Unit) {
        var attempt = 0
        while (attempt < 3) {
            app.checkUpdate(manual = false)
            attempt++
            if (app.update != null || app.updateCheckedOk) break
            if (attempt < 3) delay(15_000)
        }
    }

    val server = app.server
    when {
        server == null -> ConnectScreen(app)
        app.threadId != null -> ChatScreen(app, app.threadId!!)
        else -> MainScaffold(app)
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

private data class TabItem(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val iconSelected: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun MainScaffold(app: AppState) {
    val tabs = listOf(
        TabItem("首页", Icons.Outlined.Home, Icons.Filled.Home),
        TabItem("会话", Icons.Outlined.Chat, Icons.Filled.Chat),
        TabItem("电脑", Icons.Outlined.Computer, Icons.Filled.Computer),
        TabItem("我的", Icons.Outlined.Person, Icons.Filled.Person),
    )
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = app.tab == index,
                        onClick = { app.tab = index },
                        icon = { Icon(if (app.tab == index) item.iconSelected else item.icon, contentDescription = item.label) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { inner ->
        Box(Modifier.padding(inner)) {
            when (app.tab) {
                0 -> HomeScreen(app)
                1 -> SessionsScreen(app)
                2 -> ComputerScreen(app)
                else -> MeScreen(app)
            }
        }
    }
}
