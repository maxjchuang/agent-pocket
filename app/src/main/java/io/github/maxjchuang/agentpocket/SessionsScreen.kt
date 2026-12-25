package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private data class SGroup(val title: String, val items: List<HostSession>, val online: Boolean? = null)

@Composable
fun SessionsScreen(app: AppState, onOpenDrawer: () -> Unit) {
    val scope = rememberCoroutineScope()
    val q = app.search.trim()
    val nowSec = System.currentTimeMillis() / 1000

    val filtered = app.scopeSessions().filter { hs ->
        q.isEmpty() || hs.item.title.contains(q, true) || hs.item.project.contains(q, true) || hs.server.displayName.contains(q, true)
    }
    val pinned = filtered.filter { it.item.pinned || app.localPins.contains(it.key) }
        .sortedByDescending { it.item.recencyAt }
    val rest = filtered.filterNot { it.item.pinned || app.localPins.contains(it.key) }
        .let { l -> if (app.sort == "old") l.sortedBy { it.item.recencyAt } else l.sortedByDescending { it.item.recencyAt } }

    val groups: List<SGroup> = when (app.group) {
        "project" -> rest.groupBy { it.item.project.ifBlank { "未分组" } }.map { (k, v) -> SGroup(k, v) }
            .sortedByDescending { g -> g.items.maxOfOrNull { it.item.recencyAt } ?: 0L }
        "workspace" -> {
            val order = app.servers().map { it.base }
            rest.groupBy { it.server.base }.map { (base, v) ->
                SGroup(v.firstOrNull()?.server?.displayName ?: base, v, app.hostOnline[base])
            }.sortedBy { g -> order.indexOf(g.items.firstOrNull()?.server?.base) }
        }
        else -> {
            val buckets = LinkedHashMap<String, MutableList<HostSession>>()
            for (h in listOf("今天", "昨天", "本周", "更早")) buckets[h] = ArrayList()
            rest.forEach { hs ->
                val d = nowSec - hs.item.recencyAt
                val key = when {
                    d < 86_400 -> "今天"
                    d < 2 * 86_400 -> "昨天"
                    d < 7 * 86_400 -> "本周"
                    else -> "更早"
                }
                buckets[key]!!.add(hs)
            }
            buckets.filter { it.value.isNotEmpty() }.map { SGroup(it.key, it.value) }
        }
    }

    var menuFor by remember { mutableStateOf<HostSession?>(null) }
    var renameFor by remember { mutableStateOf<HostSession?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "s-top") {
            AppTopBar(
                title = app.agentTitle(),
                onMenu = onOpenDrawer,
                onTitle = { app.agentSheet = true },
                onSearch = {
                    app.searchOpen = !app.searchOpen
                    if (!app.searchOpen) app.search = ""
                },
            )
        }
        if (app.searchOpen) {
            item(key = "s-search") {
                OutlinedTextField(
                    value = app.search,
                    onValueChange = { app.search = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text("搜索会话、项目或主机", fontSize = 14.sp) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(19.dp))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
            }
        }
        item(key = "s-tabs") {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "分组",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.outline,
                    letterSpacing = 0.4.sp,
                    modifier = Modifier.padding(end = 10.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    listOf("time" to "时间", "project" to "项目", "workspace" to "工作区").forEach { (key, label) ->
                        Column(
                            Modifier.width(IntrinsicSize.Max).clickable { app.chooseGroup(key) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                label,
                                fontSize = 13.sp,
                                fontWeight = if (app.group == key) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (app.group == key) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                            )
                            Box(
                                Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp))
                                    .background(if (app.group == key) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (app.sort == "old") "最早 ↑" else "最新 ↓",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight(650),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { app.toggleSort() }.padding(vertical = 5.dp),
                )
            }
        }
        item(key = "s-meta") {
            Text(
                "${filtered.size} 个会话 · ${filtered.count { it.item.state == "waiting" }} 个在等你",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 4.dp),
            )
        }
        if (app.error != null) {
            item(key = "s-err") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    ErrorBanner("连不上电脑：${app.error}", onRetry = { scope.launch { app.refreshState() } })
                }
            }
        }
        if (app.scopeSessions().isEmpty() && app.loading) {
            item(key = "s-loading") { EmptyState("正在读取会话…") }
        }
        if (filtered.isEmpty() && !app.loading && app.scopeSessions().isNotEmpty()) {
            item(key = "s-empty") { EmptyState(if (q.isNotEmpty()) "没有匹配的会话" else "还没有会话") }
        }
        if (filtered.isEmpty() && !app.loading && app.scopeSessions().isEmpty() && app.hostStates.isNotEmpty()) {
            item(key = "s-empty2") { EmptyState("还没有会话") }
        }

        if (pinned.isNotEmpty()) {
            item(key = "s-pin-h") { GroupHeader("置顶", pinned.size) }
            items(pinned, key = { "sp-" + it.key }) { hs ->
                SessionRow(app, hs, onClick = { app.openThread(hs.item.id, null, hs.server.base) }, onMenu = { menuFor = hs }, showMenu = app.agent != "dsh")
            }
        }
        groups.forEach { g ->
            item(key = "s-g-" + app.group + "-" + g.title) {
                GroupHeader(g.title, g.items.size, g.online)
            }
            items(g.items, key = { "s-" + app.group + "-" + it.key }) { hs ->
                SessionRow(app, hs, onClick = { app.openThread(hs.item.id, null, hs.server.base) }, onMenu = { menuFor = hs }, showMenu = app.agent != "dsh")
            }
        }
    }

    menuFor?.let { hs ->
        ThreadMenuSheet(
            app = app,
            hs = hs,
            pinned = hs.item.pinned || app.localPins.contains(hs.key),
            onDismiss = { menuFor = null },
            onRename = { menuFor = null; renameFor = hs },
        )
    }
    renameFor?.let { hs ->
        RenameDialog(app, hs, onDismiss = { renameFor = null })
    }
}

