#!/usr/bin/env python3
"""Read a local Codex user-attachment image and return it as base64 JSON.

Codex user messages reference screenshots as localImage.path on the host. The
Android app cannot read that host path directly, so it asks this helper through
stream_guard. Large PNGs are downscaled to a JPEG thumbnail with sips to keep
the command/exec payload small.

Usage: codex_image.py <base64(path)>
"""
import base64
import json
import subprocess
import sys
import tempfile
from pathlib import Path


def main():
    if len(sys.argv) < 2:
        print(json.dumps({"ok": False, "error": "usage: codex_image.py <base64 path>"}))
        return 0
    try:
        path = Path(base64.b64decode(sys.argv[1]).decode("utf-8"))
        if not path.is_file():
            print(json.dumps({"ok": False, "error": "图片文件不存在"}))
            return 0
        data = path.read_bytes()
        if len(data) > 600_000:
            tmp = Path(tempfile.mkdtemp()) / "thumb.jpg"
            try:
                r = subprocess.run(
                    ["/usr/bin/sips", "-Z", "1200", "-s", "format", "jpeg",
                     "-s", "formatOptions", "78", str(path), "--out", str(tmp)],
                    capture_output=True, timeout=20,
                )
                if r.returncode == 0 and tmp.exists() and tmp.stat().st_size > 0:
                    data = tmp.read_bytes()
            finally:
                try:
                    tmp.unlink()
                except Exception:
                    pass
        if len(data) > 5_000_000:
            print(json.dumps({"ok": False, "error": "图片过大，无法在手机预览"}))
            return 0
        print(json.dumps({"ok": True, "base64": base64.b64encode(data).decode("ascii"), "bytes": len(data)}))
    except Exception as e:
        print(json.dumps({"ok": False, "error": str(e)}))
    return 0


if __name__ == "__main__":
    sys.exit(main())
