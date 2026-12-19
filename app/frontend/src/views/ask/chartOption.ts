/**
 * 按后端的图表建议（AskResult.chart）把查询结果转成 ECharts 配置。
 * 后端选图规则（AgentService.chart）：1 行 1 数值 → number；类别 + 数值 → bar（≤ 8 行且是占比 → pie）；
 * 月份列 → line；两类别 + 数值 → heatmap（第二个类别列放在 chart.series）；否则 table。
 */
import type { EChartsOption } from 'echarts';
import type { AgentChart } from '@/api/types';
import { brandGradient, gradientOf } from '@/theme/echarts';
import { alpha, readTokens } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { salaryStops } from '@/theme/skillColors';
import { formatCompact, formatNumber, formatPercent } from '@/utils/format';
import { escapeHtml } from '@/utils/escape';

export const isNum = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);

/** 列名像比率（率 / 比例 / 占比）且值在 0–1 时按百分比显示 */
export function isRatioColumn(col: string, rows: unknown[][], idx: number): boolean {
  if (!/率|比例|占比|ratio|pen|share/i.test(col)) return false;
  return rows.every((r) => r[idx] == null || (isNum(r[idx]) && (r[idx] as number) >= 0 && (r[idx] as number) <= 1));
}

export function formatCell(v: unknown, ratio = false): string {
  if (v == null) return '—';
  if (isNum(v)) return ratio ? formatPercent(v, 1) : formatNumber(v, Number.isInteger(v) ? 0 : 2);
  return String(v);
}

/** 单行且全是数值 → 适合用大数字展示（number 类型，或单行多指标的 table） */
export function isKpiRow(columns: string[], rows: unknown[][]): boolean {
  return rows.length === 1 && columns.length > 0 && columns.length <= 4 && rows[0].every((v) => v == null || isNum(v));
}

interface Ctx {
  columns: string[];
  rows: unknown[][];
  chart: AgentChart;
}

const colIndex = (columns: string[], name?: string) => (name ? columns.indexOf(name) : -1);

function numericCols(columns: string[], rows: unknown[][]): number[] {
  return columns.map((_, i) => i).filter((i) => rows.some((r) => r[i] != null) && rows.every((r) => r[i] == null || isNum(r[i])));
}

/** y 列：优先用 chart.y，缺失时取全部数值列 */
function yCols({ columns, rows, chart }: Ctx): number[] {
  const fromChart = (chart.y ?? []).map((n) => columns.indexOf(n)).filter((i) => i >= 0);
  return fromChart.length ? fromChart : numericCols(columns, rows);
}

function xCol({ columns, rows, chart }: Ctx): number {
  const i = colIndex(columns, chart.x);
  if (i >= 0) return i;
  const nums = new Set(numericCols(columns, rows));
  return columns.findIndex((_, j) => !nums.has(j));
}

const axisFmt = (ratio: boolean) => (v: number) => (ratio ? formatPercent(v, 0) : formatCompact(v));

