#!/usr/bin/env bash
# 删除 mini-Hive 容器；加 --purge 同时删除镜像
set -euo pipefail
docker rm -f ji-hive-spec1 >/dev/null 2>&1 || true
[[ "${1:-}" == --purge ]] && docker rmi apache/hive:3.1.3 >/dev/null 2>&1 || true
echo "mini-Hive removed"
