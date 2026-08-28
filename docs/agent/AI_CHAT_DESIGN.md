# AI 对话智能体设计

状态：产品化增强。系统会在 MVP 中预留入口和会话表，第一版可先实现固定意图问答；完整 LLM/RAG 能力可分阶段接入。

## 定位

智能体不是通用闲聊助手，而是基于项目数据库和 Spark 分析结果的岗位洞察问答助手。它服务于求职者、企业 HR、教育机构和行业研究者，帮助用户用自然语言查询 AI/大模型岗位与相关技术岗位的薪资、城市、技能、学历、经验和企业招聘特征。

总控原则：

- 回答必须优先基于本项目数据。
- 无数据支撑时明确说明无法回答，不编造结论。
- 不影响 `crawler -> clean -> HDFS -> Spark -> DataX -> MariaDB -> API -> frontend` 主链路。
- 第一版优先做可控问答，不做完全自由的自动 SQL 生成。

## 技术选型

推荐语言和框架：

- 主后端：Java / Spring Boot，继续作为前端统一访问入口。
- 智能体服务：Python / FastAPI，负责意图识别、指标查询编排、RAG 检索和 LLM 总结。
- 数据库：MariaDB，存储 clean 明细表、Spark 聚合分析表、用户和问答日志。
- 可选向量库：Chroma 或 FAISS，用于检索项目报告、字段说明、清洗规则和指标口径。
- 大模型：通过可配置 API 调用，后续由 `.env` 管理模型地址和密钥。

推荐架构：

```text
Vue / ECharts 前端
  -> Spring Boot: POST /api/agent/chat
  -> Python FastAPI agent-service
  -> MariaDB 分析表 + clean 岗位明细表
  -> 可选向量库 Chroma / FAISS
  -> LLM API
```

## 数据来源优先级

1. MariaDB 中的 Spark 分析结果表。
2. MariaDB 中的 clean 结构化岗位明细表。
3. 项目报告中的结论摘要、字段说明和指标口径。
4. 必要时再使用岗位描述字段进行补充。
5. 不使用未经清洗或未纳入项目的数据直接生成结论。

## 第一版功能范围

第一版建议支持 5 到 8 类固定意图，保证演示稳定：

- 城市机会分析：哪个城市 AI 岗位最多、平均薪资最高、应届岗位更多。
- 薪资对比分析：AI 岗位与 Java、Python、前端、数据开发等岗位的薪资差异。
- 技能需求分析：大模型岗位常见技能、高频技能组合、技能与薪资的关系。
- 学历经验分析：本科、硕士、博士岗位占比和薪资差异；应届、1-3 年、3-5 年岗位分布。
- 企业画像分析：不同公司规模、行业、融资阶段的岗位数量、薪资和经验要求。
- 岗位推荐建议：根据用户输入的城市、学历、经验和技能，给出可投方向建议。
- 图表解读：解释当前可视化大屏中的关键趋势和异常点。
- 项目说明问答：解释数据来源、清洗规则、指标口径和分析方法。

示例问题：

- 哪个城市更适合找 AI 岗位？
- 大模型岗位常见技能有哪些？
- 应届生适合投哪些技术方向？
- AI 岗位和 Java 后端岗位薪资差异大吗？
- 北京和深圳的大模型岗位有什么差异？
- 本科和硕士岗位薪资差异明显吗？
- 帮我总结当前可视化大屏的关键结论。

## 推荐实现方式

第一版采用“意图识别 + 固定 SQL 模板 + LLM 总结”的方式：

```text
用户问题
  -> 识别意图和筛选条件
  -> 匹配固定 SQL 模板或调用已有后端指标接口
  -> 查询 MariaDB 中的真实指标数据
  -> 将结果和指标口径交给 LLM 生成中文解释
  -> 返回答案、引用指标、数据来源和可视化建议
```

这样可以降低 SQL 生成错误、数据越权、慢查询和大模型编造的风险，也更适合现场演示与讲解。

## 不建议第一版直接实现

- 不建议让 LLM 自由生成 SQL 并直接访问数据库。
- 不建议接入未清洗的网页原始内容作为主要回答依据。
- 不建议让智能体修改数据库、触发爬虫或改动分析任务。
- 不建议把智能体作为 MVP 主流程的依赖。

