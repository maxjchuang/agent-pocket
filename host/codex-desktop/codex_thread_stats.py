#!/usr/bin/env python3
"""Read the last token_count record from a Codex thread's rollout JSONL.

Used when thread/tokenUsage/updated is unavailable because the thread is open
in the desktop app (thread/resume hits the active-writer conflict). The rollout
file already contains total_token_usage / last_token_usage / model_context_window,
so the footer can still show context %, total tokens and cache hit.

Usage: codex_thread_stats.py <threadId>
Prints one JSON line with a tokenUsage object shaped like the app-server
notification's tokenUsage ({total, last, modelContextWindow}).
"""
import glob
import json
import os
import sys
from pathlib import Path

CHUNK = 256 * 1024


def find_rollout(tid):
    home = Path.home()
    roots = [home / ".codex" / "sessions", home / ".codex" / "archived_sessions"]
    paths = []
    for root in roots:
        if not root.exists():
            continue
        paths += glob.glob(str(root / "*" / "*" / "*" / ("*" + tid + "*.jsonl")))
    if not paths:
        return None
    return max(paths, key=lambda p: os.path.getmtime(p))


def last_token_info(path):
    size = os.path.getsize(path)
    pos = max(0, size - CHUNK)
    while True:
        with open(path, "rb") as f:
            f.seek(pos)
            data = f.read(size - pos)
        lines = data.split(b"\n")
        if pos > 0:
            lines = lines[1:]
        for line in reversed(lines):
            if b'"token_count"' not in line:
                continue
            try:
                o = json.loads(line)
            except Exception:
                continue
            p = o.get("payload") or {}
            if p.get("type") == "token_count" and isinstance(p.get("info"), dict):
                return p["info"]
        if pos == 0:
            return None
        pos = max(0, pos - CHUNK)


def main():
    if len(sys.argv) < 2:
        print(json.dumps({"ok": False, "error": "usage: codex_thread_stats.py <threadId>"}))
        return 0
    tid = sys.argv[1]
    try:
        path = find_rollout(tid)
        if not path:
            print(json.dumps({"ok": False, "error": "找不到该 Codex 会话的 rollout 文件"}))
            return 0
        info = last_token_info(path)
        if not info:
            print(json.dumps({"ok": False, "error": "rollout 里还没有 token_count 记录"}))
            return 0
        total = info.get("total_token_usage") or {}
        last = info.get("last_token_usage") or {}
        tu = {
            "total": {
                "inputTokens": total.get("input_tokens", 0),
                "cachedInputTokens": total.get("cached_input_tokens", 0),
                "outputTokens": total.get("output_tokens", 0),
                "totalTokens": total.get("total_tokens", 0),
            },
            "last": {
                "inputTokens": last.get("input_tokens", 0),
                "cachedInputTokens": last.get("cached_input_tokens", 0),
                "outputTokens": last.get("output_tokens", 0),
                "totalTokens": last.get("total_tokens", 0),
            },
            "modelContextWindow": info.get("model_context_window"),
        }
        print(json.dumps({"ok": True, "tokenUsage": tu, "rollout": path}))
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
