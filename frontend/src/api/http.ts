import axios from 'axios';
import { clearMockFallback, recordMockFallback } from '@/stores/mockFallback';
import type { ApiResponse, PageResult } from '@/types';

type PageLike<T> = Partial<PageResult<T>> & {
  number?: number;
  size?: number;
  content?: T[];
  rows?: T[];
  totalElements?: number;
  totalCount?: number;
  count?: number;
  current?: number;
  pages?: number;
};

export const useMock = import.meta.env.VITE_USE_MOCK === 'true';
export const mockFallbackEnabled = import.meta.env.VITE_MOCK_FALLBACK === 'true';

export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080',
  timeout: 0,
});

http.interceptors.request.use((config) => {
  const token = localStorage.getItem('job-insight-token');
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

http.interceptors.response.use(
  (response) => response,
  (error) => {
    if (axios.isAxiosError(error) && error.response?.status === 401) {
      localStorage.removeItem('job-insight-token');
      localStorage.removeItem('job-insight-user');
      const redirect = `${window.location.pathname}${window.location.search}`;
      if (!window.location.pathname.startsWith('/login')) {
        window.location.assign(`/login?redirect=${encodeURIComponent(redirect)}`);
      }
    }
    return Promise.reject(error);
  },
);

export async function unwrap<T>(request: Promise<{ data: ApiResponse<T> }>): Promise<T> {
  const response = await request;
  const body = response.data as ApiResponse<T> | T;

  if (body && typeof body === 'object' && 'code' in body) {
    if (body.code !== 0) {
      throw new Error(body.message || '接口返回异常');
    }
    return body.data;
  }

  return body as T;
}

export function isApiUnavailable(error: unknown): boolean {
  if (!axios.isAxiosError(error)) return false;
  if (!error.response) return true;
  const status = error.response.status;
  return status === 404 || status >= 500;
}

export async function withApiFallback<T>(
  requestFactory: () => Promise<T>,
  fallbackFactory: () => Promise<T> | T,
  options: { key: string; label: string },
): Promise<T> {
  if (useMock) {
    recordMockFallback(options.key, options.label, 'mock-mode');
    return fallbackFactory();
  }
  try {
    const data = await requestFactory();
    clearMockFallback(options.key);
    return data;
  } catch (error) {
    if (mockFallbackEnabled && isApiUnavailable(error)) {
      recordMockFallback(options.key, options.label, 'api-fallback');
      return fallbackFactory();
    }
    throw error;
  }
}

export function normalizePageResult<T>(value: PageLike<T>): PageResult<T> {
  const records = value.records ?? value.items ?? value.content ?? value.rows ?? [];
  const pageSize = value.pageSize ?? value.size ?? records.length;
  const total = value.total ?? value.totalElements ?? value.totalCount ?? value.count ?? records.length;
  return {
    records,
    page: value.page ?? value.current ?? (typeof value.number === 'number' ? value.number + 1 : 1),
    pageSize,
    total,
  };
}
