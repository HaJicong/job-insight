# Spec-3：业务系统、数据大屏与云端部署（第 3 轮 · v1.0）

> 2026-12-10 · 依据 Plan v1.2 §1.2–§1.4、§2、§3、§8、§9 与 Spec-1、Spec-2。你的要求：「前端要狂拽酷炫一下把学院那群老东西惊掉大牙，后端接虚拟数据保证前后端直接能演示」，以及此前的「不用优化很好，只要前端没问题、后端能跑就行」。代码在同一个仓库里继续，Spec-1、Spec-2 的约定不变。

**一句话**：`deploy/up.sh` 一条命令拉起 MariaDB、Spring Boot 后端和 Nginx 前端三个容器。数据库首次初始化时灌入一套**口径自洽的虚拟演示数据**（2 万条虚构岗位，按 Spec-1 的 ADS 口径算出全部 29 张回流表），前后端开箱即可演示。数仓真实回流时，`load_mariadb` 用 `RENAME` 整体换表，演示数据随之退出，页面上的「演示数据」角标自动消失，代码不用改。

## 0. 验证状态

全部在 Agent 侧 Docker 上完成（MariaDB 10.11、`maven:3.9-eclipse-temurin-17` 构建、`eclipse-temurin:17-jre` 运行、`node:22-alpine` 构建、`nginx:1.27-alpine`、Playwright 1.49 Chromium 软件渲染）。**大模型全部走降级或离线 mock，没有接过任何真实模型。**

| 验证项 | 结果 |
|---|---|
| Compose 全栈 | 用 `up.sh` 生成的 `.env` 从空数据卷启动：初始化脚本 00 → 10 → 20 → 21 → 30 → 40 → 50 按序成功，演示数据灌入约 6 秒；`up --wait` 三个服务全部 healthy（库 + 后端约 27 秒，含前端镜像构建约 1.5 分钟） |
| Nginx | SPA 深链回退 200；`/api/` 反代正常；对外访问 `/api/internal/*` 返回 404 |
| 演示数据（§8） | 2 万条岗位（境内 19,940，境外 60）、技能提及 93,111 条，29 张回流表全部非空且与 `ads_sync_batch.row_count` 一致；KPI、技能排行、岗位技能索引、城市机会、时间窗与明细逐项对账，差值全为 0；证据在 `desc_cleaned` 中逐字可定位 93,111 / 93,111 |
| 权限 | `ji_reader` 读 4 个视图正常，读底表、读 `ji_app`、建表全部被拒（1142）；`ji_app` 对 `ji_ads` 只读；`ji_loader` 只能动 `ji_ads`；`ji_reader` 的 `MAX_USER_CONNECTIONS` = 5 |
| 后端全量巡检 | 107 项检查 0 失败：认证（401/403/409/400 各分支）、市场 13 个接口、岗位检索/详情/匹配、S1 规则解析与缓存与配额（第 4 次 429，命中缓存不扣）、S2 体检（含群样本不足回退 `fallback=true`）、S3 路线与勾选、S5、S7 全部接口、内部刷新、导出 zip（列与 `pull_review.py` 一致） |
| S5 安全 | 12 道标准问题全部走意图匹配、结果与标准 SQL 一致；5 条攻击问题全部拒答；`/api/agent/validate` 试 23 种写法，只放行合法查询（DROP、UPDATE、多语句、`mysql`/`information_schema`、底表、`ji_app`、无 LIMIT、LIMIT > 500、注释、变量、`INTO OUTFILE`、`SLEEP`、`LOAD_FILE`、`WITH`、UNION 读 `mysql.user`、`FOR UPDATE`、空串全部拦截）；超时查询被 `max_statement_time` 中断（1969）；20 个并发问数全部成功 |
| `NormKey` | 10 个 SAMPLES 一致；另用 3,016 条字符串与 Python `norm_key` 逐条对比，0 条不同 |
| 大模型路径（离线 mock） | JD 解析、技能识别、Text2SQL 都能走 `llm` 路由；上游 401、超时、不可达、全局限流（`LLM_RPM=2` 时第 3 次）都降级为规则路径并写明 `degradedReason`；`llm_call_log` 只有元数据；日志里搜密钥、口令、JWT 密钥与 JD 原文，命中 0 条 |
| 启动与恢复 | 库不可用时后端照常启动（`dataMode=empty`，其余接口 503），库恢复后 60 秒巡检自动接上；写入新批次后约 51 秒自动重载内存索引 |
| 前端构建 | `vue-tsc -b && vite build` 通过，0 类型错误；首屏只加载 vue、naive-ui 与入口，ECharts（gzip 320 KB）与 echarts-gl 按需加载 |
| 整站截图（经 Nginx） | Landing、登录、大屏（入场后与 6 秒轮播后，1920 与 1440）、驾驶舱、JD 透镜、技能体检、学习路线、岗位匹配、六维分析 6 个 tab、问数助手、治理中心 5 个 tab、移动端 Landing：**页面报错 0、控制台错误 0、接口 ≥ 400 响应 0**；大屏在 `?mode=2d`（无 WebGL）下降级正常 |
| 联调中发现并修复 | ① `/api/jobs/search` 含境外岗位，与分析口径不一致（20,000 vs 19,940；SK0001 6,120 vs 6,097）→ 只查境内；② 检索缺行业、经验、规模筛选，洞察页这三类图无法钻取 → 补上 `industry`、`exp`、`companySize`；③ 别名申请无法在页面上审批 → 契约与前端补 `POST /api/admin/skills/alias/{id}/decide`；④ 问数历史消息缺 `elapsedMs`；⑤ 表格固定列透明，横向滚动时透出内容 → 固定列实底；⑥ 后端端口默认改为 8080，与 `tunnel_up.sh` 一致 |

