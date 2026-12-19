/**
 * 接口类型 —— app/contract.md §2 的唯一前端实现。改接口先改契约，再改这里。
 * 约定：字段 camelCase；比率 0–1；薪资元/月；日期 YYYY-MM-DD；时间 ISO-8601。
 * JSON 字符串列（tierMix、topSkills 等）由后端解析后返回；解析失败时后端原样返回字符串，使用前请做类型判断。
 */

// ============================== 0. 通用 ==============================

export interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

export interface Page<T> {
  items: T[];
  total: number;
  page: number;
  size: number;
}

export interface PageQuery {
  /** 从 1 开始 */
  page?: number;
  size?: number;
}

export type Role = 'student' | 'admin';
export type DataMode = 'demo' | 'json' | 'datax' | 'empty';
export type RegionScope = 'ALL' | '一线' | '新一线' | '其他';
export type CityTier = '一线' | '新一线' | '其他';
export type SkillLevel = 'required' | 'preferred';
export type Proficiency = 'proficient' | 'familiar';
export type ExtractMethod = 'llm' | 'rule';

// ============================== 2.1 系统与认证 ==============================

export interface SystemInfo {
  dataMode: DataMode;
  batchId?: string;
  dt?: string;
  syncedAt?: string;
  llmEnabled: boolean;
  llmModel?: string;
  demoLogin: boolean;
  version: string;
  indexJobs: number;
  indexLoadedAt?: string;
}

export interface User {
  id: number;
  username: string;
  displayName: string;
  role: Role;
}

export interface LoginResult {
  token: string;
  user: User;
}

export interface LoginReq {
  username: string;
  password: string;
}

export interface RegisterReq extends LoginReq {
  displayName: string;
}

export interface CacheRefreshResult {
  reloadedAt: string;
  jobs: number;
  skills: number;
}

// ============================== 2.2 市场洞察 ==============================

/** ads_overview_kpi.metric_key 取值 */
export type KpiKey =
  | 'raw_rows'
  | 'job_cnt'
  | 'dup_removed'
  | 'city_cnt'
  | 'company_cnt'
  | 'skill_cnt'
  | 'skill_coverage'
  | 'salary_coverage'
  | 'salary_median'
  | 'fresh_ratio'
  | 'ai_ratio'
  | 'llm_ratio'
  | 'avg_skills'
  | 'grounded_ratio'
  | 'posted_range'
  | 'overseas_cnt';

export interface Kpi {
  key: KpiKey | string;
  value?: number;
  text?: string;
  sortNo: number;
}

export interface BatchInfo {
  batchId?: string;
  dt?: string;
  syncedAt?: string;
  dataMode: DataMode;
}

export interface Overview {
  kpis: Kpi[];
  batch: BatchInfo;
}

export interface DimCategory {
  code: string;
  cn: string;
  isTech: boolean;
  sortNo: number;
}

export interface DimEducation {
  level: string;
  rank: number;
  sortNo: number;
}

export interface DimBucket {
  type: string;
  code: string;
  label: string;
  sortNo: number;
}

export interface DimSkillL1 {
  code: string;
  cn: string;
  color: string;
}

export interface Dims {
  categories: DimCategory[];
  educations: DimEducation[];
  buckets: DimBucket[];
  tiers: CityTier[];
  skillL1: DimSkillL1[];
}

/** ads_category_dist 行 */
export interface CategoryDist {
  jobCategory: string;
  categoryCn?: string;
  sortNo?: number;
  jobCnt?: number;
  share?: number;
  salaryN?: number;
  salaryMedian?: number;
  freshRatio?: number;
  aiRatio?: number;
  llmRatio?: number;
  /** {城市档: 岗位数} */
  tierMix?: Record<string, number>;
  /** {学历: 岗位数} */
  eduMix?: Record<string, number>;
}

export type SalaryGroupType = 'edu' | 'exp' | 'city_tier' | 'category' | 'size' | 'industry' | 'city' | 'city_category';

/** ads_salary_box 行：后端直接给五数，前端不推算 */
export interface SalaryBox {
  groupType: SalaryGroupType;
  groupValue: string;
  groupLabel?: string;
  sortNo?: number;
  n?: number;
  p05?: number;
  q1?: number;
  median?: number;
  q3?: number;
  p95?: number;
  mean?: number;
}

export interface SalarySample {
  groupValue: string;
  salaryAvg: number;
}

