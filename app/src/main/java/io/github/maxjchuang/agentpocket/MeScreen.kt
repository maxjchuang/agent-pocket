package io.github.maxjchuang.agentpocket

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun MeScreen(app: AppState, onOpenDrawer: () -> Unit) {
    var adding by remember { mutableStateOf(false) }
    if (adding) {
        ConnectScreen(app, onCancel = { adding = false })
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val servers = app.store.servers()
    val current = app.server
    val dark = LocalAppDark.current

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 30.dp),
    ) {
        AppTopBar(title = "我的", onMenu = onOpenDrawer)

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            /* ---- 外观 ---- */
            SectionHeader("外观")
            ModeSegment(
                options = listOf("light" to "浅色", "dark" to "深色"),
                selected = if (dark) "dark" else "light",
                onSelect = { app.setTheme(it) },
                modifier = Modifier.width(210.dp),
            )

            /* ---- 电脑与连接 ---- */
            Spacer(Modifier.height(8.dp))
            SectionHeader("电脑与连接")
            if (current != null) {
                val online = app.hostOnline[current.base] == true && app.error == null
                val dot = if (online) StateColors.online else MaterialTheme.colorScheme.outline
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                            Spacer(Modifier.width(7.dp))
                            Text(current.displayName, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Surface(shape = RoundedCornerShape(50), color = (if (online) StateColors.done else StateColors.failed).copy(alpha = 0.12f)) {
                                Text(
                                    if (online) "已连接" else "未连接",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (online) StateColors.done else StateColors.failed,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                        Text(current.base, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                online -> "Codex app-server · 刚刚同步"
                                app.paused -> "已断开 · 点「重新连接」恢复"
                                app.error != null -> "连接失败：${app.error}"
                                else -> "未连接"
                            },
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { app.disconnect() },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp),
                            ) { Text("断开", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                            Button(
                                onClick = {
                                    app.reconnect()
                                    scope.launch { app.refreshState() }
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp),
                            ) { Text("重新连接", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }

            /* 主机状态（只读，切换在抽屉） */
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    servers.forEach { s ->
                        val online = app.hostOnline[s.base] == true
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) StateColors.online else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.displayName, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (online) "在线" else "离线", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Text(
                "要切换连哪台电脑，请在左侧抽屉的「主机」里选。",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                "＋ 配对新电脑",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { adding = true }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
            )

            /* ---- 串流与看门狗 ---- */
            Spacer(Modifier.height(8.dp))
            SectionHeader("串流与看门狗")
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Moonlight / Sunshine", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        Text("Sunshine", fontSize = 11.sp, color = StateColors.done)
                    }
                    Text(
                        "在「电脑 → 屏幕」里使用；电脑端是 Sunshine（端口 47990）。",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    OutlinedButton(
                        onClick = {
                            val host = current?.host ?: ""
                            if (host.isNotBlank()) {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://$host:47990")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (e: Exception) {
                                    Toast.makeText(context, "打不开浏览器：${e.message}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.padding(top = 8.dp).height(34.dp),
                    ) { Text("在浏览器打开 Sunshine", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
            WatchdogCard(app)

            /* ---- 偏好 ---- */
            Spacer(Modifier.height(8.dp))
            SectionHeader("偏好")
            PreferenceRow("通知", "等待回答 / 批准时提醒（即将支持）")
            PreferenceRow("审批默认", "跟随 app-server 的 approvalPolicy")
            PreferenceRow("模型", "在对话输入框上方选择")

            /* ---- 关于 ---- */
            Spacer(Modifier.height(8.dp))
            SectionHeader("关于")
            Text(
                "Agent Pocket ${Updater.currentVersion(context)} · 原生 Android 版\n数据直连电脑上的 codex app-server（WebSocket）。",
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { scope.launch { app.checkUpdate(manual = true) } },
                    enabled = !app.updateChecking,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) { Text(if (app.updateChecking) "正在检查…" else "检查更新", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                if (app.update != null) {
                    TextButton(onClick = { app.updateDialog = true }) { Text("发现新版本 ${app.update!!.tag}") }
                }
            }
            app.updateMessage?.let {
                Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            app.updateError?.let {
                Text("检查更新失败：$it", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun PreferenceRow(title: String, sub: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** devbox 地址看门狗：Mac 报 IP，手机来查/改。（v2.9 从电脑页搬到 我的） */
@Composable
private fun WatchdogCard(app: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lookup by remember { mutableStateOf<WatchdogRecord?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editUrl by remember { mutableStateOf(false) }
    var editIp by remember { mutableStateOf(false) }

    LaunchedEffect(app.server?.base) {
        lookup = null
        message = null
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("看门狗", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Text("devbox", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Mac 每分钟把当前内网 IP 报给 devbox。连不上 Mac 时 App 会自动查最新地址；也可以在这里手动查 / 改。", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Text(app.watchdogUrl, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    if (busy) return@OutlinedButton
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            val rec = Api.watchdogLookup(app.watchdogUrl, app.server?.token ?: "")
                            lookup = rec
                            val changed = app.applyWatchdog(rec)
                            message = if (changed) "已按看门狗切到 ${rec.ip}" else "Mac 现在在 ${rec.ip}（已是当前地址）"
                        } catch (e: Exception) {
                            message = "查询失败：${e.message}"
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy, shape = RoundedCornerShape(999.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 3.dp), modifier = Modifier.height(32.dp)) { Text("查询 Mac 地址", fontSize = 12.sp) }
                OutlinedButton(onClick = { editIp = true }, enabled = !busy, shape = RoundedCornerShape(999.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 3.dp), modifier = Modifier.height(32.dp)) { Text("更新 IP…", fontSize = 12.sp) }
                TextButton(onClick = { editUrl = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 2.dp)) { Text("改地址", fontSize = 12.sp) }
            }
            lookup?.let { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${r.ip} · ${formatAge(r.ageSec)}上报" + (if (r.source == "phone") " · 手机改的" else " · Mac 报的"),
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Mac IP", r.ip))
                        Toast.makeText(context, "已复制 ${r.ip}", Toast.LENGTH_SHORT).show()
                    }) { Text("复制 IP", fontSize = 12.sp) }
                }
            }
            message?.let { Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    if (editUrl) {
        var text by remember { mutableStateOf(app.watchdogUrl) }
        AlertDialog(
            onDismissRequest = { editUrl = false },
            title = { Text("看门狗地址") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("例如 http://10.37.79.129:3090") }) },
            confirmButton = { TextButton(onClick = { app.updateWatchdogUrl(text); editUrl = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editUrl = false }) { Text("取消") } },
        )
    }

    if (editIp) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editIp = false },
            title = { Text("更新 Mac 的 IP") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Mac 现在的内网 IP") }) },
            confirmButton = {
                TextButton(onClick = {
                    val ip = text.trim()
                    if (ip.isEmpty()) return@TextButton
                    editIp = false
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            val rec = Api.watchdogUpdate(app.watchdogUrl, app.server?.token ?: "", ip)
                            lookup = rec
                            val changed = app.applyWatchdog(rec)
                            message = if (changed) "已更新为 ${rec.ip}，并切到这个地址" else "已更新为 ${rec.ip}"
                        } catch (e: Exception) {
                            message = "更新失败：${e.message}"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("更新") }
            },
            dismissButton = { TextButton(onClick = { editIp = false }) { Text("取消") } },
        )
    }
}
