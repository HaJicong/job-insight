# Spec-3 前后端接口契约（v0.4.0，唯一权威）

后端 Spring Boot 与前端 Vue 都按本文件实现；改接口必须先改这里。本契约完整保留 v0.3 全部接口，并增量覆盖 v0.4.0 新增与扩展接口（JD 人岗诊断与投递建议、问数多轮上下文与下钻、全赛道适配罗盘与反事实模拟器、黄金技术栈推荐、浏览器本地 PDF 简历提取复用、意向备选池与多岗位横向对比）。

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
| `ji_app` | 业务表（`sql/mariadb/ji_app.sql`，含 `review_pull_contract.sql` 的三张回流契约表及 `student_job_bookmark` 备选池表；存量库升级可执行 `sql/mariadb/migrate_v04_bookmarks.sql`） | 后端 | `ji_app` 账号读写 |

**数据模式**：`ads_sync_batch` 最新一批的 `export_mode` 为 `demo` 时表示当前是虚拟演示数据（初始化脚本写入），为 `json` / `datax` 时是数仓真实回流。前端在顶栏与大屏显示「演示数据」角标。

## 2. 接口清单

类型写法：`T[]` 数组，`?` 可空，`|` 枚举。

### 2.1 系统与认证

| 方法 路径 | 级别 | 请求 | 响应 `data` |
|---|---|---|---|
| `GET /api/system/info` | 公开 | — | `SystemInfo`（含 `version`、`indexJobs`、`indexLoadedAt` 与 LLM 熔断状态） |
| `POST /api/auth/login` | 公开 | `{username, password}` | `LoginResult` |
| `POST /api/auth/register` | 公开 | `{username, password, displayName}`（用户名 3–32 位字母数字下划线，密码 ≥ 8 位） | `LoginResult`（角色固定 student） |
| `POST /api/auth/demo` | 公开（`JI_DEMO_LOGIN=true` 时可用，否则 403） | — | `LoginResult`（共享演示学生 `demo`） |
| `GET /api/auth/me` | 登录 | — | `User` |
| `POST /api/internal/cache/refresh` | 头 `X-Internal-Token` 等于 `JI_INTERNAL_TOKEN` | — | `{reloadedAt, jobs, skills}` |

```ts
SystemInfo { dataMode: 'demo'|'json'|'datax'|'empty', batchId?: string, dt?: string, syncedAt?: string,
             llmEnabled: boolean, llmModel?: string, llmCircuit?: 'CLOSED'|'OPEN'|'HALF_OPEN',
             demoLogin: boolean, version: string, indexJobs: number, indexLoadedAt?: string }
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
| `POST /api/jobs/compare` | 登录 | `{ jobIds: string[], theta?: number(0.6) }`（原始数组 ≤ 20 项，去重后 2–4 个不同 `jobId` 且每项 ≤ 191 字符；`theta` ∈ `[0.01, 1]`；无效 ID 返回 404） | `JobCompareRes` |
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
CompareJobItem { jobId: string, jobTitle: string | null, companyName: string | null, companySize: string | null,
           industryL1: string | null, city: string | null, cityTier: string | null, district: string | null,
           jobCategory: string | null, categoryCn: string | null, educationLevel: string | null,
           experienceText: string | null, expWarn: boolean, salaryText: string | null,
           salaryMin: number | null, salaryMax: number | null, salaryAvg: number | null, salaryPct: number | null,
           isFreshFriendly: boolean, isAiRelated: boolean, jobUrl: string | null,
           matchScore: number, eduOk: boolean, eligible: boolean,
           haveCount: number, missingRequiredCount: number, missingPreferredCount: number,
           have: string[], missing: { skillId: string, skillName: string, categoryL1: string | null, required: boolean }[] }
CompareMatrixRow { skillId: string, skillName: string, categoryL1: string | null, categoryL1Cn: string | null,
           userLevel: 'proficient'|'familiar'|null, jobCount: number, requiredCount: number,
           levels: ('required'|'preferred'|null)[] /* 与 jobs 数组严格同序 */ }
CompareSharedMissing { skillId: string, skillName: string, categoryL1: string | null, categoryL1Cn: string | null,
           coveredJobs: number /* ≥ 2 */, requiredJobs: number, jobIndices: number[],
           learnCost: number, hours: number, pen: number, prem: number | null }
CompareProjectedScore { jobId: string, beforeScore: number, afterScore: number,
           beforeEligible: boolean, afterEligible: boolean }
JobCompareRes { theta: number, hasProfile: boolean, jobs: CompareJobItem[], skillMatrix: CompareMatrixRow[],
           sharedMissing: CompareSharedMissing[], projectedSkillIds: string[] /* 最多 3 个最高优先共同缺口 */,
           projectedScores: CompareProjectedScore[] }
```

