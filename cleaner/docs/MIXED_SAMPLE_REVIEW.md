# Mixed SQLite Sample Review

输入库：

```text
G:\Projection\BigData\大二下实训\job-insight-local-data\raw\jobs_mixed_sample_20000.sqlite3
```

本次检查以 Python `sqlite3` 只读 URI 打开：

```python
sqlite3.connect("file:<db_path>?mode=ro", uri=True)
```

没有修改原始 SQLite 文件。

## 数据概况

`job_records` 共 20000 条、35 列。主键为 `sample_id`。

来源分布：

| source | count |
|---|---:|
| zhilian | 17366 |
| tencent | 2634 |

`sample_category` 分布：

| sample_category | count |
|---|---:|
| data_bigdata | 3321 |
| ai_algorithm | 2600 |
| backend_dev | 2600 |
| llm_aigc | 2400 |
| test_ops_security | 1700 |
| hardware_chip_embedded | 1600 |
| product_ops_design | 1600 |
| mobile_client_dev | 1300 |
| frontend_dev | 1279 |
| sales_marketing_support | 900 |
| other | 700 |

抽样辅助标志：

| field | true | false |
|---|---:|---:|
| is_tech_related_seed | 16800 | 3200 |
| is_ai_related_seed | 5000 | 15000 |
| is_llm_related_seed | 2400 | 17600 |
| is_fresh_graduate_friendly_seed | 4280 | 15720 |

## 字段与缺失率

重点缺失情况：

| field | missing | rate |
|---|---:|---:|
| district | 3177 | 15.88% |
| company_url | 2634 | 13.17% |
| company_size | 2650 | 13.25% |
| industry_name | 2643 | 13.21% |
| salary_text | 2634 | 13.17% |
| experience_text | 400 | 2.00% |
| education_text | 2634 | 13.17% |
| responsibility_text | 8428 | 42.14% |
| requirement_text | 6919 | 34.59% |
| description_text | 983 | 4.92% |
| tags | 186 | 0.93% |
| skill_tags | 5520 | 27.60% |
| welfare_tags | 18280 | 91.40% |

腾讯样本无薪资、无学历、无 `company_url` 是来源特性，不应强行补值；清洗结果保留为 `null`。

## 去重观察

- `(source, source_job_id)` 在当前样本中未发现重复组。
- `(source, source_job_id, content_hash)` 未发现重复组。
- `content_hash` 未发现重复组。
- `job_url` 有 2 个重复组、4 行，建议作为弱去重参考，不作为唯一主键。

## 推荐 Clean Schema

| field | type | rule |
|---|---|---|
| job_id | string | 优先 `source:source_job_id`；如果缺失，用 `source_dataset:sample:<sample_id>`，必要时追加 `content_hash` 前缀 |
| source | string | `zhilian` / `tencent` |
| source_dataset | string | 保留来源批次，如 `zhilian-full`、`tencent-full` |
| source_job_id | string | 原站职位 ID，原样保留 |
| job_url | string/null | 原站链接，缺失为 null |
| job_title | string | `title_normalized`，回退原始 `title` |
| job_category | string | 规则重算，枚举见下方分类规则 |
| company_name | string/null | 原样清洗空白 |
| city | string/null | 标准城市名 |
| district | string/null | 优先原字段，回退从 `city` 解析出的区县 |
| province | string/null | 由城市字典补全 |
| country | string/null | 中国 / 海外国家 / 未知 |
| salary_text | string/null | 原始薪资文本 |
| salary_min | integer/null | 月薪下限，人民币元 |
| salary_max | integer/null | 月薪上限，人民币元 |
| salary_avg | integer/null | 有上下限取均值，单边值取该边 |
| salary_unit | string/null | 推荐 `CNY/month`，不可转月薪则 null |
| experience_text | string/null | 原始经验文本 |
| experience_min | integer/null | 年限下限 |
| experience_max | integer/null | 年限上限 |
| education_text | string/null | 原始学历文本 |
| education_level | string/null | `不限/大专/本科/硕士/博士` |
| company_size | string/null | 原样保留 |
| industry | string/null | 来自 `industry_name` |
| skills | array/string | JSONL 用数组，CSV 用分号拼接 |
| is_tech_related | integer | 最终规则重算 |
| is_ai_related | integer | 最终规则重算 |
| is_llm_related | integer | 最终规则重算 |
| is_fresh_graduate_friendly | integer | 最终规则重算 |
| posted_date | date/null | 优先 `posted_at_date` |
| crawl_date | date/null | 从 `crawled_at` 截取日期 |
| description_cleaned | string/null | 规范化后的 JD 全文 |
| responsibility_text | string/null | 职责段，优先切段结果，回退原字段 |
| requirement_text | string/null | 要求段，优先切段结果，回退原字段 |

