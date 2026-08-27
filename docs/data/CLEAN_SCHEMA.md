# Clean 岗位数据 Schema

状态：已根据 `cleaner/src/jobclean/exporters/clean_schema.py` 同步，作为 Spark 分析、MySQL 表结构、后端 API 和前端可视化的 clean 明细层字段合同。

## 适用范围

clean 明细层由 `jobclean clean --clean-schema-output <path>` 生成，支持 `.json`、`.jsonl` 和 `.csv` 输出。

- JSON / JSONL：`skills` 为字符串数组。
- CSV：字段顺序与下表一致，`skills` 用英文分号 `;` 拼接。
- 字段总数：34。
- 一行数据表示一个清洗后的招聘岗位记录。

## 通用缺失值口径

- 文本字段：无法取得或清洗后为空时为 `null`；CSV 中表现为空单元格。
- 数值字段：无法解析时为 `null`；不做均值、众数或业务猜测填充。
- 数组字段：无技能命中时为 `[]`；CSV 中表现为空字符串。
- 标志位字段：固定为 `0` 或 `1`，不使用 `null`。
- `job_category`：始终有值，无法归类时为 `other`。

## 字段定义

| 序号 | 字段 | 类型 | 缺失值 | 说明与生成规则 |
| --- | --- | --- | --- | --- |
| 1 | `job_id` | string | 不应为空 | 项目内稳定岗位 ID。优先使用 `source:source_job_id`；缺少源站 ID 时使用 `source_dataset:sample:<sample_id 或 content_hash前12位>`。 |
| 2 | `source` | string | null | 数据来源，小写化，例如 `zhilian`、`tencent`。 |
| 3 | `source_dataset` | string | null | 数据集名称或样本库名称，例如 `zhilian-full`、`tencent-full`、`mixed-sample`。 |
| 4 | `source_job_id` | string | null | 源站岗位 ID。 |
| 5 | `job_url` | string | null | 岗位详情页链接。 |
| 6 | `job_title` | string | null | 标准化岗位标题，来自 `title_normalized`，保留岗位关键信息，不做翻译或过度归并。 |
| 7 | `job_category` | string enum | `other` | 项目岗位类别，按标题、结构化标签、行业、技能、描述等综合文本加权分类生成；标题/结构化字段命中 LLM 强信号时优先归为 `llm_aigc`。枚举见“岗位类别枚举”。 |
| 8 | `company_name` | string | null | 公司名称。 |
| 9 | `city` | string | null | 标准化城市名，例如 `深圳`；远程、全国、海外国家名等非城市值会清空。 |
| 10 | `district` | string | null | 区县，例如 `南山区`；可来自原始 `district` 或 `城市·区县` 拆分。 |
| 11 | `province` | string | null | 省份、直辖市、自治区或港澳台名称，例如 `广东`、`上海`。 |
| 12 | `country` | string | null 或 `未知` | 国家或地区，例如 `中国`、`美国`、`中国香港`、`未知`。 |
| 13 | `salary_text` | string | null | 原始薪资文本，用于追溯。 |
| 14 | `salary_min` | integer | null | 月薪下限，单位人民币元。无法解析或非月薪时为空。 |
| 15 | `salary_max` | integer | null | 月薪上限，单位人民币元。无法解析或非月薪时为空。 |
| 16 | `salary_avg` | integer | null | 月薪均值。上下限都有时为四舍五入后的平均值；只有单侧时取该侧；无薪资时为空。 |
| 17 | `salary_unit` | string enum | null | 当前固定为 `CNY/month`；只有 `salary_avg` 非空时填充。 |
| 18 | `experience_text` | string | null | 原始经验文本。 |
| 19 | `experience_min` | integer | null | 经验下限，单位年。`1年以下` 输出 `0`。 |
| 20 | `experience_max` | integer | null | 经验上限，单位年。`3年以上` 上限为空。 |
| 21 | `education_text` | string | null | 原始学历文本。 |
| 22 | `education_level` | string enum | null | 标准化学历，枚举为 `不限`、`大专`、`本科`、`硕士`、`博士`；高中/中专/初中/其他等不强行归类，输出为空。 |
| 23 | `company_size` | string | null | 公司规模原文或标准化文本。 |
| 24 | `industry` | string | null | 行业名称，来自 `industry_name`。 |
| 25 | `skills` | array<string> | `[]` | 技能词列表，来自技能标签和岗位要求段抽取，去重后保留顺序。 |
| 26 | `is_tech_related` | integer flag | 0 或 1 | 是否技术相关岗位。技术类 `job_category` 或 AI 相关岗位为 `1`。 |
| 27 | `is_ai_related` | integer flag | 0 或 1 | 是否 AI 相关岗位。AI/LLM 类别或命中 AI 关键词时为 `1`。 |
| 28 | `is_llm_related` | integer flag | 0 或 1 | 是否大模型/AIGC/LLM 相关岗位。`llm_aigc` 类别或命中 LLM 关键词时为 `1`。 |
| 29 | `is_fresh_graduate_friendly` | integer flag | 0 或 1 | 是否应届/低经验友好。由应届关键词、低经验范围或经验不限且非高级岗位等规则计算。 |
| 30 | `posted_date` | string(date-like) | null | 发布时间，优先 `posted_at_date`，否则使用 `posted_at_raw`。 |
| 31 | `crawl_date` | string(date) | null | 采集日期，取 `crawled_at` 前 10 位。 |
| 32 | `description_cleaned` | string | null | 清洗后的岗位描述全文。 |
| 33 | `responsibility_text` | string | null | 岗位职责段，来自描述切分或源字段。 |
| 34 | `requirement_text` | string | null | 任职要求段，来自描述切分或源字段。 |

