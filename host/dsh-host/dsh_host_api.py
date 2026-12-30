#!/usr/bin/env python3
"""Send to a DSH session that is already owned by the running DSH desktop host.

`dsh --profile acp` (Agent Pocket's normal DSH transport) cannot resume such a
session: the desktop host holds the exclusive write handle. The DSH host's own
Web API (the same one the DSH GUI uses) *can* prompt the live session, and its
session/events history lets us mirror the resulting assistant/tool output back
into Agent Pocket. dsh-pocket's loopback proxy (127.0.0.1:3081) authenticates
us to the host without needing the desktop's private in-memory credential.

Usage:
  dsh_host_api.py prompt <sessionId> <base64 text>
  dsh_host_api.py state  <sessionId>
  dsh_host_api.py events <sessionId> <afterSeq>
  dsh_host_api.py cancel <sessionId>
Prints one JSON line: {"ok": true, ...} or {"ok": false, "error": "..."}.
"""
import base64
import fcntl
import http.cookiejar
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

PORT = int(os.environ.get("DSH_POCKET_PORT", "3081"))
BASE = f"http://127.0.0.1:{PORT}"
HOME = pathlib.Path.home()
TOKEN_FILE = HOME / ".dsh" / "dsh-pocket" / "token-lan"
COOKIE_FILE = HOME / ".agent-pocket" / "dsh-pocket-cookies.txt"
REMOTE_PENDING = HOME / ".agent-pocket" / "dsh-remote-pending.json"
REMOTE_REPLIES = HOME / ".agent-pocket" / "dsh-remote-replies.json"
REMOTE_PID = HOME / ".agent-pocket" / "dsh-remote-events.pid"
REMOTE_LOCK = HOME / ".agent-pocket" / "dsh-remote-events.lock"


class ApiError(Exception):
    pass


def make_opener():
    jar = http.cookiejar.MozillaCookieJar(str(COOKIE_FILE))
    try:
        jar.load(ignore_discard=True, ignore_expires=True)
    except Exception:
        pass
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    return opener, jar


def has_host_cookie(jar):
    return any(c.name.startswith("dsh-auth-") for c in jar)


def save_cookies(jar):
    try:
        COOKIE_FILE.parent.mkdir(parents=True, exist_ok=True)
        jar.save(ignore_discard=True, ignore_expires=True)
        os.chmod(COOKIE_FILE, 0o600)
    except Exception:
        pass


def authenticate(opener, jar):
    """Get the host auth cookie the same way a dsh-pocket browser visitor does."""
    try:
        jar.clear()
    except Exception:
        pass
    try:
        opener.open(BASE + "/", timeout=8).read()
    except urllib.error.HTTPError:
        pass
    if has_host_cookie(jar):
        save_cookies(jar)
        return
    # If LAN auth is enabled on dsh-pocket, exchange its LAN token for a cookie.
    try:
        tok = TOKEN_FILE.read_text().strip()
    except Exception:
        tok = ""
    if tok:
        try:
            opener.open(BASE + "/?token=" + urllib.parse.quote(tok), timeout=8).read()
        except urllib.error.HTTPError:
            pass
    if not has_host_cookie(jar):
        raise ApiError("无法通过 dsh-pocket 代理认证到 DSH（请确认 DSH 桌面版在运行且手机访问代理开启）")
    save_cookies(jar)


