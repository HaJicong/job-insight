#!/bin/bash
# MariaDB 首次初始化最后一步：按最小权限授权（表级授权要求视图已存在，所以排在 40_semantic_views.sql 之后）。
#   ji_app    ：ji_app 库只做增删改查（收回镜像入口默认给的 ALL），ji_ads 库只读
#   ji_reader ：只能读 4 个 v_q_* 语义视图（S5 问数专用，连接数上限 5 在 00_users.sh）
#   ji_loader ：数仓回流，对 ji_ads 库建表、换表、写入（授权给在库上，RENAME 换表后不丢）
set -eo pipefail

jc_sql() {
  if declare -F docker_process_sql >/dev/null; then
    docker_process_sql --database=mysql
  else
    MYSQL_PWD="$MARIADB_ROOT_PASSWORD" mariadb --protocol=socket -uroot -hlocalhost --socket=/run/mysqld/mysqld.sock mysql
  fi
}

jc_sql <<'SQL'
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'ji_app'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON ji_app.* TO 'ji_app'@'%';
GRANT SELECT ON ji_ads.* TO 'ji_app'@'%';
GRANT SELECT ON ji_ads.v_q_job TO 'ji_reader'@'%';
GRANT SELECT ON ji_ads.v_q_job_skill TO 'ji_reader'@'%';
GRANT SELECT ON ji_ads.v_q_city_stats TO 'ji_reader'@'%';
GRANT SELECT ON ji_ads.v_q_skill_stats TO 'ji_reader'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, DROP, ALTER ON ji_ads.* TO 'ji_loader'@'%';
FLUSH PRIVILEGES;
SQL
echo "50_grants: 授权完成"