export interface SalaryBoxResult {
  groups: SalaryBox[];
  samples: SalarySample[];
}

export interface SalaryBoxQuery {
  groupType?: SalaryGroupType;
  withSamples?: boolean;
}

/** ads_salary_cross 行（学历 × 经验） */
export interface SalaryCross {
  educationLevel: string;
  eduSort?: number;
  expBucket: string;
  expLabel?: string;
  expSort?: number;
  n?: number;
  median?: number;
  /** 1 = 样本不足 */
  smallSample?: number;
}

/** ads_skill_rank 行 */
export interface SkillRank {
  scopeCategory: string;
  skillId: string;
  skillName?: string;
  categoryL1?: string;
  emergingGroup?: string;
  jobCnt?: number;
  nScope?: number;
  pen?: number;
  reqRatio?: number;
  salaryMedianWith?: number;
  prem?: number;
  rankNo?: number;
}

export interface SkillRankQuery {
  /** ALL 或类别编码 */
  scope?: string;
  /** 缺省 50，≤ 300 */
  limit?: number;
}

/** ads_skill_community 行 + 渗透率与大类 */
export interface CooccurNode {
  scopeCategory: string;
  skillId: string;
  skillName?: string;
  communityId?: number;
  communityLabel?: string;
  degree?: number;
  weightedDegree?: number;
  betweenness?: number;
  x?: number;
  y?: number;
  pen?: number;
  categoryL1?: string;
  categoryL1Cn?: string;
}

/** ads_skill_cooccur 行 */
export interface CooccurLink {
  scopeCategory: string;
  skillA: string;
  skillB: string;
  aName?: string;
  bName?: string;
  pairCnt?: number;
  support?: number;
  confAb?: number;
  confBa?: number;
  lift?: number;
}

export interface CooccurGraph {
  nodes: CooccurNode[];
  links: CooccurLink[];
}

/** ads_skill_market_profile 行（JSON 列已解析） */
export interface SkillProfile {
  skillId: string;
  skillName?: string;
  categoryL1?: string;
  categoryL1Cn?: string;
  emergingGroup?: string;
  learnCost?: number;
  jobCnt?: number;
  penAll?: number;
  reqRatio?: number;
  salaryMedianWith?: number;
  premAll?: number;
  freshRatio?: number;
  topCategories?: { code: string; name: string; cnt: number; pen: number }[];
  topCities?: { city: string; cnt: number }[];
  topCooccur?: { id: string; name: string; lift?: number; pair?: number }[];
}

export interface TopSkillRef {
  id: string;
  name: string;
  pen: number;
}

/** ads_city_opportunity 行 */
export interface CityOpportunity {
  city: string;
  province?: string;
  region?: string;
  cityTier?: string;
  lng?: number;
  lat?: number;
  jobCnt?: number;
  techCnt?: number;
  salaryN?: number;
  salaryMedian?: number;
  freshRatio?: number;
  aiRatio?: number;
  /** 0.4·z(岗位数)+0.3·z(薪资中位数)+0.3·z(应届友好率)；样本不足为空 */
  opportunityIndex?: number;
  rankNo?: number;
  topSkills?: TopSkillRef[];
}

/** ads_industry_dist 行 */
export interface IndustryDist {
  industryL1: string;
  jobCnt?: number;
  share?: number;
  salaryN?: number;
  salaryMedian?: number;
  aiRatio?: number;
  freshRatio?: number;
  topSkills?: TopSkillRef[];
  /** {类别: 岗位数} */
  categoryMix?: Record<string, number>;
}

/** ads_emerging_trend 行；skillId = '_ALL_' 表示技能组整体 */
export interface EmergingTrend {
  windowId: string;
  windowLabel?: string;
  sortNo?: number;
  emergingGroup: string;
  skillId: string;
  skillName?: string;
  nJobs?: number;
  hitCnt?: number;
  pen?: number;
  ciLow?: number;
  ciHigh?: number;
}

export type EmergingDimType = 'category' | 'city_tier' | 'salary_bucket' | 'edu';

/** ads_emerging_cross 行 */
export interface EmergingCross {
  dimType: EmergingDimType;
  dimValue: string;
  dimLabel?: string;
  sortNo?: number;
  emergingGroup: string;
  n?: number;
  hitCnt?: number;
  pen?: number;
  ciLow?: number;
  ciHigh?: number;
  salaryMedianHit?: number;
  salaryMedianNohit?: number;
}

export type TickerKind = 'candidate' | 'review' | 'pipeline' | 'eval';

