/** §2.5 S2 技能体检 / S3 学习路线 / 技能档案 / 备选池（全部登录） */
import { del, get, llmTimeout, post, put } from './http';
import type {
  BookmarkListRes,
  BookmarkStatus,
  CareerReportRes,
  CompareTracksReq,
  CompareTracksRes,
  DeleteBookmarkRes,
  DiagnoseReq,
  Diagnosis,
  ExtractSkillsResult,
  GoldenStacksReq,
  GoldenStacksRes,
  LearningPlan,
  PlanReq,
  Profile,
  ProfileInput,
  PromoteSkillRes,
  SaveBookmarkReq,
  SaveBookmarkRes,
  SimulateReq,
  SimulateRes,
  SkillSprintGuide,
  UpdateBookmarkReq,
  UpdateBookmarkRes,
} from './types';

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

/** POST /api/career/compare-tracks：全赛道罗盘横评 */
export const compareTracks = (req: CompareTracksReq = {}) => post<CompareTracksRes>('/career/compare-tracks', req);

/** POST /api/career/simulate：What-If 薪资与岗位反事实模拟 */
export const simulateCareer = (req: SimulateReq = {}) => post<SimulateRes>('/career/simulate', req);

/** POST /api/career/golden-stacks：Louvain 社区 × Lift 黄金技术栈组合推荐 */
export const fetchGoldenStacks = (req: GoldenStacksReq = {}) => post<GoldenStacksRes>('/career/golden-stacks', req);

/** GET /api/career/bookmarks：意向岗位备选池列表与状态计数 */
export const listBookmarks = (status?: BookmarkStatus) =>
  get<BookmarkListRes>('/career/bookmarks', status ? { status } : undefined);

/** POST /api/career/bookmarks：收藏岗位到意向备选池（每用户上限 100 条） */
export const saveBookmark = (req: SaveBookmarkReq) => post<SaveBookmarkRes>('/career/bookmarks', req);

/** PUT /api/career/bookmarks：更新备选池岗位的投递状态或备注 */
export const updateBookmark = (req: UpdateBookmarkReq) => put<UpdateBookmarkRes>('/career/bookmarks', req);

/** DELETE /api/career/bookmarks?jobId=：取消收藏岗位 */
export const deleteBookmark = (jobId: string) =>
  del<DeleteBookmarkRes>(`/career/bookmarks?jobId=${encodeURIComponent(jobId)}`);

/** POST /api/career/profile/skills/{skillId}/promote：将某项技能晋升为熟练掌握 */
export const promoteProfileSkill = (skillId: string) =>
  post<PromoteSkillRes>(`/career/profile/skills/${encodeURIComponent(skillId)}/promote`);

/** GET /api/career/skills/{skillId}/guide：基于真实 JD 证据生成技能实战冲刺指南 */
export const getSkillSprintGuide = (skillId: string, category?: string) =>
  get<SkillSprintGuide>(
    `/career/skills/${encodeURIComponent(skillId)}/guide`,
    category ? { category } : undefined,
    { timeout: llmTimeout },
  );

/** GET /api/career/report：聚合个人职业竞争力诊断与冲刺报告（结构化 JSON + Markdown） */
export const getCareerReport = (theta?: number) =>
  get<CareerReportRes>('/career/report', theta != null ? { theta } : undefined, { timeout: llmTimeout });
