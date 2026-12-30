import Cocoa
import CoreGraphics
import Carbon
import LocalAuthentication
import Darwin

final class LockWindow: NSWindow {
    override var canBecomeKey: Bool { true }
    override var canBecomeMain: Bool { false }
}

final class ActionTarget: NSObject {
    private let action: () -> Void
    init(_ action: @escaping () -> Void) { self.action = action }
    @objc func fire() { action() }
}

let localUnlockTarget = ActionTarget { requestLocalExit() }

let app = NSApplication.shared
app.setActivationPolicy(.accessory)

let clockFormat = DateFormatter()
clockFormat.dateFormat = "HH:mm"
let dateFormat = DateFormatter()
dateFormat.locale = Locale(identifier: "zh_CN")
dateFormat.dateFormat = "M月d日 EEEE"

let baseDir = NSString(string: "~/.agent-pocket").expandingTildeInPath

func logLine(_ msg: String) {
    let line = ISO8601DateFormatter().string(from: Date()) + " overlay: " + msg + "\n"
    let path = baseDir + "/stream-guard.log"
    if let h = FileHandle(forWritingAtPath: path) {
        h.seekToEndOfFile()
        h.write(line.data(using: .utf8)!)
        h.closeFile()
    } else {
        try? line.write(toFile: path, atomically: true, encoding: .utf8)
    }
}

var clocks: [NSTextField] = []
var dates: [NSTextField] = []
var buttonWindows: [LockWindow] = []

