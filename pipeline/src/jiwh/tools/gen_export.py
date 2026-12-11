"""ADS 回流的单一事实来源：解析 warehouse/ddl/*.sql 中带 `ji.export` 属性的表，生成三样东西。

1. `sql/mariadb/ji_ads_mirror.sql`：云端 ji_ads 库的镜像表 + 影子表（xxx__stg）+ 同步批次表（提交入库，DDL 变更后重新生成）
2. `warehouse/ddl/70_export_json.sql`：JSON 导出表 jobinsight_stg.exp_<表>（降级路径 EXPORT_MODE=json 使用，提交入库）
3. 运行时 DataX 任务 JSON（hdfsreader ORC → mysqlwriter 影子表），由 bin/export_mariadb.sh 调用 `--datax` 生成

表属性：
  ji.export       MariaDB 表名（dwd_job_detail → srv_job_detail，其余同名）
  ji.mysql.pk     主键列（逗号分隔）
  ji.mysql.index  二级索引（分号分隔多个索引，索引内逗号分隔多列）
  ji.mysql.text   用 TEXT 存放的长文本列（其余 STRING → VARCHAR(255)，主键/索引中的 STRING → VARCHAR(191)）

用法：
  python -m jiwh.tools.gen_export --repo . --write          重新生成 1、2 两个文件
  python -m jiwh.tools.gen_export --repo . --list           列出回流表（hive 全名 \t mysql 表名 \t HDFS 相对路径）
  python -m jiwh.tools.gen_export --repo . --datax <mysql表> --dt <dt> --wh <hdfs根> --default-fs <hdfs://..> --cnf <my.cnf>
"""

from __future__ import annotations

import argparse
import configparser
import json
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

TABLE_RE = re.compile(
    r"CREATE EXTERNAL TABLE IF NOT EXISTS (\w+)\.(\w+)\s*\((.*?)\)\s*(?:COMMENT '[^']*'\s*)?PARTITIONED BY.*?"
    r"LOCATION '\$\{hivevar:wh\}/([\w/]+)'\s*TBLPROPERTIES\s*\((.*?)\);",
    re.S,
)
PROP_RE = re.compile(r"'([\w.]+)'\s*=\s*'([^']*)'")
TYPE_MYSQL = {"STRING": "VARCHAR(255)", "BIGINT": "BIGINT", "INT": "INT", "DOUBLE": "DOUBLE"}
TYPE_DATAX = {"STRING": "string", "BIGINT": "long", "INT": "long", "DOUBLE": "double"}


@dataclass
class Table:
    db: str
    name: str
    path: str
    mysql: str
    cols: list[tuple[str, str, str]]  # (name, hive_type, comment)
    pk: list[str] = field(default_factory=list)
    indexes: list[list[str]] = field(default_factory=list)
    text: set[str] = field(default_factory=set)

    def mysql_type(self, col: str, hive_type: str) -> str:
        if hive_type == "STRING":
            if col in self.text:
                return "MEDIUMTEXT" if col in {"responsibility_text", "requirement_text", "desc_cleaned"} else "TEXT"
            keyed = col in self.pk or any(col in ix for ix in self.indexes)
            return "VARCHAR(191)" if keyed else "VARCHAR(255)"
        return TYPE_MYSQL[hive_type]


def _split_cols(body: str) -> list[tuple[str, str, str]]:
    parts, depth, cur, quote = [], 0, "", False
    for ch in body:
        if ch == "'":
            quote = not quote
        if not quote:
            depth += ch == "(" or ch == "<"
            depth -= ch == ")" or ch == ">"
            if ch == "," and depth == 0:
                parts.append(cur)
                cur = ""
                continue
        cur += ch
    parts.append(cur)
    cols = []
    for p in parts:
        p = re.sub(r"--[^\n]*", "", p).strip()
        if not p:
            continue
        m = re.match(r"(\w+)\s+([A-Z]+(?:<\w+>)?)(?:\s+COMMENT\s+'([^']*)')?", p)
        if not m:
            raise ValueError(f"无法解析列定义：{p!r}")
        cols.append((m.group(1), m.group(2), m.group(3) or ""))
    return cols


