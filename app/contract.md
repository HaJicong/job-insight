# Spec-3 前后端接口契约（唯一权威）

后端 Spring Boot 与前端 Vue 都按本文件实现；改接口必须先改这里。

## 0. 通用约定

- 前缀 `/api`；JSON 字段一律 **camelCase**（数据库列 `salary_median` → `salaryMedian`）。
- 响应外壳：`{ "code": 0, "message": "ok", "data": … }`。`code` 非 0 为业务错误，同时设置 HTTP 状态码：400 参数错误、401 未登录或令牌失效、403 无权限、404 不存在、409 冲突、429 超配额或限流、500 内部错误、503 依赖不可用。
- 分页：`{ "items": [...], "total": 123, "page": 1, "size": 20 }`，`page` 从 1 开始。
- 认证：`Authorization: Bearer <JWT>`（HS256，载荷 `sub`=用户 ID、`username`、`role`、`exp`，有效期 7 天）。角色只有 `student`、`admin`。
- 访问级别：**公开**（不要登录）、**登录**（任意角色）、**管理员**。
- JSON 字符串列（`tierMix`、`eduMix`、`topSkills`、`categoryMix`、`topCategories`、`topCities`、`topCooccur`、`suggestPayload`、`rawExamples`）由后端解析成 JSON 对象或数组返回；解析失败原样返回字符串。
- 数值比率一律 0–1 小数（前端负责转百分比）；薪资单位元/月；日期 `YYYY-MM-DD`，时间 ISO-8601。
- `skill_ids`、`required_ids` 这类逗号串由后端拆成数组。

## 1. 数据库

同一个 MariaDB 实例两个库：

| 库 | 内容 | 谁写 | 后端权限 |
|---|---|---|---|
| `ji_ads` | 数仓回流的 29 张表（`sql/mariadb/ji_ads_mirror.sql`）+ `ads_sync_batch`、`pipeline_run_log` + 4 个语义视图 `v_q_*`（`sql/mariadb/semantic_views.sql`） | 回流账号 `ji_loader`（`load_mariadb` / DataX）；演示数据由初始化脚本灌入 | `ji_app` 账号只读；`ji_reader` 只读 4 个视图（S5 专用） |
| `ji_app` | 业务表（`sql/mariadb/ji_app.sql`，含 `review_pull_contract.sql` 的三张回流契约表） | 后端 | `ji_app` 账号读写 |

**数据模式**：`ads_sync_batch` 最新一批的 `export_mode` 为 `demo` 时表示当前是虚拟演示数据（初始化脚本写入），为 `json` / `datax` 时是数仓真实回流。前端在顶栏与大屏显示「演示数据」角标。

## 2. 接口清单

类型写法：`T[]` 数组，`?` 可空，`|` 枚举。

### 2.1 系统与认证

| 方法 路径 | 级别 | 请求 | 响应 `data` |
|---|---|---|---|
| `GET /api/system/info` | 公开 | — | `SystemInfo` |
| `POST /api/auth/login` | 公开 | `{username, password}` | `LoginResult` |
| `POST /api/auth/register` | 公开 | `{username, password, displayName}`（用户名 3–32 位字母数字下划线，密码 ≥ 8 位） | `LoginResult`（角色固定 student） |
| `POST /api/auth/demo` | 公开（`JI_DEMO_LOGIN=true` 时可用，否则 403） | — | `LoginResult`（共享演示学生 `demo`） |
| `GET /api/auth/me` | 登录 | — | `User` |
| `POST /api/internal/cache/refresh` | 头 `X-Internal-Token` 等于 `JI_INTERNAL_TOKEN` | — | `{reloadedAt, jobs, skills}` |

```ts
SystemInfo { dataMode: 'demo'|'json'|'datax'|'empty', batchId?: string, dt?: string, syncedAt?: string,
             llmEnabled: boolean, llmModel?: string, demoLogin: boolean, version: string,
             indexJobs: number, indexLoadedAt?: string }
User { id: number, username: string, displayName: string, role: 'student'|'admin' }
LoginResult { token: string, user: User }
```

