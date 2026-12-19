/** §2.1 认证。登录态读写统一走 stores/auth.ts，页面一般不直接调用这里。 */
import { get, post } from './http';
import type { LoginReq, LoginResult, RegisterReq, User } from './types';

/** POST /api/auth/login */
export const login = (body: LoginReq) => post<LoginResult>('/auth/login', body);

/** POST /api/auth/register：用户名 3–32 位字母数字下划线，密码 ≥ 8 位；角色固定 student */
export const register = (body: RegisterReq) => post<LoginResult>('/auth/register', body);

/** POST /api/auth/demo：共享演示学生 demo（JI_DEMO_LOGIN=false 时 403） */
export const demoLogin = () => post<LoginResult>('/auth/demo');

/** GET /api/auth/me（登录） */
export const getMe = () => get<User>('/auth/me');

/** POST /api/auth/demo/reset（登录，仅体验账号或管理员）：重置演示账号预设档案、备选池与路线 */
export const resetDemoData = () => post<{ reset: boolean; username: string }>('/auth/demo/reset');
