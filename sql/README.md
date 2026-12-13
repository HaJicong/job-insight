# SQL

MariaDB `job_insight` 库的建表、种子与修复脚本。

## 文件清单

| 文件 | 用途 |
| --- | --- |
| `schema.sql` | 全量建表：`clean_jobs` 明细表（34 字段对齐 clean schema）+ 11 张 `analysis_*` 指标表 + 9 张系统表 |
| `seed.sql` | 种子数据：3 角色 + 2 演示账号（`admin / admin123`、`analyst / analyst123`，首次登录后请修改）+ 角色绑定 + 演示链路日志 |
| `migrate_v2_enhancements.sql` | V2 增强指标表迁移 |
| `cleanup_smoke_data.sql` | 清理冒烟测试数据 |
| `fix_salary_distribution_values.sql` | 薪资分布指标值修复 |

## 执行顺序

```bash
mysql -u <user> -p <db_name> < sql/schema.sql
mysql -u <user> -p <db_name> < sql/seed.sql
# 按需执行 migrate_v2_enhancements.sql
```

seed 后即可用演示账号登录：`admin / admin123`（管理员）、`analyst / analyst123`（分析师）。仅用于本地演示，首次登录后请立即修改密码。

注意：`scripts/datax/create_analysis_tables.sql` 也定义了 11 张指标表（`CREATE TABLE IF NOT EXISTS`），与 `schema.sql` 保持兼容，可由 DataX 流程单独执行。

## 表清单

- 明细：`clean_jobs`
- 指标：`analysis_run_summary`、`analysis_job_category_summary`、`analysis_city_salary_summary`、`analysis_education_summary`、`analysis_experience_summary`、`analysis_source_summary`、`analysis_skill_frequency`、`analysis_data_quality_summary`、`analysis_salary_distribution`、`analysis_city_category_matrix`、`analysis_skill_cooccurrence`
- 系统：`sys_user`、`sys_role`、`sys_user_role`、`sys_login_log`、`sys_operation_log`、`user_saved_view`、`data_pipeline_run_log`、`agent_chat_session`、`agent_chat_message`

字段与数据口径详见 `../docs/data/CLEAN_SCHEMA.md` 与 `../docs/data/PIPELINE.md`。

## 智岗罗盘数仓与业务库脚本（sql/mariadb/）

| 文件 | 用途 |
| --- | --- |
| `job_raw_db.sql` | 源业务库 `job_raw_db` 及 `job_raw` 表建表脚本（RAW 25 字段，供 DataX 同步入仓 ODS） |
| `ji_ads_mirror.sql` | 云端 `ji_ads` 回流库镜像建表脚本（由 `pipeline/src/jiwh/tools/gen_export.py` 自动生成，含回流表、`__stg` 切换表、`ads_sync_batch` 与 `pipeline_run_log`） |
| `ji_app.sql` | 云端 `ji_app` 业务库全量建表与契约表扩展脚本（含用户、技能档案、学习路线、JD 解析、问数会话、校验轮次及 v0.4.0 备选池表 `student_job_bookmark`） |
| `migrate_v04_bookmarks.sql` | v0.4.0 存量库幂等增量迁移脚本（仅创建 `ji_app.student_job_bookmark`，供 v0.3 存量数据卷平滑升级） |
| `review_pull_contract.sql` | 三张回流契约表（`llm_review_record`、`skill_alias_pending`、`skill_candidate_online`）定义，供数仓拉回人工校验与标签治理结果 |
| `semantic_views.sql` | 云端 `ji_ads` 库上供自然语言问数（Text2SQL）使用的 4 个只读语义视图（`v_q_job`、`v_q_job_skill`、`v_q_city_stats`、`v_q_skill_stats`）及 `ji_reader` 只读账号授权模板 |
