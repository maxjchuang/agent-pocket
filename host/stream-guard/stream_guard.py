#!/usr/bin/env python3
"""Agent Pocket 宿主机串流保护:
apply W H     把主屏降到接近 W×H 的低分辨率、其它屏镜像主屏、覆盖锁屏遮罩
unlock        移除锁屏遮罩（显示配置保持）
lock          重新加上锁屏遮罩
restore       还原原始显示配置并移除遮罩
status        打印状态 JSON
"""
import base64, json, os, re, signal, subprocess, sys, time
from pathlib import Path

HOME = Path.home()
BASE = HOME / ".agent-pocket"
STATE = BASE / "stream-guard-state.json"
PIDFILE = BASE / "stream-guard-overlay.pid"
OVERLAY = BASE / "stream-guard-overlay"
HOSTCTL = BASE / "stream-guard-hostctl"
DP = "/opt/homebrew/bin/displayplacer"
LOG = BASE / "stream-guard.log"
RELOCK = BASE / "stream-guard-relock"
IMAGE_JPG = BASE / "stream-guard-lock-image.jpg"
IMAGE_B64 = BASE / "stream-guard-lock-image.b64"


def log(msg):
    try:
        with open(LOG, "a") as f:
            f.write(time.strftime("%Y-%m-%d %H:%M:%S ") + str(msg) + "\n")
    except Exception:
        pass


def list_displays():
    out = subprocess.run([DP, "list"], capture_output=True, text=True, timeout=15).stdout
    blocks, cur = [], None
    for line in out.splitlines():
        if line.startswith("Persistent screen id:"):
            if cur is not None:
                blocks.append(cur)
            cur = {"id": line.split(":", 1)[1].strip(), "modes": [], "main": False, "enabled": True,
                   "current_mode": None, "res": None, "hz": None, "origin": (0, 0), "scaling": False,
                   "rotation": 0}
            continue
        if cur is None:
            continue
        m = re.match(r"\s+mode (\d+): res:(\d+)x(\d+) hz:(\d+) color_depth:(\d+)(?: scaling:(on|off))?", line)
        if m:
            cur["modes"].append({"num": int(m.group(1)), "w": int(m.group(2)), "h": int(m.group(3)),
                                 "hz": int(m.group(4)), "scaling": m.group(6) == "on"})
            if "<-- current mode" in line:
                cur["current_mode"] = int(m.group(1))
            continue
        if line.startswith("Resolution:"):
            v = line.split(":", 1)[1].strip().split("x")
            if len(v) == 2:
                cur["res"] = (int(v[0]), int(v[1]))
        elif line.startswith("Hertz:"):
            try: cur["hz"] = int(line.split(":", 1)[1].strip())
            except Exception: pass
        elif line.startswith("Scaling:"):
            cur["scaling"] =line.split(":", 1)[1].strip() == "on"
        elif line.startswith("Rotation:"):
            try: cur["rotation"] = int(line.split(":", 1)[1].strip().split()[0])
            except Exception: pass
        elif line.startswith("Origin:"):
            mm = re.search(r"\((-?\d+),(-?\d+)\)", line)
            if mm:
                cur["origin"] = (int(mm.group(1)), int(mm.group(2)))
            if "main display" in line:
                cur["main"] = True
        elif line.startswith("Enabled:"):
            cur["enabled"] = line.split(":", 1)[1].strip() == "true"
    if cur is not None:
        blocks.append(cur)
    return blocks


def pick_mode(main, tw, th, want_hz=60):
    cw, ch = main["res"]
    cur_area = cw * ch
    pool = [m for m in main["modes"] if m["w"] * m["h"] <= cur_area]
    scaled = [m for m in pool if m["scaling"]]
    if scaled:
        pool = scaled
    if not pool:
        pool = main["modes"]

    def score(m):
        return (abs(m["w"] - tw) + abs(m["h"] - th), 0 if m["hz"] == want_hz else 1, m["w"] * m["h"])

    best = min(pool, key=score)
    # 若最接近的是当前分辨率、而当前都还没达到目标大小：往更低的选项走一档
    if best["w"] == cw and best["h"] == ch and tw * th >= cur_area:
        lower = [m for m in pool if m["w"] * m["h"] < cur_area]
        if lower:
            best = max(lower, key=lambda m: (m["w"] * m["h"], 0 if m["hz"] == want_hz else 1))
    return best


