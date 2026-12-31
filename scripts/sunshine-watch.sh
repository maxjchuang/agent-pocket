#!/bin/zsh
# 看门狗：每分钟检查 Codex app-server（3199）和 Sunshine（47990）是不是真的在服务。
# 光看进程不够 —— Sunshine 网络切换后会「假活」（进程在、端口不开、卡在启动探测），
# 所以这里用 HTTP 探活，挂了就重启对应的 launchd 服务。
LOG="$HOME/.config/sunshine/watchdog.log"
say() { echo "$(date '+%Y-%m-%d %H:%M:%S') $*" >> "$LOG"; }

# 1) Codex app-server（WS，3199）：/healthz 应返回 200
code=$(/usr/bin/curl -s --max-time 3 -o /dev/null -w '%{http_code}' http://127.0.0.1:3199/healthz 2>/dev/null)
if [ "$code" != "200" ]; then
  say "codex app-server (3199) not responding (http=${code:-none}) -> restart"
  /bin/launchctl kickstart -k "gui/$(id -u)/local.codexmonitor.appserver" 2>/dev/null
fi

# 2) Sunshine：Web 管理页没登录时返回 401（正常），200 也算通
code=$(/usr/bin/curl -sk --max-time 10 -o /dev/null -w '%{http_code}' https://127.0.0.1:47990/ 2>/dev/null)
if [ "$code" != "401" ] && [ "$code" != "200" ]; then
  # Sunshine 启动时探测 VideoToolbox 可能要 1~3 分钟，期间 47990 还没起来是正常的。
  # 不要每分钟把它杀掉重来，否则永远启动不完成。
  sun_pid=$(/usr/bin/pgrep -f "/opt/homebrew/opt/sunshine-beta/bin/sunshine" | head -1)
  if [ -n "$sun_pid" ]; then
    sun_etime=$(ps -p "$sun_pid" -o etime= 2>/dev/null | tr -d ' ')
    sun_age=$(echo "$sun_etime" | awk -F: '{ if (NF==3) print $1*3600+$2*60+$3; else if (NF==2) print $1*60+$2; else print 0 }')
    if [ "$sun_age" -lt 300 ]; then
      say "sunshine starting (pid=$sun_pid age=${sun_age}s, http=${code:-none}) -> wait"
      exit 0
    fi
  fi
  say "sunshine (47990) not responding (http=${code:-none}) -> restart"
  /usr/bin/pkill -9 -f "/opt/homebrew/opt/sunshine-beta/bin/sunshine" 2>/dev/null
  sleep 1
  /bin/launchctl kickstart -k "gui/$(id -u)/sh.brew.sunshine-beta" 2>/dev/null
fi
exit 0
