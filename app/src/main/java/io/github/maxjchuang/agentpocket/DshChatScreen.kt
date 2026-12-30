package io.github.maxjchuang.agentpocket

import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * DeepSeek Harness（ACP）的对话页。UI 沿用 Codex 对话页的视觉：
 * 居中标题 / host·project·状态 / 用户气泡 / Markdown 正文 / 审批卡 / 圆角 composer。
 * 历史 transcript 不通过 ACP 回放，所以只显示本次连接的本地缓存。
 */
@Composable
fun DshChatScreen(app: AppState, sessionId: String) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    val context = LocalContext.current
    var attachments by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelPickerOpen by remember { mutableStateOf(false) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val (mime, b64) = withContext(Dispatchers.IO) {
                        val mime = context.contentResolver.getType(uri) ?: "image/png"
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                        if (bytes.isEmpty()) throw Exception("图片为空")
                        if (bytes.size > 5_000_000) throw Exception("图片过大（超过 5MB）")
                        mime to Base64.encodeToString(bytes, Base64.NO_WRAP)
                    }
                    if (b64.isNotBlank()) attachments = attachments + "data:$mime;base64,$b64"
                } catch (e: Exception) {
                    app.showToast(e.message ?: "读取图片失败")
                }
            }
        }
    }
    val conv = Dsh.convs[sessionId]
    val state = Dsh.stateOf(sessionId)
    val ses = Dsh.sessions.firstOrNull { it.id == sessionId }
    val title = Dsh.titleFor(sessionId)
    val project = ses?.project ?: ""
    val hostName = app.server?.displayName ?: ""
    val messages = conv?.messages ?: emptyList()
    val pending = conv?.pending ?: emptyList()
    val running = Dsh.isRunning(sessionId)
    val groups = remember(messages, running) { dshTurnGroups(messages, running) }
    val listState = rememberLazyListState()
    val histLoading = Dsh.historyLoading[sessionId] == true
    val histError = Dsh.historyError[sessionId]
    val hasOlder = Dsh.historyHasMore[sessionId] == true
    val olderLoading = Dsh.historyLoadingOlder[sessionId] == true
    val hostPending = Dsh.pendingTextFor(sessionId)
    val hostPendingEvents = Dsh.hostPendingEvents[sessionId] ?: emptyList()

    BackHandler { app.threadId = null }

    LaunchedEffect(sessionId, app.server?.base) {
        val srv = app.server ?: return@LaunchedEffect
        if (Dsh.convs[sessionId]?.messages.isNullOrEmpty()) Dsh.loadHistory(srv, sessionId)
        if (Dsh.modelCatalog.isEmpty()) Dsh.loadModelCatalog(srv)
        if (!Dsh.activeCached(sessionId)) Dsh.watchHost(srv, sessionId)
    }

    LaunchedEffect(groups.size, pending.size, groups.lastOrNull()?.process?.size) {
        if (groups.isNotEmpty()) {
            runCatching { listState.scrollToItem((groups.size + pending.size).coerceAtLeast(0)) }
        }
    }

    val canSend = (draft.isNotBlank() || attachments.isNotEmpty()) && !running
    fun sendNow() {
        val s = app.server ?: return
        val t = draft.trim()
        val imgs = attachments
        if ((t.isEmpty() && imgs.isEmpty()) || running) return
        draft = ""
        attachments = emptyList()
        Dsh.send(s, sessionId, t, imgs)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().height(48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIconButton(onClick = { app.threadId = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight(650),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 230.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(StateColors.of(state)))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "$hostName · $project · " + when (state) {
                                "running" -> "正在跑"
                                "waiting" -> "等你批准"
                                else -> "已完成"
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 240.dp),
                        )
                    }
                }
                RoundIconButton(onClick = {
                    app.tab = 2
                    app.compTab = "screen"
                    app.threadId = null
                }) {
                    Icon(Icons.Outlined.Computer, contentDescription = "用这个会话操作电脑", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
                }
                RoundIconButton(onClick = { scope.launch { Dsh.refreshSessions() } }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
                }
            }
        },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().imePadding()
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
            ) {
                if (running) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = StateColors.running)
                        Spacer(Modifier.width(8.dp))
                        Text("DeepSeek Harness 正在思考…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { Dsh.cancel(sessionId) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("停止", color = MaterialTheme.colorScheme.error, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (attachments.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("已选 ${attachments.size} 张图片", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { attachments = emptyList() }) { Text("移除", fontSize = 12.sp) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).clickable(enabled = !running) { pickImage.launch("image/*") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "添加图片", tint = if (running) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Box(Modifier.weight(1f).padding(vertical = 5.dp)) {
                        if (draft.isEmpty()) Text("给 DeepSeek Harness 发消息…", fontSize = 14.5.sp, color = MaterialTheme.colorScheme.outline)
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(34.dp).clip(CircleShape)
                            .background(if (canSend) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f))
                            .clickable(enabled = canSend) { sendNow() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(17.dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp, start = 2.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.clip(RoundedCornerShape(999.dp)).clickable { modelPickerOpen = true }
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Text(Dsh.modelFor(sessionId) + " ▾", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.weight(1f))
                    conv?.usage?.let { u ->
                        val parts = u.split("/")
                        val pct = if (parts.size == 2) (parts[0].toLongOrNull() ?: 0) * 100 / ((parts[1].toLongOrNull() ?: 0).coerceAtLeast(1)) else 0
                        if (pct > 0) Text("上下文 $pct%", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize().padding(inner).padding(horizontal = 16.dp),
            state = listState,
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (messages.isEmpty() && pending.isEmpty() && !running) {
                item(key = "empty") {
                    Column(Modifier.padding(top = 18.dp)) {
                        Text(
                            when {
                                histLoading -> "正在加载历史消息…"
                                histError != null -> "历史消息加载失败：$histError"
                                Dsh.activeCached(sessionId) -> "发一条消息开始对话。"
                                else -> "这条 DeepSeek Harness 会话的历史消息未缓存；发一句可以继续。"
                            },
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (histError != null) {
                            TextButton(onClick = {
                                val srv = app.server ?: return@TextButton
                                scope.launch { Dsh.loadHistory(srv, sessionId) }
                            }) { Text("重试", fontSize = 13.sp) }
                        }
                    }
                }
            }
            if (messages.isNotEmpty() && (hasOlder || olderLoading || histError != null)) {
                item(key = "older") {
                    Column(Modifier.fillMaxWidth()) {
                        if (olderLoading) Text("正在加载更早消息…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else if (hasOlder) TextButton(onClick = {
                            val srv = app.server ?: return@TextButton
                            scope.launch { Dsh.loadOlderHistory(srv, sessionId) }
                        }) { Text("加载更早消息", fontSize = 13.sp) }
                        if (histError != null) Text("加载更早失败：$histError", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            itemsIndexed(groups, key = { _, g -> g.key }) { _, g -> DshTurnGroupView(g) }
            itemsIndexed(hostPendingEvents, key = { _, p -> "host-${p.eventId}" }) { _, p -> DshHostPendingCard(sessionId, p) }
            if (hostPending.isNotBlank() && hostPendingEvents.isEmpty()) {
                item(key = "hostpending") {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(StateColors.waitingBg).border(1.dp, StateColors.waitingLine, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Text("DSH 桌面版正在等你处理：$hostPending", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = StateColors.waiting)
                        Text("该请求由桌面版会话持有，请到电脑上的 DSH 窗口批准或回答。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            itemsIndexed(pending, key = { i, p -> "perm-$i-${p.requestId}" }) { _, p -> DshPermissionCard(p) }
            conv?.error?.let { e -> item(key = "err") { ErrorBanner(e) } }
            Dsh.error?.let { e ->
                if (!Dsh.connected) item(key = "errdsh") { ErrorBanner("DeepSeek Harness：$e") }
            }
        }
    }
    if (modelPickerOpen) {
        val choices = Dsh.modelCatalog.ifEmpty { Dsh.modelOptions[sessionId].orEmpty() }
        AlertDialog(
            onDismissRequest = { modelPickerOpen = false },
            title = { Text("选择模型", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (choices.isEmpty()) {
                        Text("模型列表暂时不可用", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    var lastProvider = ""
                    choices.forEach { opt ->
                        if (opt.provider.isNotBlank() && opt.provider != lastProvider) {
                            lastProvider = opt.provider
                            Text(opt.provider, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 7.dp, bottom = 3.dp))
                        }
                        val selected = Dsh.modelIdBySession[sessionId] == opt.model &&
                            (Dsh.modelProviderBySession[sessionId].isNullOrBlank() || Dsh.modelProviderBySession[sessionId] == opt.provider)
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                                .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                .clickable {
                                    modelPickerOpen = false
                                    val srv = app.server ?: return@clickable
                                    Dsh.setModel(srv, sessionId, opt)
                                }.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(opt.name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                            if (selected) Text("当前", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { modelPickerOpen = false }) { Text("关闭") } },
        )
    }
}

private data class DshTurnGroup(
    val key: String,
    val user: DshMessage?,
    val process: List<DshMessage>,
    val replies: List<DshMessage>,
    val live: Boolean,
)

/** 以 user 消息切分 turn；DSH 桌面版默认把 completed turn 的 thought/tool 收在“已完成”过程头里，agent 回复保持外露。 */
private fun dshTurnGroups(messages: List<DshMessage>, running: Boolean): List<DshTurnGroup> {
    val groups = ArrayList<DshTurnGroup>()
    var user: DshMessage? = null
    val process = ArrayList<DshMessage>()
    val replies = ArrayList<DshMessage>()
    fun flush() {
        if (user != null || process.isNotEmpty() || replies.isNotEmpty()) {
            val key = "g" + groups.size + "-" + (user?.id ?: process.firstOrNull()?.id ?: replies.firstOrNull()?.id ?: "")
            groups.add(DshTurnGroup(key, user, process.toList(), replies.toList(), false))
            user = null
            process.clear()
            replies.clear()
        }
    }
    for (m in messages) {
        if (m.role == "user") {
            flush()
            user = m
        } else if (m.role == "thought" || m.role == "tool") {
            process.add(m)
        } else {
            replies.add(m)
        }
    }
    flush()
    return if (running && groups.isNotEmpty()) {
        groups.mapIndexed { i, g -> if (i == groups.lastIndex) g.copy(live = true) else g }
    } else groups
}

@Composable
private fun DshTurnGroupView(g: DshTurnGroup) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        g.user?.let { m ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                if (m.text.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            m.text,
                            fontSize = 14.5.sp,
                            lineHeight = 22.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.widthIn(max = 288.dp).clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 13.dp, vertical = 9.dp),
                        )
                    }
                }
                if (m.images.isNotEmpty()) DshMessageImages(m, Modifier.widthIn(max = 288.dp))
            }
        }
        if (g.process.isNotEmpty()) {
            if (g.live) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    g.process.forEach { m -> if (m.role == "thought") DshThoughtBlock(m) else DshToolCard(m) }
                }
            } else {
                DshProcessFold(g)
            }
        }
        g.replies.forEach { m ->
            Column {
                if (m.text.isNotBlank()) MarkdownView(m.text)
                if (m.images.isNotEmpty()) DshMessageImages(m)
                if (m.text.isNotBlank()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { CopyButton(m.text) }
            }
        }
    }
}

