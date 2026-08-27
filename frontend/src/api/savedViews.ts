import { http, unwrap, useMock } from '@/api/http';
import { delay } from '@/mock/data';

export interface SavedViewPayload {
  viewName: string;
  pageKey: string;
  filters: Record<string, unknown>;
  chartConfig: Record<string, unknown>;
}

export interface SavedViewResult extends SavedViewPayload {
  viewId?: number;
  createdAt?: string;
}

export function saveDashboardView(payload: SavedViewPayload): Promise<SavedViewResult> {
  if (useMock) {
    return delay({
      ...payload,
      viewId: Date.now(),
      createdAt: new Date().toISOString(),
    }, 220);
  }
  return unwrap<SavedViewResult>(http.post('/api/saved-views', payload));
}
