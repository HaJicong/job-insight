/**
 * 市场洞察中心与数据大屏共用的小工具：钻取接口（provide/inject）、加载状态、配色映射与口径常量。
 * 只放纯函数与常量；图表 option 由各 tab 组件自己组装。
 */
import { computed, inject, ref, shallowRef, type InjectionKey, type Ref, type ShallowRef, type WritableComputedRef } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import type { EChartsOption } from 'echarts';
import type { JobSearchQuery } from '@/api/types';
import { alpha, cssVar } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { colorOfL1, salaryColor, salaryStops } from '@/theme/skillColors';
import { formatSalary } from '@/utils/format';
import { escapeHtml } from '@/utils/escape';

/** ECharts 配置类型断言（扩展系列如 wordCloud、GL 不在官方类型里） */
export const asOption = (o: unknown) => o as EChartsOption;

// ============================== 钻取 ==============================

export type TabKey = 'category' | 'salary' | 'skill' | 'city' | 'industry' | 'emerging';

/** 岗位列表抽屉的筛选条件（只用 searchJobs 支持的字段） */
export type JobFilter = Pick<
  JobSearchQuery,
  'category' | 'city' | 'tier' | 'education' | 'skillId' | 'fresh' | 'keyword' | 'industry' | 'exp' | 'companySize'
>;

export interface DrillApi {
  /** 打开岗位列表抽屉 */
  openJobs: (filter: JobFilter, title: string) => void;
  /** 打开技能画像抽屉 */
  openSkill: (skillId: string) => void;
  /** 跳到另一个 tab（可附带 tab 内参数，如技能 scope） */
  goTab: (tab: TabKey, extra?: Record<string, string>) => void;
  /** 某维度不支持钻取时的统一提示 */
  notDrillable: (what: string) => void;
}

export const drillKey: InjectionKey<DrillApi> = Symbol('insightDrill');

export function useDrill(): DrillApi {
  const api = inject(drillKey, null);
  if (!api) throw new Error('useDrill 必须在市场洞察中心内使用');
  return api;
}

/**
 * URL 查询参数双向绑定（tab 内的分组维度、范围等写进地址栏，可直接分享）。
 * allowed 给出时，不在列表里的值回落到默认值。
 */
export function useQueryParam<T extends string>(name: string, fallback: T, allowed?: readonly T[]): WritableComputedRef<T> {
  const route = useRoute();
  const router = useRouter();
  return computed({
    get: () => {
      const v = route.query[name];
      const s = (Array.isArray(v) ? v[0] : v) as T | null | undefined;
      if (!s || (allowed && !allowed.includes(s))) return fallback;
      return s;
    },
    set: (v: T) => {
      void router.replace({ query: { ...route.query, [name]: v === fallback ? undefined : v } });
    },
  });
}

// ============================== 加载 ==============================

export interface Loader<T> {
  data: ShallowRef<T | null>;
  loading: Ref<boolean>;
  error: Ref<string>;
  load: () => Promise<void>;
}

/** 单请求加载器：并发调用时只保留最后一次结果（切换 scope 等场景防止旧响应覆盖新响应） */
export function useLoader<T>(fetcher: () => Promise<T>): Loader<T> {
  const data = shallowRef<T | null>(null);
  const loading = ref(false);
  const error = ref('');
  let seq = 0;
  async function load() {
    const my = ++seq;
    loading.value = true;
    error.value = '';
    try {
      const res = await fetcher();
      if (my === seq) data.value = res;
    } catch (e) {
      if (my === seq) error.value = e instanceof Error ? e.message : String(e);
    } finally {
      if (my === seq) loading.value = false;
    }
  }
  return { data, loading, error, load };
}

// ============================== 配色 ==============================

/** 岗位类别 → 颜色：借用语义最接近的技能大类色，保证全站「大模型」永远是粉、「后端」永远是天蓝 */
const categoryL1: Record<string, string> = {
  llm_aigc: 'llm',
  ai_algorithm: 'ai_ml',
  data_bigdata: 'bigdata',
  backend_dev: 'backend',
  frontend_dev: 'frontend',
  mobile_client_dev: 'desktop',
  test_ops_security: 'devops',
  hardware_chip_embedded: 'embedded',
  product_ops_design: 'product_design',
  sales_marketing_support: 'marketing_ops',
};
export const categoryColor = (code?: string | null) => colorOfL1(code ? categoryL1[code] : null);

