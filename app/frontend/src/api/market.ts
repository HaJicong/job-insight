/** §2.2 市场洞察（S6，全部公开，业务页与大屏共用） */
import { buildCacheKey, cachedRequest } from './cache';
import { get } from './http';
import type {
  CategoryDist,
  CityOpportunity,
  CooccurGraph,
  Dims,
  EmergingCross,
  EmergingDimType,
  EmergingTrend,
  IndustryDist,
  Overview,
  SalaryBoxQuery,
  SalaryBoxResult,
  SalaryCross,
  SkillProfile,
  SkillRank,
  SkillRankQuery,
  Ticker,
} from './types';

const MARKET_TTL_MS = 10 * 60_000;
const OVERVIEW_TTL_MS = 60_000;

/** GET /api/market/overview：KPI 与数据批次（TTL 1 分钟以配合大屏 60s 批次巡检） */
export const getOverview = (opts?: { force?: boolean }) =>
  cachedRequest('market:overview', () => get<Overview>('/market/overview'), {
    ttlMs: OVERVIEW_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/dims：类别、学历、分档、城市档、技能大类色板（建议用 stores/dims 的缓存） */
export const getDims = () => get<Dims>('/market/dims');

/** GET /api/market/category：岗位类别分布 */
export const getCategoryDist = (opts?: { force?: boolean }) =>
  cachedRequest('market:category', () => get<CategoryDist[]>('/market/category'), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/salary/box：薪资箱线（groupType 缺省 edu，withSamples 缺省 true） */
export const getSalaryBox = (query?: SalaryBoxQuery, opts?: { force?: boolean }) =>
  cachedRequest(buildCacheKey('market:salaryBox', query), () => get<SalaryBoxResult>('/market/salary/box', query), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/salary/cross：学历 × 经验薪资中位数 */
export const getSalaryCross = (opts?: { force?: boolean }) =>
  cachedRequest('market:salaryCross', () => get<SalaryCross[]>('/market/salary/cross'), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/skills/rank：技能热度排行（scope 缺省 ALL，limit 缺省 50） */
export const getSkillRank = (query?: SkillRankQuery, opts?: { force?: boolean }) =>
  cachedRequest(buildCacheKey('market:skillRank', query), () => get<SkillRank[]>('/market/skills/rank', query), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/skills/cooccur：技能共现网络 */
export const getSkillCooccur = (scope?: string, opts?: { force?: boolean }) =>
  cachedRequest(
    buildCacheKey('market:skillCooccur', { scope }),
    () => get<CooccurGraph>('/market/skills/cooccur', { scope }),
    { ttlMs: MARKET_TTL_MS, force: opts?.force },
  );

/** GET /api/market/skills/{skillId}：单技能市场画像（不存在 404） */
export const getSkillProfile = (skillId: string, opts?: { force?: boolean }) =>
  cachedRequest(
    `market:skillProfile:${skillId}`,
    () => get<SkillProfile>(`/market/skills/${encodeURIComponent(skillId)}`),
    { ttlMs: MARKET_TTL_MS, force: opts?.force },
  );

/** GET /api/market/city：城市机会 */
export const getCityOpportunity = (opts?: { force?: boolean }) =>
  cachedRequest('market:city', () => get<CityOpportunity[]>('/market/city'), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/industry：行业分布 */
export const getIndustryDist = (opts?: { force?: boolean }) =>
  cachedRequest('market:industry', () => get<IndustryDist[]>('/market/industry'), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/emerging/trend：AI 新兴技能渗透趋势 */
export const getEmergingTrend = (opts?: { force?: boolean }) =>
  cachedRequest('market:emergingTrend', () => get<EmergingTrend[]>('/market/emerging/trend'), {
    ttlMs: MARKET_TTL_MS,
    force: opts?.force,
  });

/** GET /api/market/emerging/cross：新兴技能交叉（dimType 缺省全部） */
export const getEmergingCross = (dimType?: EmergingDimType, opts?: { force?: boolean }) =>
  cachedRequest(
    buildCacheKey('market:emergingCross', { dimType }),
    () => get<EmergingCross[]>('/market/emerging/cross', { dimType }),
    { ttlMs: MARKET_TTL_MS, force: opts?.force },
  );

/** GET /api/market/ticker：大屏底部滚动条（实时遥测，不缓存） */
export const getTicker = () => get<Ticker>('/market/ticker');
