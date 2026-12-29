#!/bin/zsh
# 把 Mac 当前内网 IP 报给 devbox 上的地址看门狗（每分钟一次，IP 没变也报——更新时间就是 Mac 的在线心跳）。
# 同时把飞连/系统 VPN 的 utun IPv4 以 "<name>-vpn" 再报一条：
# 手机开飞连 + 热点时，热点网段会被手机 VPN 接管，但两边 VPN IP 仍互通，Agent Pocket 可回退到这条。
# 配置：~/.config/codex-monitor/watchdog.conf（url / name），口令复用 ~/.codex-monitor/app-token。
CONF="$HOME/.config/codex-monitor/watchdog.conf"
[ -f "$CONF" ] || exit 0
source "$CONF"
[ -n "$url" ] || exit 0
[ -n "$name" ] || name="mac"
TOKEN=$(cat "$HOME/.codex-monitor/app-token" 2>/dev/null)
[ -n "$TOKEN" ] || exit 0
HOST=$(hostname)

report() {
  local rname="$1" rip="$2"
  local body="{\"name\":\"$rname\",\"ip\":\"$rip\",\"hostname\":\"$HOST\",\"ports\":{\"codex\":3199,\"sunshine\":47990}}"
  local code=$(/usr/bin/curl -s -m 6 -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d "$body" "$url/report" 2>/dev/null)
  if [ "$code" != "200" ]; then
    echo "$(date '+%Y-%m-%d %H:%M:%S') report failed (http=$code) name=$rname ip=$rip"
  fi
}

IP=$(ipconfig getifaddr en0 2>/dev/null)
[ -n "$IP" ] && report "$name" "$IP"

# 找一个有 IPv4 的 utun（飞连在 macOS 上是 utun4 左右）；没有 VPN 就跳过，保留旧记录由 App 按 age 判断新鲜度。
VPN_IP=""
for IFACE in $(ifconfig -l 2>/dev/null | tr ' ' '\n' | grep '^utun'); do
  IPV=$(ifconfig "$IFACE" 2>/dev/null | awk '/inet /{print $2; exit}')
  if [ -n "$IPV" ] && [ "$IPV" != "127.0.0.1" ]; then VPN_IP="$IPV"; break; fi
done
[ -n "$VPN_IP" ] && report "${name}-vpn" "$VPN_IP"