export interface TickerItem {
  kind: TickerKind;
  text: string;
  at?: string;
}

export interface Ticker {
  items: TickerItem[];
}

// ============================== 2.3 岗位与技能字典 ==============================

export interface SkillLite {
  skillId: string;
  skillName: string;
  skillType?: string;
  categoryL1?: string;
  categoryL1Cn?: string;
  emergingGroup?: string;
  learnCost?: number;
}

export interface JobBrief {
  jobId: string;
  jobTitle: string;
  companyName: string;
  city: string;
  cityTier: string;
  jobCategory: string;
  categoryCn: string;
  educationLevel: string;
  expBucket?: string;
  salaryText?: string;
  salaryMin?: number;
  salaryMax?: number;
  salaryAvg?: number;
  isFreshFriendly: boolean;
  isAiRelated: boolean;
  postedDate?: string;
  /** 前 6 个技能名 */
  skillNames: string[];
}

export interface JobSkill {
  skillId?: string;
  skillName: string;
  skillRaw?: string;
  skillType?: string;
  categoryL1?: string;
  categoryL1Cn?: string;
  level: SkillLevel;
  evidence?: string;
  grounded: boolean;
  extractMethod?: string;
  model?: string;
  promptVersion?: string;
  aliasRuleId?: string;
  reviewStatus?: string;
  /** evidence 在 descCleaned 中的字符区间 [start, end)，找不到为空 */
  spans: [number, number][];
}

export interface JobDetail extends JobBrief {
  jobUrl?: string;
  companySize?: string;
  industryL1?: string;
  district?: string;
  province?: string;
  experienceText?: string;
  responsibilityText?: string;
  requirementText?: string;
  descCleaned?: string;
  categorySource?: string;
  skills: JobSkill[];
  /** pct 0–1：在同城同类有效薪资中的分位 */
  salaryPosition?: { pct: number; groupLabel: string; n: number };
}

export interface JobSearchQuery extends PageQuery {
  /** 标题 / 公司模糊 */
  keyword?: string;
  category?: string;
  city?: string;
  tier?: string;
  education?: string;
  skillId?: string;
  /** 行业大类 industry_l1 */
  industry?: string;
  /** 经验档 exp_bucket */
  exp?: string;
  /** 公司规模档 size_bucket */
  companySize?: string;
  fresh?: boolean;
}

export interface ProfileSkill {
  skillId: string;
  level: Proficiency;
}

export type JobMatchSort = 'match' | 'salary' | 'salaryPct' | 'recent';

export interface JobMatchReq extends PageQuery {
  /** 缺省用本人档案 */
  skills?: ProfileSkill[];
  category?: string;
  city?: string;
  tier?: string;
  freshOnly?: boolean;
  /** 缺省 0.6 */
  theta?: number;
  /** v0.5：仅看当前可投（学历达标且匹配度 ≥ θ） */
  eligibleOnly?: boolean;
  /** v0.5：仅看学历达标 */
  eduOkOnly?: boolean;
  /** v0.5：隐藏经验下限 > 1 年的社招岗 */
  hideExpWarn?: boolean;
  /** v0.5：期望最低月薪（元） */
  minSalary?: number;
  /** v0.5：标题或公司名关键词（≤ 100 字） */
  keyword?: string;
  /** v0.5：排序方式 */
  sort?: JobMatchSort;
}

export interface JobMatch extends JobBrief {
  /** 0–1 */
  matchScore: number;
  /** 已具备的技能名 */
  have: string[];
  missing: { skillId: string; skillName: string; required: boolean }[];
  salaryPct?: number;
  eduOk: boolean;
  /** 经验下限 > 1 年 */
  expWarn: boolean;
}

export interface CompareJobItem {
  jobId: string;
  jobTitle: string | null;
  companyName: string | null;
  companySize: string | null;
  industryL1: string | null;
  city: string | null;
  cityTier: string | null;
  district: string | null;
  jobCategory: string | null;
  categoryCn: string | null;
  educationLevel: string | null;
  experienceText: string | null;
  expWarn: boolean;
  salaryText: string | null;
  salaryMin: number | null;
  salaryMax: number | null;
  salaryAvg: number | null;
  salaryPct: number | null;
  isFreshFriendly: boolean;
  isAiRelated: boolean;
  jobUrl: string | null;
  matchScore: number;
  eduOk: boolean;
  eligible: boolean;
  haveCount: number;
  missingRequiredCount: number;
  missingPreferredCount: number;
  have: string[];
  missing: Array<{
    skillId: string;
    skillName: string;
    categoryL1: string | null;
    required: boolean;
  }>;
}