def rpc(opener, jar, method, args):
    body = {
        "type": "client-request",
        "rpcId": str(uuid.uuid4()),
        "method": method,
        "payload": {"args": args},
    }
    req = urllib.request.Request(
        BASE + "/api/" + method,
        data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        raw = opener.open(req, timeout=20).read()
    except urllib.error.HTTPError as e:
        if e.code in (401, 403, 503) and not getattr(rpc, "_retried", False):
            # Host restarted / cookie expired: redo the dsh-pocket login handshake once.
            rpc._retried = True
            try:
                authenticate(opener, jar)
                return rpc(opener, jar, method, args)
            finally:
                rpc._retried = False
        raise ApiError(f"DSH host API HTTP {e.code}（{method}）")
    except Exception as e:
        raise ApiError(f"连接 DSH 桌面版失败（{BASE}）：{e}")
    try:
        data = json.loads(raw)
    except Exception:
        raise ApiError(f"DSH host API 返回非 JSON（{method}）")
    res = data.get("result")
    if not isinstance(res, dict):
        raise ApiError(f"DSH host API 返回异常（{method}）")
    if not res.get("ok"):
        err = res.get("error") or {}
        msg = err.get("message") or "DSH host API 调用失败"
        details = err.get("details")
        if details:
            msg = f"{msg}：{details}"
        raise ApiError(str(msg))
    return res.get("value")


def message_from_assistant(seq, msg):
    out = []
    content = msg.get("content") if isinstance(msg, dict) else None
    if not isinstance(content, list):
        return out
    for i, part in enumerate(content):
        if not isinstance(part, dict):
            continue
        typ = part.get("type")
        text = part.get("text")
        if typ == "text" and isinstance(text, str) and text.strip():
            out.append({"id": f"h{seq}-t{i}", "role": "agent", "text": text})
        elif typ == "reasoning" and isinstance(text, str) and text.strip():
            out.append({"id": f"h{seq}-r{i}", "role": "thought", "text": text})
    return out


def events_after(opener, jar, sid, after_seq, include_user=False, max_messages=200, before_seq=None,
                 records=None, has_more=None, cursor_override=None):
    if records is None:
        req = {
            "address": {"kind": "session", "sessionId": sid},
            "maxMessages": max_messages,
        }
        if before_seq is not None:
            req["beforeSeq"] = before_seq
        value = rpc(opener, jar, "session/events", {"request": req})
        records = value.get("records") or []
        has_more_val = bool(value.get("hasMore"))
        cursor_val = value.get("cursor")
    else:
        has_more_val = bool(has_more)
        cursor_val = cursor_override
    seqs = []
    for rec in records:
        if isinstance(rec, dict) and isinstance(rec.get("event"), dict):
            try: seqs.append(int(rec["event"].get("seq")))
            except Exception: pass
    messages = []
    tools = {}
    for rec in records:
        if not isinstance(rec, dict) or rec.get("type") != "event":
            continue
        ev = rec.get("event") or {}
        try:
            seq = int(ev.get("seq"))
        except Exception:
            continue
        if seq <= after_seq:
            continue
        typ = ev.get("type")
        data = ev.get("data") or {}
        if typ == "user/message":
            if include_user:
                src = data.get("source") or {}
                # 只显示真正的用户发言；agent-instructions/runtime-context/time-context 等
                # 都是 DSH 注入的 <system-reminder>，不能当成用户消息铺在历史里。
                if not isinstance(src, dict) or src.get("kind") != "user":
                    continue
                texts = []
                images = []
                for part in (data.get("content") or []):
                    if not isinstance(part, dict):
                        continue
                    pt = part.get("type")
                    if pt == "text":
                        t = str(part.get("text") or "")
                        if t.strip():
                            texts.append(t)
                    elif pt == "image":
                        texts.append("[图片]")
                        att = part.get("attachment")
                        try:
                            av = rpc(opener, jar, "session/attachment", {"request": {"sessionId": sid, "attachment": att}})
                            raw = av.get("data") or ""
                            mt = (att.get("mediaType") if isinstance(att, dict) else None) or "image/png"
                            if raw:
                                images.append("data:%s;base64,%s" % (mt, raw))
                        except Exception:
                            pass
                text = "\n".join(texts).strip()
                if text or images:
                    msg = {"id": f"h{seq}-u0", "role": "user", "text": text}
                    if images:
                        msg["images"] = images
                    messages.append(msg)
        elif typ == "assistant/message":
            messages.extend(message_from_assistant(seq, data.get("message")))
        elif typ == "tool/call":
            call_id = data.get("callId") or ""
            name = data.get("name") or "tool"
            args = data.get("arguments") or ""
            if not isinstance(args, str):
                args = json.dumps(args, ensure_ascii=False, indent=2)
            if call_id:
                msg = {"id": "tool:" + str(call_id), "role": "tool", "text": str(name),
                       "detail": args, "status": "in_progress"}
                tools[str(call_id)] = msg
                messages.append(msg)
        elif typ == "tool/result":
            m = data.get("message") or {}
            call_id = m.get("toolCallId") or ""
            texts = []
            for part in (m.get("content") or []):
                if isinstance(part, dict) and part.get("type") == "text":
                    texts.append(str(part.get("text") or ""))
            detail = "\n".join(t for t in texts if t)
            status = "failed" if m.get("isError") is True else "completed"
            if call_id and str(call_id) in tools:
                tools[str(call_id)]["detail"] = detail or tools[str(call_id)].get("detail", "")
                tools[str(call_id)]["status"] = status
            elif call_id:
                msg = {"id": "tool:" + str(call_id), "role": "tool", "text": "工具",
                       "detail": detail, "status": status}
                tools[str(call_id)] = msg
                messages.append(msg)
        # user/message is deliberately skipped: the Android app already echoes the
        # optimistic user message, and host-side user events would duplicate it.
    return {"ok": True, "cursor": cursor_val, "messages": messages,
            "hasMore": has_more_val, "oldestSeq": min(seqs) if seqs else None}


def history_local(sid, max_messages=200, before_seq=None):
    """Fallback history when the DSH desktop host is not running: read its durable zstd log directly."""
    import glob
    import subprocess
    paths = glob.glob(os.path.expanduser("~/.dsh/sessions/*/" + sid + "/session.v4.jsonl.zstd"))
    if not paths:
        raise ApiError("找不到本地会话日志：" + sid)
    relevant = {"user/message", "assistant/message", "tool/call", "tool/result"}
    events = []
    cursor = None
    p = subprocess.Popen(["zstd", "-dc", paths[0]], stdout=subprocess.PIPE,
                         stderr=subprocess.DEVNULL, text=True)
    try:
        for line in p.stdout:
            try:
                ev = json.loads(line)
            except Exception:
                continue
            if not isinstance(ev, dict):
                continue
            seq = None
            try:
                seq = int(ev.get("seq"))
                cursor = seq if cursor is None or seq > cursor else cursor
            except Exception:
                pass
            if ev.get("type") not in relevant:
                continue
            if before_seq is not None and seq is not None and seq >= before_seq:
                continue
            events.append(ev)
    finally:
        try:
            p.stdout.close(); p.wait(timeout=5)
        except Exception:
            try: p.kill()
            except Exception: pass
    has_more = len(events) > max_messages
    if max_messages and len(events) > max_messages:
        events = events[-max_messages:]
    records = [{"type": "event", "event": ev} for ev in events]
    return records, has_more, cursor


def list_sessions(opener, jar):
    """列出 DSH 桌面版的顶层未归档会话（包含当前活跃/被桌面版独占的会话）。

    ACP session/list 会过滤掉 ctx.sessions 中已加载的会话，因此桌面版当前打开的
    “CodeX 桌面版监控插件”不会出现在 Agent Pocket 的 ACP 列表里；这里用 DSH host
    的 session/list 补齐，并按 workspace.json 的 archivedSessionIds 过滤归档项。
    """
    value = rpc(opener, jar, "session/list", {"_request": {}})
    items = value.get("items") or []
    archived = set()
    try:
        ws = json.loads((HOME / ".dsh" / "storages" / "workspace.json").read_text())
        archived = set((ws.get("global") or {}).get("archivedSessionIds") or [])
    except Exception:
        pass
    out = []
    for it in items:
        sid = it.get("sessionId") or ""
        if not sid or sid in archived or it.get("blank") is True:
            continue
        pv = ((it.get("projections") or {}).get("values") or {})
        if pv.get("subagent"):
            continue
        ms = pv.get("modelSelection") or {}
        m = ms.get("next") or ms.get("lastUsed") or {}
        out.append({
            "id": sid,
            "cwd": it.get("cwd") or "",
            "title": pv.get("title") or "",
            "model": m.get("model") or "",
            "provider": m.get("provider") or "",
            "running": bool(it.get("running")),
            "updatedAt": int(it.get("updatedAt") or 0),
        })
    return {"ok": True, "sessions": out}


def session_info(opener, jar, sid):
    """Read context occupancy and selected model from DSH projections (host history has no ACP usage updates)."""
    try:
        v = rpc(opener, jar, "session/projections", {"request": {"sessionId": sid}})
        pv = v.get("values") or {}
        cp = pv.get("contextPressure") or {}
        ms = pv.get("modelSelection") or {}
        m = ms.get("next") or ms.get("lastUsed") or {}
        used = cp.get("pressureTokens")
        if used is None:
            used = cp.get("projectedTokens")
        size = cp.get("contextWindow")
        out = {"model": m.get("model") or "", "provider": m.get("provider") or ""}
        if isinstance(used, (int, float)) and isinstance(size, (int, float)) and size > 0:
            out["usage"] = "%d/%d" % (int(used), int(size))
        return out
    except Exception:
        return {}


def _websocket_python():
    """Pick an installed Python that can import websockets; the app's guard may run under Homebrew Python."""
    candidates = [sys.executable]
    for c in (HOME / ".browser-use-env/bin/python3", pathlib.Path("/opt/homebrew/bin/python3"),
              pathlib.Path("/usr/local/bin/python3"), pathlib.Path("/usr/bin/python3")):
        c = str(c)
        if c not in candidates:
            candidates.append(c)
    for py in candidates:
        try:
            if not os.path.exists(py):
                continue
            r = subprocess.run([py, "-c", "import websockets"], stdout=subprocess.DEVNULL,
                               stderr=subprocess.DEVNULL, timeout=5)
            if r.returncode == 0:
                return py
        except Exception:
            pass
    return sys.executable


def ensure_watcher():
    """Start the owner-client waterfall bridge once; it answers approvals/questions queued by respond."""
    try:
        script = HOME / ".agent-pocket" / "dsh_remote_events.py"
        if not script.exists():
            return
        with open(REMOTE_LOCK, "a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            try:
                pid = int(REMOTE_PID.read_text().strip())
                os.kill(pid, 0)
                cmd = subprocess.run(["ps", "-p", str(pid), "-o", "command="],
                                     capture_output=True, text=True, timeout=5).stdout
                if "dsh_remote_events.py" in cmd:
                    return
            except Exception:
                pass
            log = open(HOME / ".agent-pocket" / "dsh-remote-events.log", "a")
            p = subprocess.Popen([_websocket_python(), str(script)], stdin=subprocess.DEVNULL,
                                 stdout=log, stderr=log, start_new_session=True)
            REMOTE_PID.write_text(str(p.pid))
            try:
                REMOTE_REPLIES.write_text("[]")
            except Exception:
                pass
    except Exception:
        pass


def read_remote_pending(session_id=None):
    try:
        with open(REMOTE_PENDING) as f:
            events = (json.load(f).get("events") or {})
        out = list(events.values())
        if session_id is not None:
            out = [e for e in out if e.get("sessionId") == session_id]
        return out
    except Exception:
        return []


def queue_remote_reply(event_id, value):
    with open(REMOTE_LOCK, "a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        try:
            with open(REMOTE_REPLIES) as f:
                replies = json.load(f)
            if not isinstance(replies, list):
                replies = []
        except Exception:
            replies = []
        replies.append({"eventId": event_id, "value": value})
        tmp = str(REMOTE_REPLIES) + ".tmp." + str(os.getpid())
        with open(tmp, "w") as f:
            json.dump(replies, f, ensure_ascii=False)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, REMOTE_REPLIES)


def main(argv):
    if len(argv) < 2:
        print(json.dumps({"ok": False, "error": "usage: dsh_host_api.py prompt|sessions|state|events|history|cancel ..."}))
        return 0
    cmd = argv[1]
    ensure_watcher()
    try:
        opener, jar = make_opener()
        if not has_host_cookie(jar):
            authenticate(opener, jar)
        if cmd == "prompt":
            sid, b64 = argv[2], argv[3]
            text = base64.b64decode(b64).decode("utf-8")
            content = []
            if text.strip():
                content.append({"type": "text", "text": text})
            if len(argv) > 4 and argv[4]:
                try:
                    urls = json.loads(base64.b64decode(argv[4]).decode("utf-8"))
                    for url in urls:
                        if isinstance(url, str) and url.startswith("data:") and ";base64," in url:
                            mime = url[5:].split(";base64,", 1)[0]
                            data = url.split(";base64,", 1)[1]
                            if mime and data:
                                content.append({"type": "image", "mediaType": mime, "data": data})
                except Exception:
                    pass
            if not content:
                print(json.dumps({"ok": False, "error": "prompt content is empty"}))
                return 0
            value = rpc(opener, jar, "session/prompt", {
                "request": {
                    "requestId": str(uuid.uuid4()),
                    "sessionId": sid,
                    "mode": "queue",
                    "content": content,
                }
            })
            print(json.dumps({"ok": True, "accepted": bool(value.get("accepted")) if isinstance(value, dict) else True}))
        elif cmd == "sessions":
            print(json.dumps(list_sessions(opener, jar)))
        elif cmd == "catalog":
            print(json.dumps({"ok": True, "catalog": rpc(opener, jar, "models/catalog", {})}))
        elif cmd == "set-model":
            sid, provider, model = argv[2], argv[3], argv[4]
            value = rpc(opener, jar, "session/selectModel", {"request": {
                "sessionId": sid, "provider": provider, "model": model,
            }})
            print(json.dumps({"ok": True, "selected": value.get("selected") if isinstance(value, dict) else None}))
        elif cmd == "state":
            sid = argv[2]
            value = rpc(opener, jar, "session/state", {"request": {"sessionId": sid}})
            print(json.dumps({
                "ok": True,
                "running": bool(value.get("running")),
                "active": bool(value.get("active")),
                "cursor": value.get("cursor"),
                "pending": value.get("pendingInput") or [],
                "remotePending": read_remote_pending(sid),
            }))
        elif cmd == "events":
            sid = argv[2]
            after = int(argv[3]) if len(argv) > 3 else 0
            print(json.dumps(events_after(opener, jar, sid, after)))
        elif cmd == "history":
            sid = argv[2]
            n = int(argv[3]) if len(argv) > 3 else 200
            before = int(argv[4]) if len(argv) > 4 else None
            try:
                out = events_after(opener, jar, sid, -1, include_user=True, max_messages=n, before_seq=before)
            except Exception:
                recs, more, cur = history_local(sid, n, before)
                out = events_after(opener, jar, sid, -1, include_user=True, max_messages=n,
                                   records=recs, has_more=more, cursor_override=cur)
                out["localFallback"] = True
            out.update(session_info(opener, jar, sid))
            print(json.dumps(out))
        elif cmd == "history-local":
            sid = argv[2]
            n = int(argv[3]) if len(argv) > 3 else 200
            before = int(argv[4]) if len(argv) > 4 else None
            recs, more, cur = history_local(sid, n, before)
            out = events_after(opener, jar, sid, -1, include_user=True, max_messages=n,
                               records=recs, has_more=more, cursor_override=cur)
            out["localFallback"] = True
            print(json.dumps(out))
        elif cmd == "respond":
            eid = argv[2]
            value = json.loads(base64.b64decode(argv[3]).decode("utf-8"))
            ensure_watcher()
            queue_remote_reply(eid, value)
            print(json.dumps({"ok": True, "queued": True, "eventId": eid}))
        elif cmd == "cancel":
            sid = argv[2]
            value = rpc(opener, jar, "session/cancel", {"request": {"sessionId": sid}})
            print(json.dumps({"ok": True, "accepted": bool(value.get("accepted")) if isinstance(value, dict) else True}))
        else:
            print(json.dumps({"ok": False, "error": "unknown command: " + cmd}))
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)}))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
