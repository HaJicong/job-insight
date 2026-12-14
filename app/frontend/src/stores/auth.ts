/** 登录态：token、user、登录/注册/游客体验/退出。持久化在 localStorage（api/session.ts）。 */
import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import * as authApi from '@/api/auth';
import { invalidateCache } from '@/api/cache';
import { clearStoredSession, getStoredUser, getToken, saveSession, saveUser } from '@/api/session';
import type { LoginReq, LoginResult, RegisterReq, User } from '@/api/types';
import { useCareerStore } from './career';

export const useAuthStore = defineStore('auth', () => {
  const token = ref(getToken());
  const user = ref<User | null>(getStoredUser());

  const isAuthenticated = computed(() => Boolean(token.value));
  const isAdmin = computed(() => user.value?.role === 'admin');
  const displayName = computed(() => user.value?.displayName || user.value?.username || '');

  function clearUserCaches() {
    useCareerStore().reset();
    invalidateCache('admin:');
  }

  function setSession(result: LoginResult) {
    const prevUserId = user.value?.id ?? null;
    const switchedUser = prevUserId !== result.user.id;
    token.value = result.token;
    user.value = result.user;
    saveSession(result.token, result.user);
    if (switchedUser) {
      clearUserCaches();
    }
    return result.user;
  }

  function clearSession() {
    token.value = '';
    user.value = null;
    clearStoredSession();
    clearUserCaches();
  }

  const login = async (body: LoginReq) => setSession(await authApi.login(body));
  const register = async (body: RegisterReq) => setSession(await authApi.register(body));
  const demoLogin = async () => setSession(await authApi.demoLogin());

  /** 启动时用 /auth/me 刷新用户信息（角色可能被管理员调整）；401 由 http 统一处理 */
  async function refreshMe() {
    if (!token.value) return;
    try {
      user.value = await authApi.getMe();
      saveUser(user.value);
    } catch {
      /* 网络错误时保留本地用户信息；401 已在 http 层清理 */
    }
  }

  /** 契约无服务端登出接口：JWT 无状态，清本地即可 */
  function logout() {
    clearSession();
  }

  return { token, user, isAuthenticated, isAdmin, displayName, login, register, demoLogin, refreshMe, logout, clearSession };
});