def load_tables(repo: Path) -> list[Table]:
    tables = []
    for ddl in sorted((repo / "warehouse/ddl").glob("[0-5]*.sql")):
        text = ddl.read_text(encoding="utf-8")
        for m in TABLE_RE.finditer(text):
            props = dict(PROP_RE.findall(m.group(5)))
            if "ji.export" not in props:
                continue
            t = Table(db=m.group(1), name=m.group(2), path=m.group(4), mysql=props["ji.export"], cols=_split_cols(m.group(3)))
            t.pk = [c for c in props.get("ji.mysql.pk", "").split(",") if c]
            t.indexes = [ix.split(",") for ix in props.get("ji.mysql.index", "").split(";") if ix]
            t.text = {c for c in props.get("ji.mysql.text", "").split(",") if c}
            names = {c[0] for c in t.cols}
            for c in t.pk + [c for ix in t.indexes for c in ix] + list(t.text):
                if c not in names:
                    raise ValueError(f"{t.name}: 属性里的列 {c} 不存在")
            tables.append(t)
    return tables


def mysql_ddl(tables: list[Table]) -> str:
    out = [
        "-- 由 pipeline/src/jiwh/tools/gen_export.py 生成，勿手改；Hive DDL 变更后重新生成。",
        "-- 云端 MariaDB：ji_ads 库只放数仓回流表。回流账号 ji_loader 只对本库有权限；后端账号对本库只读。",
        "-- 授权按库给（RENAME 切换后表级授权会跟着表名丢失）：",
        "--   GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, DROP, ALTER ON ji_ads.* TO 'ji_loader'@'localhost';",
        "--   GRANT SELECT ON ji_ads.* TO '<后端账号>'@'<后端主机>';",
        "-- 表结构变更：本文件只做 CREATE IF NOT EXISTS；Hive DDL 改列后须 DROP 对应的 t 与 t__stg 再执行（ji_ads 全是可重算数据）。",
        "CREATE DATABASE IF NOT EXISTS ji_ads DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;",
        "USE ji_ads;",
        "",
        "CREATE TABLE IF NOT EXISTS ads_sync_batch (",
        "  id BIGINT AUTO_INCREMENT PRIMARY KEY,",
        "  batch_id VARCHAR(64) NOT NULL COMMENT '一次回流的批次号（dt + 时间戳）',",
        "  dt VARCHAR(10) NOT NULL,",
        "  table_name VARCHAR(64) NOT NULL,",
        "  row_count BIGINT NOT NULL,",
        "  export_mode VARCHAR(16) NOT NULL COMMENT 'datax / json',",
        "  finished_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,",
        "  KEY idx_batch (batch_id), KEY idx_table (table_name, finished_at)",
        ") ENGINE=InnoDB COMMENT='数仓回流批次记录';",
        "",
        "CREATE TABLE IF NOT EXISTS pipeline_run_log (",
        "  id BIGINT AUTO_INCREMENT PRIMARY KEY,",
        "  host VARCHAR(64) NOT NULL COMMENT '写日志的机器',",
        "  logged_at DATETIME NOT NULL,",
        "  dt VARCHAR(10) NULL,",
        "  node VARCHAR(64) NOT NULL COMMENT 'Azkaban 节点名或 manual',",
        "  event VARCHAR(16) NOT NULL COMMENT 'start / done / fail / skip ...',",
        "  detail VARCHAR(1000) NULL,",
        "  line_hash CHAR(40) NOT NULL COMMENT 'sha1(host + 原始行)，INSERT IGNORE 去重',",
        "  UNIQUE KEY uk_line (line_hash), KEY idx_time (logged_at), KEY idx_dt_node (dt, node)",
        ") ENGINE=InnoDB COMMENT='数仓运行日志（report_and_refresh 节点同步）';",
        "",
    ]
    for t in tables:
        lines = [f"  `{c}` {t.mysql_type(c, ty)}{' NOT NULL' if c in t.pk else ' NULL'}"
                 + (f" COMMENT '{cm}'" if cm else "") for c, ty, cm in t.cols]
        if t.pk:
            lines.append(f"  PRIMARY KEY ({', '.join(f'`{c}`' for c in t.pk)})")
        for ix in t.indexes:
            lines.append(f"  KEY `idx_{'_'.join(ix)}` ({', '.join(f'`{c}`' for c in ix)})")
        out.append(f"-- 来源 {t.db}.{t.name}")
        out.append(f"CREATE TABLE IF NOT EXISTS `{t.mysql}` (\n" + ",\n".join(lines) + "\n) ENGINE=InnoDB;")
        out.append(f"CREATE TABLE IF NOT EXISTS `{t.mysql}__stg` LIKE `{t.mysql}`;\n")
    return "\n".join(out)