@Composable
private fun GroupHeader(title: String, count: Int, online: Boolean? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (online != null) {
            Box(
                Modifier.size(7.dp).clip(CircleShape).background(
                    if (online) StateColors.online else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                )
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            title,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(count.toString(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SessionRow(app: AppState, hs: HostSession, onClick: () -> Unit, onMenu: () -> Unit, showMenu: Boolean = true) {
    val s = hs.item
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StateIcon(s.state)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                s.title,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 21.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${hs.server.displayName} · ${s.project.ifBlank { "—" }}",
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            formatAge(s.activityAgeSec),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp),
        )
        if (showMenu) RoundIconButton(onClick = onMenu, size = 30.dp) {
            Icon(
                Icons.Rounded.MoreHoriz,
                contentDescription = "会话操作",
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThreadMenuSheet(
    app: AppState,
    hs: HostSession,
    pinned: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(hs.item.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${hs.server.displayName} · ${hs.item.project}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
            Spacer(Modifier.height(8.dp))
            MenuRow(if (pinned) "取消置顶" else "置顶", if (pinned) "回到分组里" else "固定在最上面，切换分组也在") {
                onDismiss()
                scope.launch { app.togglePin(hs) }
            }
            MenuRow("重命名", "给这个会话换个名字") { onRename() }
            MenuRow("标记未读", "先留个记号") { onDismiss(); app.showToast("标记未读 · 即将支持") }
            MenuRow("归档", "收进归档，不在默认列表显示", danger = true) {
                onDismiss()
                scope.launch {
                    try {
                        AppServerApi.archiveThread(hs.server, hs.item.id)
                        app.showToast("已归档")
                        app.refreshState()
                    } catch (e: Exception) {
                        app.showToast("归档失败：${e.message}")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(999.dp)) { Text("取消") }
        }
    }
}

@Composable
private fun MenuRow(title: String, sub: String, danger: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp),
    ) {
        Text(
            title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 1.dp))
    }
}

@Composable
private fun RenameDialog(app: AppState, hs: HostSession, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(hs.item.title) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("重命名会话") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("会话名称") }) },
        confirmButton = {
            TextButton(onClick = {
                val name = text.trim()
                if (name.isEmpty() || busy) return@TextButton
                busy = true
                scope.launch {
                    try {
                        AppServerApi.renameThread(hs.server, hs.item.id, name)
                        app.showToast("已重命名")
                        onDismiss()
                        app.refreshState()
                    } catch (e: Exception) {
                        app.showToast("重命名失败：${e.message}")
                    } finally {
                        busy = false
                    }
                }
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
