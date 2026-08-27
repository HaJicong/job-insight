import type { HTMLAttributes } from 'vue';

export type ClassValue = HTMLAttributes['class'];

function normalizeClass(value: ClassValue): string[] {
  if (!value) return [];
  if (typeof value === 'string') return [value];
  if (Array.isArray(value)) return value.flatMap((item) => normalizeClass(item));
  return Object.entries(value)
    .filter(([, enabled]) => Boolean(enabled))
    .map(([className]) => className);
}

export function cn(...values: ClassValue[]) {
  return values.flatMap((value) => normalizeClass(value)).join(' ');
}
