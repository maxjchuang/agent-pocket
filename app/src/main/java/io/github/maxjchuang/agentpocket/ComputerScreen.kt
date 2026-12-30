package io.github.maxjchuang.agentpocket

import android.app.Activity
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.SurfaceHolder
import android.view.WindowManager
import android.view.SurfaceView
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun ComputerScreen(app: AppState, onOpenDrawer: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar(title = "电脑", onMenu = onOpenDrawer)

        if (app.hostScope == "all") {
            HostPicker(app)
            return@Column
        }
        val s = app.store.servers().firstOrNull { it.base == app.hostScope }
        if (s == null) {
            EmptyState("这台电脑已经不在了", "在左侧抽屉的「主机」里重新选一台")
            return@Column
        }
        val online = app.hostOnline[s.base] == true

        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) StateColors.online else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)))
            Spacer(Modifier.width(6.dp))
            Text(
                "${s.displayName} · ${if (online) "在线" else "离线"}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text("在左侧抽屉切换主机", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
        }

        if (!online) {
            EmptyState("${s.displayName} 离线", "在电脑上唤醒并保持 Codex 常驻后，终端与串流才可用。\n（也可以先在左侧抽屉换一台电脑）")
            return@Column
        }

        CTabs(
            options = listOf("term" to "终端", "screen" to "屏幕"),
            selected = app.compTab,
            onSelect = { app.compTab = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
        )

        Box(Modifier.fillMaxWidth().weight(1f)) {
            // 串流中即使切到「终端」子页，也保留 ScreenPane 及其 SurfaceView，流不断。
            if (app.compTab == "screen" || MoonlightStream.state != "idle") {
                Box(Modifier.fillMaxSize().then(if (app.compTab == "screen") Modifier else Modifier.alpha(0f))) {
                    ScreenPane(app, s)
                }
            }
            if (app.compTab == "term") TerminalPane(app, s)
        }
        ComputerAiBar(app)
    }
}

/** 电脑页底部：「给宿主机 AI 发指令」输入框。绑定见 我的 → 电脑 AI 指令。 */
@Composable
private fun ComputerAiBar(app: AppState) {
    val scope = rememberCoroutineScope()
    val target = app.computerTarget()
    val agentName = target?.let { app.agentNameOf(it.agent) } ?: "AI"
    val title = when {
        target == null -> null
        target.agent == "dsh" -> Dsh.titleFor(target.sessionId)
        else -> app.hostStates[target.base]?.sessions?.firstOrNull { it.id == target.sessionId }?.title ?: target.sessionId.take(12)
    }
    val state = when {
        target == null -> null
        target.agent == "dsh" -> Dsh.stateOf(target.sessionId)
        else -> app.hostStates[target.base]?.sessions?.firstOrNull { it.id == target.sessionId }?.state ?: "done"
    }
    var text by remember { mutableStateOf("") }
    val canSend = text.isNotBlank() && target != null

    fun sendNow() {
        val t = target ?: return
        val msg = text.trim()
        if (msg.isEmpty()) return
        val srv = app.store.servers().firstOrNull { it.base == t.base } ?: app.server ?: return
        if (t.agent == "dsh") {
            if (!Dsh.connected) { app.showToast("DeepSeek Harness 还没连上：先切到该 Agent 再试"); return }
            if (app.server?.base != srv.base) { app.showToast("先在左侧抽屉切到 ${srv.displayName}"); return }
            Dsh.send(srv, t.sessionId, msg)
            text = ""
            app.showToast("已发给 DeepSeek Harness")
        } else {
            scope.launch {
                try {
                    AppServerApi.send(srv, t.sessionId, msg, null, null)
                    text = ""
                    app.showToast("已发给 Codex")
                } catch (e: Exception) { app.showToast("发送失败：${e.message}") }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (target != null) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(StateColors.of(state ?: "done")))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                if (target != null) "AI · $agentName · $title" + when (state) { "running" -> " · 正在跑"; "waiting" -> " · 等你处理"; else -> "" }
                else "AI 指令 · 先在会话页标题栏点「电脑」入口",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (target != null) Text(
                "查看", fontSize = 11.5.sp, fontWeight = FontWeight(600), color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable {
                    app.chooseAgent(target.agent)
                    app.openThread(target.sessionId, null, target.base)
                }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 4.dp)) {
                if (text.isEmpty()) Text(
                    if (target != null) "让 $agentName 操作这台电脑…" else "打开会话 → 标题栏点「电脑」→ 回到这里输入指令…",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.outline,
                )
                BasicTextField(
                    value = text, onValueChange = { text = it },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface), maxLines = 4, modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(30.dp).clip(CircleShape)
                    .background(if (canSend) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f))
                    .clickable(enabled = canSend) { sendNow() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送给 AI", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(15.dp)) }
        }
    }
}

