/** §2.4 S1 JD 透镜 */
import { llmTimeout, post } from './http';
import type { JdParseReq, JdParseResult } from './types';

/** POST /api/jd/parse（登录）：text 20–6000 字；每日配额见 result.quota，超额 429 */
export const parseJd = (body: JdParseReq) => post<JdParseResult>('/jd/parse', body, { timeout: llmTimeout });
