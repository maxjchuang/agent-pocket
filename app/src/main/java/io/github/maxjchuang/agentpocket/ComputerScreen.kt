package io.github.maxjchuang.agentpocket

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

        if (app.compTab == "term") TerminalPane(app, s) else ScreenPane(app, s)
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
    val borderColor = MaterialTheme.colorScheme.outlineVariant
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) {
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
                Text("Moonlight 串流", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "直接在这里查看并控制 ${server.displayName} 的屏幕",
                    fontSize = 12.5.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    "Sunshine · ${server.host} · 1920×1080",
                    fontSize = 12.5.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(
                    Modifier.padding(top = 8.dp).clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.onSurface)
                        .clickable { openMoonlight(context) }.padding(horizontal = 13.dp, vertical = 7.dp),
                ) { Text("开始串流", fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.surface) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Moonlight / Sunshine", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text("延迟 — ms", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun openMoonlight(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage("com.limelight")
        ?: Intent().setClassName("com.limelight", "com.limelight.PcView")
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(context, "没装 Moonlight（或打不开）：${e.message}", Toast.LENGTH_SHORT).show()
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.limelight"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}