export interface CompareMatrixRow {
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  categoryL1Cn: string | null;
  userLevel: Proficiency | null;
  jobCount: number;
  requiredCount: number;
  levels: Array<SkillLevel | null>;
}

export interface CompareSharedMissing {
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  categoryL1Cn: string | null;
  coveredJobs: number;
  requiredJobs: number;
  jobIndices: number[];
  learnCost: number;
  hours: number;
  pen: number;
  prem: number | null;
}

export interface CompareProjectedScore {
  jobId: string;
  beforeScore: number;
  afterScore: number;
  beforeEligible: boolean;
  afterEligible: boolean;
}

export interface JobCompareRes {
  theta: number;
  hasProfile: boolean;
  jobs: CompareJobItem[];
  skillMatrix: CompareMatrixRow[];
  sharedMissing: CompareSharedMissing[];
  projectedSkillIds: string[];
  projectedScores: CompareProjectedScore[];
}

// ============================== 2.4 S1 JD 透镜 ==============================

export interface JdParseReq {
  /** 20–6000 字 */
  text: string;
  title?: string;
}

export interface LensSkillMarket {
  pen: number;
  reqRatio: number;
  prem?: number;
  salaryMedianWith?: number;
  jobCnt: number;
  topCooccur: { skillId: string; skillName: string; lift?: number }[];
}

export interface LensSkill {
  skillId?: string;
  name: string;
  raw: string;
  type?: string;
  level: SkillLevel;
  evidence: string;
  /** 在 JdParseResult.text 中的字符区间 */
  spans: [number, number][];
  /** false = 字典未收录（新技能，已进入治理中心候选队列） */
  known: boolean;
  categoryL1?: string;
  categoryL1Cn?: string;
  /** v0.4：当前用户在个人档案中对该技能的掌握程度 */
  userLevel?: Proficiency | null;
  market?: LensSkillMarket;
}

export interface JdHaveSkill {
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  jdLevel: 'required' | 'preferred';
  userLevel: Proficiency;
}

export interface JdMissingSkill {
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  learnCost: number;
  pen: number | null;
  prem: number | null;
}

export interface JdFitSummary {
  hasProfile: boolean;
  matchScore: number | null;
  requiredTotal: number;
  requiredHave: number;
  preferredTotal: number;
  preferredHave: number;
  verdict: 'no_profile' | 'strong' | 'reach' | 'gap';
  verdictLabel: string;
  haveSkills: JdHaveSkill[];
  missingRequired: JdMissingSkill[];
  missingPreferred: JdMissingSkill[];
}

export interface SimilarJob {
  jobId: string;
  jobTitle: string;
  companyName: string;
  city: string;
  salaryText?: string;
  jaccard: number;
}

export interface JdParseResult {
  hash: string;
  cached: boolean;
  method: ExtractMethod;
  model?: string;
  promptVersion?: string;
  /** 实际解析的规范化文本，高亮以它为准 */
  text: string;
  category?: string;
  categoryCn?: string;
  skills: LensSkill[];
  /** v0.4：与当前个人技能档案的即时人岗匹配摘要 */
  fit?: JdFitSummary;
  similarJobs: SimilarJob[];
  quota: { used: number; limit: number };
  elapsedMs: number;
  degradedReason?: string;
}

export interface JdAdviceReq {
  title?: string;
  category?: string;
  skills: Array<{
    skillId?: string | null;
    name: string;
    level: 'required' | 'preferred';
    evidence?: string | null;
  }>;
}

export interface JdAdviceRes {
  method: 'llm' | 'template';
  summary: string;
  resumeTips: Array<{ skill: string; tip: string }>;
  interviewQuestions: Array<{ skill: string; question: string; focus: string }>;
  actionPlan: string;
  fit: JdFitSummary;
}

export interface JdHistoryItem {
  id: number;
  category?: string | null;
  categoryCn?: string | null;
  method: ExtractMethod;
  cached: boolean;
  elapsedMs?: number | null;
  createdAt: string;
  skillCount: number;
  topSkills: string[];
  skills: LensSkill[];
  fit: JdFitSummary;
}

// ============================== 2.5 S2 技能体检 / S3 学习路线 / 档案 ==============================