def save_state(st):
    BASE.mkdir(parents=True, exist_ok=True)
    STATE.write_text(json.dumps(st, ensure_ascii=False, indent=2))


def load_state():
    if not STATE.exists():
        return None
    try:
        return json.loads(STATE.read_text())
    except Exception:
        return None


def overlay_alive():
    try:
        pid = int(PIDFILE.read_text().strip())
        os.kill(pid, 0)
        return pid
    except Exception:
        return None


def kill_overlay():
    pid = overlay_alive()
    if pid:
        try: os.kill(pid, signal.SIGTERM)
        except Exception: pass
        for _ in range(20):
            try: os.kill(pid, 0)
            except Exception: break
            time.sleep(0.05)
    try: PIDFILE.unlink()
    except Exception: pass
    try:
        subprocess.run([str(HOSTCTL), "cursor", "show"], capture_output=True, timeout=5)
    except Exception:
        pass


def launch_overlay():
    if overlay_alive():
        return True
    if not OVERLAY.exists():
        log("overlay binary missing")
        return False
    p = subprocess.Popen([str(OVERLAY)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    PIDFILE.write_text(str(p.pid))
    time.sleep(0.5)
    return overlay_alive() is not None


def run_dp(args, label):
    log(label + " :: " + " ".join(args))
    r = subprocess.run([DP] + args, capture_output=True, text=True, timeout=25)
    log("rc=%s out=%s err=%s" % (r.returncode, r.stdout[-400:], r.stderr[-400:]))
    return r.returncode == 0


def cmd_apply(w, h):
    st = load_state()
    orig = None
    if st is not None:
        orig = st.get("original")
    relock = bool(st.get("relock")) if st else False
    if RELOCK.exists():
        relock = True
    if not orig:
        ds = list_displays()
        orig = []
        for d in ds:
            orig.append({"id": d["id"], "mode": d["current_mode"], "res": list(d["res"]), "hz": d["hz"],
                         "origin": list(d["origin"]), "rotation": d["rotation"], "scaling": d["scaling"],
                         "main": d["main"], "enabled": d["enabled"]})
    if not orig:
        print("no displays found", file=sys.stderr); return 2
    main0 = next((d for d in orig if d.get("main")), orig[0])
    # 用当前 display 列表里主屏的 modes 来选择低分辨率模式
    ds = list_displays()
    main_now = next((d for d in ds if d["id"] == main0["id"]), None) or next((d for d in ds if d.get("main")), ds[0])
    target = pick_mode(main_now, w, h, 60)
    tw, th = target["w"], target["h"]
    ids = [main_now["id"]] + [d["id"] for d in ds if d["id"] != main_now["id"] and d.get("enabled", True)]
    mirror_arg = "id:" + "+".join(ids) + f" res:{tw}x{th} scaling:{'on' if target['scaling'] else 'off'} origin:(0,0) degree:0"
    ok = run_dp([mirror_arg], "apply mirror")
    if not ok:
        # fallback：不带 scaling
        mirror_arg = "id:" + "+".join(ids) + f" res:{tw}x{th} origin:(0,0) degree:0"
        ok = run_dp([mirror_arg], "apply mirror fallback")
    if not ok:
        print("displayplacer failed", file=sys.stderr); return 1
    time.sleep(1.5)
    launch_overlay()
    st = {"original": orig, "applied": True, "target": [tw, th], "want": [w, h], "locked": overlay_alive() is not None, "relock": relock}
    save_state(st)
    print(json.dumps({"ok": True, "resolution": [tw, th], "locked": st["locked"], "displays": ids}))
    return 0


def lock_screen(password=b""):
    """锁住真正的 macOS 会话。优先用 hostctl 发 Ctrl-Cmd-Q（CGEvent），失败再退回 osascript。

    与 unlock-host 相同的 TCC 问题：手机经 app-server node 执行时 hostctl 可能 axTrusted=false。
    cmd_restore 会带上手机保存的宿主机密码；此时改用 sudo 以 root 运行 hostctl。
    """
    if host_locked():
        return True
    ax_trusted = False
    try:
        ls = subprocess.run([str(HOSTCTL), "lockstate"], capture_output=True, text=True, timeout=5).stdout.strip()
        ax_trusted = bool(json.loads(ls.splitlines()[-1]).get("axTrusted", False))
    except Exception:
        pass
    via = "direct"
    if not ax_trusted and password:
        via = "sudo-root"
        try:
            v = subprocess.run(["/usr/bin/sudo", "-S", "-p", "", "-v"], input=password + b"\n", capture_output=True, timeout=12)
            if v.returncode == 0:
                subprocess.run(["/usr/bin/sudo", "-n", str(HOSTCTL), "lock"], capture_output=True, timeout=12)
            else:
                log("lock-screen sudo validate rc=%s" % v.returncode)
        except Exception as e:
            log("lock-screen sudo error: %s" % e)
    else:
        try:
            subprocess.run([str(HOSTCTL), "lock"], capture_output=True, timeout=8)
        except Exception as e:
            log("lock-screen hostctl error: %s" % e)
    for _ in range(4):
        time.sleep(0.5)
        if host_locked():
            log("lock-screen: locked via %s" % via); return True
    try:
        subprocess.run(["/usr/bin/osascript", "-e", 'tell application "System Events" to keystroke "q" using {control down, command down}'], capture_output=True, timeout=10)
    except Exception as e:
        log("lock-screen osascript error: %s" % e)
    for _ in range(12):
        time.sleep(0.5)
        if host_locked():
            return True
    return host_locked()


def cmd_restore(b64=""):
    try:
        pw = base64.b64decode(b64) if b64 else b""
    except Exception:
        pw = b""
    st = load_state()
    kill_overlay()
    if st is None:
        if RELOCK.exists():
            lock_screen(pw)
            try: RELOCK.unlink()
            except Exception: pass
        print(json.dumps({"ok": True, "restored": False, "reason": "no state", "hostLocked": host_locked()})); return 0
    orig = st.get("original", [])
    args = []
    for d in orig:
        origin = "(%d,%d)" % (d["origin"][0], d["origin"][1])
        args.append(f"id:{d['id']} mode:{d['mode']} origin:{origin} degree:{d.get('rotation', 0)}")
    ok = run_dp(args, "restore modes")
    if not ok:
        # fallback 用 res/hz/scaling
        args = []
        for d in orig:
            origin = "(%d,%d)" % (d["origin"][0], d["origin"][1])
            args.append(f"id:{d['id']} res:{d['res'][0]}x{d['res'][1]} hz:{d['hz']} scaling:{'on' if d.get('scaling') else 'off'} origin:{origin} degree:{d.get('rotation', 0)}")
        ok = run_dp(args, "restore res fallback")
    time.sleep(1.5)
    try: STATE.unlink()
    except Exception: pass
    relock = bool(st.get("relock")) or RELOCK.exists()
    relocked = False
    if relock:
        relocked = lock_screen(pw)
        try: RELOCK.unlink()
        except Exception: pass
        log("restore: relocked=%s hostLocked=%s" % (relocked, host_locked()))
    print(json.dumps({"ok": ok, "restored": ok, "relocked": relocked, "hostLocked": host_locked()}))
    return 0 if ok else 1


def cmd_unlock():
    kill_overlay()
    st = load_state()
    if st is not None:
        st["locked"] = False
        save_state(st)
    print(json.dumps({"ok": True, "locked": False}))


def cmd_lock():
    st = load_state()
    if st is None:
        print(json.dumps({"ok": False, "error": "未进入串流保护状态"})); return 1
    ok = launch_overlay()
    if st is not None:
        st["locked"] = ok
        save_state(st)
    print(json.dumps({"ok": ok, "locked": ok}))
    return 0 if ok else 1


def cmd_reload_overlay():
    st = load_state()
    if st is None or not st.get("applied"):
        print(json.dumps({"ok": True, "locked": False, "applied": False}))
        return 0
    kill_overlay()
    ok = launch_overlay()
    st["locked"] = ok
    save_state(st)
    print(json.dumps({"ok": ok, "locked": ok, "applied": True}))
    return 0 if ok else 1


def cmd_image_reset():
    try: IMAGE_B64.unlink()
    except Exception: pass
    print(json.dumps({"ok": True})); return 0


def cmd_image_append(chunk):
    try:
        with open(IMAGE_B64, "a") as f:
            f.write(chunk)
        print(json.dumps({"ok": True, "bytes": IMAGE_B64.stat().st_size})); return 0
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)})); return 1


