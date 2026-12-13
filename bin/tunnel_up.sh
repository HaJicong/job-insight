#!/usr/bin/env bash
# 检查或建立 SSH 本地端口转发：本机 TUNNEL_MYSQL_PORT → 云端 127.0.0.1:TUNNEL_REMOTE_MYSQL_PORT，TUNNEL_API_PORT → 云端 127.0.0.1:TUNNEL_REMOTE_API_PORT。
# 云端端口不对公网开放；隧道账号是云服务器上的专用低权限账号，只用密钥认证。首次使用前须已把云服务器的主机指纹加入 known_hosts。
source "$(dirname "$0")/env.sh"
: "${TUNNEL_REMOTE_MYSQL_PORT:=3306}"
: "${TUNNEL_REMOTE_API_PORT:=8080}"
port_open() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
tunnel_healthy() {
  port_open "$TUNNEL_MYSQL_PORT" && port_open "$TUNNEL_API_PORT" && \
    ji_py -m jiwh.tools.load_mariadb ping --cnf "$ADS_CNF" >/dev/null 2>&1
}
if ! tunnel_healthy; then
  [[ -f "$TUNNEL_KEY" ]] || { echo "找不到隧道密钥 $TUNNEL_KEY" >&2; exit 2; }
  pkill -f "127.0.0.1:${TUNNEL_MYSQL_PORT}:127.0.0.1:${TUNNEL_REMOTE_MYSQL_PORT}" 2>/dev/null || true
  sleep 1
  for try in 1 2 3 4 5; do
    if ssh -f -N -i "$TUNNEL_KEY" -o BatchMode=yes -o StrictHostKeyChecking=yes -o ExitOnForwardFailure=yes \
        -o ConnectTimeout=10 -o ServerAliveInterval=20 -o ServerAliveCountMax=3 -o TCPKeepAlive=yes \
        -L "127.0.0.1:$TUNNEL_MYSQL_PORT:127.0.0.1:$TUNNEL_REMOTE_MYSQL_PORT" \
        -L "127.0.0.1:$TUNNEL_API_PORT:127.0.0.1:$TUNNEL_REMOTE_API_PORT" "$TUNNEL_SSH" \
        </dev/null >/dev/null 2>>"$JI_LOG_DIR/tunnel_ssh.log"; then
      for _ in $(seq 1 10); do port_open "$TUNNEL_MYSQL_PORT" && port_open "$TUNNEL_API_PORT" && break; sleep 1; done
      tunnel_healthy && break
    fi
    pkill -f "127.0.0.1:${TUNNEL_MYSQL_PORT}:127.0.0.1:${TUNNEL_REMOTE_MYSQL_PORT}" 2>/dev/null || true
    sleep $((try * 2))
  done
fi
port_open "$TUNNEL_MYSQL_PORT" || { ji_log fail "tunnel: port $TUNNEL_MYSQL_PORT not open"; exit 1; }
ji_py -m jiwh.tools.load_mariadb ping --cnf "$ADS_CNF" > /dev/null || { ji_log fail "tunnel: MariaDB 登录失败"; exit 1; }
ji_log done "tunnel up :$TUNNEL_MYSQL_PORT -> :$TUNNEL_REMOTE_MYSQL_PORT"