### 2.2 市场洞察（S6，全部公开，供业务页与大屏共用）

| 方法 路径 | 参数 | 响应 `data` |
|---|---|---|
| `GET /api/market/overview` | — | `{ kpis: Kpi[], batch: {batchId?, dt?, syncedAt?, dataMode} }`；`Kpi {key, value?, text?, sortNo}`，`key` 取 `ads_overview_kpi.metric_key`（`raw_rows`、`job_cnt`、`dup_removed`、`city_cnt`、`company_cnt`、`skill_cnt`、`skill_coverage`、`salary_coverage`、`salary_median`、`fresh_ratio`、`ai_ratio`、`llm_ratio`、`avg_skills`、`grounded_ratio`、`posted_range`、`overseas_cnt`） |
| `GET /api/market/dims` | — | `{ categories: {code, cn, isTech, sortNo}[], educations: {level, rank, sortNo}[], buckets: {type, code, label, sortNo}[], tiers: ['一线','新一线','其他'], skillL1: {code, cn, color}[] }`；`skillL1` 是技能大类及其固定颜色（见 §3 色板） |
| `GET /api/market/category` | — | `ads_category_dist` 行数组（`tierMix`、`eduMix` 为对象） |
| `GET /api/market/salary/box` | `groupType`=`edu`\|`exp`\|`city_tier`\|`category`\|`size`\|`industry`\|`city`\|`city_category`（缺省 `edu`）；`withSamples`=true/false（缺省 true） | `{ groups: SalaryBox[], samples: {groupValue, salaryAvg}[] }`；`SalaryBox` = `ads_salary_box` 行；`samples` 来自 `ads_salary_sample`（每组 ≤ 200） |
| `GET /api/market/salary/cross` | — | `ads_salary_cross` 行数组 |
| `GET /api/market/skills/rank` | `scope`=`ALL` 或类别编码（缺省 `ALL`）；`limit`（缺省 50，≤ 300） | `ads_skill_rank` 行数组（按 `rankNo`） |
| `GET /api/market/skills/cooccur` | `scope`（缺省 `ALL`） | `{ nodes: ads_skill_community 行[] (+ `pen`、`categoryL1`、`categoryL1Cn` 取自 rank/字典), links: ads_skill_cooccur 行[] }` |
| `GET /api/market/skills/{skillId}` | — | `SkillProfile` = `ads_skill_market_profile` 行（`topCategories`、`topCities`、`topCooccur` 已解析）；不存在 404 |
| `GET /api/market/city` | — | `ads_city_opportunity` 行数组（`topSkills` 已解析） |
| `GET /api/market/industry` | — | `ads_industry_dist` 行数组 |
| `GET /api/market/emerging/trend` | — | `ads_emerging_trend` 行数组 |
| `GET /api/market/emerging/cross` | `dimType`=`category`\|`city_tier`\|`salary_bucket`\|`edu`（缺省全部） | `ads_emerging_cross` 行数组 |
| `GET /api/market/ticker` | — | `{ items: {kind:'candidate'\|'review'\|'pipeline'\|'eval', text, at?}[] }`，大屏底部滚动条用（新技能候选、校验精度、最近调度、评测最好成绩，最多 20 条；不含任何个人信息） |

### 2.3 岗位与技能字典