def cmd_image_finalize():
    try:
        raw = IMAGE_B64.read_text()
        data = base64.b64decode(raw, validate=True)
        if len(data) < 100 or data[:2] != b"\xff\xd8":
            raise Exception("not a valid JPEG (%d bytes)" % len(data))
        IMAGE_JPG.write_bytes(data)
        try: IMAGE_B64.unlink()
        except Exception: pass
        applied = bool((load_state() or {}).get("applied"))
        reloaded = False
        if applied:
            kill_overlay()
            reloaded = launch_overlay()
            st = load_state()
            if st is not None:
                st["locked"] = reloaded
                save_state(st)
        log("image-finalize: jpeg=%d bytes applied=%s reloaded=%s" % (len(data), applied, reloaded))
        print(json.dumps({"ok": True, "customImage": True, "bytes": len(data), "reloaded": reloaded, "applied": applied}))
        return 0
    except Exception as e:
        log("image-finalize error: %s" % e)
        print(json.dumps({"ok": False, "error": str(e)})); return 1


def cmd_clear_image():
    try: (BASE / "stream-guard-lock-image.jpg").unlink()
    except Exception: pass
    try: (BASE / "stream-guard-lock-image.b64").unlink()
    except Exception: pass
    return cmd_reload_overlay()


def host_locked():
    try:
        out = subprocess.run([str(HOSTCTL), "lockstate"], capture_output=True, text=True, timeout=5).stdout
        return bool(json.loads(out.strip().splitlines()[-1]).get("locked", False))
    except Exception:
        return False


