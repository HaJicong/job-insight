/** §2.2 市场洞察（S6，全部公开，业务页与大屏共用） */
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

/** GET /api/market/overview：KPI 与数据批次 */
export const getOverview = () => get<Overview>('/market/overview');

/** GET /api/market/dims：类别、学历、分档、城市档、技能大类色板（建议用 stores/dims 的缓存） */
export const getDims = () => get<Dims>('/market/dims');

/** GET /api/market/category：岗位类别分布 */
export const getCategoryDist = () => get<CategoryDist[]>('/market/category');

/** GET /api/market/salary/box：薪资箱线（groupType 缺省 edu，withSamples 缺省 true） */
export const getSalaryBox = (query?: SalaryBoxQuery) => get<SalaryBoxResult>('/market/salary/box', query);

/** GET /api/market/salary/cross：学历 × 经验薪资中位数 */
export const getSalaryCross = () => get<SalaryCross[]>('/market/salary/cross');

/** GET /api/market/skills/rank：技能热度排行（scope 缺省 ALL，limit 缺省 50） */
export const getSkillRank = (query?: SkillRankQuery) => get<SkillRank[]>('/market/skills/rank', query);

/** GET /api/market/skills/cooccur：技能共现网络 */
export const getSkillCooccur = (scope?: string) => get<CooccurGraph>('/market/skills/cooccur', { scope });

/** GET /api/market/skills/{skillId}：单技能市场画像（不存在 404） */
export const getSkillProfile = (skillId: string) => get<SkillProfile>(`/market/skills/${encodeURIComponent(skillId)}`);

/** GET /api/market/city：城市机会 */
export const getCityOpportunity = () => get<CityOpportunity[]>('/market/city');

/** GET /api/market/industry：行业分布 */
export const getIndustryDist = () => get<IndustryDist[]>('/market/industry');

/** GET /api/market/emerging/trend：AI 新兴技能渗透趋势 */
export const getEmergingTrend = () => get<EmergingTrend[]>('/market/emerging/trend');

/** GET /api/market/emerging/cross：新兴技能交叉（dimType 缺省全部） */
export const getEmergingCross = (dimType?: EmergingDimType) => get<EmergingCross[]>('/market/emerging/cross', { dimType });

/** GET /api/market/ticker：大屏底部滚动条 */
export const getTicker = () => get<Ticker>('/market/ticker');
