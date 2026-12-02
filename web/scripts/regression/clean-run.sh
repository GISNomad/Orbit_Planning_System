#!/usr/bin/env bash
# 干净浏览器 + 指定 node 脚本
set -u
EDGE="/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
SCRIPT="${1:?用法: clean-run.sh <node脚本>}"
for P in $(netstat -ano | grep -E ":9222 .*LISTENING" | awk '{print $5}' | sort -u); do
  taskkill //PID "$P" //F >/dev/null 2>&1
done
sleep 2
"$EDGE" --headless=new --disable-gpu --hide-scrollbars \
  --remote-debugging-port=9222 --remote-allow-origins='*' \
  --user-data-dir=E:/01-chanpindet/.edge-profile \
  --window-size=1440,810 about:blank >/dev/null 2>&1 &
EPID=$!
sleep 6
node "$SCRIPT"
RC=$?
kill "$EPID" 2>/dev/null
sleep 1
exit $RC
