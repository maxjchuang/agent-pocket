package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun MeScreen(app: AppState) {
    var adding by remember { mutableStateOf(false) }
    if (adding) {
        ConnectScreen(app, onCancel = { adding = false })
        return
    }
    val servers = app.store.servers()
    val current = app.server

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("我的", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        SectionTitle("连接的电脑")
        if (servers.isEmpty()) {
            EmptyHint("还没有保存过电脑。点下面的按钮扫码添加。")
        }
        servers.forEach { s ->
            Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = current?.base == s.base, onClick = { app.switchTo(s.base) })
                    Column(Modifier.weight(1f)) {
                        Text(s.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.base, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { app.forget(s.base) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除这台电脑")
                    }
                }
            }
        }
        Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
            Text("＋ 添加电脑（扫码 / 输入地址）")
        }

        Spacer(Modifier.padding(top = 8.dp))
        SectionTitle("关于")
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        Text(
            "Agent Pocket ${Updater.currentVersion(context)} · 原生 Android 版\n用 Jetpack Compose 写的界面，数据直连电脑上的 codex app-server（WebSocket）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { scope.launch { app.checkUpdate(manual = true) } }, enabled = !app.updateChecking, shape = RoundedCornerShape(12.dp)) {
                Text(if (app.updateChecking) "正在检查…" else "检查更新")
            }
            if (app.update != null) {
                TextButton(onClick = { app.updateDialog = true }) { Text("发现新版本 ${app.update!!.tag}") }
            }
        }
        app.updateMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        app.updateError?.let {
            Text("检查更新失败：$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        TextButton(onClick = { app.tab = 2 }) { Text("看 Mac 屏幕 → 电脑页") }
    }
}