for screen in NSScreen.screens {
    let w = screen.frame.width
    let h = screen.frame.height
    let win = LockWindow(contentRect: screen.frame, styleMask: [.borderless], backing: .buffered, defer: false)
    win.isReleasedWhenClosed = false
    win.backgroundColor = NSColor(calibratedRed: 0.035, green: 0.042, blue: 0.065, alpha: 1)
    win.isOpaque = true
    win.hasShadow = false
    win.level = NSWindow.Level(rawValue: Int(CGWindowLevelForKey(.screenSaverWindow)))
    win.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary, .ignoresCycle]
    win.sharingType = .none
    // 主遮罩必须对鼠标完全透明：Moonlight/Sunshine 通过 CGEvent 注入的点击
    // 会命中最上层窗口，若遮罩接收鼠标事件，手机上的所有点击都会被遮罩吞掉。
    win.ignoresMouseEvents = true
    win.acceptsMouseMovedEvents = false
    // Sunshine 的 macOS ScreenCaptureKit 采集器会按标题 + 空 bundle id 排除系统隐私指示器窗口；
    // 用同样的特征让锁屏遮罩不进入手机串流（本程序是裸可执行文件，bundle id 为空）。
    win.title = "StatusIndicator"

    let content = NSView(frame: NSRect(x: 0, y: 0, width: w, height: h))
    win.contentView = content

    // 自定义锁屏图片（手机上传到 ~/.agent-pocket/stream-guard-lock-image.jpg）
    let imgPath = NSString(string: "~/.agent-pocket/stream-guard-lock-image.jpg").expandingTildeInPath
    if let ui = NSImage(contentsOfFile: imgPath) {
        // 有自定义图片：只显示图片本身，不显示时钟、日期、文字或锁图标。
        let iv = NSView(frame: content.bounds)
        iv.wantsLayer = true
        iv.layer?.contents = ui
        iv.layer?.contentsGravity = .resizeAspectFill
        iv.autoresizingMask = [.width, .height]
        content.addSubview(iv)
        logLine("custom lock image shown")
    } else {
        // 没有指定图片时才显示默认的时钟/日期/文字锁屏。
        if let img = NSImage(systemSymbolName: "lock.fill", accessibilityDescription: "已锁定") {
            let cfg = NSImage.SymbolConfiguration(pointSize: 44, weight: .medium)
            let iv = NSImageView(image: img.withSymbolConfiguration(cfg) ?? img)
            iv.contentTintColor = NSColor(calibratedWhite: 0.9, alpha: 0.9)
            iv.frame = NSRect(x: (w - 80) / 2, y: h * 0.56 + 190, width: 80, height: 72)
            content.addSubview(iv)
        }

        let clock = NSTextField(labelWithString: clockFormat.string(from: Date()))
        clock.font = NSFont.monospacedDigitSystemFont(ofSize: min(150, w * 0.09), weight: .semibold)
        clock.textColor = .white
        clock.alignment = .center
        clock.frame = NSRect(x: 0, y: h * 0.56, width: w, height: min(170, w * 0.11))
        content.addSubview(clock)
        clocks.append(clock)

        let date = NSTextField(labelWithString: dateFormat.string(from: Date()))
        date.font = NSFont.systemFont(ofSize: 30, weight: .medium)
        date.textColor = NSColor(calibratedWhite: 0.9, alpha: 0.9)
        date.alignment = .center
        date.frame = NSRect(x: 0, y: h * 0.56 - 48, width: w, height: 42)
        content.addSubview(date)
        dates.append(date)

        let title = NSTextField(labelWithString: "此屏幕正在被隐藏")
        title.font = NSFont.systemFont(ofSize: 26, weight: .semibold)
        title.textColor = NSColor(calibratedWhite: 0.82, alpha: 1)
        title.alignment = .center
        title.frame = NSRect(x: 0, y: h * 0.26, width: w, height: 36)
        content.addSubview(title)

        let sub = NSTextField(labelWithString: "Agent Pocket 串流中 · 请用手机指纹解锁")
        sub.font = NSFont.systemFont(ofSize: 17, weight: .regular)
        sub.textColor = NSColor(calibratedWhite: 0.55, alpha: 1)
        sub.alignment = .center
        sub.frame = NSRect(x: 0, y: h * 0.26 - 34, width: w, height: 26)
        content.addSubview(sub)
    }

    let unlockHint = NSTextField(labelWithString: "按 Esc 或点击按钮，退出并回到系统锁屏")
    unlockHint.font = NSFont.systemFont(ofSize: 13, weight: .regular)
    unlockHint.textColor = NSColor(calibratedWhite: 0.78, alpha: 0.95)
    unlockHint.alignment = .center
    unlockHint.frame = NSRect(x: 0, y: 30, width: w, height: 20)
    unlockHint.autoresizingMask = [.width, .maxYMargin]
    content.addSubview(unlockHint)

    win.orderFrontRegardless()

    // 本地退出按钮放到独立的底部小窗口：主遮罩 click-through 后，只有这块小区域
    // 还会拦截点击，既不影响手机控制，又保留宿主机本地退出入口。
    let bw = LockWindow(contentRect: NSRect(x: screen.frame.minX + (w - 260) / 2, y: screen.frame.minY + 48, width: 260, height: 64),
                        styleMask: [.borderless], backing: .buffered, defer: false)
    bw.isReleasedWhenClosed = false
    bw.backgroundColor = .clear
    bw.isOpaque = false
    bw.hasShadow = false
    bw.level = win.level
    bw.collectionBehavior = win.collectionBehavior
    bw.sharingType = .none
    bw.ignoresMouseEvents = false
    bw.title = "StatusIndicator"
    let bcontent = NSView(frame: NSRect(x: 0, y: 0, width: 260, height: 64))
    bw.contentView = bcontent
    let unlockButton = NSButton(title: "退出串流锁屏", target: localUnlockTarget, action: #selector(ActionTarget.fire))
    unlockButton.isBordered = false
    unlockButton.wantsLayer = true
    unlockButton.layer?.backgroundColor = NSColor(calibratedWhite: 0.08, alpha: 0.82).cgColor
    unlockButton.layer?.cornerRadius = 24
    unlockButton.layer?.masksToBounds = true
    unlockButton.contentTintColor = .white
    unlockButton.font = NSFont.systemFont(ofSize: 18, weight: .medium)
    unlockButton.frame = NSRect(x: 10, y: 8, width: 240, height: 48)
    unlockButton.autoresizingMask = [.width, .height]
    unlockButton.keyEquivalent = "\u{1b}"
    bcontent.addSubview(unlockButton)
    bw.orderFrontRegardless()
    buttonWindows.append(bw)
}

// 宿主机本地退出：按 ⌃⌥⌘U / Esc / 点击遮罩按钮都只是退出遮罩并回到 macOS 系统锁屏，
// 不在宿主机直接认证解锁（避免绕过系统登录）。之后仍需系统 Touch ID / 密码解锁。
let hotKeySignature: OSType = 0x4150554E // 'APUN'
var hotKeyRef: EventHotKeyRef?
var hotKeyRefEsc: EventHotKeyRef?
var authInProgress = false