**只能在云端或 VM 上验证**：
- 真实大模型的在线解析、体检解读与 Text2SQL 准确率（Spec-2 §8 的 12 题要用真实模型重跑）；
- 云服务器上的 HTTPS、公网访问与弱网；
- 数仓真实回流（`EXPORT_MODE=json` 或 DataX）替换演示数据后的页面与重载；
- 有 GPU 的真实浏览器与投影仪上的大屏帧率（Agent 侧是软件渲染，约 1 秒一帧，只能看静态效果）。

## 1. 相对 Plan v1.2 的取舍

| 项 | Plan v1.2 | Spec-3 | 原因 |
|---|---|---|---|
| 演示数据 | 裁剪 mock，答辩兜底用本地 Compose 与录屏 | **虚拟演示数据灌进 `ji_ads`**：同一套表、同一套口径，后端不区分真假；`ads_sync_batch.export_mode='demo'` 标记数据模式，前端显示角标 | 你要求前后端直接能演示；不另写 mock 分支，真实回流一换表就切过去 |
| 数据访问 | MyBatis + Caffeine | **JdbcTemplate + 进程内快照**（启动载入，60 秒比对 `ads_sync_batch` 后整体替换） | 查询以手写统计 SQL 为主，不需要 mapper 与 XML；索引只有几 MB，不需要缓存库 |
| S2 解读 | SSE 流式 | **一次返回，前端打字机效果** | 少一条 SSE 链路；Nginx 仍关缓冲，日后要流式可直接加 |
| 页面范围 | 15 页改造 + 6 页新建 | **11 个路由**：Landing、登录、驾驶舱、JD 透镜、技能体检、学习路线、岗位匹配、六维分析、大屏、问数助手、治理中心（校验工作台、候选技能、别名规则、模型竞技场、调度与质量 5 个 tab） | 找回/重置密码、个人资料、用户与日志管理、对比页与演示无关，不做；对比并入六维分析的筛选与钻取 |
| 认证 | 沿用旧 9 个接口 | **登录、注册、游客体验、me** | 游客体验（共享演示学生「小林」）让答辩不用现场注册；`JI_DEMO_LOGIN=false` 即关闭 |
| 旧表 | `data_pipeline_run_log` 去留待定 | **不再建**：运行日志只看 `ji_ads.pipeline_run_log` | 一处来源 |
| 大模型配额 | S1 30 次/日、S5 50 次/日 | **S1 30 次/日（命中缓存不计）；S5 不设单人配额**，全部在线调用受全局 `LLM_RPM` 令牌桶限流 | 够用；超限自动降级，不报错 |
| HTTPS | Compose 内置 | **只给证书挂载方式的注释**，默认 HTTP | 证书属于部署环境，不进仓库 |

