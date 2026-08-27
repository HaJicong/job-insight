# 清洗规则

状态：已根据 `cleaner/src/jobclean/` 当前实现同步，作为 clean 明细层生成规则和下游分析口径。

## 输入与输出

当前清洗模块支持两类输入：

- JSON：读取 jobclaw 导出的招聘记录数组。
- SQLite：只读读取 `job_records` 表；默认只取 `is_latest = 1` 的最新版本，可用 `--all-versions` 包含历史版本。

标准 clean 明细层输出由以下命令生成：

```bash
cd cleaner
uv run python -m jobclean clean \
  --db <jobclaw.sqlite> \
  --output ../data/clean/cleaned_jobs.json \
  --clean-schema-output ../data/clean/clean_jobs.jsonl \
  --report ../data/clean/clean_report.json
```

`--clean-schema-output` 支持 `.json`、`.jsonl`、`.csv`。后续 Spark、MySQL、后端和前端以 `docs/data/CLEAN_SCHEMA.md` 中的 34 字段为准。

## 去重与版本口径

- SQLite 输入默认通过 `is_latest` 过滤历史版本，只读取最新岗位记录。
- clean 模块当前不做跨批次、跨数据源的强去重。
- 下游如需去重，应优先使用 `job_id`；同源数据可用 `source + source_job_id`，缺少源站 ID 时使用 `source_dataset + sample_id/content_hash` 生成的回退 ID。
- 原始数据不覆盖，clean 输出单独保存。

## 标题标准化

清洗器：`cleaners/title.py`

规则：

- 对标题做 NFKC 归一，统一全角/半角字符。
- 去除腾讯标题中常见的 `#...#` 包裹。
- 去除 `27260-` 这类数字前缀。
- 折叠多余空白。
- 不翻译、不删除括号补充信息、不做过度语义归并。

示例：

```text
#27260-王者荣耀-后端开发# -> 王者荣耀-后端开发
```

## 城市、省份、国家标准化

清洗器：`cleaners/city.py`

规则：

- 支持 `深圳·南山区`、`杭州-余杭` 等格式拆分为城市和区县。
- 去除城市后缀，例如 `深圳市 -> 深圳`。
- 使用内置城市-省份映射补全省份，覆盖直辖市、省会和主要技术岗位城市。
- 港澳台输出 `中国香港`、`中国澳门`、`中国台湾`，但不视为大陆境内。
- 海外城市输出对应国家，例如 `新加坡`、`美国`、`日本`。
- `远程`、`全国`、`海外`、`不限`、国家名误填城市列等非城市值会清空 `city`，尽量保留 `country`。
- 未知城市保留原始头部作为 `city`，`province` 为空，`country` 为 `未知`。

下游口径：

- 城市聚合使用 `city`。
- 省份聚合使用 `province`。
- 境内外判断优先结合 `country`；clean schema 不单独输出 `is_china`。

## 经验标准化

清洗器：`cleaners/experience.py`

输出字段：

- `experience_min`
- `experience_max`

规则：

- `3-5年`、`3~5年` -> `(3, 5)`。
- `三年以上工作经验`、`5年以上` -> `(3, null)`、`(5, null)`。
- `1年以下`、`一年以下` -> `(0, 1)`，表示入门级区间，不等同于经验不限。
- `不限`、`经验不限`、`无要求`、空值 -> `(null, null)`。
- 支持常见中文数字：一、两、二、三、四、五、六、七、八、九、十。
- 无法识别时不猜测，输出空值。

## 薪资标准化

清洗器：`cleaners/salary.py`

输出字段：

- `salary_min`
- `salary_max`
- `salary_avg`
- `salary_unit`

规则：

