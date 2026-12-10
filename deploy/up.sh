#!/usr/bin/env bash
# 一键启动：首次运行生成 deploy/.env（全部口令与密钥随机生成，权限 600；已存在则不覆盖）→ 构建并启动 → 等待健康 → 打印访问地址。
set -euo pipefail
cd "$(dirname "$0")"

rand() {  # 32 位十六进制随机串
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -hex 16
  else
    head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \n'
  fi
}

if [ ! -e .env ]; then
  (
    umask 077
    cat > .env <<EOF
# 由 deploy/up.sh 生成于 $(date '+%F %T')。只在本机保存，不要提交或外传；删除后重新生成会与已初始化的数据库口令不一致。
JI_DB_ROOT_PASSWORD=$(rand)
JI_APP_DB_PASSWORD=$(rand)
JI_READER_DB_PASSWORD=$(rand)
JI_LOADER_DB_PASSWORD=$(rand)
JI_JWT_SECRET=$(rand)$(rand)
JI_INTERNAL_TOKEN=$(rand)$(rand)
JI_ADMIN_PASSWORD=$(rand)
JI_DEMO_LOGIN=true
JI_JD_DAILY_QUOTA=30
JI_WEB_PORT=8088
JI_API_PORT=8080
JI_DB_HOST_PORT=3306
# 可选：大模型配置所在目录（目录内放 backend_llm.env），留空则后端不接大模型
# JI_SECRET_DIR=
EOF
  )
  chmod 600 .env
  echo "已生成 deploy/.env（权限 600）"
fi

docker compose --env-file .env up -d --build --wait --wait-timeout 900

port=$(sed -n 's/^JI_WEB_PORT=//p' .env | tail -1)
echo "已启动：http://<本机地址>:${port:-8088}/"
echo "管理员账号 admin 的口令见 $(pwd)/.env 中的 JI_ADMIN_PASSWORD"
