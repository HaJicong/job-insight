#!/usr/bin/env bash
# 停止并删除容器（数据卷与 deploy/.env 保留）；加 --purge 同时删除数据卷：数据库全部清空，下次 up.sh 重新初始化并灌演示数据。
set -euo pipefail
cd "$(dirname "$0")"
if [ ! -e .env ]; then
  echo "deploy/.env 不存在，没有可停止的部署" >&2
  exit 1
fi
if [ "${1:-}" = "--purge" ]; then
  docker compose --env-file .env down --volumes --remove-orphans
else
  docker compose --env-file .env down --remove-orphans
fi
