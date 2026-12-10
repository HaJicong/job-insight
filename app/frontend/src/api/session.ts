/** 登录态持久化（localStorage）。http 与 auth store 共用，避免循环依赖。 */
import type { User } from './types';

const tokenKey = 'jc.token';
const userKey = 'jc.user';

export function getToken(): string {
  return localStorage.getItem(tokenKey) ?? '';
}

export function getStoredUser(): User | null {
  const raw = localStorage.getItem(userKey);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as User;
  } catch {
    return null;
  }
}

export function saveSession(token: string, user: User): void {
  localStorage.setItem(tokenKey, token);
  localStorage.setItem(userKey, JSON.stringify(user));
}

export function saveUser(user: User): void {
  localStorage.setItem(userKey, JSON.stringify(user));
}

export function clearStoredSession(): void {
  localStorage.removeItem(tokenKey);
  localStorage.removeItem(userKey);
}