如果后续需要 Text-to-SQL，必须增加：

- 数据库只读账号。
- SQL 白名单或表白名单。
- 查询超时和返回行数限制。
- 禁止 `insert`、`update`、`delete`、`drop`、`alter` 等写操作。
- 查询日志和错误回退回答。

## 接口设想

后端统一接口：

```http
POST /api/agent/chat
```

请求示例：

```json
{
  "question": "北京和深圳的大模型岗位薪资差异大吗？",
  "filters": {
    "jobCategory": "llm",
    "city": ["北京", "深圳"],
    "experienceLevel": null,
    "educationLevel": null
  },
  "sessionId": "optional-session-id"
}
```

响应示例：

```json
{
  "answer": "根据当前分析结果，北京和深圳的大模型岗位平均薪资接近，但北京岗位数量更多，深圳在高薪区间占比更高。具体结论需要以后端实际指标为准。",
  "intent": "city_salary_compare",
  "metrics": [
    {
      "name": "城市平均薪资",
      "source": "analysis_city_salary",
      "filters": "job_category=llm, city in (北京, 深圳)"
    }
  ],
  "chartSuggestion": "可展示城市薪资柱状图和岗位数量对比图",
  "dataAvailable": true
}
```

Python 智能体服务内部接口可设计为：

```http
POST /agent/chat
```

Spring Boot 负责鉴权、转发、日志和统一响应格式，FastAPI 负责问答编排。

问答会话和消息保存到：

- `agent_chat_session`
- `agent_chat_message`

## 模块划分

建议后续新增目录：

```text
agent-service/
  app/
    main.py
    config.py
    routers/
    services/
    intents/
    sql_templates/
    rag/
    schemas/
  tests/
  README.md
```

职责边界：

- `backend/`：暴露 `/api/agent/chat`，调用 Python 服务，统一返回给前端。
- `agent-service/`：实现意图识别、指标查询、RAG 检索和 LLM 总结。
- `frontend/`：增加智能问答面板或独立页面。
- `docs/agent/`：维护智能体设计、意图清单、提示词和安全约束。

## RAG 增强方案

如果需要让智能体解释项目本身，可将以下文档切片入库：

- `docs/data/RAW_SCHEMA.md`
- `docs/data/CLEAN_SCHEMA.md`
- `docs/data/CLEANING_RULES.md`
- `docs/data/PIPELINE.md`
- `docs/api/openapi.yaml`
- `docs/report/` 中的项目报告和分析结论

RAG 只用于解释数据来源、指标口径、清洗规则和报告结论，不替代 MariaDB 指标查询。

## 前端展示建议

- 在可视化大屏右侧增加“智能问答”抽屉或独立页面。
- 问答结果中展示引用指标、筛选条件和推荐查看的图表。
- 当数据不足时显示“当前数据不足以回答该问题”，避免给出确定结论。
- 提供几个预设问题按钮，降低演示时输入成本。

## 落地顺序

1. 稳定 clean schema、Spark 分析表、MariaDB 表结构和后端指标 API。
2. 冻结智能体支持的意图清单和每个意图对应的数据来源。
3. 后端预留 `POST /api/agent/chat`，但不阻塞 MVP 图表。
4. 新增 Python FastAPI `agent-service`，先用规则识别意图和固定 SQL 模板查询。
5. 接入 LLM，只让 LLM 基于查询结果生成中文总结。
6. 前端增加问答入口和预设问题。
7. 可选加入 RAG，用于解释报告、字段和清洗规则。

## 风险与约束

- 编造风险：回答必须带数据来源或明确数据不足。
- 口径风险：回答中的指标口径要与 Spark 分析和前端图表一致。
- SQL 风险：第一版使用固定 SQL 模板；后续 Text-to-SQL 必须受限。
- 性能风险：复杂统计应由 Spark 预先产出，问答服务只查 MariaDB 指标表。
- 安全风险：数据库账号只读，密钥写入 `.env`，不提交到 Git。
- 演示风险：准备预设问题和稳定样例数据，保证答辩时可复现。