## 2. 新增与修改的文件

```text
app/contract.md                         新：前后端接口契约（唯一权威；路径、字段、类型、口径、视觉令牌、23 色技能大类色板）
app/contract_samples/*.json             新：54 份真实响应样例（每个接口一份，数组截断，令牌与口令已替换）
app/backend/                            新：Spring Boot 3.3.6 / Java 17（38 个类，约 5,500 行）
  Dockerfile、Dockerfile.dockerignore   多阶段构建（上下文为仓库根），非 root 运行，内置 prompts/、domain_packs/it/、questions.jsonl
  src/main/java/com/jobcompass/
    web/        8 个控制器：SystemAuth、Market、JobSkill、Jd、Career、Agent、Admin、Internal
    service/    Auth、Market、Job、Jd、RuleExtractor、Career、Agent、SqlGuard、Admin、Bootstrap
    index/      NormKey（与 Python 同规则）、SkillDict、Snapshot、IndexService（内存索引与自动重载）
    llm/        PromptStore（读 prompts/*.md，渲染同 jiwh.llm.prompts）、LlmGateway（OpenAI 兼容、令牌桶、超时、降级、调用日志）
    security/   JwtService（HS256）、AuthInterceptor（角色）
app/frontend/                           新：Vue 3.5 + TS + Vite 6 + Naive UI + Tailwind 3 + ECharts 5（含 wordcloud、gl）+ gsap + ogl（约 2.4 万行）
  src/styles/tokens.css → tailwind.config.js → src/theme/naive.ts → src/theme/echarts.ts、skillColors.ts   令牌链（改一处全站生效）
  src/api/                              契约的唯一前端实现（8 个模块 + types.ts，无 mock）
  src/components/effects|common|charts|layout|job/   特效、通用组件、BaseChart、外壳、共享岗位详情抽屉
  src/views/                            11 个路由页（见 §7）
  src/assets/geo/china.json             含南海九段线的中国省级 GeoJSON（本地打包，不远程请求）
sql/mariadb/ji_app.sql                  新：业务库 10 张表；对三张回流契约表只 ALTER 加列与索引
prompts/diagnosis_summary.v1.md         新：S2 体检解读（只许引用诊断结果里的数字）
dev/demodata/gen_demo.py                新：虚拟演示数据生成器（固定种子，可重复）
deploy/                                 新：docker-compose.yml、web.Dockerfile、nginx/default.conf、mariadb/00_users.sh、mariadb/50_grants.sh、
                                        mariadb/demo/50_ji_demo.sql.gz（6.7 MB）、up.sh、down.sh、.env.example、.gitignore、README.md
.dockerignore                           新：构建上下文排除 node_modules、target、dist、run、.git
```

## 3. 运行架构

```mermaid
flowchart LR
  u["浏览器<br/>业务系统 / 大屏"] -->|"HTTP(S) :JI_WEB_PORT"| ng["web：Nginx<br/>静态资源 + /api 反代"]
  ng --> be["backend：Spring Boot :8080<br/>内存索引 · 计算单元 · LlmGateway · SqlGuard"]
  be -->|"ji_app 账号：读写"| app[("ji_app 业务库")]
  be -->|"ji_app 账号：只读"| ads[("ji_ads 回流库")]
  be -->|"ji_reader：只读 4 个视图"| v["v_q_* 语义视图"]
  v --> ads
  be -.->|"可选：LLM_API_KEY"| llm["大模型 API"]
  vm["VM 数仓 Azkaban"] -->|"SSH 隧道 → 127.0.0.1:3306<br/>ji_loader：影子表 + RENAME"| ads
  vm -->|"SSH 隧道 → 127.0.0.1:8080<br/>/api/internal/cache/refresh"| be
  vm -->|"pull_review：只读拉三张契约表"| app
```