@Composable
private fun HostPicker(app: AppState) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("未选主机", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("选一台电脑开始", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("选择要连接的电脑", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "终端和屏幕串流都需要一台具体的电脑；选完后也可以从左上角 ≡ 的「主机」里切换。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            app.store.servers().forEach { s ->
                val on = app.hostOnline[s.base] == true
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).clickable {
                        app.chooseHostScope(s.base)
                        app.showToast("已选 ${s.displayName}")
                    },
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (on) StateColors.online else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.displayName, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (on) "在线 · 终端 / 屏幕可用" else "离线 · 唤醒后才能连接",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}

/* ---------------- 终端（app-server command/exec tty） ---------------- */

@Composable
private fun TerminalPane(app: AppState, server: Server) {
    val scope = rememberCoroutineScope()
    var gen by remember { mutableStateOf(0) }
    val pid = remember(server.base, gen) { "pocket-" + UUID.randomUUID().toString().take(8) }
    var err by remember(server.base, gen) { mutableStateOf<String?>(null) }
    var exitCode by remember(server.base, gen) { mutableStateOf<Int?>(null) }
    var starting by remember(server.base, gen) { mutableStateOf(true) }
    var input by remember { mutableStateOf("") }
    var lastCmd by remember { mutableStateOf("") }
    val out = AppServer.execOutput[pid] ?: ""
    val scroll = rememberScrollState()

    val defaultCwd = app.hostStates[server.base]?.sessions?.mapNotNull { it.cwd?.takeIf { c -> c.isNotBlank() } }?.firstOrNull()
    LaunchedEffect(pid) {
        try {
            val code = AppServer.startTty(server, pid, "/bin/bash", defaultCwd)
            exitCode = code
        } catch (e: Exception) {
            err = e.message ?: "终端连接失败"
        } finally {
            starting = false
        }
    }
    DisposableEffect(pid) {
        onDispose {
            CoroutineScope(Dispatchers.IO).launch { AppServer.terminateTty(server, pid) }
        }
    }
    LaunchedEffect(out.length) {
        try { scroll.scrollTo(scroll.maxValue) } catch (_: Exception) {}
    }

    fun write(text: String) {
        scope.launch {
            try { AppServer.writeTty(server, pid, text) } catch (e: Exception) { err = e.message ?: "写入失败" }
        }
    }

    fun sendEnter() {
        val cmd = input
        lastCmd = cmd
        input = ""
        write(cmd + "\n")
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(bottom = 6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF0C0E11))
                .verticalScroll(scroll)
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
        ) {
            val text = when {
                err != null -> out + "\n[连接失败] $err"
                out.isEmpty() && starting -> "正在连接终端…"
                out.isEmpty() -> "正在启动 shell…"
                else -> out
            }
            Text(
                text,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.2.sp,
                lineHeight = 19.sp,
                color = Color(0xFFE6E8EB),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiniKey("Ctrl-C") { write("\u0003") }
            MiniKey("Tab") { write("\t") }
            MiniKey("↑ 上一条") { input = lastCmd }
            MiniKey("Esc") { write("\u001b") }
            Spacer(Modifier.weight(1f))
            if (exitCode != null || err != null) {
                TextButton(onClick = { gen++ }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                    Text("重开终端", fontSize = 11.5.sp)
                }
            }
        }

        val canSend = input.isNotEmpty() && exitCode == null && err == null
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f)) {
                if (input.isEmpty()) {
                    Text("输入命令，回车执行", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    enabled = exitCode == null && err == null,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { sendEnter() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.onSurface)
                    .clickable(enabled = canSend) { sendEnter() }
                    .padding(horizontal = 11.dp, vertical = 7.dp),
            ) {
                Text("执行", fontSize = 11.5.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.surface)
            }
        }
        if (exitCode != null) {
            Text("终端已退出（exit code $exitCode）", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun MiniKey(label: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
    ) {
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
    }
}

/* ---------------- 屏幕（Moonlight） ---------------- */

@Composable
private fun ScreenPane(app: AppState, server: Server) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("pad") }
    var pairBusy by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }
    var pairRetry by remember { mutableStateOf(0) }
    var fullscreen by remember { mutableStateOf(false) }
    var showKb by remember { mutableStateOf(false) }
    var cfg by remember { mutableStateOf(StoreHolder.store?.mlConfig() ?: MlConfig()) }
    var showQuality by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf(false) }
    val state = MoonlightStream.state
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    DisposableEffect(server.base) {
        onDispose {
            if (MoonlightStream.state == "live" || MoonlightStream.state == "connecting") MoonlightStream.stop()
            runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            runCatching { MoonlightStream.exitFullscreenSurface() }
        }
    }
    DisposableEffect(state) {
        val w = activity?.window
        if (state == "preparing" || state == "connecting" || state == "live") w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    LaunchedEffect(server.base) {
        // 电脑页一直轮询宿主机状态：Mac 原生锁屏可能在 App 停留在本页时发生；
        // 只在 live 时轮询会让 hostLocked 过期，页面仍显示“开始串流”而不会走指纹解锁。
        while (true) {
            runCatching { HostGuard.sync(server) }
            delay(2500)
        }
    }
    LaunchedEffect(state) { if (state != "live" && fullscreen) fullscreen = false }
    // 进入配对状态后自动：Moonlight 发起配对 + 宿主机 helper 把 PIN 提交到 Sunshine 管理页。
    // 手机端不再需要打开 47990 网页手动输入 PIN。
    LaunchedEffect(state, MoonlightStream.pin, pairRetry) {
        if (state != "pairing") return@LaunchedEffect
        val act = activity ?: return@LaunchedEffect
        val pinStr = MoonlightStream.pin ?: return@LaunchedEffect
        pairBusy = true
        pairError = null
        try {
            val submit = async { HostGuard.sunshinePin(server, pinStr) }
            val e = MoonlightStream.pair(act, server, pinStr)
            val hj = submit.await()
            if (e == null) {
                // 不要在 key 包含 state 的 LaunchedEffect 里直接调 connect：connect 会改 state，
                // 导致 effect 被取消。用 composition scope 启动连接。
                scope.launch { MoonlightStream.connect(act, server) }
            } else {
                val he = if (!hj.optBoolean("ok", false)) hj.optString("error", "") else ""
                pairError = if (he.isNotBlank()) "$e（$he）" else e
            }
        } catch (e: Exception) {
            pairError = e.message ?: "自动配对失败"
        } finally {
            pairBusy = false
        }
    }
    fun beginStreamingFromIdle() {
        val act = activity ?: return
        if (unlocking) return
        scope.launch {
            // 点击瞬间再同步一次，避免刚锁屏/刚解锁的 2.5s 轮询窗口内走错分支。
            runCatching { HostGuard.sync(server) }
            if (HostGuard.hostLocked) {
                val pw = app.store.hostPassword()
                if (pw.isBlank()) { app.showToast("先到「我的 → 串流隐私」填写宿主机锁屏密码"); return@launch }
                promptFingerprint(act, onSuccess = {
                    scope.launch {
                        unlocking = true
                        val ok = HostGuard.unlockHost(server, pw)
                        unlocking = false
                        if (ok) {
                            app.showToast("宿主机已解锁")
                            if (MoonlightStream.isPaired(server)) MoonlightStream.connect(act, server) else MoonlightStream.beginPairing(server)
                        } else app.showToast(HostGuard.error ?: "宿主机解锁失败")
                    }
                }, onError = { app.showToast(it) })
            } else {
                if (MoonlightStream.isPaired(server)) MoonlightStream.connect(act, server)
                else MoonlightStream.beginPairing(server)
            }
        }
    }
    fun handleLockClick() {
        val act = activity ?: return
        if (unlocking) return
        if (HostGuard.hostLocked) {
            val pw = app.store.hostPassword()
            if (pw.isBlank()) { app.showToast("先到「我的 → 串流隐私」填写宿主机锁屏密码"); return }
            promptFingerprint(act, onSuccess = {
                scope.launch {
                    unlocking = true
                    val ok = HostGuard.unlockHost(server, pw)
                    unlocking = false
                    app.showToast(if (ok) "宿主机已解锁" else (HostGuard.error ?: "宿主机解锁失败"))
                }
            }, onError = { app.showToast(it) })
            return
        }
        if (!HostGuard.applied) return
        if (HostGuard.locked) {
            promptFingerprint(act, onSuccess = {
                scope.launch {
                    try { HostGuard.unlock(server); app.showToast("已解锁宿主机屏幕") }
                    catch (e: Exception) { app.showToast("解锁失败：${e.message}") }
                }
            }, onError = { app.showToast(it) })
        } else {
            scope.launch { try { HostGuard.lock(server); app.showToast("宿主机屏幕已锁定") } catch (e: Exception) { app.showToast(e.message ?: "锁定失败") } }
        }
    }
    LaunchedEffect(fullscreen) {
        if (fullscreen) {
            runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        } else {
            // 退出全屏后明确回到竖屏；用 UNSPECIFIED 在系统锁了横屏旋转时会继续横屏。
            runCatching { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            MoonlightStream.exitFullscreenSurface()
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
        when (state) {
            "pairing" -> {
                Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("配对 Moonlight", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text("${server.displayName} · Sunshine", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        Text(
                            MoonlightStream.pin ?: "——",
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 16.dp, bottom = 10.dp),
                        )
                        Text(
                            "正在自动把 PIN 提交给电脑上的 Sunshine，完成后会自动连接。",
                            fontSize = 12.5.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        pairError?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                        if (pairError != null && !pairBusy) {
                            Box(
                                Modifier.padding(top = 14.dp).clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.onSurface)
                                    .clickable(enabled = activity != null) { pairRetry++ }.padding(horizontal = 16.dp, vertical = 8.dp),
                            ) { Text("重试自动配对", fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.surface) }
                        } else if (pairBusy) {
                            CircularProgressIndicator(modifier = Modifier.padding(top = 14.dp).size(20.dp), strokeWidth = 2.dp, color = StateColors.running)
                        }
                        TextButton(onClick = { MoonlightStream.resetIdle() }, enabled = !pairBusy) { Text("取消", fontSize = 12.5.sp) }
                    }
                }
            }
            "preparing" -> {
                Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = StateColors.running)
                        Text("正在连接 Moonlight…", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            "connecting", "live" -> {
                Box(Modifier.fillMaxWidth().aspectRatio(MoonlightStream.aspect).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
                    AndroidView(factory = { ctx ->
                        SurfaceView(ctx).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(h: SurfaceHolder) { MoonlightStream.attach(h) }
                                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hgt: Int) {}
                                override fun surfaceDestroyed(h: SurfaceHolder) { MoonlightStream.onSurfaceDestroyed(h) }
                            })
                        }
                    }, modifier = Modifier.fillMaxSize())
                    if (mode == "direct") {
                        Box(Modifier.matchParentSize().pointerInput(Unit) {
                            detectTapGestures { off -> MoonlightStream.directTap(off.x / size.width, off.y / size.height, size.width, size.height) }
                        })
                    }
                    if (state == "connecting") {
                        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                                Text("正在连接 Moonlight…", fontSize = 12.5.sp, color = Color.White, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (state == "live") StateColors.online else StateColors.running))
                    Spacer(Modifier.width(5.dp))
                    Text("Moonlight · ${server.displayName}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (MoonlightStream.info.isNotBlank()) MoonlightStream.info + if (state == "live") " · 延迟 — ms" else ""
                        else if (state == "live") "已连接" else "连接中",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(2.dp)) {
                        listOf("pad" to "触控板", "direct" to "直接触控").forEach { (k, label) ->
                            val on = mode == k
                            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                                .clickable { mode = k }.padding(horizontal = 12.dp, vertical = 5.dp)) {
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight(650), color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    ScreenPill("全屏", onClick = { if (state == "live") fullscreen = true else app.showToast("先开始串流再全屏") })
                    ScreenPill("键盘", onClick = { showKb = true })
                    ScreenPill("断开", onClick = { MoonlightStream.stop() }, accent = true)
                }
                Box(
                    Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp, bottom = 4.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .drawBehind {
                            val step = 18.dp.toPx(); val r = 0.9.dp.toPx()
                            var y = step / 2
                            while (y < size.height) {
                                var x = step / 2
                                while (x < size.width) {
                                    drawCircle(Color(0xFF9A9CA3).copy(alpha = 0.22f), r, androidx.compose.ui.geometry.Offset(x, y))
                                    x += step
                                }
                                y += step
                            }
                        }
                        .then(if (mode == "pad") Modifier.moonlightTouchpad() else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 18.dp)) {
                        Text(
                            if (mode == "pad") "触控板" else "直接触控",
                            fontSize = 16.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            if (mode == "pad") "单指拖动移动光标 · 轻点 = 左键"
                            else "在上方画面上点按 · 长按 = 右键 · 拖动 = 拖动",
                            fontSize = 12.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
                        )
                        if (mode == "pad") Text(
                            "双指轻点 = 右键 · 双指滑动 = 滚动",
                            fontSize = 12.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
            "error" -> {
                Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 10.dp), contentAlignment = Alignment.Center) {
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("串流失败", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                        Text(MoonlightStream.error ?: "未知错误", fontSize = 12.5.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.onSurface)
                                .clickable(enabled = activity != null) {
                                    if (activity != null) scope.launch {
                                        if (MoonlightStream.isPaired(server)) MoonlightStream.connect(activity, server)
                                        else MoonlightStream.beginPairing(server)
                                    }
                                }.padding(horizontal = 14.dp, vertical = 7.dp),
                            ) { Text("重试", fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.surface) }
                            if (MoonlightStream.isPaired(server)) {
                                Box(Modifier.clip(RoundedCornerShape(999.dp)).border(1.dp, borderColor, RoundedCornerShape(999.dp))
                                    .clickable { scope.launch { MoonlightStream.connect(activity ?: return@launch, server) } }.padding(horizontal = 14.dp, vertical = 7.dp),
                                ) { Text("重新连接", fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface) }
                            }
                            Box(Modifier.clip(RoundedCornerShape(999.dp)).border(1.dp, borderColor, RoundedCornerShape(999.dp))
                                .clickable { MoonlightStream.beginPairing(server) }.padding(horizontal = 14.dp, vertical = 7.dp),
                            ) { Text("重新配对", fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface) }
                        }
                    }
                }
            }
            else -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .drawBehind {
                            drawRoundRect(
                                color = borderColor,
                                cornerRadius = CornerRadius(16.dp.toPx()),
                                style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Outlined.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(26.dp)) }
                        Text(
                            if (HostGuard.hostLocked) "宿主机已锁屏" else "Moonlight 串流",
                            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 12.dp),
                        )
                        Text(
                            if (HostGuard.hostLocked) "用手机指纹解锁宿主机后，即可开始串流"
                            else "直接在这里查看并控制 ${server.displayName} 的屏幕",
                            fontSize = 12.5.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
                        )
                        Text("Sunshine · ${server.host} · ${cfg.width}×${cfg.height} · ${cfg.fps} fps", fontSize = 12.5.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(
                            Modifier.padding(top = 8.dp).clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.onSurface)
                                .clickable(enabled = activity != null && !unlocking) { beginStreamingFromIdle() }.padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(
                                if (unlocking) "正在解锁宿主机…" else if (HostGuard.hostLocked) "指纹解锁并开始串流" else "开始串流",
                                fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.surface,
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "画质 · ${cfg.width}×${cfg.height} · ${cfg.fps} fps · ${cfg.bitrateMbps} Mbps ›",
                fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).clickable { showQuality = true }.padding(vertical = 2.dp),
            )
            if (HostGuard.applied) {
                Text(
                    when {
                        HostGuard.hostLocked -> "宿主机已锁屏 · 指纹解锁"
                        HostGuard.locked -> "已锁屏 · 指纹解锁"
                        else -> "未锁定 · 点击锁定"
                    },
                    fontSize = 11.5.sp, fontWeight = FontWeight(600),
                    color = if (HostGuard.locked || HostGuard.hostLocked) StateColors.waiting else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { handleLockClick() }.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            } else {
                Text("延迟 — ms", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (showQuality) {
        MlQualityDialog(
            current = cfg,
            onDismiss = { showQuality = false },
            onSave = { nc ->
                cfg = nc
                StoreHolder.store?.setMlConfig(nc)
                showQuality = false
                app.showToast("画质已保存 · 下次开始串流生效")
            },
        )
    }
    if (fullscreen && state == "live") {
        MoonlightFullscreen(server = server, mode = mode, onModeChange = { mode = it }, onExit = { fullscreen = false }, onKeyboard = { showKb = true }, onLockClick = { handleLockClick() })
    }
    if (showKb) {
        var kb by remember { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { showKb = false },
            title = { Text("发送文字到电脑", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = kb, onValueChange = { kb = it },
                        placeholder = { Text("输入要发到电脑的文字…", fontSize = 13.sp) },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (kb.isNotEmpty()) { MoonlightStream.typeText(kb); kb = "" } }),
                    )
                    Text("发送后可继续输入；手机键盘的提交键只发送文字，要回车请点下方 Enter。", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 6.dp))
                    Text("快捷按键（点击直接发送，窗口不会关闭）", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 10.dp))
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ScreenPill("Esc", onClick = { MoonlightStream.sendKey(0x1B) })
                        ScreenPill("Tab", onClick = { MoonlightStream.sendKey(0x09) })
                        ScreenPill("⌫", onClick = { MoonlightStream.sendKey(0x08) })
                        ScreenPill("Del", onClick = { MoonlightStream.sendKey(0x2E) })
                        ScreenPill("Enter ⏎", onClick = { MoonlightStream.sendKey(0x0D) }, accent = true)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ScreenPill("←", onClick = { MoonlightStream.sendKey(0x25) })
                        ScreenPill("↑", onClick = { MoonlightStream.sendKey(0x26) })
                        ScreenPill("↓", onClick = { MoonlightStream.sendKey(0x28) })
                        ScreenPill("→", onClick = { MoonlightStream.sendKey(0x27) })
                        ScreenPill("Home", onClick = { MoonlightStream.sendKey(0x24) })
                        ScreenPill("End", onClick = { MoonlightStream.sendKey(0x23) })
                        ScreenPill("PgUp", onClick = { MoonlightStream.sendKey(0x21) })
                        ScreenPill("PgDn", onClick = { MoonlightStream.sendKey(0x22) })
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        (0x70..0x7B).forEachIndexed { i, vk -> ScreenPill("F${i + 1}", onClick = { MoonlightStream.sendKey(vk) }) }
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { if (kb.isNotEmpty()) { MoonlightStream.typeText(kb); kb = "" }; MoonlightStream.sendKey(0x0D) }) { Text("发送并回车") }
                    TextButton(onClick = { if (kb.isNotEmpty()) { MoonlightStream.typeText(kb); kb = "" }; showKb = false }) { Text("发送并关闭") }
                }
            },
            dismissButton = { TextButton(onClick = { showKb = false }) { Text("关闭") } },
        )
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