### 2.4 S1 JD 透镜

| 方法 路径 | 级别 | 请求 | 响应 `data` |
|---|---|---|---|
| `POST /api/jd/parse` | 登录 | `{ text (20–6000 字), title? }`（规范化后截断到 1,500 字再解析） | `JdParseResult`（不回显 `title`） |
| `POST /api/jd/advice` | 登录 | `JdAdviceReq`（`skills` 1–60 项；按需触发，零落库） | `JdAdviceRes` |

```ts
JdParseResult { hash: string, cached: boolean, method: 'llm'|'rule', model?: string, promptVersion?: string,
  text: string /* 实际解析的规范化文本，高亮以它为准 */, category?: string, categoryCn?: string,
  skills: LensSkill[], fit: JdFitSummary /* 按当前档案实时计算，不写入共享缓存 */,
  similarJobs: {jobId, jobTitle, companyName, city, salaryText?, jaccard: number}[],
  quota: {used: number, limit: number}, elapsedMs: number, degradedReason?: string }
LensSkill { skillId?: string, name: string, raw: string, type?: string, level: 'required'|'preferred',
  evidence: string, spans: [number, number][] /* 在 text 中 */, known: boolean,
  categoryL1?: string, categoryL1Cn?: string,
  userLevel: 'proficient'|'familiar'|null /* 当前用户档案掌握度，未建档或未掌握为 null */,
  market?: { pen: number, reqRatio: number, prem?: number, salaryMedianWith?: number, jobCnt: number,
             topCooccur: {skillId, skillName, lift?: number}[] } }
JdHaveSkill { skillId: string, skillName: string, categoryL1: string | null,
  jdLevel: 'required'|'preferred', userLevel: 'proficient'|'familiar' }
JdMissingSkill { skillId: string, skillName: string, categoryL1: string | null,
  learnCost: number /* 1–5 */, pen: number | null, prem: number | null }
JdFitSummary { hasProfile: boolean, matchScore: number | null /* 0–1；未建档或 0 项标准技能时为 null */,
  requiredTotal: number, requiredHave: number, preferredTotal: number, preferredHave: number,
  verdict: 'no_profile'|'strong'|'reach'|'gap', verdictLabel: string,
  haveSkills: JdHaveSkill[], missingRequired: JdMissingSkill[], missingPreferred: JdMissingSkill[] }
JdAdviceReq { title?: string, category?: string,
  skills: { skillId?: string | null, name: string, level: 'required'|'preferred', evidence?: string | null }[] /* 1–60 项 */ }
JdAdviceRes { method: 'llm'|'template', summary: string,
  resumeTips: { skill: string, tip: string }[],
  interviewQuestions: { skill: string, question: string, focus: string }[],
  actionPlan: string, fit: JdFitSummary }
```

- 缓存键 `sha256(promptVersion|model|batchKey|title|text)`，命中缓存不计配额；每用户每日 30 次（`JI_JD_DAILY_QUOTA`）。
- 无 LLM 配置、调用失败、全局限流（`LLM_RPM`）触发时走**规则抽取**（字典 + 别名最长匹配），`method='rule'`，`degradedReason` 写原因。
- `known=false` 的技能（字典里没有）写入 `ji_app.skill_candidate_online`（同名去重，`status='pending'`），进入 S7 候选队列。
- `POST /api/jd/parse` 响应不回显请求 `title`（调用 `/api/jd/advice` 时需由前端传入当前标题）；`skills[].userLevel` 与 `fit` 每次请求按当前用户档案实时计算，不写入共享缓存。即时匹配口径：必备权重 `1.0`、加分权重 `0.5`，掌握度 `proficient=1.0`、`familiar=0.7`、缺失 `0`；`verdict` 阈值 `strong`（≥ 0.75）、`reach`（≥ 0.45）、`gap`（< 0.45 或无标准技能）、`no_profile`（未建档）。
- `POST /api/jd/advice` 按需触发：每用户限流 **15 次/分、60 次/日**（超限 429）；无 LLM 或调用失败降级为确定性规则模板（`method='template'`）；请求与结果仅在内存处理（含内存 LRU 缓存），**零落库、不写日志**。

### 2.5 S2 技能体检 / S3 学习路线 / 档案 / 备选池（全部登录）