function barOption(ctx: Ctx): EChartsOption {
  const t = readTokens();
  const xi = xCol(ctx);
  const ys = yCols(ctx);
  const cats = ctx.rows.map((r) => String(r[xi] ?? '—'));
  const ratio = ys.map((i) => isRatioColumn(ctx.columns[i], ctx.rows, i));
  const maxOf = (i: number) => Math.max(...ctx.rows.map((r) => (isNum(r[i]) ? (r[i] as number) : 0)), 0);
  // 两个量纲差异大的指标（如岗位数与平均月薪）：第二个改为折线并用右轴
  const dual = ys.length === 2 && (maxOf(ys[1]) / Math.max(maxOf(ys[0]), 1e-9) > 4 || maxOf(ys[0]) / Math.max(maxOf(ys[1]), 1e-9) > 4 || ratio[0] !== ratio[1]);
  const horizontal = !dual && (cats.length > 10 || Math.max(...cats.map((c) => c.length)) > 8);
  const palette = [t.brand, t.brand2, t.ok, t.gap];

  const catAxis = {
    type: 'category' as const,
    data: horizontal ? [...cats].reverse() : cats,
    axisLabel: { color: t.text2, interval: 0, ...(horizontal ? {} : { rotate: cats.length > 6 ? 30 : 0, hideOverlap: true }) },
  };
  const valAxis = (k: number) => ({
    type: 'value' as const,
    name: ctx.columns[ys[k]],
    axisLabel: { formatter: axisFmt(ratio[k]) },
    splitLine: k === 0 ? undefined : { show: false },
  });

  const series = ys.map((ci, k) => {
    const data = ctx.rows.map((r) => (isNum(r[ci]) ? (r[ci] as number) : null));
    const isLine = dual && k === 1;
    return {
      name: ctx.columns[ci],
      type: isLine ? ('line' as const) : ('bar' as const),
      yAxisIndex: dual ? k : 0,
      data: horizontal ? [...data].reverse() : data,
      ...(isLine
        ? { showSymbol: true, symbolSize: 7, lineStyle: { width: 2, color: t.gap }, itemStyle: { color: t.gap }, smooth: true }
        : {
            barMaxWidth: ys.length > 1 ? 18 : 26,
            itemStyle: {
              borderRadius: horizontal ? [0, 4, 4, 0] : [4, 4, 0, 0],
              color: ys.length === 1 ? brandGradient(horizontal) : gradientOf(palette[k % palette.length], { horizontal }),
            },
            label: {
              show: ys.length === 1 && cats.length <= 12,
              position: horizontal ? ('right' as const) : ('top' as const),
              color: t.text2,
              fontSize: 11,
              formatter: (p: { value: unknown }) => (isNum(p.value) ? (ratio[k] ? formatPercent(p.value, 1) : formatCompact(p.value)) : ''),
            },
          }),
    };
  });

  return {
    legend: ys.length > 1 ? { top: 0, left: 'center' } : undefined,
    grid: { left: 8, right: horizontal ? 48 : dual ? 8 : 16, top: ys.length > 1 ? 52 : horizontal ? 12 : 40, bottom: 4, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      valueFormatter: (v) => (isNum(v) ? formatNumber(v, Number.isInteger(v) ? 0 : 4) : '—'),
    },
    xAxis: horizontal ? valAxis(0) : catAxis,
    yAxis: horizontal ? catAxis : dual ? [valAxis(0), valAxis(1)] : valAxis(0),
    series,
  } as EChartsOption;
}

function lineOption(ctx: Ctx): EChartsOption {
  const t = readTokens();
  const obsidian = isObsidian.value;
  const xi = xCol(ctx);
  const ys = yCols(ctx);
  const palette = [t.brand, t.brand2, t.ok, t.gap];
  return {
    legend: ys.length > 1 ? { top: 0, left: 'center' } : undefined,
    grid: { left: 8, right: 16, top: ys.length > 1 ? 52 : 40, bottom: 4, containLabel: true },
    tooltip: { trigger: 'axis' },
    xAxis: { type: 'category', boundaryGap: false, data: ctx.rows.map((r) => String(r[xi] ?? '—')) },
    yAxis: { type: 'value', name: ys.length === 1 ? ctx.columns[ys[0]] : undefined, axisLabel: { formatter: axisFmt(isRatioColumn(ctx.columns[ys[0]], ctx.rows, ys[0])) } },
    series: ys.map((ci, k) => {
      const c = palette[k % palette.length];
      return {
        name: ctx.columns[ci],
        type: 'line' as const,
        smooth: true,
        showSymbol: true,
        symbolSize: 6,
        data: ctx.rows.map((r) => (isNum(r[ci]) ? (r[ci] as number) : null)),
        lineStyle: { width: 2.5, color: c, shadowBlur: obsidian ? 0 : 12, shadowColor: alpha(c, 0.5) },
        itemStyle: { color: c },
        areaStyle: { color: gradientOf(c, { from: 0.32, to: 0 }) },
      };
    }),
  };
}

