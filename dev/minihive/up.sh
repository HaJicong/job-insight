#!/usr/bin/env bash
# Agent 侧 mini-Hive：apache/hive:3.1.3 单容器（嵌入式 Derby Metastore + 本地文件系统 + Tez local）。
# 只用于在交给虚拟机之前校验 HiveQL 语法与口径；不验证 DataX、Azkaban、HDFS 权限与集群性能。
# 用法：dev/minihive/up.sh <工作目录>   工作目录会挂载为容器内 /work（仓库在 <工作目录>/repo，数仓在 <工作目录>/run/wh）
set -euo pipefail
WORK="$(cd "$1" && pwd)"
HERE="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$WORK/run/wh" && chmod -R 777 "$WORK/run"
docker rm -f ji-hive-spec1 >/dev/null 2>&1 || true
docker run -d --name ji-hive-spec1 -e SERVICE_NAME=hiveserver2 -e SERVICE_OPTS=-Xmx4G \
  -v "$WORK:/work" -v "$HERE/conf/mapred-site.xml:/opt/hadoop/etc/hadoop/mapred-site.xml:ro" \
  apache/hive:3.1.3 >/dev/null
for _ in $(seq 1 60); do
  docker exec ji-hive-spec1 beeline -u jdbc:hive2://localhost:10000 -e 'select 1' >/dev/null 2>&1 && { echo "mini-Hive ready"; exit 0; }
  sleep 3
done
echo "mini-Hive 启动超时" >&2; docker logs --tail 30 ji-hive-spec1 >&2; exit 1
