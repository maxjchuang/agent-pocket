package io.github.maxjchuang.agentpocket

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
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
    var modelLabel by remember(hostBase) { mutableStateOf(if (app.agent == "dsh") "DeepSeek-V4-Pro" else "模型默认") }

    LaunchedEffect(hostBase, app.agent) {
        if (app.agent == "dsh") return@LaunchedEffect
        val s = servers.firstOrNull { it.base == hostBase } ?: return@LaunchedEffect
        try {
            val c = AppServerApi.models(s)
            val d = c.models.firstOrNull { it.id == c.default } ?: c.models.firstOrNull()
            if (d != null) {
                modelLabel = d.name + (d.defaultEffort?.let { " · " + effortLabel(it) } ?: "")
            }
        } catch (_: Exception) { }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        // 顶栏：✕ + 居中标题 + 40 占位（高 48）
        Row(
            Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIconButton(onClick = { app.newThread = false }) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("新会话", fontSize = 17.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(40.dp))
        }

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        ) {
            Text(if (app.agent == "dsh") "用 DeepSeek Harness 创建" else "用 Codex 创建", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, end = 2.dp).padding(top = 2.dp, bottom = 4.dp))

            NewLabel("在哪台电脑")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                servers.forEach { s ->
                    val on = app.hostOnline[s.base] == true
                    HostChip(
                        name = s.displayName,
                        online = on,
                        selected = hostBase == s.base,
                        onClick = {
                            if (!on) app.showToast("${s.displayName} 离线") else { hostBase = s.base; error = null }
                        },
                    )
                }
            }

            NewLabel("项目")
            if (cwds.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    if (manualCwd.isEmpty()) Text("项目路径（cwd），例如 /Users/you/code/project", fontSize = 13.sp, color = MaterialTheme.colorScheme.outline)
                    BasicTextField(
                        value = manualCwd,
                        onValueChange = { manualCwd = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    cwds.forEach { c ->
                        val name = c.trimEnd('/').substringAfterLast('/').ifBlank { c }
                        val selected = chosenCwd == c
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                                .then(if (selected) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)) else Modifier)
                                .clickable { cwd = c }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(name, fontSize = 14.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                c.replace(Regex("^/Users/[^/]+"), "~"),
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Rounded.Check, contentDescription = "已选", tint = StateColors.done, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }

            NewLabel(if (app.agent == "dsh") "想让 DeepSeek Harness 做什么" else "想让 Codex 做什么")
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (text.isEmpty()) Text("用一句话描述任务…", fontSize = 14.5.sp, color = MaterialTheme.colorScheme.outline)
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    textStyle = TextStyle(fontSize = 14.5.sp, lineHeight = 22.5.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    minLines = 4,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Text(modelLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
            }

            error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
        }

        // 底部固定的「开始 →」按钮（对应原型 .composer.compact .startbtn）
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp)) {
            val ready = !busy && text.trim().isNotEmpty() && (if (cwds.isEmpty()) manualCwd.isNotBlank() else chosenCwd.isNotBlank())
            Button(
                onClick = {
                    val s = server ?: return@Button
                    val c = if (cwds.isEmpty()) manualCwd.trim() else chosenCwd
                    if (text.trim().isEmpty() || c.isBlank() || busy) return@Button
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            if (app.agent == "dsh") {
                                val id = Dsh.startNew(s, c, text.trim())
                                app.newThread = false
                                app.openThread(id, null, s.base)
                                app.showToast("已创建 DeepSeek Harness 会话")
                            } else {
                                val id = AppServerApi.startThread(s, c, null)
                                AppServerApi.send(s, id, text.trim(), null, null, resume = false)
                                app.newThread = false
                                app.openThread(id, null, s.base)
                                app.showToast("已创建新会话")
                            }
                        } catch (e: Exception) {
                            error = "创建失败：${e.message}"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = ready,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onSurface,
                    contentColor = MaterialTheme.colorScheme.surface,
                    disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f),
                    disabledContentColor = MaterialTheme.colorScheme.surface,
                ),
                contentPadding = PaddingValues(vertical = 13.dp),
            ) { Text(if (busy) "正在创建…" else "开始 →", fontSize = 15.sp, fontWeight = FontWeight(650)) }
        }
    }
}

@Composable
private fun NewLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 14.dp, bottom = 8.dp),
    )
}

@Composable
private fun HostChip(name: String, online: Boolean, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(bg).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (online) StateColors.online else MaterialTheme.colorScheme.outline.copy(alpha = if (selected) 0.9f else 0.5f)))
        Spacer(Modifier.width(6.dp))
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (online) fg else fg.copy(alpha = 0.45f), maxLines = 1)
    }
}