| 方法 路径 | 请求 / 参数 | 响应 `data` |
|---|---|---|
| `GET /api/career/profile` | — | `Profile` |
| `PUT /api/career/profile` | `Profile`（`skills` 全量覆盖） | `Profile` |
| `POST /api/career/extract-skills` | `{ text (1–4000 字) }` 简历/课程/项目描述；限流 **15 次/分、60 次/日**（429）；**原文只在内存处理，零落库不写日志**（浏览器本地 PDF 解析 `pdfjs-dist` 复用本接口，原 PDF 绝不上传） | `{ method: 'llm'\|'rule', skills: {skillId, skillName, level: 'proficient'\|'familiar', evidence}[] }` |
| `POST /api/career/diagnose` | `DiagnoseReq` | `Diagnosis` |
| `POST /api/career/plans` | `DiagnoseReq & { weeks (2–24, 缺省 8), hoursPerWeek (4–40, 缺省 12) }` | `LearningPlan`（同时保存为本人当前路线，覆盖旧的） |
| `GET /api/career/plans/current` | — | `LearningPlan` 或 `null` |
| `POST /api/career/plans/items/{itemId}/toggle` | — | `LearningPlan`；勾成完成时技能以 `familiar` 加入档案，取消时不从档案删 |
| `POST /api/career/compare-tracks` | `CompareTracksReq`（请求体可省略或 `{}`） | `CompareTracksRes` |
| `POST /api/career/simulate` | `SimulateReq`（请求体可省略或 `{}`，只读零落库） | `SimulateRes` |
| `POST /api/career/golden-stacks` | `GoldenStacksReq`（请求体可省略或 `{}`） | `GoldenStacksRes` |
| `GET /api/career/bookmarks` | Query `status?`=`saved`\|`applied`\|`interview`\|`offer`（缺省全部；非法值 400） | `BookmarkListRes`（表未初始化时返回 `tableReady: false`、`items: []`） |
| `POST /api/career/bookmarks` | `{ jobId (≤ 191), status? (缺省 'saved'), note? (≤ 255 字) }`（收藏 / UPSERT） | `{ jobId, status, note: string \| null, bookmarked: true }`；`404` 岗位不存在、`409` 达 100 条上限、`503` 表未初始化 |
| `PUT /api/career/bookmarks` | `{ jobId, status?, note? }`（`jobId` 在请求体中；仅传需修改字段） | `{ jobId, status, note: string \| null }`；`404` 收藏不存在、`503` 表未初始化 |
| `DELETE /api/career/bookmarks` | Query `jobId`（URL 编码，幂等删除） | `{ jobId, deleted: boolean }`；`503` 表未初始化 |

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

CompareTracksReq { regionScope?: 'ALL'|'一线'|'新一线'|'其他', educationLevel?: string,
  theta?: number /* [0.01, 1]，默认 0.6 */, skills?: ProfileSkill[] /* ≤ 200 项，缺省用档案 */ }
TrackCompareItem { category: string, categoryCn: string, isTech: boolean, scopeUsed: string, fallback: boolean,
  match: number, eligible: number, totalInGroup: number, eligibleRatio: number,
  eligibleMedianSalary: number | null, trackMedianSalary: number | null,
  topStrengths: { skillId: string, skillName: string, categoryL1: string | null }[],
  topGaps: { skillId: string, skillName: string, categoryL1: string | null, unlock: number, learnCost: number, hours: number }[],
  sprintHours: number, eligibleAfterSprint: number,
  recommended: boolean /* 综合分第一且有有效匹配/可投岗位时为 true；空画像全为 false */ }
CompareTracksRes { regionScope: string, educationLevel: string, theta: number,
  currentTargetCategory: string, tracks: TrackCompareItem[] }

SimulateReq { category?: string, regionScope?: 'ALL'|'一线'|'新一线'|'其他', educationLevel?: string,
  theta?: number /* [0.01, 1]，默认 0.6 */, baseSkills?: ProfileSkill[] /* ≤ 200 项，缺省用档案 */,
  addSkills?: { skillId: string, level?: 'proficient'|'familiar' }[] /* ≤ 20 项，不可与 removeSkillIds 重叠 */,
  removeSkillIds?: string[] /* ≤ 200 项 */,
  overrideRegionScope?: 'ALL'|'一线'|'新一线'|'其他', overrideEducationLevel?: string }
SimState { match: number, eligible: number, totalInGroup: number, scopeUsed: string, fallback: boolean,
  educationLevel: string, salarySampleN: number,
  salaryP25: number | null, salaryMedian: number | null, salaryP75: number | null }
