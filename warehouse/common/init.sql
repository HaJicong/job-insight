-- 每个 Hive 会话的公共设置与宏；bin/run_hive.sh 用 `beeline -i` 自动载入，SQL 文件里不再重复。
-- 变量（--hivevar）：dt 批次日期；wh 数仓根目录；orc_codec ORC 压缩；其余见 conf/jobinsight.env 的 HV_*。
SET hive.exec.dynamic.partition=true;
SET hive.exec.dynamic.partition.mode=nonstrict;
SET hive.strict.checks.cartesian.product=false;
SET hive.mapred.mode=nonstrict;
-- 2 万级数据：小任务自动走本地模式，避免每条 SQL 都排队 YARN
-- 本地模式的任务跑在 HiveServer2 进程（Tez）或其子进程（MR）里：内存紧张时在 conf 设 JI_LOCAL_AUTO=false 交给 YARN
SET hive.exec.mode.local.auto=${hivevar:local_auto};
SET hive.exec.mode.local.auto.inputbytes.max=268435456;
SET hive.exec.mode.local.auto.input.files.max=32;
SET hive.auto.convert.join=true;
-- 关闭向量化：mini-Hive（3.1.3）实测「向量化 + MapJoin + INSERT」把 dws_job_skill_profile 的 LEFT JOIN 全部算成未命中
-- （同一 SELECT 单独执行结果正确）。2 万级数据向量化收益可忽略，正确性优先。
SET hive.vectorized.execution.enabled=false;
-- 临时表/未指定格式的表一律 ORC：TEXTFILE 遇到 JD 正文里的换行会把一行拆成多行（mini-Hive 实测）
SET hive.default.fileformat=ORC;
SET hive.default.fileformat.managed=ORC;
SET hive.merge.mapfiles=true;
SET hive.merge.mapredfiles=true;

-- ---------- 通用 ----------
-- 去首尾空白（含制表、换行），空串转 NULL
CREATE TEMPORARY MACRO ji_blank(s STRING) IF(regexp_replace(coalesce(s, ''), '^\\s+|\\s+$', '') = '', CAST(NULL AS STRING), regexp_replace(s, '^\\s+|\\s+$', ''));
-- 近似 NFKC：全角数字、字母 K/H、点、连字符、波浪线、斜杠、全角空格转半角（薪资解析只需要这些）
CREATE TEMPORARY MACRO ji_nfkc(s STRING) translate(s, '０１２３４５６７８９．－～ＫｋＨｈ／　', '0123456789.-~KkHh/ ');
-- JSON 字符串字面量（转义反斜杠与双引号），用于拼 top_* 列表
CREATE TEMPORARY MACRO ji_jstr(s STRING) concat('"', regexp_replace(regexp_replace(coalesce(s, ''), '\\\\', '\\\\\\\\'), '"', '\\\\"'), '"');

-- ---------- 薪资（镜像 jobclean/cleaners/salary.py） ----------
CREATE TEMPORARY MACRO ji_unit_mult(u STRING) CASE u WHEN '万' THEN 10000 WHEN '千' THEN 1000 WHEN 'k' THEN 1000 WHEN 'K' THEN 1000 ELSE 1 END;
CREATE TEMPORARY MACRO ji_sal_val(num STRING, unit STRING, fallback STRING) CAST(round(CAST(num AS DOUBLE) * ji_unit_mult(IF(coalesce(unit, '') = '', fallback, unit))) AS BIGINT);

-- ---------- 经验（镜像 jobclean/cleaners/experience.py） ----------
CREATE TEMPORARY MACRO ji_cn1(c STRING) CASE c WHEN '零' THEN 0 WHEN '一' THEN 1 WHEN '两' THEN 2 WHEN '二' THEN 2 WHEN '三' THEN 3 WHEN '四' THEN 4 WHEN '五' THEN 5 WHEN '六' THEN 6 WHEN '七' THEN 7 WHEN '八' THEN 8 WHEN '九' THEN 9 WHEN '十' THEN 10 ELSE CAST(NULL AS INT) END;
CREATE TEMPORARY MACRO ji_cnint(t STRING) CASE
  WHEN t IS NULL OR t = '' THEN CAST(NULL AS INT)
  WHEN t RLIKE '^[0-9]+$' THEN CAST(t AS INT)
  WHEN length(t) = 1 THEN ji_cn1(t)
  WHEN length(t) = 2 AND substr(t, 2, 1) = '十' THEN ji_cn1(substr(t, 1, 1)) * 10
  WHEN length(t) = 2 AND substr(t, 1, 1) = '十' THEN 10 + ji_cn1(substr(t, 2, 1))
  ELSE CAST(NULL AS INT) END;

-- ---------- 统计 ----------
-- Wilson 95% 置信区间（z = 1.96；z² = 3.8416）
CREATE TEMPORARY MACRO ji_wilson_lo(k DOUBLE, n DOUBLE) IF(n > 0, ((k / n) + 1.9208 / n - 1.96 * sqrt((k / n) * (1 - k / n) / n + 0.9604 / (n * n))) / (1 + 3.8416 / n), CAST(NULL AS DOUBLE));
CREATE TEMPORARY MACRO ji_wilson_hi(k DOUBLE, n DOUBLE) IF(n > 0, ((k / n) + 1.9208 / n + 1.96 * sqrt((k / n) * (1 - k / n) / n + 0.9604 / (n * n))) / (1 + 3.8416 / n), CAST(NULL AS DOUBLE));
-- 大模型抽样：千分比 permille ≥ 1000 时全部进入；否则按 content_hash 稳定抽样（同一文本每批结果一致）
CREATE TEMPORARY MACRO ji_llm_sampled(h STRING) IF(${hivevar:llm_sample_permille} >= 1000 OR pmod(hash(coalesce(h, '')), 1000) < ${hivevar:llm_sample_permille}, 1, 0);
CREATE TEMPORARY MACRO ji_ratio(a DOUBLE, b DOUBLE) IF(b > 0, round(a / b, 6), CAST(NULL AS DOUBLE));