function pieOption(ctx: Ctx): EChartsOption {
  const t = readTokens();
  const xi = xCol(ctx);
  const yi = yCols(ctx)[0];
  const ratio = isRatioColumn(ctx.columns[yi], ctx.rows, yi);
  return {
    legend: { orient: 'vertical', right: 0, top: 'middle', textStyle: { color: t.text2 } },
    tooltip: { trigger: 'item', valueFormatter: (v) => formatCell(v, ratio) },
    series: [
      {
        name: ctx.columns[yi],
        type: 'pie',
        radius: ['46%', '74%'],
        center: ['38%', '52%'],
        avoidLabelOverlap: true,
        padAngle: 2,
        itemStyle: { borderRadius: 6 },
        label: { color: t.text2, formatter: '{b}\n{d}%' },
        data: ctx.rows.map((r) => ({ name: String(r[xi] ?? '—'), value: isNum(r[yi]) ? (r[yi] as number) : 0 })),
      },
    ],
  };
}

function heatmapOption(ctx: Ctx): EChartsOption {
  const t = readTokens();
  const xi = xCol(ctx);
  const yi = yCols(ctx)[0];
  const extra = (ctx.chart as AgentChart & { series?: string }).series;
  const nums = new Set(numericCols(ctx.columns, ctx.rows));
  let si = colIndex(ctx.columns, extra);
  if (si < 0) si = ctx.columns.findIndex((_, j) => j !== xi && !nums.has(j));
  const xs = [...new Set(ctx.rows.map((r) => String(r[xi] ?? '—')))];
  const ss = [...new Set(ctx.rows.map((r) => String(r[si] ?? '—')))];
  const data = ctx.rows.map((r) => [xs.indexOf(String(r[xi] ?? '—')), ss.indexOf(String(r[si] ?? '—')), isNum(r[yi]) ? (r[yi] as number) : null]);
  const vals = data.map((d) => d[2]).filter(isNum);
  const ratio = isRatioColumn(ctx.columns[yi], ctx.rows, yi);
  return {
    tooltip: {
      formatter: (p: unknown) => {
        const v = (p as { value: [number, number, number | null] }).value;
        return `${escapeHtml(ss[v[1]])} · ${escapeHtml(xs[v[0]])}<br/><b>${escapeHtml(formatCell(v[2], ratio))}</b>`;
      },
    },
    grid: { left: 8, right: 8, top: 12, bottom: 48, containLabel: true },
    xAxis: { type: 'category', data: xs, splitArea: { show: false }, axisLabel: { color: t.text2, interval: 0, rotate: xs.length > 6 ? 30 : 0 } },
    yAxis: { type: 'category', data: ss, axisLabel: { color: t.text2 } },
    visualMap: {
      min: vals.length ? Math.min(...vals) : 0,
      max: vals.length ? Math.max(...vals) : 1,
      calculable: true,
      orient: 'horizontal',
      left: 'center',
      bottom: 0,
      itemHeight: 160,
      itemWidth: 10,
      inRange: { color: salaryStops() },
      formatter: (v: unknown) => (isNum(v) ? (ratio ? formatPercent(v, 0) : formatCompact(v)) : ''),
    },
    series: [
      {
        name: ctx.columns[yi],
        type: 'heatmap',
        data,
        label: { show: xs.length * ss.length <= 48, color: t.bg0, fontSize: 11, formatter: (p: unknown) => formatCompact((p as { value: number[] }).value[2]) },
        itemStyle: { borderRadius: 3 },
      },
    ],
  } as EChartsOption;
}

export function buildChartOption(columns: string[], rows: unknown[][], chart: AgentChart): EChartsOption | null {
  const ctx = { columns, rows, chart };
  if (!rows.length || !columns.length) return null;
  switch (chart.type) {
    case 'bar':
      return barOption(ctx);
    case 'line':
      return lineOption(ctx);
    case 'pie':
      return pieOption(ctx);
    case 'heatmap':
      return heatmapOption(ctx);
    default:
      return null;
  }
}

export const chartTypeLabel: Record<AgentChart['type'], string> = {
  bar: '柱状图',
  line: '折线图',
  pie: '环形图',
  heatmap: '热力图',
  table: '表格',
  number: '指标',
};
