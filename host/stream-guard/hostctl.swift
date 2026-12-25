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
    if cmd == "unlock" {
        if !locked() { print("{\"ok\":true,\"locked\":false}"); return }
        // 唤醒屏幕并等登录窗口就绪
        let c = Process(); c.launchPath = "/usr/bin/caffeinate"; c.arguments = ["-u", "-t", "1"]; try? c.run(); c.waitUntilExit()
        usleep(1200 * 1000)
        // 先按一下触发密码框，再输入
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
                usleep(18000)
            }
        }
        usleep(150000)
        post(36, down: true); usleep(30000); post(36, down: false)
        usleep(1800 * 1000)
        let ok = !locked()
        print("{\"ok\":\(ok ? "true" : "false"),\"locked\":\(ok ? "false" : "true"),\"axTrusted\":\(AXIsProcessTrusted() ? "true" : "false")}")
        return
    }
    print("usage: stream-guard-hostctl lockstate | unlock")
}
main()