@Composable
private fun DshProcessFold(g: DshTurnGroup) {
    var open by rememberSaveable(g.key) { mutableStateOf(false) }
    val toolCount = g.process.count { it.role == "tool" }
    val thoughtCount = g.process.count { it.role == "thought" }
    val summary = buildList {
        if (toolCount > 0) add("$toolCount 次工具调用")
        if (thoughtCount > 0) add("$thoughtCount 段思考")
    }.joinToString(" · ")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = !open }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("›", fontSize = 13.sp, fontWeight = FontWeight(700), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f))
            Spacer(Modifier.width(5.dp))
            Text("已完成", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (summary.isNotBlank()) {
                Text(" · $summary", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
        if (open) {
            Column(
                Modifier.padding(start = 17.dp, top = 5.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                g.process.forEach { m -> if (m.role == "thought") DshThoughtBlock(m) else DshToolCard(m) }
            }
        }
    }
}

@Composable
private fun DshThoughtBlock(m: DshMessage) {
    var open by rememberSaveable(m.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = !open }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("›", fontSize = 13.sp, fontWeight = FontWeight(700), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f))
            Spacer(Modifier.width(5.dp))
            Text("思考", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) {
            if (m.text.isNotBlank()) MarkdownView(m.text, compact = true, modifier = Modifier.padding(start = 17.dp, top = 3.dp))
            if (m.images.isNotEmpty()) DshMessageImages(m, Modifier.padding(start = 17.dp, top = 3.dp))
        }
    }
}