func markOverlayGoneAfterLocalExit() {
    let statePath = baseDir + "/stream-guard-state.json"
    if let data = FileManager.default.contents(atPath: statePath),
       let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
        var next = obj
        next["locked"] = false
        // 不清 relock：手机断开串流时仍按原规则保持/恢复锁屏。
        if let out = try? JSONSerialization.data(withJSONObject: next, options: [.prettyPrinted, .sortedKeys]) {
            try? out.write(to: URL(fileURLWithPath: statePath))
        }
    }
    try? FileManager.default.removeItem(atPath: baseDir + "/stream-guard-overlay.pid")
    CGDisplayShowCursor(CGMainDisplayID())
    exit(0)
}

func lockSystemScreen() -> Bool {
    // 直接调用 macOS 的锁屏 API，不依赖辅助功能权限（overlay 由 node 链路启动，hostctl 的 AX 可能不可用）。
    if let h = dlopen("/System/Library/PrivateFrameworks/login.framework/Versions/A/login", RTLD_NOW),
       let sym = dlsym(h, "SACLockScreenImmediate") {
        typealias LockFn = @convention(c) () -> Void
        let fn = unsafeBitCast(sym, to: LockFn.self)
        fn()
        return true
    }
    // 旧系统兜底：hostctl lock（如果该进程有辅助功能权限）。
    let p = Process()
    p.executableURL = URL(fileURLWithPath: baseDir + "/stream-guard-hostctl")
    p.arguments = ["lock"]
    do {
        try p.run()
        p.waitUntilExit()
        return p.terminationStatus == 0
    } catch {
        return false
    }
}

func requestLocalExit() {
    guard !authInProgress else { return }
    authInProgress = true
    logLine("local exit requested -> system lock")
    if !lockSystemScreen() {
        authInProgress = false
        logLine("local exit failed: system lock unavailable")
        return
    }
    logLine("local exit: system lock requested")
    // 等系统锁屏接管画面后再退出遮罩，避免露出桌面。
    DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
        markOverlayGoneAfterLocalExit()
    }
}

func installLocalUnlockHotKey() {
    let id = EventHotKeyID(signature: hotKeySignature, id: 1)
    let status = RegisterEventHotKey(UInt32(kVK_ANSI_U), UInt32(cmdKey | optionKey | controlKey), id, GetApplicationEventTarget(), 0, &hotKeyRef)
    logLine("register local unlock hotkey status=\(status)")
    // Esc 也可退出（无需记住组合键）；按钮点击同样走 requestLocalUnlock。
    let escId = EventHotKeyID(signature: hotKeySignature, id: 2)
    let escStatus = RegisterEventHotKey(UInt32(kVK_Escape), 0, escId, GetApplicationEventTarget(), 0, &hotKeyRefEsc)
    logLine("register esc unlock hotkey status=\(escStatus)")
    var spec = EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed))
    InstallEventHandler(GetApplicationEventTarget(), { (_, event, _) -> OSStatus in
        guard let event = event else { return noErr }
        var hk = EventHotKeyID(signature: 0, id: 0)
        GetEventParameter(event, EventParamName(kEventParamDirectObject), EventParamType(typeEventHotKeyID), nil, MemoryLayout<EventHotKeyID>.size, nil, &hk)
        if hk.signature == hotKeySignature { requestLocalExit() }
        return noErr
    }, 1, &spec, nil, nil)
}

installLocalUnlockHotKey()

// 宿主机上要能看见并点击“退出串流锁屏”按钮：鼠标移动时显示指针，静止 2.5 秒后隐藏（保持串流画面干净）。
var cursorHidden = false
var lastMouse = NSEvent.mouseLocation
var lastMoveAt = Date()
CGDisplayShowCursor(CGMainDisplayID())
Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { _ in
    let p = NSEvent.mouseLocation
    if abs(p.x - lastMouse.x) > 1 || abs(p.y - lastMouse.y) > 1 {
        lastMouse = p
        lastMoveAt = Date()
        if cursorHidden {
            CGDisplayShowCursor(CGMainDisplayID())
            cursorHidden = false
        }
    } else if !cursorHidden && Date().timeIntervalSince(lastMoveAt) > 2.5 {
        CGDisplayHideCursor(CGMainDisplayID())
        cursorHidden = true
    }
}

Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { _ in
    let now = Date()
    for (i, l) in clocks.enumerated() where i < dates.count {
        l.stringValue = clockFormat.string(from: now)
        dates[i].stringValue = dateFormat.string(from: now)
    }
}

app.run()
