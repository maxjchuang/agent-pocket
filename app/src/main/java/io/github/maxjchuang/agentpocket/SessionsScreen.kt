package io.github.maxjchuang.agentpocket

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private data class Group(val title: String, val sessions: List<SessionItem>)

@Composable
fun SessionsScreen(app: AppState) {
    val data = app.state
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    var grouped by rememberSaveable { mutableStateOf(true) }

    val sessions = data?.sessions ?: emptyList()
    val filtered = sessions.filter { s ->
        val passFilter = when (filter) {
            "waiting" -> s.state == "waiting"
            "running" -> s.state == "running"
            "done" -> s.state == "done" || s.state == "failed" || s.state == "stopped"
            else -> true
        }
        val q = query.trim()
        passFilter && (q.isEmpty() || s.title.contains(q, ignoreCase = true) || s.project.contains(q, ignoreCase = true))
    }

    val groups: List<Group> = if (grouped) {
        val out = ArrayList<Group>()
        val pinned = filtered.filter { it.pinned }
        if (pinned.isNotEmpty()) out.add(Group("置顶", pinned))
        filtered.filter { !it.pinned }.groupBy { it.project }.entries
            .sortedByDescending { (_, list) -> list.maxOfOrNull { it.recencyAt } ?: 0L }
            .forEach { (project, list) -> out.add(Group(project.ifBlank { "未分组" }, list)) }
        out
    } else {
        listOf(Group("按最近", filtered.sortedByDescending { it.recencyAt }))
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 24.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("会话", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(
                    data?.let { "${it.counts.total} 个 · ${it.counts.running} 运行中 · ${it.counts.waiting} 等你" } ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { grouped = !grouped }) {
                    Icon(Icons.Outlined.Sort, contentDescription = if (grouped) "按项目分组" else "按最近排序")
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                placeholder = { Text("搜索会话或项目") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("all" to "全部", "waiting" to "等你", "running" to "运行中", "done" to "已完成").forEach { (key, label) ->
                    FilterChip(
                        selected = filter == key,
                        onClick = { filter = key },
                        label = { Text(label) },
                    )
                }
            }
        }
        if (app.error != null) {
            item {
                ErrorBanner("连不上电脑：${app.error}", onRetry = null)
            }
        }
        if (sessions.isEmpty() && data == null) {
            item { EmptyHint("正在读取会话…") }
        } else if (filtered.isEmpty()) {
            item { EmptyHint(if (query.isNotBlank()) "没有匹配「${query}」的会话" else "没有符合条件的会话") }
        }
        groups.forEach { group ->
            item(key = "h:${group.title}") {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        group.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(group.sessions.size.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            items(group.sessions, key = { it.id }) { s -> SessionRow(app, s) }
        }
    }
}

@Composable
private fun SessionRow(app: AppState, s: SessionItem) {
    Row(
        Modifier.fillMaxWidth().clickable { app.openThread(s.id) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        androidx.compose.foundation.layout.Box(Modifier.padding(top = 6.dp)) { StateDot(s.state) }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.pinned) {
                    Text("📌 ", style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    s.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (s.state == "waiting" && !s.question.isNullOrBlank()) {
                Text(
                    s.question,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Text(
                "${s.project} · ${formatAge(s.activityAgeSec)}" + if (s.state == "waiting") " · 等你回答" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 3.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
