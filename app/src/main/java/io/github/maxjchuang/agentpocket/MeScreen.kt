package io.github.maxjchuang.agentpocket

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/* v2.9 我的：严格按 prototype renderMe() 的段落顺序与卡片规格重排。 */

@Composable
fun MeScreen(app: AppState) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Server?>(null) }
    if (adding) {
        ConnectScreen(app, onCancel = { adding = false })
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val servers = app.store.servers()
    val current = app.server
    var sunshineOnline by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(current?.base) {
        val host = current?.host ?: return@LaunchedEffect
        sunshineOnline = withContext(Dispatchers.IO) {
            try {
                Socket().use { it.connect(InetSocketAddress(host, 47990), 700); true }
            } catch (_: Exception) { false }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // 我的：原型是纯居中标题（左右各一个 w40 占位，没有 ≡）
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(40.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("我的", fontSize = 17.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(40.dp))
        }

        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 26.dp)) {
            /* ---------------- 外观 ---------------- */
            Text(
                "外观", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 0.4.sp, modifier = Modifier.padding(start = 2.dp, top = 2.dp).padding(bottom = 8.dp),
            )
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (key, label) ->
                    val on = app.themeMode == key
                    Box(
                        Modifier.clip(RoundedCornerShape(9.dp))
                            .background(if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                            .clickable { app.setTheme(key) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            label, fontSize = 13.sp, fontWeight = FontWeight(650),
                            color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            /* ---------------- 电脑与连接 ---------------- */
            MeSection("电脑与连接")
            if (current != null) {
                val online = app.hostOnline[current.base] == true && app.error == null && !app.paused
                MeCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (online) StateColors.online else MaterialTheme.colorScheme.outline))
                        Spacer(Modifier.width(7.dp))
                        Text(current.displayName, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        MePill(if (online) "已连接" else "未连接", green = online)
                    }
                    Text(current.base, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when {
                            online -> "Codex app-server · 刚刚同步"
                            app.paused -> "已断开 · 点「重新连接」恢复"
                            app.error != null -> "连接失败：${app.error}"
                            else -> "未连接"
                        },
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MeGhostButton("断开") { app.disconnect() }
                        MeGhostButton("改名") { renaming = current }
                        MeSolidButton("重新连接") {
                            app.reconnect()
                            scope.launch { app.refreshState() }
                        }
                    }
                }
            }

            /* 主机列表：纯状态，不能切（切换在抽屉） */
            servers.forEach { s ->
                val on = app.hostOnline[s.base] == true
                val count = app.hostStates[s.base]?.sessions?.size ?: 0
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) StateColors.online else MaterialTheme.colorScheme.outline))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.displayName, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${if (on) "在线" else "离线"} · $count 个会话", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("改名", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { renaming = s }.padding(horizontal = 8.dp, vertical = 6.dp))
                    MePill(if (on) "在线" else "离线", green = on)
                }
            }

            Row(
                Modifier.fillMaxWidth().clickable { adding = true }.padding(horizontal = 2.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("＋ 配对新电脑", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Text("›", fontSize = 15.sp, color = MaterialTheme.colorScheme.outline)
            }
            Text(
                "Agent Pocket 会自动连接当前可用的电脑；每台电脑只保留一个最新 IP，不需要手动记地址。",
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
            )

            /* ---------------- 串流与看门狗 ---------------- */
            MeSection("串流与看门狗")
            MeCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Moonlight / Sunshine", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    MePill(
                        when (sunshineOnline) { true -> "Sunshine 在线"; false -> "Sunshine 离线"; null -> "检测中…" },
                        green = sunshineOnline == true,
                        gray = sunshineOnline != true,
                    )
                }
                Text(
                    "${current?.host ?: "—"}:47990 · 在「电脑 → 屏幕」tab 里使用",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            MeWatchdogCard(app)

            /* ---------------- 串流隐私 ---------------- */
            MeSection("串流隐私")
            LockImageCard(app)

            /* ---------------- 偏好 ---------------- */
            MeSection("偏好")
            MeCard(paddingH = 14.dp, paddingV = 0.dp) {
                MeSetRow("通知", "等你 / 完成时提醒")
                MeSetRow("审批默认", "跟随 app-server 策略")
                MeSetRow("模型", "在对话输入框选择", last = true)
            }

            /* ---------------- 关于 ---------------- */
            MeSection("关于")
            MeCard {
                MeCRow("Agent Pocket", Updater.currentVersion(context))
                Box(Modifier.fillMaxWidth().clickable { scope.launch { app.checkUpdate(manual = true) } }.padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("检查更新", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        Text(
                            when {
                                app.updateChecking -> "正在检查…"
                                app.update != null -> app.update!!.tag
                                app.updateMessage != null -> app.updateMessage!!
                                else -> "点击检查 ›"
                            },
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                app.updateError?.let {
                    Text("检查更新失败：$it", fontSize = 12.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
                }
                if (app.update != null) {
                    Text("发现新版本 ${app.update!!.tag} · 点一下打开更新对话框", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { app.updateDialog = true }.padding(bottom = 8.dp))
                }
                Text(
                    "原生 Android 版 · 数据直连电脑上的 codex app-server（WebSocket）",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
        }
        renaming?.let { target ->
            var text by remember(target.base) { mutableStateOf(target.displayName) }
            AlertDialog(
                onDismissRequest = { renaming = null },
                title = { Text("给这台电脑起名") },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        label = { Text("名字（例如 Mac / Devbox）") },
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        val n = text.trim()
                        if (n.isNotEmpty()) {
                            app.renameMachine(target.base, n)
                            renaming = null
                        }
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
            )
        }
    }
}

/* ---------- 小部件：严格按原型的 .sec / .card / .pill / .setrow / .c-row ---------- */

@Composable
private fun MeSection(title: String) {
    Text(
        title,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun MeCard(paddingH: androidx.compose.ui.unit.Dp = 14.dp, paddingV: androidx.compose.ui.unit.Dp = 13.dp, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = paddingH, vertical = paddingV),
    ) { content() }
}

@Composable
private fun MePill(text: String, green: Boolean = true, gray: Boolean = false) {
    val bg = if (green) StateColors.greenBg else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (green) StateColors.done else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.clip(RoundedCornerShape(999.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
    }
}

@Composable
private fun MeGhostButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp),
    ) { Text(text, fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun MeSolidButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.onSurface)
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp),
    ) { Text(text, fontSize = 13.sp, fontWeight = FontWeight(650), color = MaterialTheme.colorScheme.surface) }
}

@Composable
private fun MeSetRow(title: String, value: String, last: Boolean = false) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(value, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    }
}