export interface ProfileTarget {
  category: string;
  regionScope: RegionScope;
  educationLevel: string;
}

export interface Profile {
  skills: (ProfileSkill & { skillName: string; categoryL1: string; categoryL1Cn: string })[];
  target: ProfileTarget;
}

/** PUT /career/profile 的请求体（skills 全量覆盖；Profile 本身也可直接传） */
export interface ProfileInput {
  skills: ProfileSkill[];
  target: ProfileTarget;
}

export interface ExtractedSkill {
  skillId: string;
  skillName: string;
  level: Proficiency;
  evidence: string;
}

export interface ExtractSkillsResult {
  method: ExtractMethod;
  skills: ExtractedSkill[];
}

export interface DiagnoseReq {
  category: string;
  regionScope: RegionScope;
  educationLevel: string;
  /** 缺省用档案 */
  skills?: ProfileSkill[];
  theta?: number;
}

export interface Gap {
  skillId: string;
  skillName: string;
  categoryL1: string;
  categoryL1Cn: string;
  pen: number;
  reqRatio: number;
  prem?: number;
  weight: number;
  /** 可解锁岗位数 */
  unlock: number;
  unlockPct: number;
  learnCost: number;
  priority: number;
}

export interface Diagnosis {
  group: {
    category: string;
    categoryCn: string;
    regionScope: RegionScope;
    nGroup: number;
    /** 群样本不足回退到 ALL */
    fallback: boolean;
  };
  /** 0–1，群体匹配度 */
  match: number;
  eligible: number;
  totalInGroup: number;
  theta: number;
  /** 按技能大类聚合，0–1 */
  radar: { l1: string; l1Cn: string; me: number; market: number }[];
  strengths: { skillId: string; skillName: string; categoryL1: string; weight: number; pen: number }[];
  /** 缺口 Top10，按 priority 降序 */
  gaps: Gap[];
  summary: { text: string; method: 'llm' | 'template' };
}

export interface PlanReq extends DiagnoseReq {
  /** 2–24，缺省 8 */
  weeks?: number;
  /** 4–40，缺省 12 */
  hoursPerWeek?: number;
  /** v0.5：定向冲刺技能 ID 列表（置顶优先排入路线，并自动补齐未掌握的前置技能） */
  focusSkillIds?: string[];
}

export interface PlanItem {
  itemId?: number;
  skillId: string;
  skillName: string;
  categoryL1: string;
  learnCost: number;
  hours: number;
  /** 前置技能名 */
  prereqs: string[];
  done: boolean;
  /** v0.5：当前个人技能档案中该技能的掌握程度 */
  profileLevel?: Proficiency | null;
}

export interface PlanStage {
  index: number;
  weekFrom: number;
  weekTo: number;
  hours: number;
  eligibleAfter: number;
  reason: string;
  items: PlanItem[];
}

export interface LearningPlan {
  id?: number;
  weeks: number;
  hoursPerWeek: number;
  /** 当前可投 */
  baseline: number;
  total: number;
  stages: PlanStage[];
  curve: { week: number; eligible: number }[];
  createdAt?: string;
  /** v0.5：本次定向冲刺置顶的技能 ID 列表 */
  focusSkillIds?: string[];
}

export interface PromoteSkillRes {
  skillId: string;
  skillName: string;
  level: Proficiency;
  profile: Profile;
}

export interface SkillSprintGuide {
  method: 'llm' | 'template';
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  categoryL1Cn: string | null;
  category: string;
  categoryCn: string;
  learnCost: number;
  hours: number;
  market: {
    jobCnt: number;
    pen: number;
    reqRatio: number;
    prem: number | null;
  } | null;
  prereqs: string[];
  cooccurs: string[];
  evidences: string[];
  keyTopics: string[];
  miniProject: {
    title: string;
    goal: string;
    deliverables: string[];
    resumeBullet: string;
  };
  selfCheck: Array<{ question: string; hint: string }>;
}

export interface CareerReportRes {
  generatedAt: string;
  batchId: string | null;
  dt: string | null;
  theta: number;
  profile: Profile;
  diagnosis: Diagnosis;
  topTracks: TrackCompareItem[];
  goldenStacks: GoldenStackItem[];
  plan: LearningPlan | null;
  bookmarks: BookmarkListRes;
  markdown: string;
}

export interface CompareTracksReq {
  regionScope?: RegionScope;
  educationLevel?: string;
  theta?: number;
  skills?: ProfileSkill[];
}

