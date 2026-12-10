/** §2.5 S2 技能体检 / S3 学习路线 / 技能档案（全部登录） */
import { get, llmTimeout, post, put } from './http';
import type { DiagnoseReq, Diagnosis, ExtractSkillsResult, LearningPlan, PlanReq, Profile, ProfileInput } from './types';

/** GET /api/career/profile：我的技能档案与目标 */
export const getProfile = () => get<Profile>('/career/profile');

/** PUT /api/career/profile：skills 全量覆盖 */
export const saveProfile = (profile: ProfileInput) => put<Profile>('/career/profile', profile);

/** POST /api/career/extract-skills：从简历/课程/项目文本抽技能（≤ 4000 字，原文不落库） */
export const extractSkills = (text: string) =>
  post<ExtractSkillsResult>('/career/extract-skills', { text }, { timeout: llmTimeout });

/** POST /api/career/diagnose：技能体检 */
export const diagnose = (req: DiagnoseReq) => post<Diagnosis>('/career/diagnose', req, { timeout: llmTimeout });

/** POST /api/career/plans：生成学习路线（同时覆盖保存为当前路线） */
export const createPlan = (req: PlanReq) => post<LearningPlan>('/career/plans', req, { timeout: llmTimeout });

/** GET /api/career/plans/current：当前路线，没有时为 null */
export const getCurrentPlan = () => get<LearningPlan | null>('/career/plans/current');

/** POST /api/career/plans/items/{itemId}/toggle：勾选/取消完成（完成时技能以 familiar 加入档案） */
export const togglePlanItem = (itemId: number) => post<LearningPlan>(`/career/plans/items/${itemId}/toggle`);