SimulateRes { before: SimState, after: SimState,
  delta: { matchDelta: number, eligibleDelta: number, eligibleDeltaPct: number | null,
    salaryMedianDelta: number | null, salaryMedianDeltaPct: number | null,
    addedSkills: { skillId: string, skillName: string, categoryL1: string | null, learnCost: number, hours: number,
                   action: 'add'|'upgrade', targetLevel: 'proficient'|'familiar' }[],
    addedHours: number,
    unlockPer15h: number | null /* 仅纯新增技能且未删已有技能、未覆写地域/学历时返回；其余为 null */ },
  newlyUnlockedSamples: { jobId: string, jobTitle: string, companyName: string, city: string, cityTier: string,
    salaryAvg: number | null, educationLevel: string | null, beforeScore: number, afterScore: number }[] /* ≤ 5 条 */ }

GoldenStacksReq { category?: string, regionScope?: 'ALL'|'一线'|'新一线'|'其他', educationLevel?: string,
  theta?: number /* [0.01, 1]，默认 0.6 */, skills?: ProfileSkill[] /* ≤ 200 项，缺省用档案 */ }
GoldenStackOwnedSkill { skillId: string, skillName: string, categoryL1: string | null, userLevel: 'proficient'|'familiar' }
GoldenStackMissingSkill { skillId: string, skillName: string, categoryL1: string | null, learnCost: number, hours: number,
  topAnchor: string | null, lift: number | null,
  conf: number | null /* 条件置信度 P(missingSkill | topAnchor)，0–1 */, pairCnt: number | null }
GoldenStackItem { communityId: number, communityLabel: string,
  ownedSkills: GoldenStackOwnedSkill[], missingSkills: GoldenStackMissingSkill[],
  stackJobCnt: number, stackMedianSalary: number | null,
  singleMedianSalary: number | null /* 严格仅命中 1 项核心技能的互斥岗位中位月薪（hits == 1） */,
  bundlePremium: number | null /* 组合薪资溢价，相对 hits == 1 基线 */,
  unlockJobs: number, missingHours: number, avgLift: number, completion: number }
GoldenStacksRes { category: string, categoryCn: string,
  scopeUsed: string /* 社区维度：当前 category 或回退 'ALL' */, fallback: boolean /* 社区维度回退 */,
  regionScopeUsed: string /* 地域维度实际范围 */, regionFallback: boolean /* 地域维度样本不足回退 */,
  stacks: GoldenStackItem[] /* ≤ 4 个 */ }

BookmarkStatus = 'saved'|'applied'|'interview'|'offer'
BookmarkItem { jobId: string,
  /* available === true 时平铺 JobService.brief() 全部字段（经验字段为 expBucket，不含 experienceText） */
  jobTitle?: string | null, companyName?: string | null, city?: string | null, cityTier?: string | null,
  jobCategory?: string | null, categoryCn?: string | null, educationLevel?: string | null, expBucket?: string | null,
  salaryText?: string | null, salaryMin?: number | null, salaryMax?: number | null, salaryAvg?: number | null,
  isFreshFriendly?: boolean, isAiRelated?: boolean, postedDate?: string | null, skillNames?: string[],
  status: BookmarkStatus, note: string | null, createdAt: string, updatedAt: string,
  available: boolean /* 原岗位因批次更新下架时为 false */,
  matchScore: number | null, salaryPct: number | null, eduOk: boolean | null }
BookmarkListRes { tableReady: boolean, items: BookmarkItem[],
  counts: { all: number, saved: number, applied: number, interview: number, offer: number } }
