package io.github.maxjchuang.agentpocket

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewThreadScreen(app: AppState) {
    val scope = rememberCoroutineScope()
    BackHandler { app.newThread = false }
    val servers = app.store.servers()
    var hostBase by remember {
        mutableStateOf(
            if (app.hostScope != "all") app.hostScope
            else app.server?.base ?: servers.firstOrNull()?.base ?: ""
        )
    }
    val server = servers.firstOrNull { it.base == hostBase }
    val cwds = app.hostStates[hostBase]?.sessions?.mapNotNull { it.cwd?.takeIf { c -> c.isNotBlank() } }?.distinct().orEmpty()
    var cwd by remember(hostBase) { mutableStateOf(cwds.firstOrNull() ?: "") }
    // hostStates 可能比这个页面晚到：cwd 初始为空时自动跟随当前 cwds 的第一项
    val chosenCwd = cwd.ifBlank { cwds.firstOrNull() ?: "" }
    var manualCwd by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(onClick = { app.newThread = false }) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
            }
            Text("新会话", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.width(40.dp))
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        ) {
            Text("用 Codex 创建", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(14.dp))
            Text("在哪台电脑", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                servers.forEach { s ->
                    val on = app.hostOnline[s.base] == true
                    ChipPill(
                        text = s.displayName + if (on) "" else " · 离线",
                        selected = hostBase == s.base,
                        onClick = {
                            if (!on) {
                                app.showToast("${s.displayName} 离线")
                            } else {
                                hostBase = s.base
                                error = null
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("项目", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (cwds.isEmpty()) {
                OutlinedTextField(
                    value = manualCwd,
                    onValueChange = { manualCwd = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    label = { Text("项目路径（cwd）", fontSize = 12.sp) },
                    placeholder = { Text("/Users/you/code/project", fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
            } else {
                Column(Modifier.padding(top = 8.dp)) {
                    cwds.forEach { c ->
                        val name = c.trimEnd('/').substringAfterLast('/').ifBlank { c }
                        val selected = chosenCwd == c
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
                                .clickable { cwd = c }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(c, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (selected) Icon(Icons.Rounded.Check, contentDescription = "已选", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("想让 Codex 做什么", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                placeholder = { Text("比如：帮我把首页的加载态补上…", fontSize = 13.sp) },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(14.dp),
            )

            error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }

            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    val s = server ?: return@Button
                    val c = if (cwds.isEmpty()) manualCwd.trim() else chosenCwd
                    if (text.trim().isEmpty() || c.isBlank() || busy) return@Button
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val id = AppServerApi.startThread(s, c, null)
                            AppServerApi.send(s, id, text.trim(), null, null, resume = false)
                            app.newThread = false
                            app.openThread(id, null, s.base)
                            app.showToast("已创建新会话")
                        } catch (e: Exception) {
                            error = "创建失败：${e.message}"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && text.trim().isNotEmpty() && (if (cwds.isEmpty()) manualCwd.isNotBlank() else chosenCwd.isNotBlank()),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(999.dp),
            ) { Text(if (busy) "正在创建…" else "开始 →", fontWeight = FontWeight.SemiBold) }
        }
    }
}