- 所有成功解析的薪资统一为人民币月薪，单位为元。
- `4-6万` -> `(40000, 60000)`。
- `15-25K` / `15-25k` -> `(15000, 25000)`。
- `8千-1.2万` -> `(8000, 12000)`。
- `8000-13000元` -> `(8000, 13000)`。
- `15-25K·13薪`、`1.5-3万·14薪`：剥离 `13薪` / `14薪` 年终奖后缀，不折算进月薪。
- 单值薪资：`2000元` -> `(2000, 2000)`。
- 上下界薪资：`1000元以下` -> `(null, 1000)`；`2万以上` -> `(20000, null)`。
- `面议`、空值、无数字 -> `(null, null)`。
- 日薪、周薪、时薪、年薪等带 `/天`、`/周`、`/时`、`/月`、`/年` 的计酬文本不换算为月薪，输出空值，避免瞎猜。
- `salary_avg`：上下限都有时取四舍五入后的平均值；只有一侧时取该侧；无薪资时为空。
- `salary_unit`：只有薪资可解析时为 `CNY/month`，否则为空。

## 学历标准化

清洗器：`cleaners/education.py`

输出字段：

- `education_level`

枚举：

- `不限`
- `大专`
- `本科`
- `硕士`
- `博士`

规则：

- 从高到低匹配，复合文本取较高层级。
- `研究生` -> `硕士`。
- `学士` -> `本科`。
- `专科`、`高职` -> `大专`。
- `学历不限`、`无要求` -> `不限`。
- `高中`、`中专/中技`、`初中及以下`、`其他` 没有枚举槽位，不强行归入 `不限`，输出空值。

## 标签解析

清洗器：`cleaners/tags.py`

规则：

- 腾讯 `tags` 按 `BG;职类;产品` 三段解析，输出中间 enriched 字段 `org_unit`、`job_family`、`product`。
- 腾讯 BG 白名单包括 `IEG`、`CSIG`、`WXG`、`TEG`、`CDG`、`PCG`、`S1`、`S2`、`S3`。
- 非腾讯来源不按位置拆分 `tags`，避免把智联技能或福利标签误拆成组织/职类/产品。
- clean schema 最终不输出 `org_unit`、`job_family`、`product`，但岗位分类和范围判断会使用这些中间字段。

## 描述切分

清洗器：`cleaners/description.py`

输出字段：

- `description_cleaned`
- `responsibility_text`
- `requirement_text`

规则：

- 先清理换行、空白和项目符号。
- 识别 `岗位职责`、`工作职责`、`工作内容`、`职位描述`、`Responsibilities` 等职责标题。
- 识别 `任职要求`、`任职资格`、`岗位要求`、`Qualifications`、`Requirements` 等要求标题。
- 识别福利、待遇等尾部段落，避免混入任职要求。
- 有标题时按标题路由；无标题时按段落位置补齐职责和要求。
- 多个同类标题段取最长内容，其他段进入 `extra`，不丢弃原文。
- 默认纯规则切分，不访问网络。
- 只有显式传入 `--use-llm` 且配置有效大模型密钥时，才对低质量切分启用 LLM 修复；LLM 输出必须能在原文中找到，否则回退规则结果。

## 技能抽取

清洗器：`cleaners/skills.py`

输出字段：

- `skills`

规则：

- 技能词典来自 `cleaner/src/jobclean/data/skills_seed.txt`。
- 抽取来源包括任职要求段和源站技能标签。
- 中文技能使用子串匹配。
- 英文技能使用 ASCII 边界保护，避免 `AI` 命中 `available`、`Go` 命中 `Google`。
- 最长匹配优先，避免 `C` 在 `C++`、`C#` 内误触发。
- 同一技能来自正文和标签时只保留一次，并优先标记为正文来源。
- clean schema 仅输出技能名列表；技能来源保留在 enriched 中间结果，不进入最终 34 字段。

## 范围过滤

清洗器：`cleaners/scope.py`

输出位置：

- `in_scope` 是 enriched 中间字段，不进入最终 clean schema。

规则：

- 智联属于预筛源，上游已经按 IT/技术类目采集，默认纳入范围。
- 腾讯等广撒源：`job_family == 技术` 直接纳入；其他职类需要标题或描述命中数字经济/新一代信息技术关键词。
- 关键词覆盖 AI、AIGC、LLM、NLP、CV、大数据、数据仓库、云计算、物联网、网络安全、后端、前端、Java、Python、Spark、Hadoop、Kafka 等。
- 英文短词使用边界保护，避免 `AI` 命中 `Sai` 等误匹配。

