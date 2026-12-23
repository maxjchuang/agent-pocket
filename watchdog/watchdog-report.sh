#!/bin/zsh
# 把 Mac 当前内网 IP 报给 devbox 上的地址看门狗（每分钟一次，IP 没变也报——更新时间就是 Mac 的在线心跳）。
# 配置：~/.config/codex-monitor/watchdog.conf（url / name），口令复用 ~/.codex-monitor/app-token。
CONF="$HOME/.config/codex-monitor/watchdog.conf"
[ -f "$CONF" ] || exit 0
source "$CONF"
[ -n "$url" ] || exit 0
[ -n "$name" ] || name="mac"
TOKEN=$(cat "$HOME/.codex-monitor/app-token" 2>/dev/null)
IP=$(ipconfig getifaddr en0 2>/dev/null)
[ -n "$TOKEN" ] && [ -n "$IP" ] || exit 0
HOST=$(hostname)
BODY="{\"name\":\"$name\",\"ip\":\"$IP\",\"hostname\":\"$HOST\",\"ports\":{\"codex\":3199,\"sunshine\":47990}}"
CODE=$(/usr/bin/curl -s -m 6 -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$BODY" "$url/report" 2>/dev/null)
if [ "$CODE" != "200" ]; then
  echo "$(date '+%Y-%m-%d %H:%M:%S') report failed (http=$CODE) ip=$IP"
fi