| 方法 路径 | 级别 | 参数 / 请求 | 响应 `data` |
|---|---|---|---|
| `GET /api/jobs/search` | 公开 | `keyword?`（标题/公司模糊）、`category?`、`city?`、`tier?`、`education?`、`skillId?`、`industry?`（行业大类）、`exp?`（经验档）、`companySize?`（规模档）、`fresh?`(true)、`page`、`size`（≤ 50）；只含境内岗位（与分析口径一致） | 分页 `JobBrief` |
| `GET /api/jobs/{jobId}` | 公开 | `jobId` 需 URL 编码（含冒号） | `JobDetail` |
| `POST /api/jobs/match` | 登录 | `{ skills?: ProfileSkill[], category?, city?, tier?, freshOnly?: boolean, theta?: number(0.6), page, size }`；`skills` 缺省时用本人档案 | 分页 `JobMatch`，按 `matchScore` 降序 |
| `GET /api/skills/suggest` | 公开 | `q`（≥ 1 字，按标准名与别名前缀/包含匹配）、`limit`（缺省 10） | `SkillLite[]` |
| `GET /api/skills/all` | 公开 | — | `SkillLite[]`（`dim_skill` 全部启用技能，前端缓存用） |

```ts
SkillLite { skillId, skillName, skillType, categoryL1, categoryL1Cn, emergingGroup, learnCost }
JobBrief { jobId, jobTitle, companyName, city, cityTier, jobCategory, categoryCn, educationLevel,
           expBucket?, salaryText?, salaryMin?, salaryMax?, salaryAvg?, isFreshFriendly: boolean,
           isAiRelated: boolean, postedDate?, skillNames: string[] /* 前 6 个 */ }
JobDetail extends JobBrief { jobUrl?, companySize?, industryL1?, district?, province?, experienceText?,
           responsibilityText?, requirementText?, descCleaned?, categorySource?,
           skills: JobSkill[], salaryPosition?: {pct: number /* 0–1，在同城同类有效薪资中的分位 */, groupLabel, n} }
JobSkill { skillId?, skillName, skillRaw?, skillType?, categoryL1?, categoryL1Cn?, level: 'required'|'preferred',
           evidence?, grounded: boolean, extractMethod?, model?, promptVersion?, aliasRuleId?, reviewStatus?,
           spans: [number, number][] /* evidence 在 descCleaned 中的字符区间，找不到为空 */ }
JobMatch extends JobBrief { matchScore: number /* 0–1 */, have: string[] /* 技能名 */, missing: {skillId, skillName, required: boolean}[],
           salaryPct?: number, eduOk: boolean, expWarn: boolean /* 经验下限 > 1 年 */,
           eligible: boolean /* 匹配度 ≥ θ 且学历达标；θ 只判定可投，不过滤结果 */ }
```

### 2.4 S1 JD 透镜

| 方法 路径 | 级别 | 请求 | 响应 `data` |
|---|---|---|---|
| `POST /api/jd/parse` | 登录 | `{ text (20–6000 字), title? }`（规范化后截断到 1,500 字再解析） | `JdParseResult` |

```ts
JdParseResult { hash: string, cached: boolean, method: 'llm'|'rule', model?: string, promptVersion?: string,
  text: string /* 实际解析的规范化文本，高亮以它为准 */, category?: string, categoryCn?: string,
  skills: LensSkill[], similarJobs: {jobId, jobTitle, companyName, city, salaryText?, jaccard: number}[],
  quota: {used: number, limit: number}, elapsedMs: number, degradedReason?: string }
LensSkill { skillId?: string, name: string, raw: string, type?: string, level: 'required'|'preferred',
  evidence: string, spans: [number, number][] /* 在 text 中 */, known: boolean,
  categoryL1?: string, categoryL1Cn?: string,
  market?: { pen: number, reqRatio: number, prem?: number, salaryMedianWith?: number, jobCnt: number,
             topCooccur: {skillId, skillName, lift?: number}[] } }
```

- 缓存键 `sha256(promptVersion + model + text)`，命中缓存不计配额；每用户每日 30 次（`JI_JD_DAILY_QUOTA`）。
- 无 LLM 配置、调用失败、全局限流（`LLM_RPM`）触发时走**规则抽取**（字典 + 别名最长匹配），`method='rule'`，`degradedReason` 写原因。
- `known=false` 的技能（字典里没有）写入 `ji_app.skill_candidate_online`（同名去重，`status='pending'`），进入 S7 候选队列。

