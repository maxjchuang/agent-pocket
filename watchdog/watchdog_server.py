#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Codex 监控 · 地址看门狗（devbox 端，跑在固定 IP 的 devbox 上）

公司内网里 Mac 的内网 IP 会变，devbox 的 IP 固定，所以让 devbox 当「Mac 现在在哪」的公告板：

  POST /report             Mac 上报：{"name":"mac","ip":"10.74.x.x","hostname":"…","ports":{"codex":3082,"sunshine":47990}}
  GET  /lookup?name=mac    手机查询最新地址 → {"ok":true,"ip":"…","updatedAt":…,"ageSec":…,"ports":{…}}
  POST /update             手机手动更新：{"name":"mac","ip":"…"}
  GET  /list               所有记录
  GET  /ping               健康检查（免鉴权）

除 /ping 外都要 `Authorization: Bearer <token>`（或 ?token=）。token 在首次启动时生成在同目录 token 文件里。
状态存在同目录 state.json（原子写）。只用 Python 标准库，Python 3.7+。
"""
import argparse
import ipaddress
import json
import os
import secrets
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

ROOT = os.path.dirname(os.path.abspath(__file__))
STATE_FILE = os.path.join(ROOT, "state.json")
TOKEN_FILE = os.path.join(ROOT, "token")

LOCK = threading.Lock()
TOKEN = ""


def ensure_token():
    global TOKEN
    if os.path.exists(TOKEN_FILE):
        with open(TOKEN_FILE) as f:
            TOKEN = f.read().strip()
    if not TOKEN:
        TOKEN = secrets.token_urlsafe(18)
        with open(TOKEN_FILE, "w") as f:
            f.write(TOKEN)
        os.chmod(TOKEN_FILE, 0o600)


def load_state():
    try:
        with open(STATE_FILE) as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def save_state(state):
    tmp = STATE_FILE + ".tmp"
    with open(tmp, "w") as f:
        json.dump(state, f, ensure_ascii=False, indent=2)
    os.replace(tmp, STATE_FILE)


def valid_ip(ip):
    """只收私网 IPv4（10/172.16/192.168），挡掉 127.0.0.1、169.254 之类。"""
    try:
        addr = ipaddress.ip_address(str(ip).strip())
    except Exception:
        return None
    if addr.version != 4 or not addr.is_private or addr.is_loopback or addr.is_link_local:
        return None
    return str(addr)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "CodexWatchdog/1.0"

    def log_message(self, fmt, *args):
        print("%s %s" % (time.strftime("%H:%M:%S"), fmt % args), flush=True)

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _authed(self):
        auth = self.headers.get("Authorization", "")
        if auth.startswith("Bearer ") and auth[7:].strip() == TOKEN:
            return True
        qs = parse_qs(urlparse(self.path).query)
        return (qs.get("token") or [""])[0] == TOKEN

    def _read_body(self):
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = 0
        raw = self.rfile.read(length) if length > 0 else b"{}"
        try:
            return json.loads(raw.decode("utf-8") or "{}")
        except Exception:
            return None

    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path
        qs = parse_qs(parsed.query)
        if path == "/ping":
            return self._json({"ok": True, "service": "codex-monitor-watchdog", "time": int(time.time())})
        if not self._authed():
            return self._json({"ok": False, "error": "unauthorized"}, 401)
        if path == "/lookup":
            name = (qs.get("name") or ["mac"])[0]
            with LOCK:
                state = load_state()
            rec = state.get(name)
            if not rec:
                return self._json({"ok": False, "error": "no record for %s" % name}, 404)
            out = dict(rec)
            out["ok"] = True
            out["name"] = name
            out["ageSec"] = int(time.time() - rec.get("updatedAt", 0))
            return self._json(out)
        if path == "/list":
            with LOCK:
                state = load_state()
            now = int(time.time())
            rows = []
            for name, rec in state.items():
                r = dict(rec)
                r["name"] = name
                r["ageSec"] = int(now - rec.get("updatedAt", 0))
                rows.append(r)
            return self._json({"ok": True, "records": rows, "now": now})
        return self._json({"ok": False, "error": "not found"}, 404)

    def do_POST(self):
        path = urlparse(self.path).path
        if not self._authed():
            return self._json({"ok": False, "error": "unauthorized"}, 401)
        body = self._read_body()
        if body is None or not isinstance(body, dict):
            return self._json({"ok": False, "error": "bad json"}, 400)
        if path == "/report":
            name = str(body.get("name") or "mac").strip()[:40] or "mac"
            ip = valid_ip(body.get("ip"))
            if not ip:
                return self._json({"ok": False, "error": "invalid ip"}, 400)
            ports = {}
            if isinstance(body.get("ports"), dict):
                for k, v in body["ports"].items():
                    try:
                        pv = int(v)
                    except Exception:
                        continue
                    if 1 <= pv <= 65535:
                        ports[str(k)[:20]] = pv
            rec = {
                "ip": ip,
                "hostname": str(body.get("hostname") or "")[:80],
                "ports": ports,
                "updatedAt": int(time.time()),
                "source": "mac",
            }
            with LOCK:
                state = load_state()
                state[name] = rec
                save_state(state)
            print("report %s -> %s" % (name, ip), flush=True)
            return self._json({"ok": True, "name": name, "ip": ip, "updatedAt": rec["updatedAt"]})
        if path == "/update":
            name = str(body.get("name") or "mac").strip()[:40] or "mac"
            ip = valid_ip(body.get("ip"))
            if not ip:
                return self._json({"ok": False, "error": "invalid ip"}, 400)
            with LOCK:
                state = load_state()
                old = state.get(name) or {}
                rec = {
                    "ip": ip,
                    "hostname": old.get("hostname") or "",
                    "ports": old.get("ports") or {},
                    "updatedAt": int(time.time()),
                    "source": "phone",
                }
                state[name] = rec
                save_state(state)
            print("update %s -> %s (phone)" % (name, ip), flush=True)
            return self._json({"ok": True, "name": name, "ip": ip, "updatedAt": rec["updatedAt"]})
        return self._json({"ok": False, "error": "not found"}, 404)


def main():
    ap = argparse.ArgumentParser(description="Codex 监控地址看门狗")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=3090)
    args = ap.parse_args()
    ensure_token()
    httpd = ThreadingHTTPServer((args.host, args.port), Handler)
    print("codex-monitor-watchdog listening on %s:%d" % (args.host, args.port), flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    main()
