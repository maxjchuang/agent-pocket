package io.github.maxjchuang.agentpocket

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun ComputerScreen(app: AppState) {
    val context = LocalContext.current
    val server = app.server
    val host = server?.host ?: ""

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("电脑", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(server?.displayName ?: "未连接", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(server?.base ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ConnectionPill(app)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Codex app-server（codex app-server --listen ws://…）。电脑上要开着它，手机才能看到会话。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        WatchdogCard(app)

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("看 Mac 屏幕（Moonlight）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Moonlight 里选 $host → Desktop 就能看 Mac 的屏幕、用触屏当鼠标键盘。\n\nMoonlight 已开「画中画观察模式」：串流时按 Home 会缩成右上角小窗，再打开这个 App 时小窗浮在上面，可以边看 Codex 边看屏幕。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        val intent = context.packageManager.getLaunchIntentForPackage("com.limelight")
                            // 兜底：有些安装包没有 LAUNCHER intent，直接点名 PcView。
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
                            } catch (_: Exception) {}
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("打开 Moonlight") }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Sunshine 管理页", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Moonlight 的电脑端是 Sunshine。用浏览器打开 https://$host:47990 可以看配对、改设置（用户名 admin，密码在电脑 ~/.config/sunshine/web-ui-credentials.txt）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://$host:47990")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) {
                            Toast.makeText(context, "打不开浏览器：${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("在浏览器打开 Sunshine") }
            }
        }
    }
}


/** devbox 地址看门狗：Mac 报 IP，手机来查/改。 */
@Composable
private fun WatchdogCard(app: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lookup by remember { mutableStateOf<WatchdogRecord?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editUrl by remember { mutableStateOf(false) }
    var editIp by remember { mutableStateOf(false) }

    // 自动恢复切了地址后，把上一次手动操作留下的旧提示清掉，免得和顶部地址对不上。
    androidx.compose.runtime.LaunchedEffect(app.server?.base) {
        lookup = null
        message = null
    }

    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("地址看门狗（devbox）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Mac 每分钟把当前内网 IP 报给 devbox（固定 IP）。连不上 Mac 时 App 会自动来查最新地址；也可以在这里手动查 / 改。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(app.watchdogUrl, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (busy) return@Button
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
                }, enabled = !busy) { Text("查询 Mac 地址") }
                OutlinedButton(onClick = { editIp = true }, enabled = !busy) { Text("更新 IP…") }
            }
            TextButton(onClick = { editUrl = true }) { Text("改看门狗地址") }
            lookup?.let { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${r.ip} · ${formatAge(r.ageSec)}上报" + (if (r.source == "phone") " · 手机改的" else " · Mac 报的"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    // Moonlight 的主机地址连不上时，用这个 IP 在 Moonlight 里重新添加/更新主机。
                    TextButton(onClick = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Mac IP", r.ip))
                        Toast.makeText(context, "已复制 ${r.ip}", Toast.LENGTH_SHORT).show()
                    }) { Text("复制 IP") }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }

    if (editUrl) {
        var text by remember { mutableStateOf(app.watchdogUrl) }
        AlertDialog(
            onDismissRequest = { editUrl = false },
            title = { Text("看门狗地址") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("例如 http://10.37.79.129:3090") },
                )
            },
            confirmButton = {
                TextButton(onClick = { app.updateWatchdogUrl(text); editUrl = false }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editUrl = false }) { Text("取消") } },
        )
    }

    if (editIp) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editIp = false },
            title = { Text("更新 Mac 的 IP") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Mac 现在的内网 IP") },
                )
            },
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