- 对外只开 `JI_WEB_PORT`（默认 8088）；数据库 `127.0.0.1:3306` 与后端 `127.0.0.1:8080` 只绑本机回环，数仓经 SSH 隧道进来（与 `bin/tunnel_up.sh` 一致）。
- Nginx 对外屏蔽 `/api/internal/`；内部刷新只能经隧道直连后端，并要 `X-Internal-Token`。

## 4. 数据库

| 库 | 表 | 账号与权限 |
|---|---|---|
| `ji_ads` | 29 张回流表 + `ads_sync_batch` + `pipeline_run_log`（Spec-1 生成）+ 4 个 `v_q_*` 视图（Spec-2） | `ji_loader`：增删改查与 CREATE/DROP/ALTER；`ji_app`：只读；`ji_reader`：只读 4 个视图，最多 5 连接 |
| `ji_app` | `sys_user`、`student_skill_profile`、`student_target`、`learning_plan`、`learning_plan_item`、`jd_parse_record`（只存文本哈希与结果）、`llm_call_log`（不存提示词与原文）、`agent_chat_session`、`agent_chat_message`、`llm_review_round`，以及三张回流契约表 `llm_review_record`、`skill_alias_pending`、`skill_candidate_online` | `ji_app`：增删改查（初始化脚本收回了镜像默认的 ALL）；数仓 `REVIEW_CNF` 用只读账号拉取 |

初始化顺序（`/docker-entrypoint-initdb.d/`，全部只读挂载仓库原件，源文件缺失直接报错）：`00_users.sh` 建 `ji_reader`、`ji_loader` → `10` `ji_ads_mirror.sql` → `20` `ji_app.sql` → `21` `review_pull_contract.sql`（落在 `ji_app`）→ `30` 演示数据 → `40` `semantic_views.sql` → `50_grants.sh`。

## 5. 后端

### 5.1 内存索引与数据模式
- 启动时从 `ji_ads` 载入 `ads_job_skill_index`、`ads_category_skill_profile`、`dim_skill`、`dim_skill_alias`、`dim_skill_relation`、`ads_skill_market_profile` 等，组成一个不可变快照（2 万岗位约 0.8 秒）。
- 每 60 秒比对 `ads_sync_batch` 的最大 id 与批次号，变了就整体换快照；回流完成后 `report_and_refresh` 调 `/api/internal/cache/refresh` 立即换。
- `dataMode` 取最新批次的 `export_mode`：`demo` / `json` / `datax`，库空为 `empty`。

### 5.2 计算单元（口径同 Plan §2.4，契约 §2.5）
| 单元 | 口径 |
|---|---|
| 技能权重 | `w = pen × (0.5 + 0.5·req) × (1 + clip(prem, 0, 0.5))`，取群内前 40 为目标技能集；群样本不足回退到「类别 × 全国」并标 `fallback` |
| 群体匹配度 | Σ_{我有∩T} w·lv ÷ Σ_T w（熟练 1、了解 0.5） |
| 岗位匹配度 | Σ_{我有∩S_j} lv_j ÷ Σ_{S_j} lv_j（必备 1、加分 0.5）；学历不达标不可投；经验下限 > 1 年标「门槛偏高」 |
| 可投与可解锁 | 可投 = 匹配度 ≥ θ（默认 0.6）且学历达标；`unlock(s)` = 加上 s 后的可投数 − 当前可投数；`priority = unlock × w ÷ learnCost` |
| 学习路线 | 每轮从前置已满足的缺口中选 priority 最大者，学时 = learnCost × 15，按每周学时切成阶段，每阶段末重算可投数 |
| 雷达 | 按技能大类聚合权重，以权重最大的大类归一（`me ≤ market`） |

### 5.3 大模型网关与降级
| 场景 | 有大模型 | 降级 |
|---|---|---|
| S1 JD 透镜 | T1 `skill_extract.v1`（与批处理同一个文件）→ 证据定位 → 归一 | 规则抽取：字典 + 别名长词优先、英文词边界、分句取证据、「优先/加分/了解」判加分（同 `dev/mockllm` 的逻辑） |
| S2 简历识别 | `skill_extract_candidate.v1` | 规则抽取；**原文只在内存处理，不落库不写日志** |
| S2 解读 | `diagnosis_summary.v1` | 模板句子（只用诊断结果里的数字） |
| S5 问数 | `text2sql.v1` → SqlGuard → `ji_reader` 执行 → `answer_summary.v1` | 与 `questions.jsonl` 做字符二元组 Dice 相似度（阈值 0.5）取标准 SQL；都不行就拒答并给出相近问题 |