@Composable
private fun MeCRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(value, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** devbox 地址看门狗（保持原功能；外壳按 .card + .c-head / .c-sub 规格）。 */
@Composable
private fun MeWatchdogCard(app: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lookup by remember { mutableStateOf<WatchdogRecord?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editUrl by remember { mutableStateOf(false) }
    var editIp by remember { mutableStateOf(false) }

    LaunchedEffect(app.server?.base) {
        lookup = null
        message = null
    }

    MeCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("看门狗", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            MePill(
                when { lookup != null -> "正常"; else -> "devbox" },
                green = lookup != null,
                gray = lookup == null,
            )
        }
        Text(
            listOfNotNull(app.watchdogUrl, lookup?.let { "${it.ip} · ${formatAge(it.ageSec)}上报" }).joinToString(" · "),
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            MeGhostButton("查询 Mac 地址") {
                if (busy) return@MeGhostButton
                busy = true
                message = null
                scope.launch {
                    try {
                        val rec = app.bestWatchdogRecord()
                        if (rec == null) throw IllegalStateException("没有可用的看门狗记录")
                        lookup = rec
                        val changed = app.applyWatchdog(rec)
                        message = if (changed) "已按看门狗切到 ${rec.ip}" else "Mac 现在在 ${rec.ip}（已是当前地址）"
                    } catch (e: Exception) {
                        message = "查询失败：${e.message}"
                    } finally {
                        busy = false
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            MeGhostButton("更新 IP…") { editIp = true }
            Spacer(Modifier.width(2.dp))
            Text("改地址", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { editUrl = true }.padding(horizontal = 8.dp, vertical = 6.dp))
        }
        lookup?.let { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.ip} · ${if (r.source == "phone") "手机改的" else "Mac 报的"}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Mac IP", r.ip))
                    Toast.makeText(context, "已复制 ${r.ip}", Toast.LENGTH_SHORT).show()
                }) { Text("复制 IP", fontSize = 12.sp) }
            }
        }
        message?.let { Text(it, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    if (editUrl) {
        var text by remember { mutableStateOf(app.watchdogUrl) }
        AlertDialog(
            onDismissRequest = { editUrl = false },
            title = { Text("看门狗地址") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("例如 http://10.37.79.129:3090") }) },
            confirmButton = { TextButton(onClick = { app.updateWatchdogUrl(text); editUrl = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { editUrl = false }) { Text("取消") } },
        )
    }

    if (editIp) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editIp = false },
            title = { Text("更新 Mac 的 IP") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Mac 现在的内网 IP") }) },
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

/** 我的 → 串流隐私：自定义宿主机锁屏遮罩的图片（从手机相册选，上传到宿主机）。 */
@Composable
private fun LockImageCard(app: AppState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var pwSet by remember { mutableStateOf(app.store.hostPassword().isNotBlank()) }
    var showPw by remember { mutableStateOf(false) }
    var pwText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { app.server?.let { runCatching { HostGuard.sync(it) } } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            val s = app.server ?: app.store.servers().firstOrNull()
            if (s == null) { app.showToast("还没有连接电脑"); return@rememberLauncherForActivityResult }
            busy = true; err = null
            scope.launch {
                try {
                    val jpeg = withContext(Dispatchers.IO) { compressLockImage(context, uri) }
                    HostGuard.uploadImage(s, jpeg)
                    app.showToast("锁屏图片已更新")
                } catch (e: Exception) { app.showToast("设置锁屏图片失败：${e.message}") }
                finally { busy = false }
            }
        }
    }
    MeCard {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !busy) { picker.launch("image/*") }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("锁屏图片", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(
                if (busy) "正在上传…" else if (HostGuard.customImage) "已自定义 · 点击更换 ›" else "系统默认 · 点击选择 ›",
                fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth().clickable { pwText = ""; showPw = true }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("宿主机锁屏密码", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(
                if (pwSet) "已设置 · 点击修改 ›" else "未设置 · 点击填写 ›",
                fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (HostGuard.customImage) {
            Text(
                "恢复默认", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(enabled = !busy) {
                    scope.launch { busy = true; try { val s = app.server; if (s != null) HostGuard.clearImage(s) } finally { busy = false } }
                }.padding(vertical = 4.dp),
            )
        }
        Text(
            "进入串流后宿主机的主屏会显示这张图片（类似锁屏），手机上的串流不受影响。默认是深色时钟画面。",
            fontSize = 11.5.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            "宿主机本地解锁：在宿主机上按 ⌃⌥⌘U，按系统提示用触控 ID 或密码验证。本地解锁优先，之后断开串流不会再自动锁回。",
            fontSize = 11.5.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (showPw) {
        AlertDialog(
            onDismissRequest = { showPw = false },
            title = { Text("宿主机锁屏密码", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = pwText, onValueChange = { pwText = it },
                        placeholder = { Text("macOS 登录密码", fontSize = 13.sp) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("真正锁屏时，手机指纹通过后 App 会在登录窗口自动输入这个密码。仅保存在本机 App 私有存储。", fontSize = 11.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 6.dp))
                }
            },
            confirmButton = { TextButton(onClick = { app.store.setHostPassword(pwText); pwSet = pwText.isNotBlank(); pwText = ""; showPw = false; app.showToast(if (pwSet) "已保存宿主机锁屏密码" else "已清除宿主机锁屏密码") }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showPw = false }) { Text("取消") } },
        )
    }
}

private fun compressLockImage(context: Context, uri: Uri): ByteArray {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("读不到图片")
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw Exception("不是有效的图片")
    val maxW = 1600; val maxH = 1000
    val scale = minOf(1f, maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
    val w = maxOf(1, (bmp.width * scale).toInt()); val h = maxOf(1, (bmp.height * scale).toInt())
    val resized = if (scale < 1f) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
    val out = ByteArrayOutputStream()
    resized.compress(Bitmap.CompressFormat.JPEG, 82, out)
    return out.toByteArray()
}