### 2.5 S2 技能体检 / S3 学习路线 / 档案（全部登录）

| 方法 路径 | 请求 | 响应 `data` |
|---|---|---|
| `GET /api/career/profile` | — | `Profile` |
| `PUT /api/career/profile` | `Profile`（`skills` 全量覆盖） | `Profile` |
| `POST /api/career/extract-skills` | `{ text (≤ 4000 字) }` 简历/课程/项目描述；**原文只在内存处理，不写库不写日志** | `{ method: 'llm'\|'rule', skills: {skillId, skillName, level: 'proficient'\|'familiar', evidence}[] }` |
| `POST /api/career/diagnose` | `DiagnoseReq` | `Diagnosis` |
| `POST /api/career/plans` | `DiagnoseReq & { weeks (2–24, 缺省 8), hoursPerWeek (4–40, 缺省 12) }` | `LearningPlan`（同时保存为本人当前路线，覆盖旧的） |
| `GET /api/career/plans/current` | — | `LearningPlan` 或 `null` |
| `POST /api/career/plans/items/{itemId}/toggle` | — | `LearningPlan`；勾成完成时技能以 `familiar` 加入档案，取消时不从档案删 |

```ts
ProfileSkill { skillId: string, level: 'proficient'|'familiar' }
Profile { skills: (ProfileSkill & {skillName, categoryL1, categoryL1Cn})[],
          target: { category: string, regionScope: 'ALL'|'一线'|'新一线'|'其他', educationLevel: string } }
DiagnoseReq { category, regionScope, educationLevel, skills?: ProfileSkill[] /* 缺省用档案 */, theta?: number }
Diagnosis {
  group: { category, categoryCn, regionScope, nGroup: number, fallback: boolean /* 群样本不足回退到 ALL */ },
  match: number /* 0–1，群体匹配度 */, eligible: number, totalInGroup: number, theta: number,
  radar: { l1: string, l1Cn: string, me: number, market: number }[] /* 按技能大类聚合，0–1 */,
  strengths: { skillId, skillName, categoryL1, weight, pen }[],
  gaps: Gap[] /* 缺口 Top10，按 priority 降序 */,
  summary: { text: string, method: 'llm'|'template' } }
Gap { skillId, skillName, categoryL1, categoryL1Cn, pen, reqRatio, prem?, weight,
      unlock: number /* 可解锁岗位数 */, unlockPct: number, learnCost: number, priority: number }
LearningPlan { id?: number, weeks, hoursPerWeek, baseline: number /* 当前可投 */, total: number,
  stages: { index: number, weekFrom: number, weekTo: number, hours: number, eligibleAfter: number,
            reason: string, items: { itemId?: number, skillId, skillName, categoryL1, learnCost, hours,
                                     prereqs: string[] /* 技能名 */, done: boolean }[] }[],
  curve: { week: number, eligible: number }[], createdAt?,
  category, regionScope, educationLevel, theta /* 生成时的目标，前端据此判断路线是否过期 */ }
```

计算口径（与 plan §2.4 一致）：`w = pen × (0.5 + 0.5·req) × (1 + clip(prem, 0, 0.5))`；目标技能集取 `ads_category_skill_profile` 中该群权重前 40；群匹配度 = Σ_{我有∩T} w·lv ÷ Σ_T w（`familiar` 按 0.5）；岗位匹配度 = Σ_{我有∩S_j} lv_j ÷ Σ_{S_j} lv_j（必备 1、加分 0.5）；可投 = 匹配度 ≥ θ 且学历达标的群内岗位数；`unlock(s)` = 加上 s 后的可投数 − 当前可投数；`priority = unlock × w ÷ learnCost`。路线：每轮从前置已满足的缺口中选 priority 最大者，学时 = learnCost × 15，按每周学时填满 2 周一个阶段，每阶段末重算可投数。

### 2.6 S5 问数助手（登录）

