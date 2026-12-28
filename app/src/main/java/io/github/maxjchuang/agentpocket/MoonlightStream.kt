package io.github.maxjchuang.agentpocket

import android.app.Activity
import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.limelight.binding.crypto.AndroidCryptoProvider
import com.limelight.binding.video.CrashListener
import com.limelight.binding.video.MediaCodecDecoderRenderer
import com.limelight.binding.video.MediaCodecHelper
import com.limelight.nvstream.NvConnection
import com.limelight.nvstream.NvConnectionListener
import com.limelight.nvstream.StreamConfiguration
import com.limelight.nvstream.av.audio.AudioRenderer
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvApp
import com.limelight.nvstream.http.NvHTTP
import com.limelight.nvstream.http.PairingManager
import com.limelight.nvstream.input.KeyboardPacket
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.preferences.PreferenceConfiguration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * 内嵌 Moonlight 串流（v2.9.1 屏幕 A）。
 * 走 Moonlight 官方 nvstream / moonlight-core（GPLv3），用 Sunshine 配对 + 拉 Desktop 应用串流。
 */
object MoonlightStream {
    var state by mutableStateOf("idle")   // idle / pairing / connecting / live / error
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var pin by mutableStateOf<String?>(null)
        private set
    var info by mutableStateOf("")
        private set
    /** 当前串流的真实宽高比（从 Moonlight 的 width/height 来；默认 16:9）。 */
    var aspect by mutableStateOf(16f / 9f)
        private set
    var hostKey: String? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var guardServer: Server? = null
    private var conn: NvConnection? = null
    private var decoder: MediaCodecDecoderRenderer? = null
    private var activity: Activity? = null
    private var attached = false
    private var surfaceHolder: SurfaceHolder? = null
    private var mainHolder: SurfaceHolder? = null
    private var fullscreenActive = false
    /** 当前正在接收解码输出的 holder（主 Surface 或全屏 Dialog 的 Surface）。 */
    private var outputHolder: SurfaceHolder? = null
    /** Surface 被销毁（切后台/切走页面）时，临时把解码输出接到离屏 ImageReader，流不断。 */
    private var fallbackReader: ImageReader? = null
    private var fallbackSurface: Surface? = null
    private var renderWidth = 1280
    private var renderHeight = 720

    private fun post(block: () -> Unit) = main.post(block)

    fun isPaired(server: Server): Boolean = StoreHolder.store?.mlCert(server.base)?.isNotBlank() == true

    fun resetIdle() {
        if (state == "pairing" || state == "error") { state = "idle"; error = null; pin = null }
    }

    /** 生成一个 Moonlight PIN（用户要在 Sunshine Web 管理页 47990 里输入它），进入配对状态。 */
    fun beginPairing(server: Server) {
        error = null
        pin = runCatching { PairingManager.generatePinString() }.getOrElse {
            error = "生成 PIN 失败：${it.message}"; state = "error"; null
        }
        if (pin != null) { state = "pairing"; hostKey = server.base }
    }

    /** 用 Sunshine 里输入的 PIN 配对；成功后保存服务器证书。在 IO 线程跑。 */
    suspend fun pair(activity: Activity, server: Server, pinStr: String): String? = withContext(Dispatchers.IO) {
        try {
            val appCtx = activity.applicationContext
            val crypto = AndroidCryptoProvider(appCtx)
            val addr = ComputerDetails.AddressTuple(server.host, 47989)
            val http = NvHTTP(addr, 47984, UNIQUE_ID, null, crypto)
            val details = http.getComputerDetails(true)
            val pm = http.getPairingManager()
            val result = pm.pair(http.getServerInfo(true), pinStr, details.serverId)
            when (result) {
                PairingManager.PairState.PAIRED -> {
                    val cert = pm.pairedCert
                    if (cert != null) StoreHolder.store?.setMlCert(server.base, encodeCert(cert))
                    null
                }
                PairingManager.PairState.PIN_WRONG -> "PIN 不正确"
                PairingManager.PairState.ALREADY_IN_PROGRESS -> "Sunshine 正在配对中，请稍后重试"
                else -> "配对失败（检查 Sunshine 是否开启 / PIN 是否已输入）"
            }
        } catch (e: Exception) { "配对失败：${e.message}" }
    }

