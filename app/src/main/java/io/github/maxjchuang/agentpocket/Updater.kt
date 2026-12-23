package io.github.maxjchuang.agentpocket

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** GitHub 上最新 release 的信息。 */
data class UpdateInfo(
    val version: String,      // "2.4"
    val tag: String,          // "v2.4"
    val notes: String,        // release body
    val apkUrl: String,
    val apkName: String,
    val size: Long,
)

/**
 * 从 GitHub Releases 取最新版本 → 下载 APK → 拉起系统安装器。
 * 仓库：https://github.com/maxjchuang/agent-pocket
 */
object Updater {
    private const val RELEASES_URL = "https://api.github.com/repos/maxjchuang/agent-pocket/releases/latest"
    private const val UA = "agent-pocket-android"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    fun currentVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"
    } catch (_: Exception) {
        "0"
    }

    /** "v2.4" / "2.4" / "2.4.1" → 数字数组 */
    private fun parts(v: String): List<Int> =
        v.trim().trimStart('v', 'V').split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: 0 }

    fun isNewer(latest: String, current: String): Boolean {
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 拉 https://api.github.com/repos/maxjchuang/agent-pocket/releases/latest */
    suspend fun latestRelease(): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(RELEASES_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", UA)
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("GitHub Releases HTTP ${resp.code}")
            val j = JSONObject(resp.body?.string() ?: "{}")
            val tag = j.optString("tag_name", "")
            if (tag.isBlank()) return@withContext null
            val notes = j.optString("body", "")
            val assets = j.optJSONArray("assets") ?: JSONArray()
            var url = ""
            var name = ""
            var size = 0L
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val n = a.optString("name", "")
                if (n.endsWith(".apk", ignoreCase = true)) {
                    url = a.optString("browser_download_url", "")
                    name = n
                    size = a.optLong("size", 0)
                    if (n.contains("agent-pocket")) break
                }
            }
            if (url.isEmpty()) return@withContext null
            UpdateInfo(version = tag.trimStart('v', 'V'), tag = tag, notes = notes, apkUrl = url, apkName = name, size = size)
        }
    }

    /** 下载到 filesDir/updates/，边下边报进度（0f..1f）。 */
    suspend fun download(info: UpdateInfo, context: Context, onProgress: (Float) -> Unit = {}): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, "updates").apply { mkdirs() }
            val out = File(dir, info.apkName.ifBlank { "agent-pocket.apk" })
            val req = Request.Builder().url(info.apkUrl).header("User-Agent", UA).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ApiException("下载失败：HTTP ${resp.code}")
                val body = resp.body ?: throw ApiException("下载失败：空响应")
                val total = body.contentLength().takeIf { it > 0 } ?: info.size
                body.byteStream().use { inp ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var n = inp.read(buf)
                        while (n > 0) {
                            o.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                            n = inp.read(buf)
                        }
                    }
                }
            }
            out
        }

    /**
     * 拉起系统安装器（FileProvider 给 content:// URI + 读权限）。
     * 返回 false = 还没给「安装未知应用」权限（已经打开对应设置页，让用户开了再点一次）。
     */
    fun install(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
            return false
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
        return true
    }
}
