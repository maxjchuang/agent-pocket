package io.github.maxjchuang.agentpocket

import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 宿主机侧「串流保护」：进入串流时降低主屏分辨率、其它屏镜像主屏、覆盖锁屏遮罩；
 * 退出串流时 restore；锁屏可通过手机指纹解锁（unlock）。
 * 具体动作由宿主机 ~/.agent-pocket/stream_guard.py + stream-guard-overlay 完成。
 */
object HostGuard {
    var applied by mutableStateOf(false); private set
    var locked by mutableStateOf(false); private set
    var customImage by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var hostLocked by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)

    private const val PATH_SETUP = "for d in \"\$HOME/Library/pnpm\" \"\$HOME/.local/share/pnpm\" \"\$HOME/.local/bin\" /opt/homebrew/bin /usr/local/bin /usr/local/share/nvm/current/bin \$HOME/.nvm/versions/node/*/bin; do [ -d \"\$d\" ] && PATH=\"\$d:\$PATH\"; done; export PATH;"
    private const val GUARD = "python3 \"\$HOME/.agent-pocket/stream_guard.py\""

    private fun lastJson(out: String): JSONObject? {
        return out.lines().map { it.trim() }.lastOrNull { it.startsWith("{") }?.let {
            try { JSONObject(it) } catch (_: Exception) { null }
        }
    }

    private suspend fun sh(server: Server, args: String, timeoutMs: Long = 40_000): String {
        val pid = "guard-" + UUID.randomUUID().toString().take(8)
        try {
            withTimeout(timeoutMs + 5_000) {
                AppServer.startPipe(server, pid, listOf("/bin/bash", "-lc", PATH_SETUP + " " + GUARD + " " + args))
            }
            return AppServer.execOutput[pid] ?: ""
        } finally {
            AppServer.execOutput.remove(pid)
        }
    }

    /** 进入串流前：降低主屏分辨率到接近 (w,h)、镜像其它屏、加锁屏遮罩。 */
    suspend fun apply(server: Server, w: Int, h: Int) {
        busy = true; error = null
        try {
            val out = sh(server, "apply $w $h")
            val j = lastJson(out) ?: throw Exception("stream_guard apply 没有返回 JSON：${out.takeLast(160)}")
            if (!j.optBoolean("ok", false)) throw Exception("stream_guard apply 失败")
            applied = true
            locked = j.optBoolean("locked", false)
        } catch (e: Exception) {
            error = e.message ?: "宿主机串流保护失败"
            applied = false; locked = false
            throw e
        } finally { busy = false }
    }

    /**
     * 真正的 macOS 锁屏解锁：手机指纹已经通过后，把宿主机登录密码交给宿主机 helper，
     * 由它唤醒屏幕并通过 CGEvent 输入登录窗口密码。成功返回 true 并 hostLocked=false。
     */
    suspend fun unlockHost(server: Server, password: String): Boolean {
        error = null
        try {
            val b64 = Base64.encodeToString(password.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val out = sh(server, "unlock-host $b64", 35_000)
            val j = lastJson(out)
            val ok = j?.optBoolean("ok", false) == true || j?.optBoolean("hostLocked", true) == false
            hostLocked = !ok
            if (!ok) error = j?.optString("error", "")?.takeIf { it.isNotBlank() } ?: "宿主机解锁失败（密码不对或仍在锁屏）"
            return ok
        } catch (e: Exception) {
            error = e.message ?: "宿主机解锁失败"
            hostLocked = true
            return false
        }
    }

    suspend fun unlock(server: Server) {
        sh(server, "unlock", 15_000)
        locked = false
    }

    suspend fun lock(server: Server) {
        val out = sh(server, "lock", 15_000)
        val j = lastJson(out)
        locked = j?.optBoolean("locked", false) ?: false
    }

    /**
     * 会话已被 Codex 桌面版打开时，app-server 的 thread/resume 会报 active writer。
     * 改由桌面版的 CDP 调试端口（ChatGPT --remote-debugging-port=9222）在桌面 composer 里提交消息。
     */
    suspend fun desktopSend(server: Server, threadId: String, message: String): String {
        val b64 = Base64.encodeToString(message.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val out = sh(server, "desktop-send $threadId $b64", 60_000)
        val j = lastJson(out)
        if (j?.optBoolean("ok", false) != true) {
            throw Exception(j?.optString("error", "")?.takeIf { it.isNotBlank() } ?: "桌面版发送失败：${out.takeLast(160)}")
        }
        return "已发送（经桌面版）"
    }

    /** 调用 DSH 宿主 API helper（宿主机 dsh_host_api.py），返回其单行 JSON。 */
    private suspend fun dshCall(server: Server, args: String, timeoutMs: Long = 30_000): JSONObject {
        val out = sh(server, "dsh-$args", timeoutMs)
        return lastJson(out) ?: JSONObject().put("ok", false)
            .put("error", "DSH 桌面版没有响应：${out.takeLast(160)}")
    }

    suspend fun dshSessions(server: Server): JSONObject =
        dshCall(server, "sessions", 30_000)

    suspend fun dshCatalog(server: Server): JSONObject =
        dshCall(server, "catalog", 30_000)

    suspend fun dshSelectModel(server: Server, sessionId: String, provider: String, model: String): JSONObject =
        dshCall(server, "select-model $sessionId $provider $model", 30_000)

    suspend fun dshHistory(server: Server, sessionId: String, messages: Int = 200, before: Long? = null): JSONObject =
        dshCall(server, "history $sessionId $messages" + (before?.let { " $it" } ?: ""), 45_000)

    suspend fun dshState(server: Server, sessionId: String): JSONObject =
        dshCall(server, "state $sessionId", 20_000)

    suspend fun dshPrompt(server: Server, sessionId: String, message: String, images: List<String> = emptyList()): JSONObject {
        val b64 = Base64.encodeToString(message.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val imgArg = if (images.isEmpty()) "" else {
            val arr = JSONArray()
            images.forEach { arr.put(it) }
            " " + Base64.encodeToString(arr.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
        return dshCall(server, "send $sessionId $b64$imgArg", 30_000)
    }

    suspend fun dshEvents(server: Server, sessionId: String, afterSeq: Long): JSONObject =
        dshCall(server, "events $sessionId $afterSeq", 25_000)

    suspend fun dshCancel(server: Server, sessionId: String): JSONObject =
        dshCall(server, "cancel $sessionId", 20_000)

    /** Queue an answer to a desktop-owned approval/question waterfall; the host bridge posts it with the live clientId. */
    suspend fun dshRespond(server: Server, eventId: String, valueJson: String): JSONObject {
        val b64 = Base64.encodeToString(valueJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return dshCall(server, "respond $eventId $b64", 20_000)
    }

    /** 自动把 Moonlight PIN 提交给宿主机 Sunshine 管理页（localhost:47990），免去手机打开管理页。 */
    suspend fun sunshinePin(server: Server, pin: String): JSONObject {
        val out = sh(server, "sunshine-pin $pin 20", 35_000)
        return lastJson(out) ?: JSONObject().put("ok", false)
            .put("error", "Sunshine 自动配对没有响应：${out.takeLast(160)}")
    }

    /** 从宿主机 Codex rollout 读取桌面版打开会话的 token/上下文统计（thread/resume 失败时的回退）。 */
    suspend fun codexStats(server: Server, threadId: String): JSONObject {
        val out = sh(server, "codex-stats $threadId", 20_000)
        return lastJson(out) ?: JSONObject().put("ok", false)
            .put("error", "Codex 统计没有响应：${out.takeLast(160)}")
    }

    /** 读取 Codex 用户消息里引用的宿主机本地图片，返回 base64（已缩略）。 */
    suspend fun codexImage(server: Server, path: String): JSONObject {
        val b64 = Base64.encodeToString(path.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val out = sh(server, "codex-image $b64", 35_000)
        return lastJson(out) ?: JSONObject().put("ok", false)
            .put("error", "Codex 图片没有响应：${out.takeLast(160)}")
    }

    /** 退出串流：还原显示配置并去掉遮罩。失败不抛出（只记 error）。 */
    suspend fun restore(server: Server?) {
        val s = server ?: return
        try {
            val pw = StoreHolder.store?.hostPassword().orEmpty()
            val arg = if (pw.isBlank()) "restore" else "restore " +
                Base64.encodeToString(pw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val out = sh(s, arg, 55_000)
            lastJson(out)?.let { hostLocked = it.optBoolean("hostLocked", hostLocked) }
        } catch (e: Exception) {
            error = e.message ?: "还原宿主机显示失败"
        } finally {
            applied = false; locked = false
        }
    }

    /** 查询宿主机当前保护状态（App 重启/切回屏幕 tab 时同步）。 */
    suspend fun sync(server: Server) {
        try {
            val j = lastJson(sh(server, "status", 20_000)) ?: return
            applied = j.optBoolean("applied", false)
            locked = j.optBoolean("locked", false)
            customImage = j.optBoolean("customImage", false)
            hostLocked = j.optBoolean("hostLocked", false)
        } catch (_: Exception) { }
    }

    /**
     * 上传自定义锁屏图片（JPEG 字节，手机端已缩放压缩）。分块 base64 写宿主机；
     * 如果正在串流会立即重启遮罩窗口让新图生效。
     */
    suspend fun uploadImage(server: Server, jpeg: ByteArray) {
        busy = true; error = null
        try {
            val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
            sh(server, "image-reset", 15_000)
            for (chunk in b64.chunked(48000)) {
                val a = lastJson(sh(server, "image-append $chunk", 15_000))
                if (a?.optBoolean("ok", false) != true) throw Exception("上传图片分块失败")
            }
            val j = lastJson(sh(server, "image-finalize", 30_000))
            if (j?.optBoolean("ok", false) != true) throw Exception(j?.optString("error", "")?.takeIf { it.isNotBlank() } ?: "宿主机图片解码失败")
            if (j.optBoolean("applied", false)) locked = j.optBoolean("reloaded", locked)
            customImage = true
        } catch (e: Exception) {
            error = e.message ?: "上传锁屏图片失败"
            throw e
        } finally { busy = false }
    }

    suspend fun clearImage(server: Server) {
        try { sh(server, "clear-image", 20_000); customImage = false } catch (e: Exception) { error = e.message }
    }

    fun reset() { applied = false; locked = false }
}