@Composable
private fun ScreenPill(text: String, onClick: () -> Unit, accent: Boolean = false) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (accent) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            text, fontSize = 12.sp, fontWeight = FontWeight(650),
            color = if (accent) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun Modifier.moonlightTouchpad(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var maxPointers = 1
        var totalMove = 0f
        var prevCentroid: androidx.compose.ui.geometry.Offset? = null
        var scrollAcc = 0f
        while (true) {
            val ev = awaitPointerEvent()
            val pressed = ev.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size > maxPointers) maxPointers = pressed.size
            if (pressed.size == 1) {
                val ch = pressed[0]
                val d = ch.position - ch.previousPosition
                if (d.x != 0f || d.y != 0f) {
                    totalMove += kotlin.math.hypot(d.x.toDouble(), d.y.toDouble()).toFloat()
                    MoonlightStream.moveMouse(d.x * 1.4f, d.y * 1.4f)
                    ch.consume()
                }
                prevCentroid = null
            } else {
                val c = androidx.compose.ui.geometry.Offset(
                    pressed.map { it.position.x }.average().toFloat(),
                    pressed.map { it.position.y }.average().toFloat(),
                )
                prevCentroid?.let { prev ->
                    val dy = c.y - prev.y
                    totalMove += kotlin.math.abs(dy)
                    scrollAcc += dy
                    if (kotlin.math.abs(scrollAcc) >= 24f) {
                        MoonlightStream.scroll(scrollAcc)
                        scrollAcc = 0f
                    }
                }
                prevCentroid = c
                pressed.forEach { it.consume() }
            }
        }
        val slop = viewConfiguration.touchSlop * 3f
        if (totalMove < slop) {
            if (maxPointers == 1) MoonlightStream.click(true)
            else if (maxPointers == 2) MoonlightStream.click(false)
        }
    }
}

