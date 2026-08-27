import axios from 'axios';

export function getErrorMessage(error: unknown, fallback = '操作失败，请稍后再试'): string {
  if (axios.isAxiosError(error)) {
    const data = error.response?.data as { message?: string; error?: string } | undefined;
    const message = data?.message || data?.error;
    if (error.response?.status === 403 || message === 'forbidden') {
      return '当前账号没有权限访问该功能';
    }
    if (error.response?.status === 401) {
      return '登录状态已失效，请重新登录';
    }
    return message || error.message || fallback;
  }

  if (error instanceof Error) {
    if (error.message === 'forbidden') {
      return '当前账号没有权限访问该功能';
    }
    return error.message || fallback;
  }

  return fallback;
}
