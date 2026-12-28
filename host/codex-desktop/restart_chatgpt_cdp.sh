#!/bin/bash
# Restart ChatGPT desktop with the local CDP debugging port used by Agent Pocket's
# fallback sender for threads that are already open in the desktop app.
set -e
osascript -e 'tell application "ChatGPT" to quit' >/dev/null 2>&1 || true
for i in $(seq 1 20); do
  if ! pgrep -f "/Applications/ChatGPT.app/Contents/MacOS/ChatGPT" >/dev/null; then break; fi
  sleep 0.5
done
open -a /Applications/ChatGPT.app --args --remote-debugging-port=9222
echo "ChatGPT relaunched with --remote-debugging-port=9222"
