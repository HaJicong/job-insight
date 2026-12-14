/**
 * Round 4 双主题原子同步引擎：全站默认 Obsidian 主题，支持 ?theme=r3 / ?theme=obsidian 显式覆写。
 * 切换顺序严格保证：先改 DOM data-theme 与 theme-color，再清空 CSS 变量缓存并更新响应式 themeMode。
 */
import { computed, shallowRef } from 'vue';
import { clearCssVarCache } from './cssVar';

export type ThemeMode = 'r3' | 'obsidian';

export const OBSIDIAN_PILOT_PATHS = ['/screen', '/app/cockpit'] as const;

export const themeMode = shallowRef<ThemeMode>('obsidian');
export const isObsidian = computed(() => themeMode.value === 'obsidian');

export function isPilotPath(pathname: string): boolean {
  return OBSIDIAN_PILOT_PATHS.some((p) => pathname === p || pathname.startsWith(`${p}/`));
}

export function resolveThemeMode(_pathname: string, queryTheme?: unknown): ThemeMode {
  const raw = Array.isArray(queryTheme) ? queryTheme[0] : queryTheme;
  if (typeof raw === 'string') {
    const normalized = raw.trim().toLowerCase();
    if (normalized === 'r3') return 'r3';
    if (normalized === 'obsidian') return 'obsidian';
  }
  return 'obsidian';
}

let themeColorMeta: HTMLMetaElement | null | undefined;

function getThemeColorMeta(): HTMLMetaElement | null {
  if (themeColorMeta === undefined) {
    themeColorMeta = document.querySelector<HTMLMetaElement>('meta[name="theme-color"]');
  }
  return themeColorMeta;
}

export function applyThemeMode(mode: ThemeMode): void {
  if (typeof document === 'undefined') {
    if (themeMode.value !== mode) {
      clearCssVarCache();
      themeMode.value = mode;
    }
    return;
  }

  const root = document.documentElement;
  const currentAttr: ThemeMode = root.dataset.theme === 'obsidian' ? 'obsidian' : 'r3';
  if (currentAttr === mode && themeMode.value === mode) {
    return;
  }

  if (mode === 'obsidian') {
    if (root.dataset.theme !== 'obsidian') root.dataset.theme = 'obsidian';
  } else if (root.dataset.theme !== undefined) {
    delete root.dataset.theme;
  }

  const meta = getThemeColorMeta();
  const themeColor = mode === 'obsidian' ? '#0A0B0E' : '#060A14';
  if (meta && meta.content !== themeColor) {
    meta.content = themeColor;
  }

  clearCssVarCache();
  themeMode.value = mode;
}

export function syncThemeForRoute(pathname: string, queryTheme?: unknown): ThemeMode {
  const mode = resolveThemeMode(pathname, queryTheme);
  applyThemeMode(mode);
  return mode;
}

export function initThemeFromLocation(): ThemeMode {
  if (typeof window === 'undefined') return themeMode.value;
  const queryTheme = new URLSearchParams(window.location.search).get('theme');
  return syncThemeForRoute(window.location.pathname, queryTheme);
}
