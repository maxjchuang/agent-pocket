#!/usr/bin/env python3
"""Long-lived bridge between DSH owner-client Remote Events and Agent Pocket.

DSH forwards approval/question requests as scoped *waterfall* events to the
owner client's `$events` stream. A normal DSH host API call cannot answer them.
This process holds that stream open, records pending approval/question requests
for `dsh_host_api.py state`, and posts answers queued by
`dsh_host_api.py respond` to `/api/$events/result` with the live clientId.
"""
import base64
import http.cookiejar
import importlib.util
import json
import os
import pathlib
import subprocess
import sys
import time
from pathlib import Path

BASE = pathlib.Path.home() / ".agent-pocket"
PENDING = BASE / "dsh-remote-pending.json"
REPLIES = BASE / "dsh-remote-replies.json"
LOG = BASE / "dsh-remote-events.log"


def log(msg):
    try:
        with open(LOG, "a") as f:
            f.write(time.strftime("%Y-%m-%d %H:%M:%S ") + str(msg) + "\n")
    except Exception:
        pass


def read_json(path, default):
    try:
        with open(path) as f:
            return json.load(f)
    except Exception:
        return default


def write_json(path, value):
    try:
        tmp = str(path) + ".tmp." + str(os.getpid())
        with open(tmp, "w") as f:
            json.dump(value, f, ensure_ascii=False)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    except Exception as e:
        log("write_json %s failed: %s" % (path, e))


def load_helper():
    script = Path(__file__).with_name("dsh_host_api.py")
    spec = importlib.util.spec_from_file_location("dsh_host_api_for_events", str(script))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def post_reply(helper, opener, jar, client_id, event_id, value):
    result = {
        "clientId": client_id,
        "eventId": event_id,
        "outcome": {"kind": "result", "value": value},
    }
    helper.rpc(opener, jar, "$events/result", result)


def main():
    helper = load_helper()
    try:
        opener, jar = helper.make_opener()
        if not helper.has_host_cookie(jar):
            helper.authenticate(opener, jar)
    except Exception as e:
        log("auth failed: %s" % e)
        return 1
    cookie = "; ".join("%s=%s" % (c.name, c.value) for c in jar)
    if not cookie:
        log("no cookie")
        return 1

    from websockets.sync.client import connect

    while True:
        try:
            with connect(
                "ws://127.0.0.1:%s/api/remote.mux" % getattr(helper, "PORT", 3081),
                additional_headers={"Cookie": cookie},
                open_timeout=5,
                max_size=20_000_000,
            ) as ws:
                ws.send(json.dumps({
                    "type": "open",
                    "streamId": "dsh-events",
                    "endpoint": "$events",
                    "payload": {"args": {}},
                }))
                pending = {"clientId": None, "events": {}}
                write_json(PENDING, pending)
                log("connected")
                while True:
                    raw = None
                    try:
                        raw = ws.recv(timeout=0.2)
                    except TimeoutError:
                        raw = None
                    except Exception:
                        # A closed websocket is retried by the outer loop.
                        raise
                    if raw is not None:
                        try:
                            outer = json.loads(raw)
                        except Exception:
                            continue
                        if not isinstance(outer, dict):
                            continue
                        val = outer.get("value") if outer.get("type") == "item" else None
                        if isinstance(val, dict):
                            typ = val.get("type")
                            if typ == "ready":
                                pending["clientId"] = val.get("clientId")
                                write_json(PENDING, pending)
                                log("ready %s" % pending["clientId"])
                            elif typ == "waterfall":
                                event = val.get("event")
                                eid = val.get("eventId")
                                if event in ("approval/request", "user-questions/request") and eid:
                                    pending["events"][eid] = {
                                        "eventId": eid,
                                        "event": event,
                                        "sessionId": val.get("agentId") or "",
                                        "request": val.get("request") or {},
                                        "createdAt": time.time(),
                                    }
                                    write_json(PENDING, pending)
                                    log("pending %s %s" % (event, eid))
                            elif typ == "cancel":
                                eid = val.get("eventId")
                                if eid and eid in pending["events"]:
                                    del pending["events"][eid]
                                    write_json(PENDING, pending)
                                    log("cancelled %s" % eid)

                    # Answer queued requests. A reply is dropped if the event is
                    # gone (cancelled / from an old connection) or after posting.
                    replies = read_json(REPLIES, [])
                    if replies:
                        remaining = []
                        changed = False
                        for rep in replies:
                            if not isinstance(rep, dict):
                                changed = True
                                continue
                            eid = rep.get("eventId")
                            if not eid or eid not in pending["events"]:
                                changed = True
                                continue
                            cid = pending.get("clientId")
                            if not cid:
                                remaining.append(rep)
                                continue
                            try:
                                post_reply(helper, opener, jar, cid, eid, rep.get("value"))
                                del pending["events"][eid]
                                write_json(PENDING, pending)
                                changed = True
                                log("answered %s" % eid)
                            except Exception as e:
                                log("answer %s failed: %s" % (eid, e))
                                remaining.append(rep)
                        if changed or remaining != replies:
                            write_json(REPLIES, remaining)
        except TimeoutError:
            continue
        except Exception as e:
            log("connection failed: %s" % e)
            write_json(PENDING, {"clientId": None, "events": {}})
            time.sleep(1)


if __name__ == "__main__":
    sys.exit(main())