/** 城市档颜色 */
export function tierColor(tier?: string | null): string {
  if (tier === '一线') return cssVar('--brand');
  if (tier === '新一线') return cssVar('--brand-2');
  return cssVar('--l1-testing');
}

/** 新兴技能组：名称、颜色、说明（bigdata_base 为对照基线） */
export const emergingGroups = ['ai_tool', 'llm_app', 'ai_core', 'bigdata_base'] as const;
export type EmergingGroupKey = (typeof emergingGroups)[number];
const groupMeta: Record<string, { name: string; l1: string; desc: string }> = {
  ai_tool: { name: 'AI 工具', l1: 'analysis', desc: '要求会用 AI 编程 / AIGC 工具' },
  llm_app: { name: '大模型应用', l1: 'llm', desc: 'RAG、Agent、LangChain、微调、向量库等' },
  ai_core: { name: 'AI 核心', l1: 'ai_ml', desc: '机器学习、深度学习、PyTorch 等' },
  bigdata_base: { name: '大数据对照组', l1: 'bigdata', desc: 'Hadoop / Hive / Spark，作对照基线' },
};
export const groupName = (g: string) => groupMeta[g]?.name ?? g;
export const groupDesc = (g: string) => groupMeta[g]?.desc ?? '';
export const groupColor = (g: string) => colorOfL1(groupMeta[g]?.l1);
export const isBaseline = (g: string) => g === 'bigdata_base';

/** 技能栈（Louvain 社区）配色：按社区序号循环取令牌色 */
const communityPalette = ['--brand', '--l1-llm', '--l1-ai_ml', '--l1-frontend', '--l1-devops', '--brand-2', '--l1-embedded', '--l1-robotics', '--l1-design_tool', '--l1-chip', '--l1-desktop', '--l1-product_design'];
export const communityColor = (i: number) => cssVar(communityPalette[((i % communityPalette.length) + communityPalette.length) % communityPalette.length]!);

/** 数值数组的 [最小, 最大]；空数组返回 [0, 1] */
export function extent(values: number[]): [number, number] {
  const v = values.filter((x) => Number.isFinite(x));
  return v.length ? [Math.min(...v), Math.max(...v)] : [0, 1];
}

/** 薪资色阶在 [min, max] 上的颜色 */
export function salaryColorIn(v: number | null | undefined, min: number, max: number): string {
  if (v == null || !Number.isFinite(v) || max <= min) return salaryColor(0.5);
  return salaryColor((v - min) / (max - min));
}

/** 薪资热力格内文字颜色：色阶亮段（青→黄→橙）用深字，深蓝段用浅字 */
export function labelOnSalary(t: number): string {
  return t > 0.3 ? cssVar('--text-on-brand') : cssVar('--text-1');
}

/** 薪资坐标轴刻度：0 显示为 0，其余用紧凑写法 */
export const axisSalary = (v: number) => (v === 0 ? '0' : formatSalary(v));

/** 薪资 visualMap（连续，色阶取令牌） */
export function salaryVisualMap(min: number, max: number, extra: Record<string, unknown> = {}) {
  return {
    type: 'continuous',
    min,
    max,
    calculable: false,
    inRange: { color: salaryStops() },
    text: ['高', '低'],
    formatter: (v: number) => formatSalary(v),
    textStyle: { color: cssVar('--text-3'), fontSize: 11 },
    ...extra,
  };
}

/** 斜纹贴花（小样本格） */
export function hatchDecal() {
  return { symbol: 'rect', dashArrayX: [1, 0], dashArrayY: [2, 5], rotation: Math.PI / 4, color: alpha(cssVar('--text-3'), 0.45) };
}

/** 确定性抖动：同一个索引永远得到同一个偏移，刷新时散点不乱跳 */
export function jitter(i: number): number {
  const x = Math.sin(i * 12.9898 + 78.233) * 43758.5453;
  return x - Math.floor(x);
}

