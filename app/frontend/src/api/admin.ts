/** §2.7 S7 标签治理中心（管理员） */
import { cachedRequest } from './cache';
import { download, get, post } from './http';
import type {
  AliasRow,
  AliasStatus,
  Candidate,
  CandidateDecideReq,
  CandidateDecideResult,
  CandidateQuery,
  CreateAliasReq,
  CreateRoundReq,
  LlmEval,
  PipelineResult,
  QualityResult,
  ReviewNext,
  ReviewRecordReq,
  ReviewRecordResult,
  ReviewRound,
} from './types';

/** GET /api/admin/review/rounds：校验轮次列表 */
export const listReviewRounds = () => get<ReviewRound[]>('/admin/review/rounds');

/** POST /api/admin/review/rounds：新建抽样轮次（sampleSize 10–200） */
export const createReviewRound = (body: CreateRoundReq) => post<ReviewRound>('/admin/review/rounds', body);

/** GET /api/admin/review/next：取本轮下一条待校验岗位（job 为 null 表示本轮完成） */
export const getNextReview = (roundId: string) => get<ReviewNext>('/admin/review/next', { roundId });

/** POST /api/admin/review/records：提交一个岗位的逐条判定，返回实时精度与 Wilson 区间 */
export const submitReview = (body: ReviewRecordReq) => post<ReviewRecordResult>('/admin/review/records', body);

/** GET /api/admin/review/export：下载回流用 JSON Lines（zip） */
export const exportReview = () => download('/admin/review/export');

/** GET /api/admin/skills/candidates：候选技能（source 缺省 batch） */
export const listCandidates = (query?: CandidateQuery) => get<Candidate[]>('/admin/skills/candidates', query);

/** POST /api/admin/skills/candidates/decide：批准为新技能 / 并入 / 拉黑 / 驳回 */
export const decideCandidate = (body: CandidateDecideReq) =>
  post<CandidateDecideResult>('/admin/skills/candidates/decide', body);

/** GET /api/admin/skills/alias：别名与黑名单变更 */
export const listAliases = (status?: AliasStatus) => get<AliasRow[]>('/admin/skills/alias', { status });

/** POST /api/admin/skills/alias：新增别名或拉黑（后端算 normKey） */
export const createAlias = (body: CreateAliasReq) => post<AliasRow>('/admin/skills/alias', body);

/** POST /api/admin/skills/alias/{id}/decide：审批 pending 的别名申请 */
export const decideAlias = (id: number, action: 'approve' | 'reject') =>
  post<AliasRow>(`/admin/skills/alias/${id}/decide`, { action });

/** GET /api/admin/llm/eval：多模型评测结果 */
export const getLlmEval = () =>
  cachedRequest('admin:llmEval', () => get<LlmEval[]>('/admin/llm/eval'), { ttlMs: 5 * 60_000 });

/** GET /api/admin/quality：DQ 断言与最新批次各表行数 */
export const getQuality = () => get<QualityResult>('/admin/quality');

/** GET /api/admin/pipeline：最近调度日志与回流批次（days 缺省 7） */
export const getPipeline = (days?: number) => get<PipelineResult>('/admin/pipeline', { days });
