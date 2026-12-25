package io.github.maxjchuang.agentpocket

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(app: AppState, onOpenDrawer: () -> Unit) {
    val scope = rememberCoroutineScope()
    val all = app.scopeSessions()
    val waiting = all.filter { it.item.state == "waiting" }
    val running = all.filter { it.item.state == "running" }
    val finished = all
        .filter { it.item.state == "done" || it.item.state == "failed" || it.item.state == "stopped" }
        .sortedByDescending { it.item.recencyAt }
        .take(5)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            item(key = "home-top") {
                AppTopBar(
                    title = app.agentTitle(),
                    onMenu = onOpenDrawer,
                    onTitle = { app.agentSheet = true },
                    onSearch = { app.tab = 1; app.searchOpen = true },
                )
            }
            if (app.error != null) {
                item(key = "home-error") {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        ErrorBanner("连不上电脑：${app.error}", onRetry = { scope.launch { app.refreshState() } })
                    }
                }
            }
            if (all.isEmpty()) {
                if (app.loading) {
                    item(key = "home-loading") { EmptyState("正在读取会话…") }
                } else if (app.hostStates.isNotEmpty()) {
                    item(key = "home-empty") {
                        EmptyState("还没有会话", "点右下角的 ＋ 开一个新会话")
                    }
                }
            }
            if (waiting.isNotEmpty()) {
                item(key = "home-h-waiting") {
                    SectionHeader("要你处理", waiting.size, Modifier.padding(horizontal = 18.dp).padding(top = 20.dp, bottom = 8.dp))
                }
                items(waiting, key = { "w-" + it.key }) { hs -> WaitingCard(app, hs) }
            }
            if (running.isNotEmpty()) {
                item(key = "home-h-running") {
                    SectionHeader("正在跑", running.size, Modifier.padding(horizontal = 18.dp).padding(top = 20.dp, bottom = 8.dp))
                }
                items(running, key = { "r-" + it.key }) { hs -> SessionLine(app, hs, showTime = false) }
            }
            if (finished.isNotEmpty()) {
                item(key = "home-h-done") {
                    SectionHeader("最近完成", finished.size, Modifier.padding(horizontal = 18.dp).padding(top = 20.dp, bottom = 8.dp))
                }
                items(finished, key = { "f-" + it.key }) { hs -> SessionLine(app, hs, showTime = true) }
            }
            if (all.isNotEmpty() && waiting.isEmpty() && running.isEmpty() && finished.isEmpty()) {
                item(key = "home-empty2") { EmptyState("现在没有要你处理的事") }
            }
        }
        FloatingActionButton(
            onClick = { app.newThread = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp).size(48.dp),
            shape = androidx.compose.foundation.shape.CircleShape,
            containerColor = MaterialTheme.colorScheme.onSurface,
            contentColor = MaterialTheme.colorScheme.surface,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "新会话", modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun SessionLine(app: AppState, hs: HostSession, showTime: Boolean) {
    val s = hs.item
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { app.openThread(s.id, null, hs.server.base) }
            .padding(start = 22.dp, end = 20.dp, top = 9.dp, bottom = 9.dp),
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
                "${hs.server.displayName} · ${s.project}",
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Text(
            when {
                s.state == "running" -> formatAge(s.activityAgeSec)
                showTime -> formatAge(s.activityAgeSec)
                else -> ""
            },
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun WaitingCard(app: AppState, hs: HostSession) {
    val scope = rememberCoroutineScope()
    val s = hs.item
    val q = s.questions.firstOrNull()
    val req = AppServer.serverRequests.firstOrNull {
        it.connKey == hs.server.base + "|" + hs.server.token && it.threadId == s.id && it.isApproval
    }
    val amber = StateColors.waiting
    val isQuestion = s.questions.isNotEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(StateColors.waitingBg)
            .border(1.dp, StateColors.waitingLine, RoundedCornerShape(18.dp))
            .clickable { app.openThread(s.id, null, hs.server.base) }
            .padding(horizontal = 15.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(amber))
            Spacer(Modifier.width(6.dp))
            Text(
                (if (isQuestion) "等你回答" else "等你批准") + " · " + formatAge(s.activityAgeSec),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = amber,
            )
        }
        Text(
            s.title,
            fontSize = 16.sp,
            fontWeight = FontWeight(650),
            lineHeight = 21.5.sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )

        if (isQuestion) {
            if (!q!!.title.isNullOrBlank()) {
                Text(
                    q.title,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp, bottom = 9.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            q.options.forEachIndexed { i, opt ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (i == q.options.lastIndex) 0.dp else 6.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color.Transparent)
                        .border(1.dp, StateColors.waitingLine, RoundedCornerShape(11.dp))
                        .clickable { app.openThread(s.id, opt, hs.server.base) }
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(19.dp).clip(RoundedCornerShape(6.dp)).background(amber),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(('A' + i).toString(), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = StateColors.waitingBg)
                    }
                    Spacer(Modifier.width(9.dp))
                    Text(opt, fontSize = 13.5.sp, fontWeight = FontWeight(550), color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            val cmd = req?.command?.takeIf { it.isNotBlank() } ?: s.lastAction?.detail.orEmpty()
            if (cmd.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth().padding(top = 9.dp, bottom = 9.dp),
                ) {
                    Text(
                        cmd.take(120),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                    )
                }
            }
            Row(
                Modifier.padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (req != null) {
                            AppServer.answerApproval(req, "accept")
                            app.showToast("已允许一次")
                            scope.launch { app.refreshState() }
                        } else {
                            app.openThread(s.id, null, hs.server.base)
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.height(34.dp),
                ) { Text("允许一次", fontSize = 13.sp, fontWeight = FontWeight(650)) }
                Text(
                    "拒绝",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = StateColors.failed,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable {
                        if (req != null) {
                            AppServer.answerApproval(req, "decline")
                            app.showToast("已拒绝")
                            scope.launch { app.refreshState() }
                        } else {
                            app.openThread(s.id, null, hs.server.base)
                        }
                    }.padding(horizontal = 8.dp, vertical = 8.dp),
                )
                Spacer(Modifier.weight(1f))
                Text("查看 ›", fontSize = 12.5.sp, fontWeight = FontWeight(650), color = amber)
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${hs.server.displayName} · ${s.project.ifBlank { "—" }}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isQuestion) Text("打开 ›", fontSize = 12.5.sp, fontWeight = FontWeight(650), color = amber)
        }
    }
}
