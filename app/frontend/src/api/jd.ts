/** §2.4 S1 JD 透镜 */
import { llmTimeout, post } from './http';
import type { JdAdviceReq, JdAdviceRes, JdParseReq, JdParseResult } from './types';

/** POST /api/jd/parse（登录）：text 20–6000 字；每日配额见 result.quota，超额 429 */
export const parseJd = (body: JdParseReq) => post<JdParseResult>('/jd/parse', body, { timeout: llmTimeout });

/** POST /api/jd/advice（登录）：按需生成简历优化建议、高频面试题与补齐行动计划 */
export const fetchJdAdvice = (body: JdAdviceReq) => post<JdAdviceRes>('/jd/advice', body, { timeout: llmTimeout });
