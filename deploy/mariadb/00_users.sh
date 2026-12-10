#!/bin/bash
# MariaDB 首次初始化第 1 步：建只读问数账号 ji_reader 与回流账号 ji_loader（授权在 50_grants.sh，须等视图建好）。
# 由官方镜像入口按文件名顺序执行（无可执行位时以 source 方式运行）；口令来自容器环境变量，不写进仓库。
set -eo pipefail

jc_sql() {  # 以 root 经本机 socket 执行 SQL（入口提供 docker_process_sql 时直接用它）
  if declare -F docker_process_sql >/dev/null; then
    docker_process_sql --database=mysql
  else
    MYSQL_PWD="$MARIADB_ROOT_PASSWORD" mariadb --protocol=socket -uroot -hlocalhost --socket=/run/mysqld/mysqld.sock mysql
  fi
}

jc_quote() {  # SQL 字符串字面量：转义反斜杠与单引号
  local s=${1//\\/\\\\}
  printf "'%s'" "${s//\'/\\\'}"
}

: "${JI_READER_DB_PASSWORD:?缺少 JI_READER_DB_PASSWORD}"
: "${JI_LOADER_DB_PASSWORD:?缺少 JI_LOADER_DB_PASSWORD}"

jc_sql <<SQL
CREATE USER IF NOT EXISTS 'ji_reader'@'%' IDENTIFIED BY $(jc_quote "$JI_READER_DB_PASSWORD") WITH MAX_USER_CONNECTIONS 5;
CREATE USER IF NOT EXISTS 'ji_loader'@'%' IDENTIFIED BY $(jc_quote "$JI_LOADER_DB_PASSWORD");
SQL
echo "00_users: 已建 ji_reader、ji_loader"
