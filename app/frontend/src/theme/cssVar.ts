/**
 * 运行时读取 tokens.css 的 CSS 变量，让 Naive UI / ECharts / 技能色板与 CSS 共用同一份令牌。
 * tokens.css 在 main.ts 里最先导入，读取时一定已生效。
 */
import { shallowRef } from 'vue';

const cache = new Map<string, string>();
const colorCache = new Map<string, [number, number, number, number]>();

export interface Tokens {
  bg0: string;
  bg1: string;
  bg2: string;
  surface: string;
  surface1: string;
  surface2: string;
  surfaceStrong: string;
  surfaceHover: string;
  surfaceSunken: string;
  line: string;
  lineStrong: string;
  text1: string;
  text2: string;
  text3: string;
  textOnBrand: string;
  brand: string;
  brand2: string;
  gap: string;
  ok: string;
  risk: string;
  salary: string[];
  fontSans: string;
  fontNum: string;
  fontMono: string;
  radiusCard: string;
  radiusCtl: string;
  radiusSm: string;
  durChart: number;
}

let tokensCache: Tokens | null = null;
let tokensEpoch = -1;

/** 主题切换代际号：每次清空 CSS 变量缓存时递增，驱动依赖 cssVar/readTokens 的 computed 自动重算 */
export const themeEpoch = shallowRef(0);

export function clearCssVarCache(): void {
  cache.clear();
  tokensCache = null;
  tokensEpoch = -1;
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
  const hit = colorCache.get(c);
  if (hit) return hit;
  let tuple: [number, number, number, number];
  if (c.startsWith('#')) {
    const hex = c.length === 4 ? [...c.slice(1)].map((ch) => ch + ch).join('') : c.slice(1, 7);
    const n = parseInt(hex, 16);
    tuple = [(n >> 16) & 255, (n >> 8) & 255, n & 255, 1];
  } else {
    const parts = c.match(/[\d.]+/g)?.map(Number) ?? [0, 0, 0];
    tuple = [parts[0] ?? 0, parts[1] ?? 0, parts[2] ?? 0, parts[3] ?? 1];
  }
  if (colorCache.size > 512) colorCache.clear();
  colorCache.set(c, tuple);
  return tuple;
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

function readFrom(styles: CSSStyleDeclaration, name: string): string {
  const hit = cache.get(name);
  if (hit !== undefined) return hit;
  const value = styles.getPropertyValue(name).trim();
  if (!value && import.meta.env.DEV) console.warn(`[tokens] 未定义的 CSS 变量 ${name}`);
  cache.set(name, value);
  return value;
}

function readFromOr(styles: CSSStyleDeclaration, name: string, fallbackVar: string): string {
  const hit = cache.get(name);
  if (hit !== undefined) return hit || readFrom(styles, fallbackVar);
  const value = styles.getPropertyValue(name).trim();
  cache.set(name, value);
  return value || readFrom(styles, fallbackVar);
}

/** 常用令牌一次取齐（单次 getComputedStyle 快照并按 themeEpoch 缓存） */
export function readTokens(): Tokens {
  const epoch = themeEpoch.value;
  if (tokensCache && tokensEpoch === epoch) return tokensCache;
  const styles = getComputedStyle(document.documentElement);
  const tokens: Tokens = {
    bg0: readFrom(styles, '--bg-0'),
    bg1: readFrom(styles, '--bg-1'),
    bg2: readFrom(styles, '--bg-2'),
    surface: readFrom(styles, '--surface'),
    surface1: readFromOr(styles, '--surface-1', '--surface'),
    surface2: readFromOr(styles, '--surface-2', '--bg-2'),
    surfaceStrong: readFrom(styles, '--surface-strong'),
    surfaceHover: readFrom(styles, '--surface-hover'),
    surfaceSunken: readFrom(styles, '--surface-sunken'),
    line: readFrom(styles, '--line'),
    lineStrong: readFrom(styles, '--line-strong'),
    text1: readFrom(styles, '--text-1'),
    text2: readFrom(styles, '--text-2'),
    text3: readFrom(styles, '--text-3'),
    textOnBrand: readFrom(styles, '--text-on-brand'),
    brand: readFrom(styles, '--brand'),
    brand2: readFrom(styles, '--brand-2'),
    gap: readFrom(styles, '--gap'),
    ok: readFrom(styles, '--ok'),
    risk: readFrom(styles, '--risk'),
    salary: [
      readFrom(styles, '--salary-0'),
      readFrom(styles, '--salary-1'),
      readFrom(styles, '--salary-2'),
      readFrom(styles, '--salary-3'),
    ],
    fontSans: readFrom(styles, '--font-sans'),
    fontNum: readFrom(styles, '--font-num'),
    fontMono: readFrom(styles, '--font-mono'),
    radiusCard: readFrom(styles, '--radius-card'),
    radiusCtl: readFrom(styles, '--radius-ctl'),
    radiusSm: readFrom(styles, '--radius-sm'),
    durChart: parseFloat(readFrom(styles, '--dur-chart')) || 0,
  };
  tokensCache = tokens;
  tokensEpoch = epoch;
  return tokens;
}
