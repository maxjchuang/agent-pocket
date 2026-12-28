import AppKit
import CoreGraphics
import ApplicationServices
import Foundation

func locked() -> Bool {
    if let d = CGSessionCopyCurrentDictionary() as? [String: Any] {
        return (d["CGSSessionScreenIsLocked"] as? Bool) ?? false
    }
    return false
}

func main() {
    let args = CommandLine.arguments
    let cmd = args.count > 1 ? args[1] : "lockstate"
    if cmd == "lockstate" {
        let out: [String: Any] = ["locked": locked(), "axTrusted": AXIsProcessTrusted()]
        let data = try! JSONSerialization.data(withJSONObject: out)
        print(String(data: data, encoding: .utf8)!)
        return
    }
    if cmd == "lock" {
        if locked() { print("{\"ok\":true,\"locked\":true,\"already\":true}"); return }
        // 系统锁屏快捷键 Ctrl-Cmd-Q（US 键位 Q = 12）
        let src = CGEventSource(stateID: .hidSystemState)
        if let down = CGEvent(keyboardEventSource: src, virtualKey: 12, keyDown: true) {
            down.flags = [.maskCommand, .maskControl]
            down.post(tap: .cghidEventTap)
        }
        usleep(40000)
        if let up = CGEvent(keyboardEventSource: src, virtualKey: 12, keyDown: false) {
            up.flags = [.maskCommand, .maskControl]
            up.post(tap: .cghidEventTap)
        }
        usleep(900 * 1000)
        print("{\"ok\":\(locked() ? "true" : "false"),\"locked\":\(locked() ? "true" : "false")}")
        return
    }
    if cmd == "cursor" {
        let show = args.count > 2 && args[2] == "show"
        let err = show ? CGDisplayShowCursor(CGMainDisplayID()) : CGDisplayHideCursor(CGMainDisplayID())
        print("{\"ok\":\(err == .success ? "true" : "false"),\"shown\":\(show ? "true" : "false")}")
        return
    }
    if cmd == "unlock" {
        if !locked() { print("{\"ok\":true,\"locked\":false,\"note\":\"already unlocked\"}"); return }
        // 唤醒屏幕并等登录窗口就绪
        let c = Process(); c.launchPath = "/usr/bin/caffeinate"; c.arguments = ["-u", "-t", "1"]; try? c.run(); c.waitUntilExit()
        usleep(1600 * 1000)
        func post(_ code: CGKeyCode, down: Bool) {
            if let e = CGEvent(keyboardEventSource: nil, virtualKey: code, keyDown: down) { e.post(tap: .cghidEventTap) }
        }
        let data = FileHandle.standardInput.readDataToEndOfFile()
        let pw = String(data: data, encoding: .utf8)?.replacingOccurrences(of: "\n", with: "") ?? ""
        let utf16 = Array(pw.utf16)
        if !utf16.isEmpty {
            // 每个字符作为 Unicode 键盘事件
            for u in utf16 {
                var ch = u
                if let e = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: true) {
                    e.keyboardSetUnicodeString(stringLength: 1, unicodeString: &ch); e.post(tap: .cghidEventTap)
                }
                if let e = CGEvent(keyboardEventSource: nil, virtualKey: 0, keyDown: false) {
                    e.keyboardSetUnicodeString(stringLength: 1, unicodeString: &ch); e.post(tap: .cghidEventTap)
                }
                usleep(22000)
            }
        }
        // 等输入法/字段稳定，然后提交；若仍在锁屏则在几秒后补按 Return / 小键盘 Enter（可能是输入法组合态或登录慢）
        usleep(600 * 1000)
        post(36, down: true); usleep(35000); post(36, down: false)
        var ok = !locked()
        let deadline = Date().addingTimeInterval(14)
        var tries = 0
        while !ok && Date() < deadline {
            usleep(350 * 1000)
            tries += 1
            ok = !locked()
            if !ok && (tries == 4 || tries == 9) { post(36, down: true); usleep(35000); post(36, down: false) }
            if !ok && tries == 14 { post(76, down: true); usleep(35000); post(76, down: false) }
        }
        print("{\"ok\":\(ok ? "true" : "false"),\"locked\":\(ok ? "false" : "true"),\"tries\":\(tries),\"axTrusted\":\(AXIsProcessTrusted() ? "true" : "false")}")
        return
    }
    print("usage: stream-guard-hostctl lockstate | unlock")
}
main()
