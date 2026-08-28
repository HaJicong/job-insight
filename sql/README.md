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