| 方法 路径 | 请求 | 响应 `data` |
|---|---|---|
| `POST /api/agent/ask` | `{ question (≤ 300 字), sessionId? }` | `AskResult` |
| `POST /api/agent/validate` | `{ sql }` | `{ ok: boolean, reason?: string, tables: string[] }`（只做 AST 校验，不执行；用于演示拦截注入） |
| `GET /api/agent/examples` | — | `{ question, note? }[]`（`eval/text2sql/questions.jsonl` 中有标准 SQL 的题） |
| `GET /api/agent/sessions` | — | `{ id, title, updatedAt }[]` |
| `GET /api/agent/sessions/{id}/messages` | — | `AgentMessage[]` |
| `DELETE /api/agent/sessions/{id}` | — | `null` |

```ts
AskResult { sessionId: number, messageId: number, route: 'llm'|'intent'|'reject',
  sql?: string, columns: string[], rows: any[][] /* ≤ 500 行 */,
  chart: { type: 'bar'|'line'|'pie'|'heatmap'|'table'|'number', x?: string, y?: string[], series?: string /* heatmap 的第二个类别列 */ },
  answer: string, suggestions: string[], elapsedMs: number, rejectReason?: string }
AgentMessage { id, role: 'user'|'assistant', content, sql?, chart?, columns?, rows?, route?, rejectReason?, elapsedMs?, createdAt }
```

- 路由：有 LLM → 提示词 `prompts/text2sql.v1.md` 生成 SQL（`route='llm'`）；无 LLM 或失败 → 与 `questions.jsonl` 做字符二元组相似度匹配，≥ 阈值用其标准 SQL（`route='intent'`）；都不行或校验不通过 → `route='reject'` 并给 `suggestions`。
- 校验（JSqlParser）：单条 SELECT；表只能是 `v_q_job`、`v_q_job_skill`、`v_q_city_stats`、`v_q_skill_stats`；无 `INTO`、无用户变量、无注释；必须有 `LIMIT` 且 ≤ 500，不满足直接拒绝。执行用 `ji_reader` 账号 + `SET STATEMENT max_statement_time=3 FOR …`。

### 2.7 S7 标签治理中心（管理员）

| 方法 路径 | 请求 / 参数 | 响应 `data` |
|---|---|---|
| `GET /api/admin/review/rounds` | — | `{ roundId, name, sampleSize, done, precision?, recall?, ciLow?, ciHigh?, createdAt }[]` |
| `POST /api/admin/review/rounds` | `{ name, sampleSize (10–200) }` 从有技能的岗位中按 hash 抽样 | 轮次对象 |
| `GET /api/admin/review/next` | `roundId` | `{ roundId, progress: {done, total}, job: JobDetail \| null /* null = 本轮完成 */ }` |
| `POST /api/admin/review/records` | `{ roundId, jobId, items: { skillId?, skillName?, verdict: 'confirmed'\|'rejected'\|'corrected'\|'added', correctedSkillId?, level?, evidence? }[] }` | `{ progress, precision: number, ciLow: number, ciHigh: number, recall?: number }`（precision = confirmed ÷ (confirmed + rejected + corrected)，Wilson 95%；recall ≈ confirmed ÷ (confirmed + added)） |
| `GET /api/admin/skills/candidates` | `source`=`batch`\|`online`（缺省 batch）、`status?` | `Candidate[]` |
| `POST /api/admin/skills/candidates/decide` | `{ source, key /* batch 用 normKey，online 用 id */, action: 'approve_new'\|'merge'\|'block'\|'reject', skillId? /* merge 目标 */, skillName?, skillType?, categoryL1?, emergingGroup?, learnCost? }` | `{ ok: true, skillId? }`；approve_new 写 `skill_candidate_online`（approved，分配 SK 编号），merge 写 `skill_alias_pending`（action=alias，approved），block 写 `skill_alias_pending`（action=block，approved） |
| `GET /api/admin/skills/alias` | `status?` | `skill_alias_pending` 行数组 + `skillName` |
| `POST /api/admin/skills/alias` | `{ text /* 原写法，后端算 normKey */, skillId?, action: 'alias'\|'block', reason? }` | 新行（管理员直接提交即 approved；同一写法已在字典、已拉黑或已有申请时 409） |
| `POST /api/admin/skills/alias/{id}/decide` | `{ action: 'approve'\|'reject' }` | 更新后的行（只处理 pending；已处理 409） |
| `GET /api/admin/llm/eval` | — | `ads_llm_eval` 行数组 |
| `GET /api/admin/quality` | — | `{ checks: ads_data_quality 行[], tables: {tableName, rowCount, finishedAt}[] /* 最新批次 */ }` |
| `GET /api/admin/pipeline` | `days`（缺省 7） | `{ runs: { dt, node, event, detail?, loggedAt, host }[] /* 最近 500 条 */, batches: { batchId, dt, exportMode, tables, finishedAt }[] }` |
| `GET /api/admin/review/export` | — | 下载 zip：`pull_review` 降级读取的 JSON Lines 三个文件（格式见 `pipeline/src/jiwh/tools/pull_review.py`） |