```

计算口径（与 plan §2.4 一致）：`w = pen × (0.5 + 0.5·req) × (1 + clip(prem, 0, 0.5))`；目标技能集取 `ads_category_skill_profile` 中该群权重前 40；群匹配度 = Σ_{我有∩T} w·lv ÷ Σ_T w（`familiar` 按 0.5）；岗位匹配度 = Σ_{我有∩S_j} lv_j ÷ Σ_{S_j} lv_j（必备 1、加分 0.5）；可投 = 匹配度 ≥ θ 且学历达标的群内岗位数；`unlock(s)` = 加上 s 后的可投数 − 当前可投数；`priority = unlock × w ÷ learnCost`。路线：每轮从前置已满足的缺口中选 priority 最大者，学时 = learnCost × 15，按每周学时填满 2 周一个阶段，每阶段末重算可投数。

- **全赛道适配罗盘（`compare-tracks`）**：校验 `regionScope` ∈ `{'ALL','一线','新一线','其他'}`、`theta` ∈ `[0.01, 1]`；`recommended` 仅在综合分第一且具备有效匹配或可投岗位时为 `true`（空档案全为 `false`）。
- **反事实模拟器（`simulate`）**：`addSkills` 上限 20 项且不可与 `removeSkillIds` 重叠（否则 400）；`delta.addedSkills[]` 通过 `action`（`add`/`upgrade`）与 `targetLevel` 区分新增技能与由 `familiar` 升至 `proficient`；`delta.unlockPer15h` 在发生 `overrideRegionScope`/`overrideEducationLevel` 覆写、移除已有技能或纯升级（无新增技能学时）时返回 `null`。
- **黄金技术栈推荐（`golden-stacks`）**：独立报告社区维度（`scopeUsed`/`fallback`）与地域岗位样本维度（`regionScopeUsed`/`regionFallback`）的回退状态；`missingSkills[].conf` 为条件置信度 `P(missingSkill | topAnchor)`；`stackMedianSalary`（核心技能命中 `hits >= 2`）与 `singleMedianSalary`（严格仅命中 `hits == 1` 的互斥岗位）对比产出 `bundlePremium`。
- **本地 PDF 简历提取复用（`extract-skills`）**：前端在浏览器本地通过 `pdfjs-dist` 提取文本，仅在用户确认/脱敏后将 ≤ 4000 字纯文本提交至 `POST /api/career/extract-skills`，原始 PDF 绝不上传、原文绝不落库。

### 2.6 S5 问数助手（登录）

| 方法 路径 | 请求 | 响应 `data` |
|---|---|---|
| `POST /api/agent/ask` | `{ question (1–300 字), sessionId?, resetContext?: boolean }`（`resetContext=true` 忽略本会话上文作为独立新问题执行；限流 15 次/分、120 次/日） | `AskResult` |
| `POST /api/agent/validate` | `{ sql }` | `{ ok: boolean, reason?: string, tables: string[] }`（只做 AST 校验，不执行；用于演示拦截注入） |
| `GET /api/agent/examples` | — | `{ question, note? }[]`（`eval/text2sql/questions.jsonl` 中有标准 SQL 的题） |
| `GET /api/agent/sessions` | — | `{ id, title, updatedAt }[]` |
| `GET /api/agent/sessions/{id}/messages` | — | `AgentMessage[]`（`assistant` 消息动态附带 `drilldown`） |
| `DELETE /api/agent/sessions/{id}` | — | `null` |

```ts
DrilldownDim = 'city'|'category'|'skill'|'education'|'tier'|'industry'|'jobId'
AgentDrilldown {
  dim: DrilldownDim, column: string, columnIndex: number /* 对应 rows[i][columnIndex] */,
  baseFilter: { city?: string, category?: string /* category code */, tier?: string,
                education?: string, industry?: string, skillId?: string /* skill_id */, fresh?: boolean } }
AskResult { sessionId: number, messageId: number, route: 'llm'|'slot'|'intent'|'reject',
  sql?: string, columns: string[], rows: any[][] /* ≤ 500 行 */,
  chart: { type: 'bar'|'line'|'pie'|'heatmap'|'table'|'number', x?: string, y?: string[], series?: string /* heatmap 的第二个类别列 */ },
  answer: string, suggestions: string[], elapsedMs: number, rejectReason?: string,
  contextUsed: boolean /* 是否继承了当前会话上一轮条件 */,
  matchedSlots: Record<string, unknown> /* 识别出的实体槽位摘要，如 cities/tiers/category/skills/fresh/salaryMin/topN 等 */,
  drilldown: AgentDrilldown | null }
AgentMessage { id, role: 'user'|'assistant', content, sql?, chart?, columns?, rows?, route?, rejectReason?, elapsedMs?, createdAt,
  drilldown: AgentDrilldown | null /* assistant 消息由已存 SQL 与列信息动态推断，user 消息为 null */ }
```

- 路由：有 LLM → 提示词 `prompts/text2sql.v1.md`（携带同会话上文时用 `prompts/text2sql_mt.v1.md`）生成 SQL（`route='llm'`）；无 LLM 或失败 → 离线实体槽位规划器生成白名单参数化 SQL 并支持多轮槽位继承（`route='slot'`）→ 仍未命中时与 `questions.jsonl` 做字符二元组相似度匹配并经实体防错配校验，≥ 阈值用其标准 SQL（`route='intent'`）；都不行或校验不通过 → `route='reject'` 并给 `suggestions`。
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
