/** 通用格式化：契约约定比率 0–1、薪资元/月，转换都在这里做。空值统一显示 —。 */
export const placeholder = '—';

const isNum = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);

/** 千分位整数/小数：12345 → 12,345 */
export function formatNumber(v: number | null | undefined, decimals = 0): string {
  if (!isNum(v)) return placeholder;
  return v.toLocaleString('zh-CN', { minimumFractionDigits: decimals, maximumFractionDigits: decimals });
}

/** 比率转百分比：0.1234 → 12.3% */
export function formatPercent(v: number | null | undefined, decimals = 1): string {
  if (!isNum(v)) return placeholder;
  return `${(v * 100).toFixed(decimals)}%`;
}

/** 带符号百分比（溢价、增量）：0.18 → +18% */
export function formatSignedPercent(v: number | null | undefined, decimals = 0): string {
  if (!isNum(v)) return placeholder;
  const s = (v * 100).toFixed(decimals);
  return v > 0 ? `+${s}%` : `${s}%`;
}

/** 薪资（元/月）：12500 → 1.25万；compact=false 时输出 12,500 元/月 */
export function formatSalary(v: number | null | undefined, compact = true): string {
  if (!isNum(v)) return placeholder;
  if (!compact) return `${formatNumber(Math.round(v))} 元/月`;
  return v >= 10_000 ? `${(v / 10_000).toFixed(v >= 100_000 ? 0 : 2).replace(/\.?0+$/, '')}万` : `${(v / 1000).toFixed(1).replace(/\.0$/, '')}k`;
}

/** 大数紧凑写法：123456 → 12.3万 */
export function formatCompact(v: number | null | undefined): string {
  if (!isNum(v)) return placeholder;
  if (Math.abs(v) >= 1e8) return `${(v / 1e8).toFixed(1).replace(/\.0$/, '')}亿`;
  if (Math.abs(v) >= 1e4) return `${(v / 1e4).toFixed(1).replace(/\.0$/, '')}万`;
  return formatNumber(v);
}

/** ISO 时间 → 2026-12-10 14:32 */
export function formatDateTime(v: string | null | undefined): string {
  if (!v) return placeholder;
  const d = new Date(v);
  if (Number.isNaN(d.getTime())) return v;
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}