```ts
Candidate { source: 'batch'|'online', key: string, name: string /* batch 取 rawExamples[0] */, normKey?: string,
  freq?: number, mentionCnt?: number, sampleEvidence?: string, sampleJobId?: string, topCategory?: string,
  suggestedSkillId?: string, suggestedSkillName?: string, suggestType?: string, suggestReason?: string, suggestPayload?: any,
  status: 'pending'|'approved'|'rejected'|'merged'|'blocked',
  rawExamples?: string[], skillId?: string /* 已批准时分配 */,
  skillType?, categoryL1?, emergingGroup?, learnCost?, createdAt? /* 仅 online */ }
```

## 3. 视觉令牌（前端唯一来源 `src/styles/tokens.css`）

| 令牌 | 值 |
|---|---|
| `--bg-0` / `--bg-1` | `#060A14` / `#0B1222` |
| `--surface` | `rgba(17,26,46,.66)` + `backdrop-filter: blur(16px) saturate(140%)` |
| `--line` | `rgba(120,160,255,.14)` |
| `--text-1/2/3` | `#E6EDF7` / `#A9B6CC` / `#6B7A93` |
| `--brand` / `--brand-2` | `#2DD4E6` / `#7C8CFF` |
| `--gap` / `--ok` / `--risk` | `#FFB547` / `#3DDC97` / `#FF5D73` |
| 薪资色阶 | `#1B3B8C → #2DD4E6 → #FFE066 → #FF7A45` |

技能大类色板（`dims/skill_l1.csv` 的 23 个大类，前后端共用；后端在 `/api/market/dims` 的 `skillL1[]` 返回 `code`、`cn`（取 `l1_cn`）与同一组 `color`）：

| 大类 | 色 | 大类 | 色 | 大类 | 色 |
|---|---|---|---|---|---|
| `lang` | `#2DD4E6` | `bigdata` | `#7C8CFF` | `ai_ml` | `#C084FC` |
| `llm` | `#F472B6` | `backend` | `#38BDF8` | `frontend` | `#34D399` |
| `database` | `#60A5FA` | `devops` | `#FBBF24` | `analysis` | `#22D3EE` |
| `embedded` | `#FB923C` | `chip` | `#F87171` | `robotics` | `#A3E635` |
| `network` | `#818CF8` | `security` | `#EF4444` | `testing` | `#94A3B8` |
| `design_tool` | `#E879F9` | `desktop` | `#5EEAD4` | `enterprise` | `#FCD34D` |
| `crawler` | `#A78BFA` | `office` | `#CBD5E1` | `product_design` | `#FDA4AF` |
| `marketing_ops` | `#FDBA74` | `domain` | `#86EFAC` | 其他 / 空 | `#64748B` |