/** tooltip 一行：色点 + 名称 + 值 + 可选弱化副值（全部自动转义 HTML 特殊字符，防止爬虫脏标签破版或 XSS） */
export function tipRow(color: string, name: string, value: string, subValue?: string): string {
  const sub = subValue ? ` <span style="opacity:.65;font-weight:400">${escapeHtml(subValue)}</span>` : '';
  if (isObsidian.value) {
    return `<div style="display:flex;align-items:center;gap:12px;justify-content:space-between;min-width:180px;line-height:1.55"><span style="display:inline-flex;align-items:center;gap:6px;color:var(--text-2)"><i style="width:6px;height:6px;border-radius:50%;background:${escapeHtml(color)};display:inline-block;flex-shrink:0"></i>${escapeHtml(name)}</span><b style="margin-left:auto;text-align:right;font-family:var(--font-num);font-variant-numeric:tabular-nums;font-weight:600;color:var(--text-1)">${escapeHtml(value)}${sub}</b></div>`;
  }
  return `<div style="display:flex;align-items:center;gap:8px;justify-content:space-between;min-width:180px"><span style="display:inline-flex;align-items:center;gap:6px"><i style="width:8px;height:8px;border-radius:50%;background:${escapeHtml(color)};display:inline-block"></i>${escapeHtml(name)}</span><b style="font-weight:600">${escapeHtml(value)}${sub}</b></div>`;
}

/** tooltip 标题（自动转义 HTML） */
export const tipTitle = (t: string) =>
  isObsidian.value
    ? `<div style="border-bottom:1px solid rgba(255, 255, 255, 0.08);padding-bottom:5px;margin-bottom:6px;font-weight:600;color:var(--text-1)">${escapeHtml(t)}</div>`
    : `<div style="font-weight:600;margin-bottom:6px">${escapeHtml(t)}</div>`;

/** 省份简称 → 地图要素名（GeoJSON 用全称） */
const provinceFull = [
  '北京市', '天津市', '河北省', '山西省', '内蒙古自治区', '辽宁省', '吉林省', '黑龙江省', '上海市', '江苏省', '浙江省', '安徽省',
  '福建省', '江西省', '山东省', '河南省', '湖北省', '湖南省', '广东省', '广西壮族自治区', '海南省', '重庆市', '四川省', '贵州省',
  '云南省', '西藏自治区', '陕西省', '甘肃省', '青海省', '宁夏回族自治区', '新疆维吾尔自治区', '台湾省', '香港特别行政区', '澳门特别行政区',
];
export function provinceGeoName(short?: string | null): string | null {
  if (!short) return null;
  return provinceFull.find((n) => n.startsWith(short)) ?? null;
}

/**
 * 共现星图坐标：以后端 networkx 预计算的 x/y 为准（固定布局，不每次重算），显示时做两步只改「远近」不改「方向」的变换：
 * 1) 漂得很远的孤立小连通块（超过 92 分位半径的部分）强压缩到外圈；2) 径向对数压缩，把拥挤的核心区铺开。
 * y 取反：networkx 的 y 向上，ECharts 的 y 向下。
 */
export function graphLayout(nodes: { skillId: string; x?: number; y?: number }[]): Map<string, [number, number]> {
  const pick = (arr: number[], q: number) => [...arr].sort((a, b) => a - b)[Math.floor((arr.length - 1) * q)] ?? 0;
  const cx = pick(nodes.map((n) => n.x ?? 0), 0.5);
  const cy = pick(nodes.map((n) => n.y ?? 0), 0.5);
  const dists = nodes.map((n) => Math.hypot((n.x ?? 0) - cx, (n.y ?? 0) - cy));
  const scale = pick(dists, 0.5) || 1;
  const outer = pick(dists, 0.92) || scale;
  return new Map(
    nodes.map((n) => {
      const dx = (n.x ?? 0) - cx;
      const dy = (n.y ?? 0) - cy;
      const r0 = Math.hypot(dx, dy);
      if (!r0) return [n.skillId, [0, 0]];
      const r = r0 <= outer ? r0 : outer + (r0 - outer) * 0.1;
      const k = (scale * Math.log1p(r / scale)) / r0;
      return [n.skillId, [dx * k, -dy * k]];
    }),
  );
}