## 岗位类别枚举

`job_category` 由 `classify_job_category` 按 v1 加权规则生成：

- 标题命中关键词计 5 分。
- 结构化信息命中关键词计 3 分，包括 `job_family`、`product`、`tags`、`skill_tags`、`industry_name`。
- 描述信息命中关键词计 1 分，包括清洗描述、原始描述、职责段和要求段。
- 标题或结构化信息命中 LLM/AIGC 强信号时，直接优先归为 `llm_aigc`。
- 取最高分对应类别；全部未命中时为 `other`。
- 字段名和枚举值作为 v1 合同冻结，后续只允许小幅调整关键词和权重，不改字段名与枚举值。

| 枚举值 | 含义 | 代表关键词 |
| --- | --- | --- |
| `llm_aigc` | 大模型 / AIGC / 生成式 AI | 大模型、LLM、AIGC、AI Agent、Foundation Model、RAG、LangChain、Prompt、Agent、GPT、多模态、模型训练、模型推理、Diffusion |
| `ai_algorithm` | AI 算法 / 机器学习 | 人工智能、AI、AIOps、AIoT、机器学习、深度学习、算法、推荐、NLP、CV、PyTorch、TensorFlow |
| `data_bigdata` | 数据 / 大数据 | 大数据、数据开发、数据分析、数据仓库、BI、ETL、Hadoop、Spark、Flink、Hive、SQL |
| `frontend_dev` | 前端开发 | 前端、Web 前端、Vue、React、JavaScript、TypeScript、HTML、CSS |
| `mobile_client_dev` | 移动端 / 客户端 | Android、iOS、Flutter、客户端、小程序、鸿蒙 |
| `test_ops_security` | 测试 / 运维 / 安全 | 测试、运维、DevOps、SRE、安全、QA、自动化测试 |
| `hardware_chip_embedded` | 硬件 / 芯片 / 嵌入式 | 嵌入式、芯片、FPGA、硬件、单片机、物联网 |
| `backend_dev` | 后端 / 服务端 | 后端、服务端、Java、Python、Go、Spring、微服务、Node |
| `product_ops_design` | 产品 / 运营 / 设计 | 产品经理、产品运营、运营、UI、设计、交互 |
| `sales_marketing_support` | 销售 / 市场 / 支持 | 销售、商务、市场、售前、售后、客服、客户成功 |
| `other` | 其他或未归类 | 无上述命中 |

## 技术标志位口径

- `is_tech_related = 1`：`job_category` 属于 `llm_aigc`、`ai_algorithm`、`data_bigdata`、`backend_dev`、`frontend_dev`、`mobile_client_dev`、`test_ops_security`、`hardware_chip_embedded`，或 `is_ai_related = 1`。
- `is_ai_related = 1`：`job_category` 为 `llm_aigc` / `ai_algorithm`，或综合文本命中 AI 关键词。
- `is_llm_related = 1`：`job_category` 为 `llm_aigc`，或综合文本命中大模型/AIGC/LLM 关键词。
- `is_fresh_graduate_friendly = 1`：命中应届、校招、实习、毕业生、管培生、intern、junior 等关键词；或经验范围为 `0-1` 年；或经验文本为 `经验不限` / `不限` 且标题不含高级、资深、专家、负责人、经理、总监、架构、leader、principal、senior 等高级岗位信号。

## 下游使用约束

- Spark 分析、MySQL 明细表、后端 API 和前端图表应以本文件字段名为准。
- 薪资分析必须使用 `salary_min`、`salary_max`、`salary_avg` 和 `salary_unit`，不能直接从 `salary_text` 重新猜测。
- 城市分析优先使用 `city` + `province`，海外或无法定位记录需结合 `country` 处理。
- 技能分析优先使用 `skills`，不要从 `description_cleaned` 重复抽取，除非明确进入二次增强阶段。
- 需要保留原始字段追溯时，应回到 raw/enriched 输出；clean 明细层只保留分析必要字段。
