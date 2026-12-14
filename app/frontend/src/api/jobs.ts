/** §2.3 岗位与技能字典 */
import { cachedRequest } from './cache';
import { get, post } from './http';
import type { JobBrief, JobCompareRes, JobDetail, JobMatch, JobMatchReq, JobSearchQuery, Page, SkillLite } from './types';

/** GET /api/jobs/search（公开）：size ≤ 50 */
export const searchJobs = (query: JobSearchQuery) => get<Page<JobBrief>>('/jobs/search', query);

/** GET /api/jobs/{jobId}（公开）：jobId 含冒号，这里统一 URL 编码 */
export const getJob = (jobId: string) =>
  cachedRequest(`job:${jobId}`, () => get<JobDetail>(`/jobs/${encodeURIComponent(jobId)}`), {
    ttlMs: 10 * 60_000,
    maxEntries: 40,
  });

/** POST /api/jobs/match（登录）：按 matchScore 降序分页；skills 缺省用本人档案 */
export const matchJobs = (body: JobMatchReq) => post<Page<JobMatch>>('/jobs/match', body);

/** POST /api/jobs/compare（登录）：2–4 个岗位横向技能矩阵与共同缺失对比 */
export const compareJobs = (jobIds: string[], theta?: number) => post<JobCompareRes>('/jobs/compare', { jobIds, theta });

/** GET /api/skills/suggest（公开）：按标准名与别名匹配，limit 缺省 10 */
export const suggestSkills = (q: string, limit?: number) => get<SkillLite[]>('/skills/suggest', { q, limit });

/** GET /api/skills/all（公开）：全部启用技能（建议用 stores/dims 的缓存） */
export const listSkills = () => get<SkillLite[]>('/skills/all');
