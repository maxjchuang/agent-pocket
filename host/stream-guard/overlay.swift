import Cocoa
import CoreGraphics

final class LockWindow: NSWindow {
    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }
}

let app = NSApplication.shared
app.setActivationPolicy(.accessory)

let clockFormat = DateFormatter()
clockFormat.dateFormat = "HH:mm"
let dateFormat = DateFormatter()
dateFormat.locale = Locale(identifier: "zh_CN")
dateFormat.dateFormat = "M月d日 EEEE"

var clocks: [NSTextField] = []
var dates: [NSTextField] = []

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
    win.ignoresMouseEvents = true
    // Sunshine 的 macOS ScreenCaptureKit 采集器会按标题 + 空 bundle id 排除系统隐私指示器窗口；
    // 用同样的特征让锁屏遮罩不进入手机串流（本程序是裸可执行文件，bundle id 为空）。
    win.title = "StatusIndicator"

    let content = NSView(frame: NSRect(x: 0, y: 0, width: w, height: h))
    win.contentView = content

    // 自定义锁屏图片（手机上传到 ~/.agent-pocket/stream-guard-lock-image.jpg）
    let imgPath = NSString(string: "~/.agent-pocket/stream-guard-lock-image.jpg").expandingTildeInPath
    if let ui = NSImage(contentsOfFile: imgPath) {
        let iv = NSView(frame: content.bounds)
        iv.wantsLayer = true
        iv.layer?.contents = ui
        iv.layer?.contentsGravity = .resizeAspectFill
        iv.autoresizingMask = [.width, .height]
        content.addSubview(iv)
        let dim = NSView(frame: content.bounds)
        dim.wantsLayer = true
        dim.layer?.backgroundColor = NSColor(calibratedWhite: 0, alpha: 0.38).cgColor
        dim.autoresizingMask = [.width, .height]
        content.addSubview(dim)
    }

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

    win.orderFrontRegardless()
}

// 锁屏遮罩期间隐藏宿主机鼠标指针（退出遮罩时由 stream_guard.kill_overlay 调 hostctl cursor show 恢复）
CGDisplayHideCursor(CGMainDisplayID())

Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { _ in
    let now = Date()
    for (i, l) in clocks.enumerated() where i < dates.count {
        l.stringValue = clockFormat.string(from: now)
        dates[i].stringValue = dateFormat.string(from: now)
    }
}

app.run()