export interface TrackCompareItem {
  category: string;
  categoryCn: string;
  isTech: boolean;
  scopeUsed: string;
  fallback: boolean;
  match: number;
  eligible: number;
  totalInGroup: number;
  eligibleRatio: number;
  eligibleMedianSalary: number | null;
  trackMedianSalary: number | null;
  topStrengths: Array<{ skillId: string; skillName: string; categoryL1: string | null }>;
  topGaps: Array<{ skillId: string; skillName: string; categoryL1: string | null; unlock: number; learnCost: number; hours: number }>;
  sprintHours: number;
  eligibleAfterSprint: number;
  recommended: boolean;
}

export interface CompareTracksRes {
  regionScope: string;
  educationLevel: string;
  theta: number;
  currentTargetCategory: string;
  tracks: TrackCompareItem[];
}

export interface SimulateReq {
  category?: string;
  regionScope?: RegionScope;
  educationLevel?: string;
  theta?: number;
  baseSkills?: ProfileSkill[];
  addSkills?: Array<{ skillId: string; level?: Proficiency }>;
  removeSkillIds?: string[];
  overrideRegionScope?: RegionScope;
  overrideEducationLevel?: string;
}

export interface SimState {
  match: number;
  eligible: number;
  totalInGroup: number;
  scopeUsed: string;
  fallback: boolean;
  educationLevel: string;
  salarySampleN: number;
  salaryP25: number | null;
  salaryMedian: number | null;
  salaryP75: number | null;
}

export interface SimulateRes {
  before: SimState;
  after: SimState;
  delta: {
    matchDelta: number;
    eligibleDelta: number;
    eligibleDeltaPct: number | null;
    salaryMedianDelta: number | null;
    salaryMedianDeltaPct: number | null;
    addedSkills: Array<{
      skillId: string;
      skillName: string;
      categoryL1: string | null;
      learnCost: number;
      hours: number;
      action?: 'add' | 'upgrade';
      targetLevel?: Proficiency;
    }>;
    addedHours: number;
    unlockPer15h: number | null;
  };
  newlyUnlockedSamples: Array<{
    jobId: string;
    jobTitle: string;
    companyName: string;
    city: string;
    cityTier: string;
    salaryAvg: number | null;
    educationLevel: string | null;
    beforeScore: number;
    afterScore: number;
  }>;
}

export interface GoldenStacksReq {
  category?: string;
  regionScope?: RegionScope;
  educationLevel?: string;
  theta?: number;
  skills?: ProfileSkill[];
}

export interface GoldenStackOwnedSkill {
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  userLevel: Proficiency;
}

export interface GoldenStackMissingSkill {
  skillId: string;
  skillName: string;
  categoryL1: string | null;
  learnCost: number;
  hours: number;
  topAnchor: string | null;
  lift: number | null;
  conf: number | null;
  pairCnt: number | null;
}

export interface GoldenStackItem {
  communityId: number;
  communityLabel: string;
  ownedSkills: GoldenStackOwnedSkill[];
  missingSkills: GoldenStackMissingSkill[];
  stackJobCnt: number;
  stackMedianSalary: number | null;
  singleMedianSalary: number | null;
  bundlePremium: number | null;
  unlockJobs: number;
  missingHours: number;
  avgLift: number;
  completion: number;
}

export interface GoldenStacksRes {
  category: string;
  categoryCn: string;
  /** 社区维度：当前 category 或回退后的 'ALL' */
  scopeUsed: string;
  /** 社区维度是否回退到 ALL */
  fallback: boolean;
  /** 地域维度实际使用的范围（ALL / 一线 / 新一线 / 其他） */
  regionScopeUsed?: string;
  /** 地域维度是否因样本不足回退到 ALL */
  regionFallback?: boolean;
  stacks: GoldenStackItem[];
}

export type BookmarkStatus = 'saved' | 'applied' | 'interview' | 'offer';

export interface BookmarkItem {
  jobId: string;
  jobTitle?: string | null;
  companyName?: string | null;
  city?: string | null;
  cityTier?: string | null;
  jobCategory?: string | null;
  categoryCn?: string | null;
  salaryText?: string | null;
  salaryMin?: number | null;
  salaryMax?: number | null;
  salaryAvg?: number | null;
  educationLevel?: string | null;
  expBucket?: string | null;
  isFreshFriendly?: boolean;
  isAiRelated?: boolean;
  postedDate?: string | null;
  skillNames?: string[];
  status: BookmarkStatus;
  note: string | null;
  createdAt: string;
  updatedAt: string;
  available: boolean;
  matchScore: number | null;
  salaryPct: number | null;
  eduOk: boolean | null;
}

