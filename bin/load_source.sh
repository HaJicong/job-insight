#!/usr/bin/env bash
# D2 一次性：SQLite 原始库 → master MariaDB job_raw_db.job_raw（全量刷新）。路径与连接取自 conf 的 SRC_SQLITE / SRC_CNF。
# 额外参数原样传给 jiwh.tools.sqlite_to_mariadb（例如 --all-versions、--batch 名称）。
source "$(dirname "$0")/env.sh"
[[ -f "$SRC_SQLITE" ]] || { echo "找不到 SRC_SQLITE=$SRC_SQLITE" >&2; exit 2; }
exec "$JI_HOME/bin/run_py.sh" jiwh.tools.sqlite_to_mariadb --sqlite "$SRC_SQLITE" --cnf "$SRC_CNF" "$@"
