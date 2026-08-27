import { http, unwrap, useMock } from '@/api/http';
import { delay, mockLogin, users } from '@/mock/data';
import type {
  ChangePasswordPayload,
  ForgotPasswordPayload,
  ForgotPasswordResult,
  LoginPayload,
  LoginResult,
  RegisterPayload,
  ResetPasswordPayload,
  UpdateProfilePayload,
  UserProfile,
} from '@/types';

export function login(payload: LoginPayload): Promise<LoginResult> {
  if (useMock) return mockLogin(payload);
  return unwrap<LoginResult>(http.post('/api/auth/login', payload));
}

export function register(payload: RegisterPayload): Promise<LoginResult> {
  if (useMock) {
    return delay(
      {
        token: `mock-token-${payload.username}`,
        user: {
          userId: Date.now(),
          username: payload.username,
          displayName: payload.displayName || payload.username,
          roles: ['viewer'],
          email: payload.email,
          status: 'active',
        },
      },
      220,
    );
  }
  return unwrap<LoginResult>(http.post('/api/auth/register', payload));
}

export function changePassword(payload: ChangePasswordPayload): Promise<null> {
  if (useMock) return delay(null, 180);
  return unwrap<null>(http.post('/api/auth/change-password', payload));
}

export function forgotPassword(payload: ForgotPasswordPayload): Promise<ForgotPasswordResult> {
  if (useMock) {
    return delay(
      {
        accepted: true,
        resetToken: `mock-reset-token-${encodeURIComponent(payload.identifier)}-${Date.now()}`,
        expiresAt: new Date(Date.now() + 15 * 60 * 1000).toISOString(),
      },
      220,
    );
  }
  return unwrap<ForgotPasswordResult>(http.post('/api/auth/forgot-password', payload));
}

export function resetPassword(payload: ResetPasswordPayload): Promise<null> {
  if (useMock) return delay(null, 180);
  return unwrap<null>(http.post('/api/auth/reset-password', payload));
}

export function updateProfile(payload: UpdateProfilePayload): Promise<LoginResult> {
  if (useMock) {
    const stored = localStorage.getItem('job-insight-user');
    const current = stored ? JSON.parse(stored) : users[0];
    const user = {
      ...current,
      username: payload.username || current.username,
      displayName: payload.displayName || current.displayName,
      email: payload.email,
    };
    return delay({
      token: `mock-token-${user.username}`,
      user,
    });
  }
  return unwrap<LoginResult>(http.put('/api/auth/profile', payload));
}

export function uploadAvatar(file: File): Promise<UserProfile> {
  if (useMock) {
    const stored = localStorage.getItem('job-insight-user');
    const current = stored ? JSON.parse(stored) : users[0];
    return delay({
      ...current,
      avatarUrl: URL.createObjectURL(file),
    });
  }
  const formData = new FormData();
  formData.append('file', file);
  return unwrap<UserProfile>(http.post('/api/auth/avatar', formData));
}

export function logout(): Promise<null> {
  if (useMock) return delay(null, 180);
  return unwrap<null>(http.post('/api/auth/logout'));
}

export function getMe(): Promise<UserProfile> {
  if (useMock) {
    const stored = localStorage.getItem('job-insight-user');
    if (stored) return delay(JSON.parse(stored) as UserProfile, 180);
    return delay(users[0], 180);
  }
  return unwrap<UserProfile>(http.get('/api/auth/me'));
}
