import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { getMe, login as loginApi, logout as logoutApi, register as registerApi } from '@/api/auth';
import type { LoginPayload, LoginResult, RegisterPayload, UserProfile } from '@/types';

const tokenKey = 'job-insight-token';
const userKey = 'job-insight-user';

function loadUser(): UserProfile | null {
  const raw = localStorage.getItem(userKey);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as UserProfile;
  } catch {
    return null;
  }
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref(localStorage.getItem(tokenKey) || '');
  const user = ref<UserProfile | null>(loadUser());
  const loading = ref(false);

  const isAuthenticated = computed(() => Boolean(token.value));
  const isAdmin = computed(() => user.value?.roles.includes('admin') ?? false);

  async function login(payload: LoginPayload) {
    loading.value = true;
    try {
      const result = await loginApi(payload);
      setSession(result);
      return result;
    } finally {
      loading.value = false;
    }
  }

  async function register(payload: RegisterPayload) {
    loading.value = true;
    try {
      const result = await registerApi(payload);
      setSession(result);
      return result;
    } finally {
      loading.value = false;
    }
  }

  async function hydrate() {
    if (!token.value) return;
    try {
      user.value = await getMe();
      localStorage.setItem(userKey, JSON.stringify(user.value));
    } catch {
      clearSession();
    }
  }

  function clearSession() {
    token.value = '';
    user.value = null;
    localStorage.removeItem(tokenKey);
    localStorage.removeItem(userKey);
  }

  function setUser(profile: UserProfile) {
    user.value = profile;
    localStorage.setItem(userKey, JSON.stringify(profile));
  }

  function setSession(result: LoginResult) {
    token.value = result.token;
    user.value = result.user;
    localStorage.setItem(tokenKey, result.token);
    localStorage.setItem(userKey, JSON.stringify(result.user));
  }

  async function logout() {
    try {
      await logoutApi();
    } finally {
      clearSession();
    }
  }

  return {
    token,
    user,
    loading,
    isAuthenticated,
    isAdmin,
    login,
    register,
    hydrate,
    logout,
    clearSession,
    setUser,
    setSession,
  };
});