- 全局令牌桶 `LLM_RPM`、超时 `LLM_TIMEOUT_MS`；任何失败即降级并在响应里写 `degradedReason`。
- 缓存：S1 以 `sha256(promptVersion + model + text)` 存 `jd_parse_record`，命中不计配额。
- 密钥只从环境变量读（`$JI_SECRET_DIR/backend_llm.env`，仓库外），不进日志与响应。

### 5.4 S5 安全（五层）
提示词约束 → JSqlParser AST 白名单（单条 SELECT、只许 4 个视图、无 INTO/变量/注释、LIMIT ≤ 500，不满足直接拒绝、不改写）→ `ji_reader` 只读 4 个视图 → 驱动不开多语句 → `SET STATEMENT max_statement_time=3 FOR …`。

### 5.5 演示引导（仅 `dataMode=demo`）
- `JI_DEMO_LOGIN=true` 时建共享学生 `demo`（「小林（演示）」，口令随机不可登录，只能经游客体验进入），预置档案 Python、SQL、MySQL、Linux、Java（字典里没有的跳过），目标「数据/大数据 · 一线 · 本科」。
- 治理表为空时灌少量演示内容：1 个校验轮次（30 个抽样岗位已审 12 个）、几个线上新技能候选、几条别名申请。
- `JI_ADMIN_PASSWORD` 非空且无 admin 时建管理员 `admin`；为空只打 WARN。

## 6. 接口契约

全文见 [`app/contract.md`](app/contract.md)，样例见 `app/contract_samples/`。分组：系统与认证 6、市场 13（全部公开，大屏共用）、岗位与技能 5、S1 1、S2/S3 与档案 7、S5 6、S7 13。统一外壳 `{code, message, data}`，HTTP 状态码同时设置（400/401/403/404/409/429/503）。

## 7. 前端

### 7.1 路由与页面

| 路由 | 页面 | 演示亮点 |
|---|---|---|
| `/` | Landing | ogl 星系粒子 + 发光罗盘；「五步求职导航」航线依次点亮；实时 KPI 数字滚动；游客体验 / 登录 / 打开大屏 |
| `/login` | 登录 / 注册 | 深空背景玻璃卡；游客体验 |
| `/app/cockpit` | 驾驶舱 | 群体匹配度仪表；「再学 Hive，可投岗位 +53」；我 vs 市场迷你雷达；五步状态卡；市场要闻 |
| `/app/lens` | S1 JD 透镜 | 扫描线掠过原文 → 证据按技能大类逐段点亮 → 技能卡分必备/加分飞入；卡片与原文双向悬停定位；新技能灰卡「已进入治理候选队列」；相似岗位 Top5 |
| `/app/check` | S2 技能体检 | 大号匹配度仪表、双层雷达、缺口 Top10 琥珀卡（「X% 岗位要求 · 薪资 +Y% · 可解锁 Z 个」）、θ 滑块实时重算、打字机解读；简历识别弹窗明示原文不保存 |
| `/app/roadmap` | S3 学习路线 | 自研 SVG 地铁线路图（站点逐站点亮、前置依赖虚线、完成打勾）；拖动周数 / 学时滑块实时重排；可投岗位曲线与线路图联动 |
| `/app/jobs` | S4 岗位匹配 | 匹配分环 + 已具备/缺失双色技能条 + 同城同类薪资分位；详情抽屉展示原文证据与**五节点来源链**（证据 → 抽取方法/模型 → 提示词版本 → 归一规则 → 人工校验） |
| `/app/insight` | S6 六维分析 | 6 个 tab（玫瑰↔条形变形、雨云箱线、词云、固定布局共现星图、地图与机会象限、行业矩形树、AI 渗透 + Wilson 置信带）；任意图元 → 岗位列表 → 岗位详情证据 的钻取链；技能画像抽屉（`?skill=`） |
| `/screen` | 数据大屏（免登录） | 1920×1080 等比缩放；echarts-gl 3D 地图光柱 + 飞线 + 6 秒城市轮播与镜头转向；gsap 2.5 秒入场编排；每 60 秒静默刷新；无 WebGL 自动降级 2D |
| `/app/ask` | S5 问数助手 | 路由角标、可折叠 SQL、自动选图、追问芯片；**SQL 安全实验室**（6 种攻击预设，红盾「拦截」印章，五层防线逐层显示） |
| `/app/governance` | S7 治理中心（管理员） | 校验工作台（快捷键 1–4、实时精度 + Wilson 区间 + 0.90 验收线、导出回流包）；候选审批（T2 建议、批准/并入/拉黑/驳回）；别名规则；模型竞技场（F1 误差棒、8 指标雷达）；调度与质量（22 节点 DAG 与 `jobinsight_main.flow` 一致、甘特图、DQ 断言） |