@Composable
private fun MoonlightFullscreen(
    server: Server, mode: String, onModeChange: (String) -> Unit,
    onExit: () -> Unit, onKeyboard: () -> Unit, onLockClick: () -> Unit,
) {
    Dialog(onDismissRequest = onExit, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(Unit) {
            val window = (view.parent as? DialogWindowProvider)?.window
            if (window != null) {
                runCatching {
                    window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT)
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                    if (android.os.Build.VERSION.SDK_INT >= 28) {
                        window.attributes = window.attributes.apply {
                            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                    }
                    WindowCompat.setDecorFitsSystemWindows(window, false)
                    val c = WindowCompat.getInsetsController(window, view)
                    c.hide(WindowInsetsCompat.Type.systemBars())
                    c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
            onDispose { }
        }
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            // 按串流真实宽高比留黑边，避免把 16:9 画面拉伸填满手机屏幕。
            val videoAspect = if (MoonlightStream.aspect > 0f) MoonlightStream.aspect else 16f / 9f
            val screenAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else videoAspect
            val videoMod = if (screenAspect > videoAspect) Modifier.fillMaxHeight().aspectRatio(videoAspect)
                           else Modifier.fillMaxWidth().aspectRatio(videoAspect)
            Box(videoMod, contentAlignment = Alignment.Center) {
                AndroidView(factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(h: SurfaceHolder) { MoonlightStream.useFullscreenSurface(h) }
                            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hgt: Int) {}
                            override fun surfaceDestroyed(h: SurfaceHolder) { MoonlightStream.onSurfaceDestroyed(h) }
                        })
                    }
                }, modifier = Modifier.fillMaxSize())
                if (mode == "direct") {
                    Box(Modifier.matchParentSize().pointerInput(Unit) {
                        detectTapGestures { off -> MoonlightStream.directTap(off.x / size.width, off.y / size.height, size.width, size.height) }
                    })
                } else {
                    Box(Modifier.matchParentSize().moonlightTouchpad())
                }
            }
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIconButton(onClick = onExit) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "退出全屏", tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("Moonlight · ${server.displayName}", fontSize = 14.sp, fontWeight = FontWeight(650), color = Color.White)
                Spacer(Modifier.weight(1f))
                Text((MoonlightStream.info.ifBlank { "已连接" }) + " · 延迟 — ms", fontSize = 11.sp, color = Color.White.copy(alpha = 0.8f))
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.14f)).padding(2.dp)) {
                        listOf("pad" to "触控板", "direct" to "直接触控").forEach { (k, label) ->
                            val on = mode == k
                            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Color.White else Color.Transparent)
                                .clickable { onModeChange(k) }.padding(horizontal = 10.dp, vertical = 5.dp)) {
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight(650), color = if (on) Color.Black else Color.White.copy(alpha = 0.85f))
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (HostGuard.applied) {
                        ScreenPill(
                            when {
                                HostGuard.hostLocked -> "宿主机锁屏 · 解锁"
                                HostGuard.locked -> "指纹解锁"
                                else -> "锁定"
                            },
                            onClick = onLockClick,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    ScreenPill("键盘", onClick = onKeyboard)
                    Spacer(Modifier.width(8.dp))
                    ScreenPill("退出全屏", onClick = onExit)
                }
                Text(
                    if (mode == "pad") "触控板：单指拖动移动光标 · 轻点 = 左键 · 双指轻点 = 右键 · 双指滑动 = 滚动"
                    else "直接触控：在画面上点按 = 左键",
                    fontSize = 11.sp, color = Color.White.copy(alpha = 0.75f), modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MlQualityDialog(current: MlConfig, onDismiss: () -> Unit, onSave: (MlConfig) -> Unit) {
    var w by remember { mutableStateOf(current.width) }
    var h by remember { mutableStateOf(current.height) }
    var fps by remember { mutableStateOf(current.fps) }
    var mbps by remember { mutableStateOf(current.bitrateMbps) }
    var codec by remember { mutableStateOf(current.codec) }
    val resolutions = listOf(1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("串流画质", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text("分辨率", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)) {
                    resolutions.forEach { (rw, rh) ->
                        MlChip("${rw}×${rh}", w == rw && h == rh) { w = rw; h = rh }
                    }
                }
                Text("帧率", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)) {
                    listOf(30, 60, 90, 120).forEach { f -> MlChip("$f fps", fps == f) { fps = f } }
                }
                Text("码率", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)) {
                    listOf(5, 10, 15, 20, 30, 50).forEach { m -> MlChip("$m Mbps", mbps == m) { mbps = m } }
                }
                Text("编码", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                    listOf("auto" to "自动", "h264" to "H.264", "hevc" to "H.265").forEach { (k, label) -> MlChip(label, codec == k) { codec = k } }
                }
                Text("修改后下次「开始串流」生效；正在进行的串流不受影响。", fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.outline)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(MlConfig(w, h, fps, mbps * 1000, codec)) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun MlChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp))
            .background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) { Text(text, fontSize = 12.sp, fontWeight = FontWeight(650), color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface) }
}

/** 用手机指纹解锁宿主机（要求指纹，不提供密码兜底）。 */
private fun promptFingerprint(activity: Activity, onSuccess: () -> Unit, onError: (String) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        onError("需要 Android 9 及以上才能用指纹解锁")
        return
    }
    try {
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle("解锁宿主机屏幕")
            .setDescription("验手机上指纹后，移除宿主机上的锁屏遮罩")
            .setNegativeButton("取消", activity.mainExecutor) { _, _ -> }
            .build()
        prompt.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { onSuccess() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { onError(errString?.toString() ?: "验证已取消") }
        })
    } catch (e: Exception) { onError(e.message ?: "无法调用指纹验证") }
}
