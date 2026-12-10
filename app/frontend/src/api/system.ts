/** §2.1 系统信息与内部接口 */
import { get, post } from './http';
import type { CacheRefreshResult, SystemInfo } from './types';

/** GET /api/system/info（公开）：数据模式、大模型开关、演示登录开关等 */
export const getSystemInfo = () => get<SystemInfo>('/system/info');

/** POST /api/internal/cache/refresh（头 X-Internal-Token）：重载后端内存索引；一般由回流脚本调用 */
export const refreshCache = (internalToken: string) =>
  post<CacheRefreshResult>('/internal/cache/refresh', undefined, { headers: { 'X-Internal-Token': internalToken } });
