package io.github.maxjchuang.agentpocket

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 连接一台电脑：扫码（电脑端打印的二维码）或粘贴带 token 的链接。
 * onCancel != null 时是「从我的页面添加」，取消返回上一页。
 */
@Composable
fun ConnectScreen(app: AppState, onCancel: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    // 从「我的」点进来的添加页：系统返回键回到我的，而不是退出 App。
    androidx.activity.compose.BackHandler(enabled = onCancel != null) { onCancel?.invoke() }

    fun connect(raw: String) {
        if (busy) return
        error = null
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            error = "请先扫码，或粘贴带登录口令的地址"
            return
        }
        var s = parseServerUrl(trimmed)
        if (s == null) {
            val base = normalizeBase(trimmed)
            val existing = app.store.servers().firstOrNull { it.base == base }
            if (existing != null) {
                s = existing
            } else {
                error = "地址里没有登录口令（?token=…）——请扫电脑上打印的二维码"
                return
            }
        }
        val target = s!!
        busy = true
        scope.launch {
            try {
                AppServerApi.ping(target)
                app.connect(target)
            } catch (e: Exception) {
                error = if (e.message?.contains("401") == true) "口令不对或已失效：请重新扫电脑上的二维码" else "连不上：${e.message}"
            } finally {
                busy = false
            }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringExtra(ScanActivity.EXTRA_RESULT)
            if (!text.isNullOrBlank()) {
                url = text.trim()
                connect(text)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onCancel != null) {
            TextButton(onClick = onCancel) { Text("‹ 返回") }
        }
        Text("连接电脑", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "电脑上跑着 Codex 的 app-server（ws://…:3199），会打印一个带登录口令的二维码。\n用下面的「扫码连接」扫它即可。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = { scanLauncher.launch(Intent(context, ScanActivity::class.java)) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("扫码连接", style = MaterialTheme.typography.titleMedium)
        }
        Text("或粘贴地址（带 ?token=…）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("ws://192.168.1.10:3199/?token=…") },
            shape = RoundedCornerShape(14.dp),
            maxLines = 4,
        )
        OutlinedButton(
            onClick = { connect(url) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) { Text("连接这个地址") }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在连接…", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (error != null) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Text(error!!, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            }
        }
        if (onCancel == null) {
            Text(
                "已在 App 里保存过的电脑，下次打开直接连上，不用再扫码。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
