/**
 * axios 实例：基址 /api，自动带 JWT，解包 { code, message, data }。
 * - code ≠ 0 或 HTTP 非 2xx：抛出 ApiError（继承 Error，message 为后端 message）。
 * - 401：清登录态；当前页需要登录时跳 /login?redirect=（处理函数由 main.ts 通过 onUnauthorized 注册）。
 * 业务页不要直接用 axios，统一调用 src/api/*.ts 里的函数。
 */
import axios, { AxiosError, type AxiosRequestConfig } from 'axios';
import { getToken } from './session';
import type { ApiEnvelope } from './types';

export class ApiError extends Error {
  /** HTTP 状态码；网络不通为 0 */
  readonly status: number;
  /** 后端业务码；网络错误为 -1 */
  readonly code: number;

  constructor(message: string, status: number, code: number) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

export const http = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || '/api',
  timeout: 20_000,
});

/** 大模型类接口（JD 解析、问数、体检、路线）用更长的超时 */
export const llmTimeout = 90_000;

let unauthorizedHandler: (() => void) | null = null;

/** 注册 401 处理（清登录态 + 视情况跳登录页），只在 main.ts 调用一次 */
export function onUnauthorized(handler: () => void): void {
  unauthorizedHandler = handler;
}

http.interceptors.request.use((config) => {
  const token = getToken();
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

const statusText: Record<number, string> = {
  400: '请求参数有误',
  401: '登录已失效，请重新登录',
  403: '没有权限执行此操作',
  404: '请求的资源不存在',
  409: '数据状态冲突，请刷新后重试',
  429: '请求过于频繁或已超出今日配额',
  500: '服务器内部错误',
  502: '网关错误，后端暂不可用',
  503: '依赖服务暂不可用',
  504: '网关超时，请稍后重试',
};

function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) return error;
  if (axios.isAxiosError(error)) {
    const err = error as AxiosError<Partial<ApiEnvelope<unknown>>>;
    const status = err.response?.status ?? 0;
    const body = err.response?.data;
    const message =
      (body && typeof body === 'object' && typeof body.message === 'string' && body.message) ||
      statusText[status] ||
      (err.code === 'ECONNABORTED' ? '请求超时，请稍后重试' : status ? `请求失败（HTTP ${status}）` : '无法连接服务器，请检查网络或后端是否启动');
    const code = body && typeof body === 'object' && typeof body.code === 'number' ? body.code : -1;
    return new ApiError(message, status, code);
  }
  return new ApiError(error instanceof Error ? error.message : String(error), 0, -1);
}

/** 去掉 undefined / null / 空串参数，避免把 `keyword=` 传给后端 */
export function cleanParams<T extends object>(params?: T): Partial<T> | undefined {
  if (!params) return undefined;
  return Object.fromEntries(
    Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== ''),
  ) as Partial<T>;
}

/** 发请求并解包外壳；所有 api 模块都经过这里 */
export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  try {
    const res = await http.request<ApiEnvelope<T>>({ ...config, params: cleanParams(config.params) });
    const body = res.data;
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code !== 0) throw new ApiError(body.message || '接口返回异常', res.status, body.code);
      return body.data;
    }
    return body as unknown as T;
  } catch (error) {
    const apiError = toApiError(error);
    if (apiError.status === 401) unauthorizedHandler?.();
    throw apiError;
  }
}

export const get = <T>(url: string, params?: object, config?: AxiosRequestConfig) =>
  request<T>({ ...config, method: 'GET', url, params });

export const post = <T>(url: string, data?: unknown, config?: AxiosRequestConfig) =>
  request<T>({ ...config, method: 'POST', url, data });

export const put = <T>(url: string, data?: unknown, config?: AxiosRequestConfig) =>
  request<T>({ ...config, method: 'PUT', url, data });

export const del = <T>(url: string, config?: AxiosRequestConfig) => request<T>({ ...config, method: 'DELETE', url });

/** 下载二进制文件（如校验结果 zip）；失败时把 JSON 错误体转成 ApiError */
export async function download(url: string, params?: object): Promise<{ blob: Blob; filename: string }> {
  try {
    const res = await http.get<Blob>(url, { params: cleanParams(params), responseType: 'blob', timeout: 120_000 });
    const disposition = String(res.headers['content-disposition'] ?? '');
    const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(disposition);
    return { blob: res.data, filename: match ? decodeURIComponent(match[1]) : 'download' };
  } catch (error) {
    if (axios.isAxiosError(error) && error.response?.data instanceof Blob) {
      try {
        error.response.data = JSON.parse(await error.response.data.text());
      } catch {
        /* 非 JSON 错误体，按状态码给提示 */
      }
    }
    const apiError = toApiError(error);
    if (apiError.status === 401) unauthorizedHandler?.();
    throw apiError;
  }
}