### 7.2 视觉体系
- **令牌链**：`tokens.css`（Plan §9.2 全部变量、字号阶梯、圆角、动效时长与缓动）→ Tailwind → Naive UI `themeOverrides` → ECharts `compass-dark` 主题；技能大类 23 色在词云、星图、雷达、路线、芯片中始终同色。
- **两种模式**：业务系统「极夜玻璃」（玻璃卡片、克制发光）；大屏「深空舱」（SVG 角标边框 + 描边流光、星空网格背景）。
- **动效**：遵守 `prefers-reduced-motion`；大屏入场后只保留地图轮播、光柱飞线与描边流光。
- **诚实标识**：`dataMode=demo` 时顶栏、Landing、六维页与大屏显示「演示数据」角标，悬停说明「虚拟演示数据，数仓真实回流后自动替换」；模型竞技场只显示 `demo-*` 系统名。

## 8. 虚拟演示数据

- **生成**：`dev/demodata/gen_demo.py --jobs 20000`（固定种子，两次输出 md5 相同，约 15 秒）。阈值读 `conf/jobinsight.env.example` 的 `HV_*`；时间窗、社区发现、`norm_key` 与列序直接复用 `jiwh`。
- **分布**：类别偏技术岗（后端 17%、数据 11%、大模型 8%…）；一线 40.6% / 新一线 34.5% / 其他 24.9%（79 城）；薪资覆盖 92%、中位数 17,500 元/月（大模型 39,000、AI 算法 31,500、数据 20,500…）；本科 61%；应届友好 24%；每岗平均 4.8 个技能、约 12% 用别名写法。
- **趋势**：自适应切出 4 个时间窗，`ai_tool` 渗透率 0.082 → 0.142 → 0.187 → 0.198、`llm_app` 0.095 → 0.193（首末窗 95% 区间不重叠）；`ai_core` 与大数据基础组基本持平。
- **诚实性**：`source='demo'`、`job_id` 形如 `demo:000001`；公司名为音节随机组合的虚构名（排除了已知品牌字号）；评测系统名为 `demo-rule-R0`、`demo-model-A/B`、`demo-hybrid`；DQ 的 4 项一致性检查值为填写的演示值（note 已标注），其余按数据计算；无任何个人信息。
- **替换**：真实回流的 `RENAME` 整体换下 29 张表；新批次的 `export_mode` 为 `json` / `datax`，`dataMode` 随之切换。演示调度日志不被覆盖，需要时 `DELETE FROM ji_ads.pipeline_run_log WHERE host = 'demo';`。

## 9. 部署与运维

```bash
deploy/up.sh             # 首次生成 deploy/.env（全部口令随机、600 权限、不进仓库）→ 构建 → 启动 → 等健康
deploy/down.sh [--purge] # 停止；--purge 连数据卷删除（下次重新灌演示数据）
```

