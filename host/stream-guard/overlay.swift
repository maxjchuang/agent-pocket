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
var unlockButtons: [NSButton] = []
var hintLabels: [NSTextField] = []
var lockUiVisible = false
var cursorHidden = false
var lastPhysicalMouseAt = Date.distantPast
var mouseTap: CFMachPort?

/// CGDisplayHideCursor 只对前台 App 生效；overlay 是 accessory/后台窗口，必须先用
/// SkyLight 的 SetsCursorInBackground 连接属性，否则 hide 调用返回成功但指针仍然可见。
func enableBackgroundCursorHide() {
    guard let h = dlopen("/System/Library/PrivateFrameworks/SkyLight.framework/SkyLight", RTLD_NOW) else {
        logLine("SkyLight dlopen failed: \(String(cString: dlerror()))")
        return
    }
    typealias MainFn = @convention(c) () -> UInt32
    typealias SetFn = @convention(c) (UInt32, UInt32, CFString, CFTypeRef) -> CGError
    guard let mainSym = dlsym(h, "CGSMainConnectionID"),
          let setSym = dlsym(h, "CGSSetConnectionProperty") else {
        logLine("SkyLight cursor symbols missing")
        return
    }
    let mainFn = unsafeBitCast(mainSym, to: MainFn.self)
    let setFn = unsafeBitCast(setSym, to: SetFn.self)
    let cid = mainFn()
    let err = setFn(cid, cid, "SetsCursorInBackground" as CFString, kCFBooleanTrue)
    logLine("SetsCursorInBackground err=\(err.rawValue)")
}

/// 在所有活动显示器上隐藏/显示指针。宿主机串流时通常是多屏镜像，只对主屏调用
/// CGDisplayHideCursor 会让另一块屏幕上的鼠标指针仍然可见。
func setCursorHidden(_ hidden: Bool) {
    var count: UInt32 = 0
    CGGetActiveDisplayList(0, nil, &count)
    var displays = [CGDirectDisplayID](repeating: 0, count: Int(max(count, 1)))
    var actual: UInt32 = count
    let err = CGGetActiveDisplayList(count, &displays, &actual)
    if err == .success && actual > 0 {
        for d in displays.prefix(Int(actual)) {
            if hidden { CGDisplayHideCursor(d) } else { CGDisplayShowCursor(d) }
        }
    } else if hidden {
        CGDisplayHideCursor(CGMainDisplayID())
    } else {
        CGDisplayShowCursor(CGMainDisplayID())
    }
    if !hidden {
        // 后台 App 的 show 有时要等下一次鼠标移动才真正画出来；warp 到当前位置强制刷新。
        if let ev = CGEvent(source: nil) {
            CGWarpMouseCursorPosition(ev.location)
        }
    }
    cursorHidden = hidden
    logLine("cursor \(hidden ? "hidden" : "shown") on \(max(actual, 1)) display(s)")
}

/// 只有真实鼠标（HID 来源，eventSourceUnixProcessID == 0）才能唤出退出按钮和指针。
/// Moonlight/Sunshine 的虚拟鼠标来自注入进程（PID 非 0），必须隐藏指针和按钮，
/// 否则宿主机锁屏画面上会看到手机操作产生的鼠标在动。
func setLockUi(_ visible: Bool) {
    if lockUiVisible != visible {
        logLine(visible ? "physical mouse: show exit button" : "virtual mouse/idle: hide cursor and exit button")
    }
    lockUiVisible = visible
    for b in unlockButtons { b.isHidden = !visible }
    for w in buttonWindows { w.ignoresMouseEvents = !visible }
    for h in hintLabels { h.isHidden = !visible }
    if visible {
        if cursorHidden { setCursorHidden(false) }
    } else if !cursorHidden {
        setCursorHidden(true)
    }
}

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
    unlockHint.isHidden = true
    content.addSubview(unlockHint)
    hintLabels.append(unlockHint)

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
    bw.ignoresMouseEvents = true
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
    unlockButton.isHidden = true
    bcontent.addSubview(unlockButton)
    bw.orderFrontRegardless()
    buttonWindows.append(bw)
    unlockButtons.append(unlockButton)
}

// 默认隐藏指针和退出按钮；等真实鼠标输入再显示。
enableBackgroundCursorHide()
setLockUi(false)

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
    setCursorHidden(false)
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

// 区分真实鼠标与 Moonlight/Sunshine 的虚拟鼠标：
// CoreGraphics 事件里，物理 HID 输入的 eventSourceUnixProcessID 是 0；
// CGEvent 注入的虚拟事件带有注入进程 PID（Moonlight 经 Sunshine 注入时非 0）。
// 主遮罩已 click-through，这里只监听（listenOnly）不拦截，不影响手机点击落到桌面。
func installMouseSourceTap() {
    let mask: CGEventMask =
        (1 << CGEventType.mouseMoved.rawValue) |
        (1 << CGEventType.leftMouseDown.rawValue) | (1 << CGEventType.leftMouseUp.rawValue) |
        (1 << CGEventType.rightMouseDown.rawValue) | (1 << CGEventType.rightMouseUp.rawValue) |
        (1 << CGEventType.otherMouseDown.rawValue) | (1 << CGEventType.otherMouseUp.rawValue) |
        (1 << CGEventType.leftMouseDragged.rawValue) | (1 << CGEventType.rightMouseDragged.rawValue) |
        (1 << CGEventType.otherMouseDragged.rawValue) | (1 << CGEventType.scrollWheel.rawValue)
    let callback: CGEventTapCallBack = { proxy, type, event, _ in
        if type == .tapDisabledByTimeout || type == .tapDisabledByUserInput {
            if let tap = mouseTap { CGEvent.tapEnable(tap: tap, enable: true) }
            return Unmanaged.passUnretained(event)
        }
        let sourcePid = event.getIntegerValueField(.eventSourceUnixProcessID)
        DispatchQueue.main.async {
            if sourcePid == 0 {
                lastPhysicalMouseAt = Date()
                setLockUi(true)
            } else {
                setLockUi(false)
            }
        }
        return Unmanaged.passUnretained(event)
    }
    if let tap = CGEvent.tapCreate(tap: .cghidEventTap, place: .headInsertEventTap, options: .listenOnly,
                                   eventsOfInterest: mask, callback: callback, userInfo: nil) {
        mouseTap = tap
        let source = CFMachPortCreateRunLoopSource(kCFAllocatorDefault, tap, 0)
        CFRunLoopAddSource(CFRunLoopGetCurrent(), source, .commonModes)
        CGEvent.tapEnable(tap: tap, enable: true)
        logLine("mouse source tap installed")
    } else {
        // 没有 Input Monitoring/Accessibility 权限时的保守兜底：退出按钮常显，但指针仍始终隐藏，
        // 至少不会在锁屏画面上看到虚拟鼠标移动。
        logLine("mouse source tap unavailable; fallback to always-show exit with cursor hidden")
        setLockUi(true)
        if !cursorHidden { setCursorHidden(true) }
    }
}
installMouseSourceTap()

// 真实鼠标静止一段时间后，把指针和退出按钮一起藏掉；虚拟鼠标事件会立即隐藏它们。
Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { _ in
    if mouseTap != nil && lockUiVisible && Date().timeIntervalSince(lastPhysicalMouseAt) > 4.0 {
        setLockUi(false)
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
