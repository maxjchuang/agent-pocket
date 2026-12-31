package io.github.maxjchuang.agentpocket

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 滚到列表的最末尾（不是最后一项的顶部）。
 * 最后一条回复可能是一整张大表格，比视口还高；scrollToItem(last) 只会把表格顶部放到顶部，
 * 真正的末尾仍在键盘/输入栏后面。给一个足够大的 offset，让 LazyColumn 自己截到最大可滚动距离。
 */
internal suspend fun scrollChatToBottom(listState: LazyListState) {
    val last = listState.layoutInfo.totalItemsCount - 1
    if (last >= 0) listState.scrollToItem(last, 1_000_000)
}

/**
 * 键盘弹出后列表视口会变矮；保持之前滚动位置的话，最后一条消息会被新输入栏/键盘盖住。
 * IME 一出现就滚到列表末尾，让整段会话内容跟着顶上去。
 */
@Composable
internal fun ImeAutoScrollToBottom(listState: LazyListState) {
    val density = LocalDensity.current
    val imeHeight = WindowInsets.ime.getBottom(density)
    // 键盘是逐帧变高的：用高度做 key，动画期间旧协程会被取消，等最终高度稳定后再滚。
    LaunchedEffect(imeHeight) {
        if (imeHeight > 0) {
            delay(180)
            try { scrollChatToBottom(listState) } catch (_: Exception) { }
        }
    }
}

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
    var showChatMenu by remember { mutableStateOf(false) }
    var sendMode by remember { mutableStateOf("queue") }
    val queued = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    var catalog by remember { mutableStateOf<ModelCatalog?>(null) }
    var chosenModel by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenEffort by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    ImeAutoScrollToBottom(listState)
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
                if (queued.isNotEmpty() && s.state != "running" && !sending) {
                    val next = queued.removeAt(0)
                    try {
                        AppServerApi.send(app.server!!, threadId, next, chosenModel, chosenEffort)
                        wantBottom = true
                        snack = "已发送排队消息"
                    } catch (e: Exception) {
                        queued.add(0, next)
                        snack = e.message ?: "排队消息发送失败"
                    }
                }
                if (goBottom) {
                    delay(50)
                    if (entries.isNotEmpty()) scrollChatToBottom(listState)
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
        // Codex 发来 requestUserInput 提问：这时输入的就是答案
        val pendingQ = AppServer.serverRequests.firstOrNull { it.threadId == threadId && it.questions.isNotEmpty() }
        if (pendingQ != null) {
            AppServer.answerQuestion(pendingQ, text)
            draft = ""
            snack = "已回答"
            return
        }
        // 正在跑：引导（turn/steer）或本地排队（当前回合结束后自动发）
        if (status?.state == "running") {
            if (sendMode == "steer") {
                val turnId = status?.turnId
                if (!turnId.isNullOrBlank()) {
                    sending = true
                    scope.launch {
                        try {
                            AppServerApi.steer(app.server!!, threadId, turnId, text)
                            draft = ""
                            snack = "已引导正在跑的回合"
                            wantBottom = true
                        } catch (e: Exception) {
                            snack = "引导失败：${e.message}"
                        } finally {
                            sending = false
                        }
                    }
                    return
                }
            }
            queued.add(text)
            draft = ""
            snack = "已排队 · 当前回合结束后发送"
            return
        }
        sending = true
        scope.launch {
            try {
                val r = AppServerApi.send(app.server!!, threadId, text, chosenModel, chosenEffort)
                draft = ""
                snack = r
                wantBottom = true
                tick++
            } catch (e: Exception) {
                snack = e.message ?: "发送失败"
            } finally {
                sending = false
            }
        }
    }

    fun stopTurn() {
        val turnId = status?.turnId
        if (turnId.isNullOrBlank()) {
            snack = "还没拿到 turnId，稍后再试"
            return
        }
        scope.launch {
            try {
                AppServerApi.interrupt(app.server!!, threadId, turnId)
                snack = "已停止"
                tick++
            } catch (e: Exception) {
                snack = "停止失败：${e.message}"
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
            scrollChatToBottom(listState)
        }
    }

    val options = (status?.questions ?: emptyList()).flatMap { it.options }.distinct()
    val catalogModels = catalog?.models ?: emptyList()
    val curModel = chosenModel ?: status?.model
    val curEffort = chosenEffort ?: status?.reasoningEffort
    val modelName = catalogModels.firstOrNull { it.id == curModel }?.name ?: curModel
    val modelLabel = listOfNotNull(modelName, curEffort?.let { effortLabel(it) }).joinToString(" · ").ifBlank { "选模型" }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHost) },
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
                        status?.title ?: "会话",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight(650),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 230.dp),
                    )
                    status?.let { st ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(StateColors.of(st.state)))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "${app.server?.displayName ?: ""} · ${st.project} · ${stateLabel(st.state)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 240.dp),
                            )
                        }
                    }
                }
                RoundIconButton(onClick = {
                    app.tab = 2
                    app.compTab = "screen"
                    app.threadId = null
                }) {
                    Icon(Icons.Outlined.Computer, contentDescription = "用这个会话操作电脑", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
                }
                RoundIconButton(onClick = { showChatMenu = true }) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "更多", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
                }
            }
        },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().imePadding()
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
            ) {
                if (status?.state == "running") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            listOf("queue" to "排队", "steer" to "引导").forEach { (key, label) ->
                                val on = sendMode == key
                                Box(
                                    Modifier.clip(RoundedCornerShape(8.dp))
                                        .background(if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                                        .clickable { sendMode = key }
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                ) {
                                    Text(label, fontSize = 12.sp, fontWeight = FontWeight(650), color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (sendMode == "steer") "立刻插进正在跑的回合" else "当前回合结束后发送", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (queued.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "已排队 ${queued.size} 条 · " + queued.last().replace("\n", " ").take(28),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "移除",
                            fontSize = 12.sp,
                            fontWeight = FontWeight(650),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { queued.removeAt(0) }.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
                val canSend = draft.isNotBlank() && !sending
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(Modifier.weight(1f).padding(vertical = 5.dp)) {
                        if (draft.isEmpty()) {
                            Text("给 Codex 发消息…", fontSize = 14.5.sp, color = MaterialTheme.colorScheme.outline)
                        }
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
                            .clickable(enabled = canSend) { send() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", tint = MaterialTheme.colorScheme.surface, modifier = Modifier.size(17.dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp, start = 2.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { showPicker = true }.padding(horizontal = 10.dp, vertical = 5.dp),
                    ) { Text(modelLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface) }
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        status?.stats?.let { StatsSummary(it) }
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
            if (hasMore) {
                item(key = "more") {
                    TextButton(onClick = { loadMore() }, enabled = !loadingMore, modifier = Modifier.fillMaxWidth()) {
                        Text(if (loadingMore) "正在加载…" else "加载更早的消息")
                    }
                }
            }
            itemsIndexed(shownEntries, key = { i, e -> e.id ?: "e$i-${e.at}" }) { _, e -> EntryView(app, e) }
            val liveReqs = AppServer.serverRequests.filter { it.threadId == threadId }
            itemsIndexed(liveReqs, key = { i, r -> "req-$i-${r.requestId}" }) { _, req ->
                PendingRequestCard(req, onOption = { draft = it })
            }
            if (status?.state == "running") {
                item(key = "live-running") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = StateColors.running)
                        Spacer(Modifier.width(8.dp))
                        Text("正在思考…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { stopTurn() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("停止", color = MaterialTheme.colorScheme.error, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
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

    if (showChatMenu) {
        ModalBottomSheet(onDismissRequest = { showChatMenu = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text(status?.title ?: "会话", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${app.server?.displayName ?: ""} · ${status?.project ?: ""}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
                Spacer(Modifier.height(8.dp))
                Text("刷新", fontSize = 14.5.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth().clickable { tick++; showChatMenu = false }.padding(vertical = 10.dp))
                Text("置顶 / 重命名 / 归档 在「会话」列表的 ⋯ 里", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                OutlinedButton(onClick = { showChatMenu = false }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(999.dp)) { Text("取消") }
            }
        }
    }
}

@Composable
private fun EntryView(app: AppState, e: TranscriptEntry) {
    when (e.role) {
        "user" -> UserBubble(app, e)
        "work" -> WorkBlock(app, e)
        "action" -> ActionRow(e.label, e.text, e.count)
        else -> AgentBlock(app, e)
    }
}

/** 页脚右侧：上下文占用、累计 token、缓存命中；有上下文百分比时带一条细进度条。 */
@Composable
private fun StatsSummary(st: Stats) {
    val cs = MaterialTheme.colorScheme
    val pct = st.contextPercent
    Column(horizontalAlignment = Alignment.End) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            pct?.let {
                Text("上下文 ${it.toInt()}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                Text("  ", fontSize = 11.sp)
            }
            Text("${formatTokens(st.tokensUsed)} tok", fontSize = 10.5.sp, color = cs.onSurfaceVariant)
            st.cacheHitPercent?.let {
                Text(" · 缓存 ${it.toInt()}%", fontSize = 10.5.sp, color = cs.outline)
            }
        }
        if (pct != null) {
            Box(
                Modifier.padding(top = 3.dp).width(112.dp).height(3.dp).clip(RoundedCornerShape(999.dp))
                    .background(cs.outlineVariant.copy(alpha = 0.65f)),
            ) {
                Box(
                    Modifier.fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f)).height(3.dp)
                        .background(when { pct >= 85 -> StateColors.failed; pct >= 60 -> StateColors.waiting; else -> StateColors.done }),
                )
            }
        }
    }
}

@Composable
private fun UserBubble(app: AppState, e: TranscriptEntry) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (e.text.isNotBlank()) {
                    SelectionContainer {
                        Text(e.text, fontSize = 14.5.sp, lineHeight = 22.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (e.files.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 6.dp)) {
                        e.files.forEach { name ->
                            Text("📎 $name", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (e.images.isNotEmpty()) {
                    UserImages(app, e.images)
                }
            }
        }
    }
}

@Composable
private fun UserImages(app: AppState, images: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
        images.forEach { ref ->
            when {
                ref.startsWith("local:") -> HostLocalImage(app, ref.removePrefix("local:"))
                ref.startsWith("url:") -> Text("🖼 ${ref.removePrefix("url:")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Text("🖼 $ref", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 用户消息里引用的宿主机本地截图：通过 HostGuard.codexImage 读回缩略图。 */
@Composable
private fun HostLocalImage(app: AppState, path: String) {
    val server = app.server
    var bmp by remember(path) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var done by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path, server?.base) {
        try {
            if (server != null) {
                val j = withContext(Dispatchers.IO) { HostGuard.codexImage(server, path) }
                if (j.optBoolean("ok", false)) {
                    val raw = j.optString("base64", "")
                    if (raw.isNotBlank()) {
                        val bytes = Base64.decode(raw, Base64.DEFAULT)
                        bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            done = true
        }
    }
    val bitmap = bmp
    when {
        bitmap != null -> Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "用户发送的图片",
            contentScale = ContentScale.Fit,
            modifier = Modifier.widthIn(max = 300.dp).heightIn(max = 300.dp).clip(RoundedCornerShape(12.dp)),
        )
        done -> Text("🖼 图片加载失败", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Text("🖼 图片加载中…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AgentBlock(app: AppState, e: TranscriptEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (e.text.isNotBlank()) {
            MarkdownView(e.text)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val t = formatMessageTime(e.at)
                if (t.isNotBlank()) {
                    Text(t, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                CopyButton(e.text)
            }
        }
        e.changes?.let { ChangesCard(app, it) }
    }
}

/** 消息时间：当天只显示 HH:mm（跟随系统 12/24 小时制），跨天带月日。 */
private fun formatMessageTime(at: Double): String {
    if (at <= 0.0) return ""
    val ms = (at * 1000.0).toLong()
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ms }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "H:mm" else "M月d日 H:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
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
private fun WorkBlock(app: AppState, e: TranscriptEntry) {
    var open by rememberSaveable(e.at) { mutableStateOf(false) }
    Column(Modifier.padding(bottom = 10.dp)) {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = !open }.padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("›", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.rotate(if (open) 90f else 0f))
            Spacer(Modifier.width(4.dp))
            val label = when {
                e.durationMs != null && e.durationMs > 0 -> "用时 ${formatDuration(e.durationMs)}"
                e.entries.isNotEmpty() -> "${e.entries.size} 步过程"
                else -> "过程"
            }
            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) {
            val lineColor = MaterialTheme.colorScheme.outlineVariant
            Column(
                Modifier
                    .padding(start = 9.dp, top = 5.dp, bottom = 4.dp)
                    .drawBehind {
                        drawLine(lineColor, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 1.5.dp.toPx())
                    }
                    .padding(start = 13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                e.entries.forEach { w ->
                    WorkEntryView(w)
                }
            }
        }
        e.changes?.let { ChangesCard(app, it) }
    }
}

private fun workStatusLabel(status: String): String = when (status) {
    "completed" -> "完成"
    "failed" -> "失败"
    "inProgress" -> "运行中"
    else -> ""
}

/** 过程里的单条工具/思考：工具行可展开看命令、输出、退出码；思考/计划按 Markdown 显示。 */
@Composable
private fun WorkEntryView(w: WorkEntry) {
    val cs = MaterialTheme.colorScheme
    if (w.role == "text") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (w.label.isNotBlank()) Text(w.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
            if (w.text.isNotBlank()) MarkdownView(w.text, compact = true)
        }
        return
    }
    val hasDetail = w.output.isNotBlank() || w.exitCode != null
    var open by rememberSaveable(w.at, w.label, w.text) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .clickable(enabled = hasDetail) { open = !open }.padding(vertical = 3.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(if (hasDetail) (if (open) "▾" else "▸") else "•", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 1.dp))
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(w.label.ifBlank { "工具" }, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                    val st = workStatusLabel(w.status)
                    if (st.isNotBlank()) Text(" · $st", fontSize = 11.sp, color = if (w.status == "failed") StateColors.failed else cs.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    w.durationMs?.let { Text(formatDuration(it), fontSize = 10.5.sp, color = cs.onSurfaceVariant) }
                }
                if (w.text.isNotBlank()) {
                    Text(
                        w.text,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace,
                        color = cs.onSurfaceVariant,
                        maxLines = if (open) 4 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (!open && w.exitCode != null) {
                    Text("退出码 ${w.exitCode}", fontSize = 10.5.sp, color = if (w.exitCode == 0) cs.onSurfaceVariant else StateColors.failed, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        if (open) {
            Column(Modifier.padding(start = 19.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (w.text.isNotBlank()) CodeBlock(w.text, lang = "命令", compact = true)
                if (w.output.isNotBlank()) CodeBlock(w.output, lang = "输出", compact = true)
                if (w.exitCode != null) {
                    Text("退出码 ${w.exitCode}", fontSize = 10.5.sp, color = if (w.exitCode == 0) cs.onSurfaceVariant else StateColors.failed)
                }
            }
        }
    }
}

@Composable
private fun ChangesCard(app: AppState, c: Changes) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 12.dp).clip(RoundedCornerShape(16.dp)).clickable { app.diff = c },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) { Text("±", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("改了 ${c.files.size} 个文件", fontSize = 14.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(5.dp))
                    Text("+${c.added}", fontSize = 13.sp, fontWeight = FontWeight(650), color = StateColors.done)
                    Spacer(Modifier.width(4.dp))
                    Text("−${c.deleted}", fontSize = 13.sp, fontWeight = FontWeight(650), color = StateColors.failed)
                }
                Text(
                    c.files.take(2).joinToString(" · ") { it.path.substringAfterLast('/') } + (if (c.files.size > 2) " · +${c.files.size - 2} 个" else ""),
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = "查看改动", tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp))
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


/** App Server 发来的待处理请求：提问（requestUserInput）或审批（v2.9 三档审批）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingRequestCard(req: ServerRequestItem, onOption: (String) -> Unit) {
    val amber = StateColors.waiting
    val q = req.questions.firstOrNull()
    val isCommand = req.method == "item/commandExecution/requestApproval"
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(StateColors.waitingBg)
            .border(1.dp, StateColors.waitingLine, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 13.dp),
    ) {
        if (q != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(amber))
                Spacer(Modifier.width(6.dp))
                Text("等你回答 · 问题 1", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = amber)
            }
            val qtext = q.question.ifBlank { q.header }
            if (qtext.isNotBlank()) {
                Text(qtext, fontSize = 15.sp, fontWeight = FontWeight(650), lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
            }
            q.options.forEachIndexed { i, opt ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (i == q.options.lastIndex) 0.dp else 6.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color.Transparent)
                        .border(1.dp, StateColors.waitingLine, RoundedCornerShape(11.dp))
                        .clickable { onOption(opt) }
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(19.dp).clip(RoundedCornerShape(6.dp)).background(amber),
                        contentAlignment = Alignment.Center,
                    ) { Text(('A' + i).toString(), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = StateColors.waitingBg) }
                    Spacer(Modifier.width(9.dp))
                    Text(opt, fontSize = 13.5.sp, fontWeight = FontWeight(550), color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                "点选项会填进输入框，再按发送来回答",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(amber))
                Spacer(Modifier.width(6.dp))
                Text("等你批准 · " + (if (isCommand) "命令执行" else "文件改动"), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = amber)
            }
            Text(
                if (isCommand) "允许 Codex 运行这条命令？" else "允许 Codex 修改这些文件？",
                fontSize = 15.sp,
                fontWeight = FontWeight(650),
                lineHeight = 21.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
            )
            if (req.command.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
                ) {
                    Text(
                        req.command,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            if (req.reason.isNotBlank()) {
                Text(req.reason, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Button(
                    onClick = { AppServer.answerApproval(req, "accept") },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("允许一次", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                OutlinedButton(
                    onClick = { AppServer.answerApproval(req, "acceptForSession") },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("本会话允许", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                if (isCommand && req.amendment.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            val arr = JSONArray()
                            req.amendment.forEach { arr.put(it) }
                            val decision = JSONObject().put("acceptWithExecpolicyAmendment", JSONObject().put("execpolicy_amendment", arr))
                            AppServer.respond(req, JSONObject().put("decision", decision))
                        },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(32.dp),
                    ) { Text("始终允许", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
                OutlinedButton(
                    onClick = { AppServer.answerApproval(req, "decline") },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text("拒绝", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error) }
            }
            Text("本会话 = 这个对话里不再问同类", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