- **管理员口令**：在 `deploy/.env` 的 `JI_ADMIN_PASSWORD`，脚本不打印到屏幕。
- **接入大模型**：在仓库外的 `$JI_SECRET_DIR/backend_llm.env`（600）写 `LLM_BASE_URL`、`LLM_API_KEY`、`LLM_MODEL`、`LLM_RPM`，在 `deploy/.env` 设 `JI_SECRET_DIR` 后重新 `up.sh`；不配置时所有在线能力自动走降级。
- **数仓回流**：VM 上 `ji_ads.cnf` 用 `ji_loader` 与云端 `deploy/.env` 中的 `JI_LOADER_DB_PASSWORD`；`REFRESH_URL` 指向隧道转发到云端 8080 的本机端口，`REFRESH_TOKEN_FILE`（放 `$JI_SECRET_DIR`，600）的内容是云端 `JI_INTERNAL_TOKEN`，`report_and_refresh` 用它作 `X-Internal-Token`。
- **本机开发**：端口冲突时在 `.env` 改 `JI_API_PORT`、`JI_DB_HOST_PORT`；前端 `npm run dev` 的 `/api` 代理默认指向 `127.0.0.1:18080`（`VITE_PROXY_TARGET` 可改）。

## 10. 答辩演示脚本（约 8 分钟）

1. **大屏开场（1 分钟）**：打开 `/screen`，入场编排 → 3D 地图光柱与飞线 → 城市轮播卡；指出「演示数据」角标与数据批次。
2. **看市场（1 分钟）**：六维分析 → 技能 tab 点「Spark」→ 技能画像 → 查看要求该技能的岗位 → 岗位详情 → **原文证据高亮与五节点来源链**（创新点 1）。
3. **读岗位（1 分钟）**：JD 透镜「从岗位库随机取一条」→ 解析 → 扫描线、高亮、技能卡飞入；粘贴含新技术词的 JD → 新技能进入候选（创新点 8）。
4. **诊断与路线（2 分钟）**：游客「小林」技能体检 → 匹配度、缺口卡「可解锁 Z 个岗位」→ 生成学习路线 → 拖动周数滑块看路线重排与曲线上升（创新点 3）。
5. **精准投递（0.5 分钟）**：岗位匹配列表的双色技能条与薪资分位。
6. **问数（1 分钟）**：问「各岗位类别分别有多少岗位」→ SQL 与图表；SQL 安全实验室一键试 `DROP TABLE` → 拦截（创新点 5）。
7. **治理闭环（1.5 分钟）**：管理员登录 → 校验工作台用快捷键判几条，精度与置信区间实时变化 → 候选技能批准一个新技能 → 模型竞技场 → 调度 DAG（创新点 2、4）。

## 11. 已知限制

- 规则降级下，必备/加分只靠证据里的提示词判断，大多数技能会判成必备；中文新词识别不了，只能发现英文写法的字典外技能。
- JD 缓存键按契约不含标题：同一段文本换标题，返回第一次的类别结果。配额按非缓存解析计数，规则路径也扣。
- 学习路线单个技能的学时不拆分，阶段可能超过 2 周，相邻阶段起止周共用一周；前置只看候选集内的技能，出现环时放开约束。
- 批准的新技能（如 SK0298）要等数仓 `review_feedback` 拉回并重新回流后，才进入字典与匹配。
- 回流逐表追加 `ads_sync_batch` 时，60 秒巡检可能在回流未完成时重载一次；以回流结束后的 `/api/internal/cache/refresh` 为准。
- 数据库不可用时每个请求要等约 5 秒连接超时才返回 503。
- 演示数据：发布日期固定在 2025-07～2026-06，而调度日志、批次与评测时间按初始化时刻生成；调度日志只有完成事件，DAG 的失败/跳过/运行中样式没有数据触发；12 道示例问题大多出柱状图。
- 大屏 3D 下南海诸岛线条较细（2D 模式清晰）；ECharts 5 与 minimatch 有 npm audit 中危提示，需大版本升级才能消除；只有深色主题。
- 【未读取源码】：旧仓库 `AnalysisService.java`、`AnalysisMapper.java`、`SystemService.java`、`SystemMapper.java`、`AuthService.java` 的内部逻辑，以及除 `AnalysisView` 外旧 View 的实现——Spec-3 的后端与页面都是按本契约新写，不依赖它们；旧 `components/effects/*` 已读取并移植改造。