def cmd_unlock_host(b64):
    """真正解锁 macOS 登录窗口：指纹已在手机通过；这里用已保存的宿主机密码通过 CGEvent 输入密码。

    手机经 Codex app-server 的 command/exec 执行本脚本，TCC 会把 Accessibility 归到
    responsible process = node。若 node 未获辅助功能权限，普通 hostctl 无法发 CGEvent
    （axTrusted=false）；此时用同一宿主机密码经 sudo 以 root 运行 hostctl（实测 root
    下 AXIsProcessTrusted=true），避免要求用户重新授权 node。
    """
    try:
        pw = base64.b64decode(b64)
    except Exception:
        print(json.dumps({"ok": False, "error": "bad password encoding"})); return 1
    try:
        was_locked = host_locked()
        ls_out = subprocess.run([str(HOSTCTL), "lockstate"], capture_output=True, text=True, timeout=5).stdout.strip()
        ax_trusted = False
        try:
            ax_trusted = bool(json.loads(ls_out.splitlines()[-1]).get("axTrusted", False))
        except Exception:
            pass
        log("unlock-host begin: locked=%s axTrusted=%s" % (was_locked, ls_out[-60:]))
        via = "direct"
        if not ax_trusted and was_locked:
            via = "sudo-root"
            v = subprocess.run(["/usr/bin/sudo", "-S", "-p", "", "-v"], input=pw + b"\n", capture_output=True, timeout=12)
            log("unlock-host sudo-validate rc=%s err=%s" % (v.returncode, (v.stderr or b"").decode("utf-8", "ignore")[-160:]))
            if v.returncode != 0:
                print(json.dumps({"ok": False, "locked": host_locked(), "hostLocked": host_locked(),
                                  "axTrusted": ax_trusted, "via": via,
                                  "error": "宿主机辅助功能权限失效，且 sudo 验证失败"})); return 1
            r = subprocess.run(["/usr/bin/sudo", "-n", str(HOSTCTL), "unlock"], input=pw, capture_output=True, timeout=30)
        else:
            r = subprocess.run([str(HOSTCTL), "unlock"], input=pw, capture_output=True, timeout=25)
        out = (r.stdout or b"").decode("utf-8", "ignore").strip().splitlines()
        log("unlock-host end: via=%s rc=%s out=%s err=%s locked_now=%s" % (via, r.returncode, (out[-1] if out else "")[:300], (r.stderr or b"").decode("utf-8", "ignore")[-300:], host_locked()))
        if out:
            try:
                j = json.loads(out[-1]); j["hostLocked"] = host_locked(); j["via"] = via
                if j.get("ok") and was_locked:
                    RELOCK.write_text(str(int(time.time())))
                    log("unlock-host: relock flag set (entered from locked state)")
                print(json.dumps(j)); return 0 if j.get("ok") else 1
            except Exception:
                pass
        ok = not host_locked()
        if ok and was_locked:
            RELOCK.write_text(str(int(time.time())))
        res = {"ok": ok, "locked": host_locked(), "hostLocked": host_locked(), "via": via}
        if not ok:
            res["error"] = "宿主机解锁失败（密码不对、sudo 失败或仍在锁屏）"
        print(json.dumps(res)); return 0 if ok else 1
    except Exception as e:
        log("unlock-host error: %s" % e)
        print(json.dumps({"ok": False, "error": str(e)})); return 1