@Composable
private fun DshToolCard(m: DshMessage) {
    val cs = MaterialTheme.colorScheme
    var open by rememberSaveable(m.id) { mutableStateOf(false) }
    val hasDetail = m.detail.isNotBlank() || m.images.isNotEmpty()
    val status = when (m.status) {
        "completed" -> "完成"
        "failed" -> "失败"
        "in_progress" -> "运行中"
        else -> ""
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceVariant.copy(alpha = 0.55f))
            .clickable(enabled = hasDetail) { open = !open }.padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("›", fontSize = 12.5.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f))
            Spacer(Modifier.width(5.dp))
            Text(m.text.ifBlank { "工具" }, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (status.isNotBlank()) {
                Text(status, fontSize = 11.sp, color = if (m.status == "failed") StateColors.failed else cs.onSurfaceVariant)
            }
        }
        if (open && m.detail.isNotBlank()) {
            CodeBlock(m.detail, lang = "工具详情", compact = true, modifier = Modifier.padding(top = 5.dp))
        }
        if (open && m.images.isNotEmpty()) DshMessageImages(m, Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun DshHostPendingCard(sessionId: String, p: DshHostPending) {
    val scope = rememberCoroutineScope()
    var busy by remember(p.eventId) { mutableStateOf(false) }
    var selections by remember(p.eventId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var customs by remember(p.eventId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val cs = MaterialTheme.colorScheme
    val allAnswered = p.questions.all { q ->
        val sel = selections[q.id].orEmpty()
        val custom = customs[q.id].orEmpty().trim()
        sel.isNotEmpty() || custom.isNotBlank()
    }
    fun submit(outcome: String) {
        if (busy) return
        busy = true
        Dsh.respondHostPending(sessionId, p.eventId, JSONObject.quote(outcome))
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(StateColors.waitingBg).border(1.dp, StateColors.waitingLine, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(if (p.kind == "approval") "DSH 桌面版等待你批准" else "DSH 桌面版想问你",
            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = StateColors.waiting)
        if (p.kind == "approval") {
            Text(p.title, fontSize = 15.sp, fontWeight = FontWeight(650), color = cs.onSurface, modifier = Modifier.padding(top = 6.dp))
            if (p.detail.isNotBlank()) {
                Text(p.detail, fontSize = 12.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                p.outcomes.forEach { (label, outcome) ->
                    TextButton(enabled = !busy, onClick = { submit(outcome) }) { Text(label) }
                }
            }
        } else if (p.kind == "question") {
            p.questions.forEach { q ->
                Text(q.question, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, modifier = Modifier.padding(top = 8.dp))
                if (q.detail.isNotBlank()) Text(q.detail, fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
                q.options.forEach { opt ->
                    val selected = selections[q.id]?.contains(opt.label) == true
                    Column(
                        Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp))
                            .background(if (selected) cs.surface else cs.surfaceVariant.copy(alpha = 0.55f))
                            .border(1.dp, if (selected) cs.onSurface else cs.outlineVariant, RoundedCornerShape(10.dp))
                            .clickable(enabled = !busy) {
                                val cur = selections[q.id].orEmpty()
                                val next = if (q.multiSelect) {
                                    if (opt.label in cur) cur - opt.label else cur + opt.label
                                } else setOf(opt.label)
                                selections = selections + (q.id to next)
                            }.padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(opt.label, fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = cs.onSurface)
                        if (opt.description.isNotBlank()) Text(opt.description, fontSize = 11.5.sp, color = cs.onSurfaceVariant)
                    }
                }
                Box(Modifier.fillMaxWidth().padding(top = 7.dp).clip(RoundedCornerShape(8.dp)).background(cs.surface).padding(horizontal = 10.dp, vertical = 7.dp)) {
                    if ((customs[q.id] ?: "").isEmpty()) {
                        Text(if (q.options.isEmpty()) "输入回答…" else "其他内容（可选）", fontSize = 12.5.sp, color = cs.outline)
                    }
                    BasicTextField(
                        value = customs[q.id] ?: "",
                        onValueChange = { customs = customs + (q.id to it) },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.5.sp, color = cs.onSurface),
                        cursorBrush = SolidColor(cs.onSurface),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = allAnswered && !busy, onClick = {
                    if (busy) return@TextButton
                    val answers = JSONArray()
                    for (q in p.questions) {
                        val item = JSONObject().put("id", q.id)
                            .put("selected", JSONArray((selections[q.id].orEmpty()).toList()))
                        val custom = customs[q.id].orEmpty().trim()
                        if (custom.isNotBlank()) item.put("custom", custom)
                        answers.put(item)
                    }
                    busy = true
                    Dsh.respondHostPending(sessionId, p.eventId, JSONObject().put("answers", answers).toString())
                    scope.launch { delay(3000); busy = false }
                }) { Text(if (busy) "正在提交…" else "提交回答") }
            }
        } else {
            Text(p.title, fontSize = 12.5.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun DshMessageImages(m: DshMessage, modifier: Modifier = Modifier) {
    if (m.images.isEmpty()) return
    Column(modifier = modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        m.images.forEach { url -> MarkdownImage(url, "图片", compact = true) }
    }
}

@Composable
private fun DshPermissionCard(p: DshPermission) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(StateColors.waitingBg).border(1.dp, StateColors.waitingLine, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(StateColors.waiting))
            Spacer(Modifier.width(6.dp))
            Text("等你批准 · DeepSeek Harness", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = StateColors.waiting)
        }
        Text(p.title, fontSize = 15.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 7.dp))
        if (p.detail.isNotBlank()) CodeBlock(p.detail, lang = "工具输入", compact = true, modifier = Modifier.padding(top = 6.dp))
        Text("需要你允许才能继续这个工具调用。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((oid, label) in p.options) {
                val allow = oid.startsWith("allow")
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp))
                        .background(if (allow) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                        .border(1.dp, if (allow) Color.Transparent else StateColors.waitingLine, RoundedCornerShape(999.dp))
                        .clickable { Dsh.respondPermission(p, oid) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight(650), color = if (allow) MaterialTheme.colorScheme.surface else StateColors.waiting)
                }
            }
        }
    }
}
