/**
 * 运行时读取 tokens.css 的 CSS 变量，让 Naive UI / ECharts / 技能色板与 CSS 共用同一份令牌。
 * tokens.css 在 main.ts 里最先导入，读取时一定已生效。
 */
import { shallowRef } from 'vue';

const cache = new Map<string, string>();

/** 主题切换代际号：每次清空 CSS 变量缓存时递增，驱动依赖 cssVar/readTokens 的 computed 自动重算 */
export const themeEpoch = shallowRef(0);

export function clearCssVarCache(): void {
  cache.clear();
  themeEpoch.value += 1;
}

export function cssVar(name: string): string {
  void themeEpoch.value;
  const hit = cache.get(name);
  if (hit !== undefined) return hit;
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  if (!value && import.meta.env.DEV) console.warn(`[tokens] 未定义的 CSS 变量 ${name}`);
  cache.set(name, value);
  return value;
}

/** 读取可选 CSS 变量，未定义时静默回退到 fallbackVar（不触发 DEV 警告） */
export function cssVarOr(name: string, fallbackVar: string): string {
  void themeEpoch.value;
  const hit = cache.get(name);
  if (hit !== undefined) return hit || cssVar(fallbackVar);
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  cache.set(name, value);
  return value || cssVar(fallbackVar);
}

export function cssPx(name: string): number {
  return parseFloat(cssVar(name)) || 0;
}

/** 解析 #RGB / #RRGGBB / rgb() / rgba() 为 [r, g, b, a] */
export function parseColor(color: string): [number, number, number, number] {
  const c = color.trim();
  if (c.startsWith('#')) {
    const hex = c.length === 4 ? [...c.slice(1)].map((ch) => ch + ch).join('') : c.slice(1, 7);
    const n = parseInt(hex, 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255, 1];
  }
  const parts = c.match(/[\d.]+/g)?.map(Number) ?? [0, 0, 0];
  return [parts[0] ?? 0, parts[1] ?? 0, parts[2] ?? 0, parts[3] ?? 1];
}

/** 给颜色设置透明度，输出 rgba() */
export function alpha(color: string, a: number): string {
  const [r, g, b] = parseColor(color);
  return `rgba(${r}, ${g}, ${b}, ${a})`;
}

/** 两色线性混合，t=0 为 a，t=1 为 b，输出 #RRGGBB */
export function mix(a: string, b: string, t: number): string {
  const ca = parseColor(a);
  const cb = parseColor(b);
  const ch = (i: number) => Math.round(ca[i] + (cb[i] - ca[i]) * t).toString(16).padStart(2, '0');
  return `#${ch(0)}${ch(1)}${ch(2)}`;
}

/** 常用令牌一次取齐（只在需要时调用，结果随 cssVar 缓存） */
export function readTokens() {
  return {
    bg0: cssVar('--bg-0'),
    bg1: cssVar('--bg-1'),
    bg2: cssVar('--bg-2'),
    surface: cssVar('--surface'),
    surface1: cssVarOr('--surface-1', '--surface'),
    surface2: cssVarOr('--surface-2', '--bg-2'),
    surfaceStrong: cssVar('--surface-strong'),
    surfaceHover: cssVar('--surface-hover'),
    surfaceSunken: cssVar('--surface-sunken'),
    line: cssVar('--line'),
    lineStrong: cssVar('--line-strong'),
    text1: cssVar('--text-1'),
    text2: cssVar('--text-2'),
    text3: cssVar('--text-3'),
    textOnBrand: cssVar('--text-on-brand'),
    brand: cssVar('--brand'),
    brand2: cssVar('--brand-2'),
    gap: cssVar('--gap'),
    ok: cssVar('--ok'),
    risk: cssVar('--risk'),
    salary: [cssVar('--salary-0'), cssVar('--salary-1'), cssVar('--salary-2'), cssVar('--salary-3')],
    fontSans: cssVar('--font-sans'),
    fontNum: cssVar('--font-num'),
    fontMono: cssVar('--font-mono'),
    radiusCard: cssVar('--radius-card'),
    radiusCtl: cssVar('--radius-ctl'),
    radiusSm: cssVar('--radius-sm'),
    durChart: cssPx('--dur-chart'),
  };
}

export type Tokens = ReturnType<typeof readTokens>;