def cmd_desktop_send(thread_id, b64):
    """把消息交给已开启调试端口的 ChatGPT 桌面版发送（用于 thread/resume 遇到 active writer 的桌面已打开会话）。"""
    script = BASE / "codex_desktop_send.mjs"
    if not script.exists():
        print(json.dumps({"ok": False, "error": "宿主机缺少 codex_desktop_send.mjs"})); return 1
    try:
        import shutil
        node = shutil.which("node") or "node"
        r = subprocess.run([node, str(script), thread_id, b64], capture_output=True, text=True, timeout=50)
        lines = (r.stdout or "").strip().splitlines()
        if lines:
            print(lines[-1]); return 0 if r.returncode == 0 else 1
        print(json.dumps({"ok": False, "error": "桌面版发送脚本无输出：" + (r.stderr or "")[-200:]})); return 1
    except Exception as e:
        print(json.dumps({"ok": False, "error": "桌面版发送失败：" + str(e)})); return 1


def cmd_dsh(argv):
    """调用 DSH 桌面版宿主 API（经 dsh-pocket 代理）；用于桌面版已打开会话的继续发送与结果轮询。"""
    script = BASE / "dsh_host_api.py"
    if not script.exists():
        print(json.dumps({"ok": False, "error": "宿主机缺少 dsh_host_api.py"})); return 1
    try:
        r = subprocess.run([sys.executable, str(script)] + argv, capture_output=True, text=True, timeout=30)
        lines = (r.stdout or "").strip().splitlines()
        if lines:
            print(lines[-1]); return 0 if r.returncode == 0 else 1
        print(json.dumps({"ok": False, "error": "DSH host API 脚本无输出：" + (r.stderr or "")[-200:]})); return 1
    except Exception as e:
        print(json.dumps({"ok": False, "error": "DSH 桌面版发送失败：" + str(e)})); return 1


