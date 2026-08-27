import { http, unwrap, useMock } from '@/api/http';
import { delay, users } from '@/mock/data';
import type { ManagedUser, UserUpsertPayload } from '@/types';

const roleLabelMap: Record<string, string> = {
  admin: '管理员',
  analyst: '分析师',
  viewer: '查看者',
};

export function getUsers(): Promise<ManagedUser[]> {
  if (useMock) return delay(users);
  return unwrap<ManagedUser[]>(http.get('/api/users')).then((rows) => rows.map(normalizeUser));
}

export function createUser(payload: UserUpsertPayload): Promise<ManagedUser> {
  if (useMock) {
    return delay({
      userId: Date.now(),
      username: payload.username,
      displayName: payload.displayName,
      email: payload.email,
      roles: [payload.role],
      roleLabels: [roleLabelMap[payload.role] || payload.role],
      status: payload.status,
      createdAt: new Date().toISOString(),
      lastLoginAt: '-',
    });
  }
  return unwrap<ManagedUser>(http.post('/api/users', {
    username: payload.username,
    password: payload.password,
    displayName: payload.displayName,
    email: payload.email,
    status: payload.status,
    roles: [payload.role],
  })).then(normalizeUser);
}

export function updateUser(userId: number, payload: UserUpsertPayload): Promise<ManagedUser> {
  if (useMock) {
    const current = users.find((item) => item.userId === userId) ?? users[0];
    return delay({
      ...current,
      username: payload.username,
      displayName: payload.displayName,
      email: payload.email,
      roles: [payload.role],
      roleLabels: [roleLabelMap[payload.role] || payload.role],
      status: payload.status,
    });
  }
  return unwrap<ManagedUser>(http.put(`/api/users/${userId}`, {
    username: payload.username,
    displayName: payload.displayName,
    email: payload.email,
    status: payload.status,
    roles: [payload.role],
    password: payload.password,
  })).then(normalizeUser);
}

export function updateUserStatus(userId: number, status: 'active' | 'disabled'): Promise<ManagedUser> {
  if (useMock) {
    const user = users.find((item) => item.userId === userId) ?? users[0];
    return delay({ ...user, status });
  }
  return unwrap<ManagedUser>(http.patch(`/api/users/${userId}/status`, { status })).then(normalizeUser);
}

function normalizeUser(user: ManagedUser): ManagedUser {
  const roles = user.roles || [];
  return {
    ...user,
    roles,
    roleLabels: user.roleLabels || roles.map((role) => roleLabelMap[role] || role),
    createdAt: user.createdAt || '-',
    lastLoginAt: user.lastLoginAt || '-',
  };
}
