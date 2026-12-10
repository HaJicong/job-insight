/**
 * 「我 vs 市场」双层雷达的 ECharts 配置（技能体检大图与驾驶舱迷你图共用）。
 * 我 = 品牌青实心填充；市场 = 靛色描边、不填充。数值为契约 Diagnosis.radar（按技能大类聚合，0–1）。
 */
import type { EChartsOption } from 'echarts';
import type { Diagnosis } from '@/api/types';
import { alpha, cssVar } from '@/theme/cssVar';

/** 长类名折成两行（优先在「与」处断开），避免窄屏下左右两侧的轴名被裁切 */
function wrapName(n?: string): string {
  if (!n || n.length <= 4) return n ?? '';
  const at = n.indexOf('与');
  const cut = at > 0 ? at : Math.ceil(n.length / 2);
  return `${n.slice(0, cut)}\n${n.slice(cut)}`;
}

export function meVsMarketRadar(radar: Diagnosis['radar'], opts: { mini?: boolean } = {}): EChartsOption {
  const brand = cssVar('--brand');
  const brand2 = cssVar('--brand-2');
  const text2 = cssVar('--text-2');
  const names = radar.map((r) => r.l1Cn);
  const pct = (v: number) => `${Math.round(v * 100)}%`;
  return {
    legend: opts.mini ? { show: false } : { data: ['我', '目标市场'], bottom: 0 },
    tooltip: {
      trigger: 'item',
      formatter: (p: unknown) => {
        const { name, value, color } = p as { name: string; value: number[]; color: string };
        const rows = names.map((n, i) => `<div style="display:flex;justify-content:space-between;gap:16px"><span>${n}</span><b>${pct(value[i] ?? 0)}</b></div>`);
        return `<div style="color:${color};font-weight:600;margin-bottom:4px">${name}</div>${rows.join('')}`;
      },
    },
    radar: {
      indicator: radar.map((r) => ({ name: r.l1Cn, max: 1 })),
      radius: '60%',
      center: ['50%', opts.mini ? '52%' : '48%'],
      splitNumber: 5,
      axisName: { color: text2, fontSize: opts.mini ? 11 : 12, formatter: wrapName },
    },
    series: [
      {
        type: 'radar',
        symbolSize: opts.mini ? 3 : 5,
        data: [
          {
            name: '目标市场',
            value: radar.map((r) => r.market),
            lineStyle: { color: brand2, width: 2 },
            itemStyle: { color: brand2 },
            areaStyle: { opacity: 0 },
          },
          {
            name: '我',
            value: radar.map((r) => r.me),
            lineStyle: { color: brand, width: 2 },
            itemStyle: { color: brand },
            areaStyle: { color: alpha(brand, 0.38), shadowBlur: 18, shadowColor: alpha(brand, 0.5) },
          },
        ],
      },
    ],
  };
}