def cmd_sunshine_pin(pin, timeout_s="20"):
    """把 Moonlight 生成的 PIN 自动提交给本机 Sunshine 管理页（localhost:47990）。
    这样手机端不用打开 Sunshine 网页，只需等 Moonlight 配对完成。"""
    import ssl, urllib.request, urllib.error
    try:
        cf = HOME / ".config/sunshine/web-ui-credentials.txt"
        if not cf.exists():
            raise Exception("找不到 Sunshine 管理页凭据文件 ~/.config/sunshine/web-ui-credentials.txt")
        username = password = None
        for line in cf.read_text().splitlines():
            low = line.strip().lower()
            if low.startswith("username:"):
                username = line.split(":", 1)[1].strip()
            elif low.startswith("password:"):
                password = line.split(":", 1)[1].strip()
        if not username or not password:
            raise Exception("Sunshine 管理页凭据格式不正确")
        auth = base64.b64encode((username + ":" + password).encode()).decode()
        ctx = ssl._create_unverified_context()
        base = "https://127.0.0.1:47990"

        def call(path, method="GET", data=None, token=None):
            headers = {"Authorization": "Basic " + auth}
            body = None
            if data is not None:
                headers["Content-Type"] = "application/json"
                if token:
                    headers["X-CSRF-Token"] = token
                body = json.dumps(data).encode()
            req = urllib.request.Request(base + path, data=body, headers=headers, method=method)
            try:
                with urllib.request.urlopen(req, context=ctx, timeout=8) as r:
                    raw = r.read()
                    return r.status, json.loads(raw.decode() or "{}")
            except urllib.error.HTTPError as e:
                raw = e.read()
                try:
                    j = json.loads(raw.decode() or "{}")
                except Exception:
                    j = {"error": raw.decode("utf-8", "ignore")[:200]}
                return e.code, j

        deadline = time.time() + float(timeout_s)
        pairing = None
        while time.time() < deadline:
            st, j = call("/api/pin")
            if st == 200:
                ps = j.get("pairings") or []
                if ps:
                    pairing = ps[0]
                    break
            time.sleep(0.35)
        if pairing is None:
            print(json.dumps({"ok": False, "error": "Sunshine 没有收到配对请求（请确认 Moonlight 已开始配对）"})); return 1
        st, tj = call("/api/csrf-token")
        token = tj.get("csrf_token") if isinstance(tj, dict) else None
        if not token:
            print(json.dumps({"ok": False, "error": "Sunshine 没有返回 CSRF token"})); return 1
        st, rj = call("/api/pin", "POST",
                      {"pairing_id": pairing.get("id"), "pin": pin, "name": "Agent Pocket"}, token)
        ok = st == 200 and bool(rj.get("status"))
        if ok:
            print(json.dumps({"ok": True, "pairingId": pairing.get("id"), "name": pairing.get("name", "")})); return 0
        print(json.dumps({"ok": False, "error": "Sunshine 拒绝 PIN 提交：HTTP %s %s" % (st, str(rj)[:160])})); return 1
    except Exception as e:
        print(json.dumps({"ok": False, "error": "Sunshine 自动配对失败：" + str(e)})); return 1


def cmd_codex_stats(thread_id):
    """读取 Codex rollout 里最后的 token_count，作为桌面版打开会话的 token/上下文统计回退。"""
    script = BASE / "codex_thread_stats.py"
    if not script.exists():
        print(json.dumps({"ok": False, "error": "宿主机缺少 codex_thread_stats.py"})); return 1
    try:
        r = subprocess.run([sys.executable, str(script), thread_id], capture_output=True, text=True, timeout=15)
        lines = (r.stdout or "").strip().splitlines()
        if lines:
            print(lines[-1]); return 0 if r.returncode == 0 else 1
        print(json.dumps({"ok": False, "error": "codex stats 无输出：" + (r.stderr or "")[-160:]})); return 1
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)})); return 1


