package io.github.maxjchuang.agentpocket

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(app: AppState, threadId: String) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<StatusData?>(null) }
    var entries by remember { mutableStateOf<List<TranscriptEntry>>(emptyList()) }
    var hasMore by remember { mutableStateOf(false) }
    var before by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var snack by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    var showPicker by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<ModelCatalog?>(null) }
    var chosenModel by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenEffort by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val snackbarHost = remember { SnackbarHostState() }

    BackHandler { app.threadId = null }

    LaunchedEffect(Unit) {
        val d = app.pendingDraft
        if (d != null) {
            draft = d
            app.pendingDraft = null
        }
    }

    // 模型目录在打开聊天时就拉一次，chip 上显示模型的名字而不是 id。
    LaunchedEffect(threadId) {
        if (catalog == null) {
            try { catalog = AppServerApi.models(app.server!!) } catch (_: Exception) { }
        }
    }

    var firstLoadDone by remember(threadId) { mutableStateOf(false) }
    var wantBottom by remember(threadId) { mutableStateOf(false) }
    val eventTick = AppServer.eventTick.intValue
    LaunchedEffect(threadId, tick, eventTick) {
        while (isActive) {
            try {
                val first = !firstLoadDone
                // 自己刚发了消息 → 一定滚到底；否则只有本来就在底部才跟着滚（不打断翻看旧消息）
                val goBottom = first || wantBottom || !listState.canScrollForward
                val s = AppServerApi.status(app.server!!, threadId)
                status = s
                entries = s.transcript
                hasMore = s.transcriptHasMore
                before = s.transcriptBefore
                error = null
                if (goBottom) {
                    delay(50)
                    if (entries.isNotEmpty()) listState.scrollToItem(entries.size - 1 + if (hasMore) 1 else 0)
                    wantBottom = false
                }
                firstLoadDone = true
            } catch (e: Exception) {
                error = e.message ?: "读取失败"
            }
            delay(2500)
        }
    }

    LaunchedEffect(snack) {
        val m = snack
        if (m != null) {
            snackbarHost.showSnackbar(m)
            snack = null
        }
    }

    fun loadMore() {
        if (loadingMore || !hasMore) return
        loadingMore = true
        scope.launch {
            try {
                val m = AppServerApi.more(app.server!!, threadId, before)
                entries = m.entries + entries
                hasMore = m.hasMore
                before = m.before
                delay(40)
                if (m.entries.isNotEmpty()) listState.scrollToItem(m.entries.size + if (hasMore) 1 else 0)
            } catch (e: Exception) {
                snack = e.message ?: "加载失败"
            }
            loadingMore = false
        }
    }

    fun send() {
        val text = draft.trim()
        if (text.isEmpty() || sending) return
        wantBottom = true
        // Codex 正发来一个 requestUserInput 提问：这时输入的就是答案，不走 turn/start
        val pendingQ = AppServer.serverRequests.firstOrNull { it.threadId == threadId && it.questions.isNotEmpty() }
        if (pendingQ != null) {
            AppServer.answerQuestion(pendingQ, text)
            draft = ""
            snack = "已回答"
            return
        }
        sending = true
        scope.launch {
            try {
                val r = AppServerApi.send(app.server!!, threadId, text, chosenModel, chosenEffort)
                draft = ""
                snack = r
                wantBottom = true      // API 回来时轮询可能已把 wantBottom 消费掉；这里再置一次
                tick++
            } catch (e: Exception) {
                snack = e.message ?: "发送失败"
            } finally {
                sending = false
            }
        }
    }

    // 正在流式输出的回复（delta 累加）；已经出现在 entries 里的就不重复显示
    val streamingText = AppServer.streaming.entries
        .filter { it.key.startsWith("$threadId|") }
        .maxByOrNull { it.value.length }?.value?.takeIf { it.isNotBlank() } ?: ""
    val shownEntries: List<TranscriptEntry> = if (streamingText.isBlank()) entries else {
        val base = entries.filterNot { e ->
            e.role == "agent" && e.text.isNotBlank() && streamingText.startsWith(e.text)
        }
        if (base.any { it.role == "agent" && it.text == streamingText }) base
        else base + TranscriptEntry(role = "agent", text = streamingText, id = "stream-live")
    }
    val streamLastIndex = shownEntries.size - 1 + if (hasMore) 1 else 0
    LaunchedEffect(streamingText.length) {
        // 正在流式输出：始终跟到最新文字（用户手动上翻时下一段再跟回来）
        if (streamingText.isNotBlank() && shownEntries.isNotEmpty()) {
            listState.scrollToItem(streamLastIndex)
        }
    }

    val options = (status?.questions ?: emptyList()).flatMap { it.options }.distinct()
    val catalogModels = catalog?.models ?: emptyList()
    val curModel = chosenModel ?: status?.model
    val curEffort = chosenEffort ?: status?.reasoningEffort
    val modelName = catalogModels.firstOrNull { it.id == curModel }?.name ?: curModel
    val modelLabel = listOfNotNull(modelName, curEffort?.let { effortLabel(it) }).joinToString(" / ").ifBlank { "选模型" }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Text(status?.title ?: "会话", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        status?.let {
                            Text(it.project, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { app.threadId = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    status?.let { StateChip(it.state) }
                    IconButton(onClick = { tick++ }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AssistChip(onClick = { showPicker = true }, label = { Text(modelLabel) })
                        if (status?.state == "running") {
                            Spacer(Modifier.width(8.dp))
                            Text("正在跑 · 发送会追加一轮", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    AppServer.serverRequests.filter { it.threadId == threadId }.forEach { req ->
                        PendingRequestCard(req)
                    }
                    if (options.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            options.forEach { opt ->
                                SuggestionChip(
                                    onClick = { draft = opt },
                                    label = { Text(opt, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp)) },
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("给这个 Codex 会话发消息…") },
                            maxLines = 5,
                            shape = RoundedCornerShape(20.dp),
                        )
                        IconButton(onClick = { send() }, enabled = draft.isNotBlank() && !sending) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", tint = if (draft.isNotBlank() && !sending) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                        }
                    }
                    status?.stats?.let { st ->
                        val parts = ArrayList<String>()
                        if (st.turns > 0) parts.add("${st.turns} 轮")
                        if (st.steps > 0) parts.add("${st.steps} 步")
                        parts.add("${formatTokens(st.tokensUsed)} tok")
                        st.contextPercent?.let { parts.add("上下文 ${it.toInt()}%") }
                        st.cacheHitPercent?.let { parts.add("缓存命中 ${it.toInt()}%") }
                        Text(
                            parts.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize().padding(inner).padding(horizontal = 14.dp),
            state = listState,
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (hasMore) {
                item(key = "more") {
                    TextButton(onClick = { loadMore() }, enabled = !loadingMore, modifier = Modifier.fillMaxWidth()) {
                        Text(if (loadingMore) "正在加载…" else "加载更早的消息")
                    }
                }
            }
            itemsIndexed(shownEntries, key = { i, e -> e.id ?: "e$i-${e.at}" }) { _, e -> EntryView(e) }
            if (error != null) {
                item { ErrorBanner("读取失败：${error}") }
            }
            if (shownEntries.isEmpty() && status != null) {
                item { EmptyHint("这个会话还没有对话内容。") }
            }
            if (status == null && error == null) {
                item { EmptyHint("正在读取对话…") }
            }
        }
    }

    if (showPicker) {
        LaunchedEffect(Unit) {
            if (catalog == null) {
                try { catalog = AppServerApi.models(app.server!!) } catch (_: Exception) { }
            }
        }
        ModelPickerSheet(
            catalog = catalog,
            currentModel = curModel,
            currentEffort = curEffort,
            onDismiss = { showPicker = false },
            onPick = { m, e ->
                chosenModel = m
                chosenEffort = e
                showPicker = false
            },
        )
    }
}

@Composable
private fun EntryView(e: TranscriptEntry) {
    when (e.role) {
        "user" -> UserBubble(e)
        "work" -> WorkBlock(e)
        "action" -> ActionRow(e.label, e.text, e.count)
        else -> AgentBlock(e)
    }
}

@Composable
private fun UserBubble(e: TranscriptEntry) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (e.text.isNotBlank()) {
                    SelectionContainer {
                        Text(e.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                if (e.images.isNotEmpty()) {
                    Text("🖼 ${e.images.size} 张图片", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
    }
}

@Composable
private fun AgentBlock(e: TranscriptEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (e.text.isNotBlank()) {
            MarkdownView(e.text)
        }
        e.changes?.let { ChangesCard(it) }
    }
}

@Composable
private fun ActionRow(label: String, text: String, count: Int = 1) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(
            text.ifBlank { "…" },
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count > 1) Text(" ×$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WorkBlock(e: TranscriptEntry) {
    var open by rememberSaveable(e.at) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = when {
                e.durationMs != null && e.durationMs > 0 -> "用时 ${formatDuration(e.durationMs)}"
                e.entries.isNotEmpty() -> "${e.entries.size} 步过程"
                else -> "过程"
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(
                if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (open) "收起过程" else "展开过程",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (open) {
            Column(Modifier.padding(start = 8.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                e.entries.forEach { w ->
                    when (w.role) {
                        "action" -> ActionRow(w.label, w.text, w.count)
                        else -> if (w.text.isNotBlank()) MarkdownView(w.text, compact = true)
                    }
                    w.changes?.let { ChangesCard(it) }
                }
            }
        }
        e.changes?.let { ChangesCard(it) }
    }
}

@Composable
private fun ChangesCard(c: Changes) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(
                "改了 ${c.files.size} 个文件  +${c.added} −${c.deleted}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            c.files.take(6).forEach { f ->
                Row(Modifier.padding(top = 4.dp)) {
                    Text(
                        f.path.substringAfterLast('/').ifBlank { f.path },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text("+${f.added} −${f.deleted}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelPickerSheet(
    catalog: ModelCatalog?,
    currentModel: String?,
    currentEffort: String?,
    onDismiss: () -> Unit,
    onPick: (String?, String?) -> Unit,
) {
    var pickModel by remember { mutableStateOf<ModelInfo?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            val picked = pickModel
            if (picked == null) {
                Text("选择模型", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (catalog == null) {
                    Text("正在读取模型目录…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 4.dp)) {
                    itemsIndexed(catalog?.models ?: emptyList(), key = { _, m -> m.id }) { _, m ->
                        Row(
                            Modifier.fillMaxWidth().clickable { pickModel = m }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (m.id == currentModel) FontWeight.Bold else FontWeight.Normal)
                                if (m.description.isNotBlank()) {
                                    Text(m.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (m.id == currentModel) Icon(Icons.Filled.Check, contentDescription = "当前")
                        }
                    }
                }
                TextButton(onClick = { onPick(null, null) }) { Text("沿用会话默认（不指定）") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { pickModel = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                    Text(picked.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                if (picked.description.isNotBlank()) {
                    Text(picked.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                }
                Text("推理强度", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                    picked.efforts.forEach { e ->
                        FilterChip(selected = e == currentEffort, onClick = { onPick(picked.id, e) }, label = { Text(effortLabel(e)) })
                    }
                }
                if (picked.efforts.isEmpty()) {
                    TextButton(onClick = { onPick(picked.id, null) }) { Text("使用默认强度") }
                }
            }
        }
    }
}


/** App Server 发来的待处理请求：提问（requestUserInput）或审批。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingRequestCard(req: ServerRequestItem) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (req.questions.isNotEmpty()) {
                val q = req.questions.first()
                Text(
                    q.header.ifBlank { "Codex 在等你回答" },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                if (q.question.isNotBlank()) {
                    Text(q.question, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                if (q.options.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        q.options.forEach { opt ->
                            Button(onClick = { AppServer.answerQuestion(req, opt) }) { Text(opt) }
                        }
                    }
                }
                Text(
                    "也可以在下面输入回答",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            } else {
                Text(
                    if (req.method == "item/commandExecution/requestApproval") "Codex 想执行这条命令" else "Codex 想改文件",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                if (req.command.isNotBlank()) {
                    Text(req.command, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                if (req.reason.isNotBlank()) {
                    Text(req.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { AppServer.answerApproval(req, "accept") }) { Text("允许") }
                    OutlinedButton(onClick = { AppServer.answerApproval(req, "decline") }) { Text("拒绝") }
                }
            }
        }
    }
}
