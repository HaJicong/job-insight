/**
 * 「我 vs 市场」双层全息雷达的 ECharts 配置（技能体检大图与驾驶舱迷你图共用）。
 * 我 = 品牌青径向发光填充 + 高亮顶点；目标市场 = 靛色虚线描边 + 轻靛底。数值为契约 Diagnosis.radar（按技能大类聚合，0–1）。
 */
import type { EChartsOption } from 'echarts';
import type { Diagnosis } from '@/api/types';
import { alpha, cssVar } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { escapeHtml } from '@/utils/escape';

/** 长类名折成两行（优先在「与」处断开），避免窄屏下左右两侧的轴名被裁切 */
function wrapName(n?: string): string {
  if (!n || n.length <= 4) return n ?? '';
  const at = n.indexOf('与');
  const cut = at > 0 ? at : Math.ceil(n.length / 2);
  return `${n.slice(0, cut)}\n${n.slice(cut)}`;
}

export function meVsMarketRadar(radar: Diagnosis['radar'], opts: { mini?: boolean } = {}): EChartsOption {
  const obsidian = isObsidian.value;
  const brand = cssVar('--brand');
  const brand2 = cssVar('--brand-2');
  const text1 = cssVar('--text-1') || '#eef4fc';
  const text2 = cssVar('--text-2');
  const names = radar.map((r) => r.l1Cn);
  const pct = (v: number) => `${Math.round(v * 100)}%`;
  return {
    legend: opts.mini ? { show: false } : { data: ['我', '目标市场'], bottom: 0 },
    tooltip: {
      trigger: 'item',
      formatter: (p: unknown) => {
        const { name, value, color } = p as { name: string; value: number[]; color: string };
        const safeColor = escapeHtml(color);
        const safeTitle = escapeHtml(name);
        const rows = names.map(
          (n, i) =>
            `<div style="display:flex;justify-content:space-between;gap:16px"><span>${escapeHtml(n)}</span><b>${pct(value[i] ?? 0)}</b></div>`,
        );
        return `<div style="color:${safeColor};font-weight:600;margin-bottom:4px">${safeTitle}</div>${rows.join('')}`;
      },
    },
    radar: {
      indicator: radar.map((r) => ({ name: r.l1Cn, max: 1 })),
      radius: '60%',
      center: ['50%', opts.mini ? '52%' : '48%'],
      splitNumber: 5,
      axisName: { color: text2, fontSize: opts.mini ? 11 : 12, formatter: wrapName },
      axisLine: {
        lineStyle: { color: obsidian ? 'rgba(255, 255, 255, 0.08)' : 'rgba(124, 140, 255, 0.22)' },
      },
      splitLine: {
        lineStyle: { color: obsidian ? 'rgba(255, 255, 255, 0.08)' : 'rgba(124, 140, 255, 0.24)', width: 1 },
      },
      splitArea: {
        show: true,
        areaStyle: {
          color: obsidian
            ? ['rgba(255, 255, 255, 0.015)', 'rgba(255, 255, 255, 0.035)']
            : ['rgba(45, 212, 230, 0.03)', 'rgba(12, 20, 38, 0.38)'],
        },
      },
    },
    series: [
      {
        type: 'radar',
        data: [
          {
            name: '目标市场',
            value: radar.map((r) => r.market),
            symbol: 'diamond',
            symbolSize: opts.mini ? 3 : 5,
            lineStyle: obsidian
              ? { color: brand2, width: 1.8, type: 'dashed', shadowBlur: 0 }
              : { color: brand2, width: 2, type: 'dashed' },
            itemStyle: obsidian ? { color: brand2, shadowBlur: 0 } : { color: brand2 },
            areaStyle: { color: alpha(brand2, obsidian ? 0.08 : 0.14) },
          },
          {
            name: '我',
            value: radar.map((r) => r.me),
            symbol: 'circle',
            symbolSize: opts.mini ? 4 : 6,
            lineStyle: obsidian
              ? { color: brand, width: 2, shadowBlur: 0, shadowColor: 'transparent' }
              : { color: brand, width: 2.2, shadowBlur: 10, shadowColor: alpha(brand, 0.55) },
            itemStyle: obsidian
              ? {
                  color: brand,
                  borderColor: text1,
                  borderWidth: opts.mini ? 1 : 1.5,
                  shadowBlur: 0,
                  shadowColor: 'transparent',
                }
              : {
                  color: brand,
                  borderColor: text1,
                  borderWidth: opts.mini ? 1 : 1.5,
                  shadowBlur: 12,
                  shadowColor: alpha(brand, 0.85),
                },
            areaStyle: obsidian
              ? {
                  color: alpha(brand, 0.16),
                  shadowBlur: 0,
                  shadowColor: 'transparent',
                }
              : {
                  color: {
                    type: 'radial',
                    x: 0.5,
                    y: 0.5,
                    r: 0.65,
                    colorStops: [
                      { offset: 0, color: alpha(brand, 0.16) },
                      { offset: 1, color: alpha(brand, 0.46) },
                    ],
                  },
                  shadowBlur: 20,
                  shadowColor: alpha(brand, 0.52),
                },
          },
        ],
      },
    ],
  };
}
