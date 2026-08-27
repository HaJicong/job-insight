# Job Insight Cleaner

数据清洗模块（`jobclean`）：把 raw 岗位数据（SQLite 或 JSON/JSONL/CSV 导出）清洗为 34 字段标准明细层，作为 Spark 分析、MariaDB `clean_jobs` 表和后端 API 的统一字段来源。

## 清洗能力

- 标题规范化。
- 城市、省份、国家、境内外识别。
- 经验年限解析。
- 月薪区间解析（统一为 CNY/month）。
- 学历枚举归一。
- 来源标签拆解。
- JD 职责段 / 要求段切分（默认纯规则，`--use-llm` 显式启用 LLM 兜底）。
- 技能关键词抽取。
- 岗位是否属于技术 / AI / 数字经济分析范围的过滤。
- 加权岗位类别分类（11 类）与 AI / LLM / 应届友好标志计算。
- 清洗报告与 AI-ready 精简结果导出。

## 项目结构

```text
cleaner/
  pyproject.toml
  uv.lock
  scripts/
    build_clean_sample.py   # 从混合 raw SQLite 构建小规模均衡样本
  src/jobclean/
  tests/
docs/                       # 清洗模块设计与审计文档
```

## 安装

依赖 [uv](https://docs.astral.sh/uv/)，Python >= 3.12：

```bash
cd cleaner
uv sync
```

如果不用 `uv`，也可以：

```bash
cd cleaner
pip install -e .
```

## 使用

### 标准 clean 明细层输出

输入二选一：`--input <jobclaw 导出 JSON>` 或 `--db <raw SQLite>`（只读 `job_records` 表，默认只取 `is_latest = 1`）。

```bash
cd cleaner
uv run python -m jobclean clean \
  --db /path/to/jobs_mixed_sample_20000.sqlite3 \
  --output ../data/clean/cleaned_jobs.json \
  --clean-schema-output ../data/clean/clean_jobs.jsonl \
  --report ../data/clean/cleaned_jobs_report.json
```

`--clean-schema-output` 支持 `.json`、`.jsonl`、`.csv`。完整参数用 `uv run python -m jobclean clean --help` 查看。

### 从混合样本库构建均衡小样本

```bash
uv run python scripts/build_clean_sample.py --db /path/to/jobs_mixed_sample_20000.sqlite3
```

输出写入 `cleaner/output/`（已 gitignore）。

## 字段合同

最终 clean 明细层以 `--clean-schema-output` 生成的 34 字段为准，字段定义见 `../docs/data/CLEAN_SCHEMA.md`，清洗规则细节见 `../docs/data/CLEANING_RULES.md`。JSON/JSONL 中 `skills` 为数组，CSV 中 `skills` 为英文分号拼接字符串。

LLM 兜底切分需要任意 OpenAI 兼容端点，密钥只从环境变量读取（`LLM_API_BASE` / `LLM_API_KEY` / `LLM_MODEL`），默认关闭。

## 在主项目数据流中的位置

```text
raw 岗位数据（SQLite / JSON）
-> data/clean/
-> spark-analysis / scripts/spark
-> MariaDB
-> backend API
-> frontend ECharts
```

## 测试

```bash
cd cleaner
uv run pytest
```

或不用 uv 时：

```bash
cd cleaner
PYTHONPATH=src python -m pytest
```

## 总控确认状态

- `../docs/data/CLEAN_SCHEMA.md` 和 `../docs/data/CLEANING_RULES.md` 已同步当前加权岗位分类规则。
- `../sql/schema.sql` 的 `clean_jobs` 表已对齐 34 字段 clean 明细合同。
- `../docs/api/openapi.yaml` 已扩展为产品化 API 契约，并覆盖指标查询、岗位明细、对比分析、数据质量、链路监控、日志、用户管理和智能问答。