def cmd_codex_image(b64path):
    """把 Codex 用户消息里的本地图片读成 base64（大图缩成 JPEG 缩略图），供手机预览。"""
    script = BASE / "codex_image.py"
    if not script.exists():
        print(json.dumps({"ok": False, "error": "宿主机缺少 codex_image.py"})); return 1
    try:
        r = subprocess.run([sys.executable, str(script), b64path], capture_output=True, text=True, timeout=30)
        lines = (r.stdout or "").strip().splitlines()
        if lines:
            print(lines[-1]); return 0 if r.returncode == 0 else 1
        print(json.dumps({"ok": False, "error": "codex image 无输出：" + (r.stderr or "")[-160:]})); return 1
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)})); return 1


def cmd_status():
    st = load_state() or {}
    print(json.dumps({"applied": bool(st.get("applied")), "locked": overlay_alive() is not None,
                      "resolution": st.get("target"), "want": st.get("want"),
                      "customImage": (BASE / "stream-guard-lock-image.jpg").exists(),
                      "hostLocked": host_locked()}))


def main():
    a = sys.argv[1:]
    if not a:
        print(__doc__); return 0
    if a[0] == "apply" and len(a) >= 3:
        return cmd_apply(int(a[1]), int(a[2]))
    if a[0] == "restore": return cmd_restore(a[1] if len(a) > 1 else "")
    if a[0] == "unlock": return cmd_unlock()
    if a[0] == "lock": return cmd_lock()
    if a[0] == "status": return cmd_status()
    if a[0] == "reload-overlay": return cmd_reload_overlay()
    if a[0] == "unlock-host" and len(a) >= 2: return cmd_unlock_host(a[1])
    if a[0] == "desktop-send" and len(a) >= 3: return cmd_desktop_send(a[1], a[2])
    if a[0] == "codex-stats" and len(a) >= 2: return cmd_codex_stats(a[1])
    if a[0] == "codex-image" and len(a) >= 2: return cmd_codex_image(a[1])
    if a[0] == "sunshine-pin" and len(a) >= 2: return cmd_sunshine_pin(a[1], a[2] if len(a) >= 3 else "20")
    if a[0] == "dsh-send" and len(a) >= 3:
        args = ["prompt", a[1], a[2]]
        if len(a) >= 4: args.append(a[3])
        return cmd_dsh(args)
    if a[0] == "dsh-sessions": return cmd_dsh(["sessions"])
    if a[0] == "dsh-catalog": return cmd_dsh(["catalog"])
    if a[0] == "dsh-select-model" and len(a) >= 4: return cmd_dsh(["set-model", a[1], a[2], a[3]])
    if a[0] == "dsh-history" and len(a) >= 2:
        args = ["history", a[1], a[2] if len(a) >= 3 else "200"]
        if len(a) >= 4: args.append(a[3])
        return cmd_dsh(args)
    if a[0] == "dsh-state" and len(a) >= 2: return cmd_dsh(["state", a[1]])
    if a[0] == "dsh-events" and len(a) >= 2: return cmd_dsh(["events", a[1], a[2] if len(a) >= 3 else "0"])
    if a[0] == "dsh-cancel" and len(a) >= 2: return cmd_dsh(["cancel", a[1]])
    if a[0] == "dsh-respond" and len(a) >= 3: return cmd_dsh(["respond", a[1], a[2]])
    if a[0] == "clear-image": return cmd_clear_image()
    if a[0] == "image-reset": return cmd_image_reset()
    if a[0] == "image-append" and len(a) >= 2: return cmd_image_append(a[1])
    if a[0] == "image-finalize": return cmd_image_finalize()
    print(__doc__); return 2


if __name__ == "__main__":
    sys.exit(main())