## 推荐清洗规则

1. 去重规则：主键候选为 `(source, source_job_id)`；如果后续保留历史快照，唯一键改为 `(source, source_job_id, content_hash)`。`job_url` 只作辅助判断。
2. `job_id` 生成：最新职位使用 `source:source_job_id`；缺失 ID 时用 `source_dataset:sample:<sample_id>`；多版本时可追加 `content_hash`。
3. 薪资解析：只解析月薪口径，支持 `K/千/万/元`、区间、单值、`13薪` 后缀；`面议`、空值、天/小时/周/年薪不强转。
4. 经验解析：支持 `1-3年`、`3-5年`、`三年以上工作经验`、`1年以下`；`经验不限/不限` 保留为 null 年限，但可参与应届友好判断。
5. 学历标准化：枚举 `不限/大专/本科/硕士/博士`；高中、中专、初中等暂不硬塞进枚举，可在原始字段保留。
6. 城市标准化：城市名去后缀、拆 `城市·区县`，补省份和国家；海外和港澳台单独标记，缺失为 null/未知。
7. `job_category` 分类：按关键词重算，采用加权规则，标题/结构化标签权重大于 JD 全文，避免 JD 中的“测试、设计、运营”等泛词抢走主类；标题或结构化标签命中强 LLM 词时优先归为 `llm_aigc`。
8. AI/大模型识别：`llm_aigc` 识别大模型、LLM、AIGC、RAG、LangChain、Agent、GPT、Prompt、多模态、模型推理/训练/部署/优化等；`ai_algorithm` 识别 AI、AIops、AIOT、算法、机器学习、深度学习、NLP、CV、推荐、PyTorch、TensorFlow 等。英文短词使用边界匹配，避免 Maintenance、Raiders、Affairs 这类误报。
9. 应届友好识别：标题/JD 命中应届、校招、毕业生、实习、管培生、intern/junior；或经验为 `1年以下`；`经验不限` 可标记，但需排除高级/资深/专家/经理/总监等强资深职位。
10. 技能抽取：结合 `requirement_text`、切分出的要求段和 `skill_tags`；词典匹配保守优先，英文短词使用 ASCII 边界，后续可加同义词归一。
11. 缺失值处理：数值字段缺失用 null，不用 0；字符串缺失用 null；布尔标志最终输出 0/1。
12. 腾讯字段处理：腾讯无薪资/学历是来源特性，`salary_*` 和 `education_level` 保持 null，不用智联均值或岗位均值补齐。
13. 智联/腾讯统一：智联的薪资、学历、公司行业字段较完整；腾讯的 `tags` 可拆为 BG/职类/产品，但最终 clean schema 只保留统一字段，源特有字段可后续放扩展表。

## 抽样辅助字段复用判断

| field | conclusion |
|---|---|
| sample_category | 可作为抽样覆盖和人工 QA 参考，不建议直接作为最终 `job_category` |
| is_tech_related_seed | 可作召回参考；最终应由 `job_category`、标题、描述、技能重算 |
| is_ai_related_seed | 可作 AI 样本保底参考；最终应按 AI/算法/大模型关键词重算 |
| is_llm_related_seed | 可作大模型样本保底参考；最终应按 LLM/AIGC/RAG/Agent 等关键词重算 |
| is_fresh_graduate_friendly_seed | 可作验证参考；最终应结合经验、标题、JD 文案重算 |

## 小样例输出

本次生成 275 条 clean 样例，11 个 `sample_category` 各 25 条。

输出：

```text
cleaner/output/clean_jobs_sample.csv
cleaner/output/clean_jobs_sample.jsonl
cleaner/output/clean_jobs_sample_profile.json
```

复跑命令：

```powershell
Run in Windows PowerShell:
python G:\Projection\BigData\大二下实训\job-insight\cleaner\scripts\build_clean_sample.py
```