export interface BookmarkCounts {
  all: number;
  saved: number;
  applied: number;
  interview: number;
  offer: number;
}

export interface BookmarkListRes {
  tableReady: boolean;
  items: BookmarkItem[];
  counts: BookmarkCounts;
}

export interface SaveBookmarkReq {
  jobId: string;
  status?: BookmarkStatus;
  note?: string;
}

export interface SaveBookmarkRes {
  jobId: string;
  status: BookmarkStatus;
  note: string | null;
  bookmarked: boolean;
}

export interface UpdateBookmarkReq {
  jobId: string;
  status?: BookmarkStatus;
  note?: string;
}

export interface UpdateBookmarkRes {
  jobId: string;
  status: BookmarkStatus;
  note: string | null;
}

export interface DeleteBookmarkRes {
  jobId: string;
  deleted: boolean;
}

// ============================== 2.6 S5 问数助手 ==============================

export type AgentRoute = 'llm' | 'slot' | 'intent' | 'reject';
export type AgentChartType = 'bar' | 'line' | 'pie' | 'heatmap' | 'table' | 'number';
export type DrilldownDim = 'city' | 'category' | 'skill' | 'education' | 'tier' | 'industry' | 'jobId';

export interface AgentChart {
  type: AgentChartType;
  x?: string;
  y?: string[];
}

export interface AgentDrilldown {
  dim: DrilldownDim;
  column: string;
  columnIndex: number;
  baseFilter: {
    city?: string;
    category?: string;
    tier?: string;
    education?: string;
    industry?: string;
    skillId?: string;
    fresh?: boolean;
  };
}

export interface AskReq {
  /** ≤ 300 字 */
  question: string;
  sessionId?: number | null;
  resetContext?: boolean;
}

export interface AgentPersonalInsightItem {
  label: string;
  // skill 维度
  skillId?: string | null;
  owned?: boolean;
  userLevel?: Proficiency | null;
  // city / category / tier 维度
  totalJobs?: number;
  eligibleJobs?: number;
  eligibleRatio?: number;
  topGapSkill?: string | null;
  topGapUnlock?: number | null;
}

export interface AgentPersonalInsight {
  hasProfile: boolean;
  summary: string;
  ownedCount?: number;
  educationLevel?: string;
  theta?: number;
  dim?: 'city' | 'category' | 'tier' | 'skill';
  items?: AgentPersonalInsightItem[];
}

export interface AskResult {
  sessionId: number;
  messageId: number;
  route: AgentRoute;
  sql?: string;
  columns: string[];
  /** ≤ 500 行 */
  rows: unknown[][];
  chart: AgentChart;
  answer: string;
  suggestions: string[];
  elapsedMs: number;
  rejectReason?: string;
  contextUsed?: boolean;
  matchedSlots?: Record<string, unknown>;
  drilldown?: AgentDrilldown | null;
  /** v0.5：结合个人技能档案的实时可投测算/技能覆盖解读 */
  personalInsight?: AgentPersonalInsight | null;
}

export interface SqlValidateResult {
  ok: boolean;
  reason?: string;
  tables: string[];
}

export interface AgentExample {
  question: string;
  note?: string;
}

export interface AgentSession {
  id: number;
  title: string;
  updatedAt: string;
}

export interface AgentMessage {
  id: number;
  role: 'user' | 'assistant';
  content: string;
  sql?: string;
  chart?: AgentChart;
  columns?: string[];
  rows?: unknown[][];
  route?: AgentRoute;
  rejectReason?: string;
  elapsedMs?: number;
  createdAt: string;
  drilldown?: AgentDrilldown | null;
  personalInsight?: AgentPersonalInsight | null;
  contextUsed?: boolean;
  matchedSlots?: Record<string, unknown>;
}

// ============================== 2.7 S7 标签治理中心 ==============================

export interface ReviewRound {
  roundId: string;
  name: string;
  sampleSize: number;
  done: number;
  precision?: number;
  /** 后端补充：召回估计与 Wilson 95% 区间 */
  recall?: number;
  ciLow?: number;
  ciHigh?: number;
  createdAt: string;
}

export interface CreateRoundReq {
  name: string;
  /** 10–200 */
  sampleSize: number;
}

