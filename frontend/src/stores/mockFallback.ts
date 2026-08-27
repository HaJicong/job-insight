import { computed, ref } from 'vue';

export interface MockFallbackNotice {
  key: string;
  label: string;
  reason: 'mock-mode' | 'api-fallback';
  occurredAt: string;
}

const notices = ref<Record<string, MockFallbackNotice>>({});

export const mockFallbackNotices = computed(() => Object.values(notices.value));
export const hasMockFallback = computed(() => mockFallbackNotices.value.length > 0);

export function recordMockFallback(key: string, label: string, reason: MockFallbackNotice['reason']) {
  notices.value = {
    ...notices.value,
    [key]: {
      key,
      label,
      reason,
      occurredAt: new Date().toISOString(),
    },
  };
}

export function clearMockFallback(key: string) {
  if (!notices.value[key]) return;
  const next = { ...notices.value };
  delete next[key];
  notices.value = next;
}
