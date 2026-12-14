/** §2.6 S5 问数助手（登录） */
import { cachedRequest } from './cache';
import { del, get, llmTimeout, post } from './http';
import type { AgentExample, AgentMessage, AgentSession, AskReq, AskResult, SqlValidateResult } from './types';

/** POST /api/agent/ask：自然语言提问（≤ 300 字，支持多轮上下文 resetContext），返回 SQL、结果、图表建议与下钻元数据 */
export const askAgent = (body: AskReq) => post<AskResult>('/agent/ask', body, { timeout: llmTimeout });

/** POST /api/agent/validate：只做 AST 白名单校验不执行（演示拦截注入） */
export const validateSql = (sql: string) => post<SqlValidateResult>('/agent/validate', { sql });

/** GET /api/agent/examples：示例问题 */
export const listExamples = () =>
  cachedRequest('agent:examples', () => get<AgentExample[]>('/agent/examples'), { ttlMs: 30 * 60_000 });

/** GET /api/agent/sessions：我的会话列表 */
export const listSessions = () => get<AgentSession[]>('/agent/sessions');

/** GET /api/agent/sessions/{id}/messages：会话消息 */
export const getSessionMessages = (id: number) => get<AgentMessage[]>(`/agent/sessions/${id}/messages`);

/** DELETE /api/agent/sessions/{id} */
export const deleteSession = (id: number) => del<null>(`/agent/sessions/${id}`);
