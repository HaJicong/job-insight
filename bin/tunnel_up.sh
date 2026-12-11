#!/usr/bin/env bash
# 检查或建立 SSH 本地端口转发：本机 TUNNEL_MYSQL_PORT → 云端 127.0.0.1:3306，TUNNEL_API_PORT → 云端 127.0.0.1:8080。
# 云端 3306/8080 不对公网开放；隧道账号是云服务器上的专用低权限账号，只用密钥认证。首次使用前须已把云服务器的主机指纹加入 known_hosts。
source "$(dirname "$0")/env.sh"
port_open() { (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
if ! port_open "$TUNNEL_MYSQL_PORT"; then
  [[ -f "$TUNNEL_KEY" ]] || { echo "找不到隧道密钥 $TUNNEL_KEY" >&2; exit 2; }
  ssh -f -N -i "$TUNNEL_KEY" -o BatchMode=yes -o StrictHostKeyChecking=yes -o ExitOnForwardFailure=yes \
      -o ServerAliveInterval=30 -o ServerAliveCountMax=3 \
      -L "127.0.0.1:$TUNNEL_MYSQL_PORT:127.0.0.1:3306" -L "127.0.0.1:$TUNNEL_API_PORT:127.0.0.1:8080" "$TUNNEL_SSH"
  for _ in $(seq 1 10); do port_open "$TUNNEL_MYSQL_PORT" && break; sleep 1; done
fi
port_open "$TUNNEL_MYSQL_PORT" || { ji_log fail "tunnel: port $TUNNEL_MYSQL_PORT not open"; exit 1; }
ji_py -m jiwh.tools.load_mariadb ping --cnf "$ADS_CNF" > /dev/null || { ji_log fail "tunnel: MariaDB 登录失败"; exit 1; }
ji_log done "tunnel up :$TUNNEL_MYSQL_PORT"
