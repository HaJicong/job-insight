import { http, normalizePageResult, unwrap, useMock } from '@/api/http';
import { delay, loginLogs, operationLogs, paginate } from '@/mock/data';
import type { LogQuery, LoginLog, OperationLog, PageResult } from '@/types';

export function getLoginLogs(query: LogQuery = {}): Promise<PageResult<LoginLog>> {
  if (useMock) {
    const filtered = loginLogs.filter((item) => {
      const usernameMatched = !query.username || item.username.includes(query.username);
      const expectedSuccess = typeof query.success === 'boolean'
        ? query.success
        : query.status
          ? query.status === 'success'
          : null;
      const statusMatched = expectedSuccess === null || item.success === expectedSuccess;
      const timeMatched = inTimeRange(item.createdAt, query.startTime, query.endTime);
      return usernameMatched && statusMatched && timeMatched;
    });
    return delay(paginate(filtered, query.page, query.pageSize));
  }
  return unwrap<PageResult<LoginLog>>(http.get('/api/logs/login', { params: query })).then(normalizePageResult);
}

export function getOperationLogs(query: LogQuery = {}): Promise<PageResult<OperationLog>> {
  if (useMock) {
    const filtered = operationLogs.filter((item) => {
      const usernameMatched = !query.username || item.username.includes(query.username);
      const moduleMatched = !query.moduleName || item.moduleName === query.moduleName;
      const pathMatched = !query.requestPath || item.requestPath.includes(query.requestPath);
      const statusClass = query.responseStatusClass ?? (query.status ? Number(query.status) : undefined);
      const exactStatusMatched = !query.responseStatus || item.responseStatus === query.responseStatus;
      const classStatusMatched = !statusClass || String(item.responseStatus).startsWith(String(statusClass));
      const timeMatched = inTimeRange(item.createdAt, query.startTime, query.endTime);
      return usernameMatched && moduleMatched && pathMatched && exactStatusMatched && classStatusMatched && timeMatched;
    });
    return delay(paginate(filtered, query.page, query.pageSize));
  }
  return unwrap<PageResult<OperationLog>>(http.get('/api/logs/operation', { params: query })).then(normalizePageResult);
}

function inTimeRange(value: string, startTime?: string, endTime?: string) {
  const timestamp = Date.parse(value);
  if (!Number.isFinite(timestamp)) return true;
  const start = startTime ? Date.parse(startTime) : null;
  const end = endTime ? Date.parse(endTime) : null;
  return (start === null || timestamp >= start) && (end === null || timestamp <= end);
}