    /** 连接并准备解码器；随后 UI 的 SurfaceView 会调用 attach(holder) 真正开始。 */
    suspend fun connect(activity: Activity, server: Server) {
        stopInternal()
        hostKey = server.base
        guardServer = server
        state = "preparing"; error = null; info = ""
        val appCtx = activity.applicationContext
        // 进串流前：宿主机降低分辨率 + 其它屏镜像主屏 + 锁屏遮罩（遮罩不进采集）
        val mcEarly = StoreHolder.store?.mlConfig() ?: MlConfig()
        try { HostGuard.apply(server, mcEarly.width, mcEarly.height) } catch (_: Exception) { /* 不影响串流 */ }
        try {
            val prepared = withContext(Dispatchers.IO) { prepare(appCtx, server) }
            val prefs = PreferenceConfiguration.readPreferences(activity)
            val mc = StoreHolder.store?.mlConfig() ?: MlConfig()
            prefs.width = mc.width
            prefs.height = mc.height
            renderWidth = prefs.width
            renderHeight = prefs.height
            prefs.fps = mc.fps
            prefs.bitrate = mc.bitrateKbps
            prefs.videoFormat = when (mc.codec) {
                "h264" -> PreferenceConfiguration.FormatOption.FORCE_H264
                "hevc" -> PreferenceConfiguration.FormatOption.FORCE_HEVC
                else -> PreferenceConfiguration.FormatOption.AUTO
            }
            MediaCodecHelper.initialize(activity, "")
            val dec = MediaCodecDecoderRenderer(activity, prefs, CrashListener { e ->
                post { error = "解码器崩溃：${e.message}"; state = "error" }
            }, 0, false, false, "", null)
            var supported = MoonBridge.VIDEO_FORMAT_H264
            if (dec.isHevcSupported && mc.codec != "h264") supported = supported or MoonBridge.VIDEO_FORMAT_H265
            if (mc.codec == "hevc" && !dec.isHevcSupported) supported = MoonBridge.VIDEO_FORMAT_H264
            val cfg = StreamConfiguration.Builder()
                .setResolution(prefs.width, prefs.height)
                .setLaunchRefreshRate(prefs.fps)
                .setRefreshRate(prefs.fps)
                .setApp(prepared.second)
                .setBitrate(prefs.bitrate)
                .setEnableSops(prefs.enableSops)
                .enableLocalAudioPlayback(false)
                .setMaxPacketSize(1392)
                .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO)
                .setSupportedVideoFormats(supported)
                .setAttachedGamepadMask(1)
                .setClientRefreshRateX100(prefs.fps * 100)
                .setAudioConfiguration(prefs.audioConfiguration)
                .setColorSpace(dec.preferredColorSpace)
                .setColorRange(dec.preferredColorRange)
                .setPersistGamepadsAfterDisconnect(true)
                .build()
            val c = NvConnection(appCtx, ComputerDetails.AddressTuple(server.host, 47989), 47984, UNIQUE_ID,
                cfg, AndroidCryptoProvider(appCtx), prepared.first, true)
            decoder = dec
            conn = c
            this@MoonlightStream.activity = activity
            attached = false
            info = "${prefs.width}×${prefs.height} · ${prefs.fps} fps"
            aspect = if (prefs.height > 0) prefs.width.toFloat() / prefs.height.toFloat() else 16f / 9f
            state = "connecting"
            surfaceHolder?.let { attach(it) }
        } catch (e: Exception) {
            error = e.message ?: "连接失败"
            state = "error"
            HostGuard.restore(server)
        }
    }

    private fun prepare(appCtx: Context, server: Server): Pair<X509Certificate, NvApp> {
        val crypto = AndroidCryptoProvider(appCtx)
        val cert = decodeCert(StoreHolder.store?.mlCert(server.base))
            ?: throw Exception("还没有配对：先到 Sunshine 管理页输入 PIN")
        val addr = ComputerDetails.AddressTuple(server.host, 47989)
        val http = NvHTTP(addr, 47984, UNIQUE_ID, cert, crypto)
        val details = http.getComputerDetails(true)
        if (details.pairState != PairingManager.PairState.PAIRED) throw Exception("配对已失效，请重新配对")
        val apps = http.getAppList()
        val app = apps.firstOrNull { it.appName.contains("Desktop", true) || it.appName.contains("桌面") }
            ?: apps.firstOrNull() ?: throw Exception("Sunshine 没有可用应用")
        return cert to app
    }

    /** SurfaceView 的 holder 准备好了；把 decoder 的渲染目标接上并开始连接。 */
    fun attach(holder: SurfaceHolder) {
        surfaceHolder = holder
        mainHolder = holder
        if (attached) {
            if (!fullscreenActive) {
                outputHolder = holder
                try { decoder?.switchOutputSurface(holder.surface) } catch (_: Exception) {}
            }
            return
        }
        val dec = decoder ?: return
        val c = conn ?: return
        attached = true
        outputHolder = holder
        dec.setRenderTarget(holder)
        state = "connecting"
        c.start(NoopAudio(), dec, object : NvConnectionListener {
            override fun stageStarting(stage: String) {}
            override fun stageComplete(stage: String) {}
            override fun stageFailed(stage: String, portFlags: Int, errorCode: Int) {
                post { error = "$stage 失败（$errorCode）"; state = "error" }
                guardServer?.let { gs -> scope.launch { HostGuard.restore(gs) } }
            }
            override fun connectionStarted() { post { state = "live" } }
            override fun connectionTerminated(errorCode: Int) {
                post {
                    if (state == "live" || state == "connecting") {
                        state = if (errorCode == 0) "idle" else "error"
                        if (errorCode != 0) error = "串流已断开（${errorCode}）"
                    }
                }
                guardServer?.let { gs -> scope.launch { HostGuard.restore(gs) } }
            }
            override fun connectionStatusUpdate(connectionStatus: Int) {}
            override fun displayMessage(message: String) { post { info = message } }
            override fun displayTransientMessage(message: String) {}
            override fun rumble(controllerNumber: Short, lowFreqMotor: Short, highFreqMotor: Short) {}
            override fun rumbleTriggers(controllerNumber: Short, leftTrigger: Short, rightTrigger: Short) {}
            override fun setHdrMode(enabled: Boolean, hdrMetadata: ByteArray?) {}
            override fun setMotionEventState(controllerNumber: Short, motionType: Byte, reportRateHz: Short) {}
            override fun setControllerLED(controllerNumber: Short, r: Byte, g: Byte, b: Byte) {}
        })
    }

    fun moveMouse(dx: Float, dy: Float) {
        val c = conn ?: return
        val x = dx.coerceIn(-127f, 127f)
        val y = dy.coerceIn(-127f, 127f)
        if (x == 0f && y == 0f) return
        c.sendMouseMove(x.toInt().toShort(), y.toInt().toShort())
    }

    /** 全屏 Dialog 的 Surface 接管渲染；退出时切回主 Surface。 */
    fun useFullscreenSurface(holder: SurfaceHolder) { fullscreenActive = true; outputHolder = holder; try { decoder?.switchOutputSurface(holder.surface) } catch (_: Exception) {} }
    fun exitFullscreenSurface() {
        fullscreenActive = false
        val m = mainHolder
        if (m != null && m.surface.isValid) {
            outputHolder = m
            try { decoder?.switchOutputSurface(m.surface) } catch (_: Exception) {}
        } else {
            switchToFallbackSurface()
        }
    }

    /** 一个 SurfaceView 的 Surface 即将销毁（切 tab / 切后台）时调用；在销毁前切到离屏 Surface 保持解码。 */
    fun onSurfaceDestroyed(holder: SurfaceHolder) {
        if (outputHolder === holder) switchToFallbackSurface()
    }

    private fun switchToFallbackSurface() {
        try {
            if (fallbackSurface == null) {
                val reader = ImageReader.newInstance(
                    renderWidth.coerceAtLeast(2), renderHeight.coerceAtLeast(2), PixelFormat.RGBA_8888, 2,
                )
                reader.setOnImageAvailableListener({ r ->
                    try { r.acquireLatestImage()?.close() } catch (_: Exception) {}
                }, main)
                fallbackReader = reader
                fallbackSurface = reader.surface
            }
            outputHolder = null
            decoder?.switchOutputSurface(fallbackSurface)
        } catch (_: Exception) {}
    }

    /** 键盘：把 UTF-8 文本发到电脑（Moonlight sendUtf8Text）。 */
    fun typeText(text: String) { if (text.isNotEmpty()) try { conn?.sendUtf8Text(text) } catch (_: Exception) {} }

    /** 发送特殊按键：vk 为 Win32 Virtual Key（US 布局），如 Enter=0x0D、Backspace=0x08、Esc=0x1B。 */
    fun sendKey(vk: Int, modifiers: Int = 0) {
        val c = conn ?: return
        try {
            c.sendKeyboardInput(vk.toShort(), KeyboardPacket.KEY_DOWN, modifiers.toByte(), 0)
            c.sendKeyboardInput(vk.toShort(), KeyboardPacket.KEY_UP, modifiers.toByte(), 0)
        } catch (_: Exception) {}
    }

    fun click(left: Boolean = true) {
        val c = conn ?: return
        val btn = if (left) com.limelight.nvstream.input.MouseButtonPacket.BUTTON_LEFT else com.limelight.nvstream.input.MouseButtonPacket.BUTTON_RIGHT
        c.sendMouseButtonDown(btn)
        c.sendMouseButtonUp(btn)
    }

    fun scroll(dy: Float) {
        val c = conn ?: return
        val n = (dy / 24f).toInt()
        if (n != 0) c.sendMouseScroll(n.toByte())
    }

    fun directTap(x: Float, y: Float, w: Int, h: Int) {
        val c = conn ?: return
        val px = (x.coerceIn(0f, 1f) * 1920f).toInt().toShort()
        val py = (y.coerceIn(0f, 1f) * 1080f).toInt().toShort()
        c.sendMousePosition(px, py, 1920, 1080)
        c.sendMouseButtonDown(com.limelight.nvstream.input.MouseButtonPacket.BUTTON_LEFT)
        c.sendMouseButtonUp(com.limelight.nvstream.input.MouseButtonPacket.BUTTON_LEFT)
    }

    fun stop() {
        val gs = guardServer
        guardServer = null
        stopInternal()
        state = "idle"; error = null; pin = null; hostKey = null; info = ""; aspect = 16f / 9f
        if (gs != null && HostGuard.applied) scope.launch { HostGuard.restore(gs) }
    }

    private fun stopInternal() {
        attached = false
        try { conn?.stop() } catch (_: Exception) {}
        try { decoder?.stop() } catch (_: Exception) {}
        try { decoder?.cleanup() } catch (_: Exception) {}
        conn = null; decoder = null; activity = null; surfaceHolder = null; mainHolder = null; fullscreenActive = false
        outputHolder = null
        try { fallbackReader?.close() } catch (_: Exception) {}
        fallbackReader = null
        fallbackSurface = null
    }

    private fun encodeCert(c: X509Certificate): String = Base64.encodeToString(c.encoded, Base64.NO_WRAP)
    private fun decodeCert(s: String?): X509Certificate? {
        if (s.isNullOrBlank()) return null
        return try {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(Base64.decode(s, Base64.DEFAULT))) as X509Certificate
        } catch (_: Exception) { null }
    }

    private class NoopAudio : AudioRenderer {
        override fun setup(configuration: MoonBridge.AudioConfiguration?, sampleRate: Int, samplesPerFrame: Int): Int = 0
        override fun start() {}
        override fun stop() {}
        override fun playDecodedAudio(audioData: ShortArray?) {}
        override fun cleanup() {}
    }

    private const val UNIQUE_ID = "0123456789ABCDEF"
}

/** 给不依赖 Compose 的 MoonlightStream 用的 Store 引用（AppState 初始化时设置）。 */
object StoreHolder {
    var store: Store? = null
}