## 岗位类别分类

实现位置：`exporters/clean_schema.py`

分类输入：

- 标准化标题
- 腾讯标签拆解后的 `job_family`、`product`
- 原始 `tags` / `skill_tags`
- 行业
- 清洗后的描述、职责、要求

v1 规则：

- 使用加权评分，不再按单纯类别顺序匹配。
- 标题字段命中关键词计 5 分。
- 结构化字段命中关键词计 3 分，包括 `job_family`、`product`、`tags`、`skill_tags`、`industry_name`。
- 描述字段命中关键词计 1 分，包括 `desc_cleaned`、`description_text`、`responsibility_text`、`requirement_text`。
- 标题或结构化字段命中 LLM/AIGC 强信号时，直接优先归为 `llm_aigc`，避免“大模型 Python 工程师”被普通后端或 Python 关键词抢走类别。
- 取最高分对应的类别；无任何关键词命中时归为 `other`。
- `job_category` 字段名和枚举值作为 v1 合同冻结，后续允许微调关键词和权重，但不改字段名与枚举值。
- 具体枚举和代表关键词见 `docs/data/CLEAN_SCHEMA.md`。

## 标志位计算

实现位置：`exporters/clean_schema.py`

### `is_tech_related`

值为 `1` 的情况：

- `job_category` 属于技术类：`llm_aigc`、`ai_algorithm`、`data_bigdata`、`backend_dev`、`frontend_dev`、`mobile_client_dev`、`test_ops_security`、`hardware_chip_embedded`。
- 或 `is_ai_related = 1`。

### `is_ai_related`

值为 `1` 的情况：

- `job_category` 为 `llm_aigc` 或 `ai_algorithm`。
- 或综合文本命中 AI 关键词，例如人工智能、机器学习、深度学习、算法、推荐系统、NLP、CV、PyTorch、TensorFlow 等。

### `is_llm_related`

值为 `1` 的情况：

- `job_category` 为 `llm_aigc`。
- 或综合文本命中 LLM / AIGC 关键词，例如大模型、大语言模型、LLM、AIGC、RAG、LangChain、Prompt、Agent、GPT、多模态、Diffusion 等。

### `is_fresh_graduate_friendly`

值为 `1` 的情况：

- 综合文本命中应届、校招、校园招聘、毕业生、实习、管培生、trainee、intern、junior。
- 或 `experience_min = 0` 且 `experience_max` 为空或小于等于 1。
- 或 `experience_text` 为 `经验不限` / `不限`，且标题不含高级岗位信号。

高级岗位信号包括：

- 高级
- 资深
- 专家
- 负责人
- 经理
- 总监
- 架构
- leader
- principal
- senior

## 缺失值处理

- 数值字段无法解析时保持空值，不用 0 代替未知。
- 分类字段无法归类时使用 `other`。
- 学历低于大专或无法映射时为空，不归到 `不限`。
- 城市无法识别时保留可疑头部城市并标记 `country = 未知`；明显非城市词清空城市。
- 薪资面议、日薪、周薪、时薪、年薪不折算为月薪。
- 腾讯缺少薪资和学历时如实为空，不补全。
- 技能无命中时为空列表，不使用 `未知`。

## 下游分析注意事项

- Spark 需要保留 `salary_text`、`experience_text`、`education_text` 作为口径核查字段，但聚合应使用标准化字段。
- MySQL 字段类型应与 `docs/data/CLEAN_SCHEMA.md` 对齐，标志位可用 `TINYINT`，薪资/经验可用整数。
- 后端 API 不应重新解析薪资、经验、学历和技能。
- 前端图表文案必须说明薪资为人民币月薪，且 `13薪/14薪` 未折算进月薪。
- AI 问答二期应优先查询 MySQL clean 明细表和 Spark 聚合表，不直接基于原始脏文本生成结论。