def json_ddl(tables: list[Table]) -> str:
    out = ["-- 由 gen_export.py 生成，勿手改。降级导出（EXPORT_MODE=json）：Hive 写 JSON Lines，jiwh.tools.load_mariadb 读入影子表。"]
    for t in tables:
        cols = ",\n".join(f"  {c} {ty}" for c, ty, _ in t.cols)
        out.append(f"CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_{t.mysql} (\n{cols}\n)\n"
                   f"ROW FORMAT SERDE '${{hivevar:json_serde}}'\nSTORED AS TEXTFILE\n"
                   f"LOCATION '${{hivevar:wh}}/stg/exp/{t.mysql}';\n")
    return "\n".join(out)


def export_sql(t: Table) -> str:
    cols = ", ".join(c for c, _, _ in t.cols)
    return (f"INSERT OVERWRITE TABLE jobinsight_stg.exp_{t.mysql}\n"
            f"SELECT {cols} FROM {t.db}.{t.name} WHERE dt = '${{hivevar:dt}}';\n")


def read_cnf(path: Path) -> dict[str, str]:
    cp = configparser.ConfigParser(interpolation=None, allow_no_value=True)
    if not cp.read(path, encoding="utf-8"):
        raise SystemExit(f"读不到连接配置文件 {path}")
    if "client" not in cp:
        raise SystemExit(f"{path} 缺少 [client] 段")
    sec = cp["client"]
    return {k: (sec.get(k) or "").strip().strip('"') for k in ("host", "port", "user", "password", "database")}


def datax_job(t: Table, dt: str, wh: str, default_fs: str, cnf: dict[str, str]) -> dict:
    host, port, db = cnf["host"] or "127.0.0.1", cnf["port"] or "3306", cnf["database"] or "ji_ads"
    return {"job": {
        "setting": {"speed": {"channel": 1}, "errorLimit": {"record": 0, "percentage": 0}},
        "content": [{
            "reader": {"name": "hdfsreader", "parameter": {
                "defaultFS": default_fs, "path": f"{wh}/{t.path}/dt={dt}/*", "fileType": "orc", "encoding": "UTF-8",
                "column": [{"index": i, "type": TYPE_DATAX[ty]} for i, (_, ty, _) in enumerate(t.cols)],
            }},
            "writer": {"name": "mysqlwriter", "parameter": {
                "writeMode": "insert", "username": cnf["user"], "password": cnf["password"],
                "column": [f"`{c}`" for c, _, _ in t.cols], "preSql": [f"TRUNCATE TABLE `{t.mysql}__stg`"],
                "batchSize": 512,
                "connection": [{"table": [f"{t.mysql}__stg"],
                                "jdbcUrl": f"jdbc:mysql://{host}:{port}/{db}?useUnicode=true&characterEncoding=utf8&useSSL=false"}],
            }},
        }],
    }}


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", type=Path, default=Path("."))
    ap.add_argument("--write", action="store_true")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--export-sql", metavar="MYSQL_TABLE")
    ap.add_argument("--datax", metavar="MYSQL_TABLE")
    ap.add_argument("--dt")
    ap.add_argument("--wh")
    ap.add_argument("--default-fs")
    ap.add_argument("--cnf", type=Path)
    args = ap.parse_args()
    tables = load_tables(args.repo)
    by_mysql = {t.mysql: t for t in tables}
    if args.write:
        (args.repo / "sql/mariadb").mkdir(parents=True, exist_ok=True)
        (args.repo / "sql/mariadb/ji_ads_mirror.sql").write_text(mysql_ddl(tables), encoding="utf-8")
        (args.repo / "warehouse/ddl/70_export_json.sql").write_text(json_ddl(tables), encoding="utf-8")
        print(f"generated {len(tables)} tables", file=sys.stderr)
    if args.list:
        for t in tables:
            print(f"{t.db}.{t.name}\t{t.mysql}\t{t.path}")
    if args.export_sql:
        print(export_sql(by_mysql[args.export_sql]))
    if args.datax:
        if not (args.dt and args.wh and args.default_fs and args.cnf):
            raise SystemExit("--datax 需要 --dt --wh --default-fs --cnf")
        print(json.dumps(datax_job(by_mysql[args.datax], args.dt, args.wh, args.default_fs, read_cnf(args.cnf)),
                         ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