export interface ReviewProgress {
  done: number;
  total: number;
}

export interface ReviewNext {
  roundId: string;
  progress: ReviewProgress;
  /** null = 本轮完成 */
  job: JobDetail | null;
}

export type ReviewVerdict = 'confirmed' | 'rejected' | 'corrected' | 'added';

export interface ReviewItem {
  skillId?: string;
  skillName?: string;
  verdict: ReviewVerdict;
  correctedSkillId?: string;
  level?: SkillLevel;
  evidence?: string;
}

export interface ReviewRecordReq {
  roundId: string;
  jobId: string;
  items: ReviewItem[];
}

export interface ReviewRecordResult {
  progress: ReviewProgress;
  /** confirmed ÷ (confirmed + rejected + corrected) */
  precision: number;
  /** Wilson 95% 置信区间 */
  ciLow: number;
  ciHigh: number;
}

export type CandidateSource = 'batch' | 'online';
export type CandidateStatus = 'pending' | 'approved' | 'rejected' | 'merged' | 'blocked';

export interface Candidate {
  source: CandidateSource;
  key: string;
  /** batch 取 rawExamples[0] */
  name: string;
  normKey?: string;
  freq?: number;
  mentionCnt?: number;
  sampleEvidence?: string;
  sampleJobId?: string;
  topCategory?: string;
  suggestedSkillId?: string;
  suggestedSkillName?: string;
  suggestType?: string;
  suggestReason?: string;
  suggestPayload?: unknown;
  status: CandidateStatus;
}

export interface CandidateQuery {
  /** 缺省 batch */
  source?: CandidateSource;
  status?: CandidateStatus;
}

export type CandidateAction = 'approve_new' | 'merge' | 'block' | 'reject';

export interface CandidateDecideReq {
  source: CandidateSource;
  /** batch 用 normKey，online 用 id */
  key: string;
  action: CandidateAction;
  /** merge 目标 */
  skillId?: string;
  skillName?: string;
  skillType?: string;
  categoryL1?: string;
  emergingGroup?: string;
  learnCost?: number;
}

export interface CandidateDecideResult {
  ok: true;
  skillId?: string;
}

export type AliasAction = 'alias' | 'block';
export type AliasStatus = 'pending' | 'approved' | 'rejected';

/** skill_alias_pending 行 + skillName */
export interface AliasRow {
  id: number;
  normKey: string;
  skillId?: string;
  action: AliasAction;
  reason?: string;
  status: AliasStatus;
  approvedBy?: string;
  approvedAt?: string;
  skillName?: string;
}

export interface CreateAliasReq {
  /** 原写法，后端算 normKey */
  text: string;
  skillId?: string;
  action: AliasAction;
  reason?: string;
}

/** ads_llm_eval 行 */
export interface LlmEval {
  runId: string;
  /** R0 / 各供应商系统名 / H2 投票 / A1 零样本消融 */
  system: string;
  model?: string;
  promptVersion?: string;
  split: string;
  nJobs?: number;
  precisionMicro?: number;
  recallMicro?: number;
  f1?: number;
  f1CiLow?: number;
  f1CiHigh?: number;
  macroF1?: number;
  coverage?: number;
  hallucRate?: number;
  jsonValid?: number;
  levelAcc?: number;
  selfConsistency?: number;
  latencyP50?: number;
  latencyP95?: number;
  costPer1k?: number;
  compositeScore?: number;
  categoryAcc?: number;
  createdAt?: string;
}

/** ads_data_quality 行 */
export interface DataQualityCheck {
  checkId: string;
  layer?: string;
  tableName?: string;
  metric?: string;
  value?: number;
  threshold?: number;
  /** >= / <= / = / between */
  op?: string;
  /** block 不通过即 Flow 失败 / warn 只告警 */
  severity?: string;
  /** 1 通过 / 0 不通过 */
  passed?: number;
  note?: string;
}

export interface QualityResult {
  checks: DataQualityCheck[];
  tables: { tableName: string; rowCount: number; finishedAt: string }[];
}

export interface PipelineRun {
  dt: string;
  node: string;
  event: string;
  detail?: string;
  loggedAt: string;
  host: string;
}

export interface SyncBatch {
  batchId: string;
  dt: string;
  exportMode: string;
  /** 该批次回流的表数 */
  tables: number;
  finishedAt: string;
}

export interface PipelineResult {
  runs: PipelineRun[];
  batches: SyncBatch[];
}
