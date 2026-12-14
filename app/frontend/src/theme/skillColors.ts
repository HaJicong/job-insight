/**
 * 技能大类色板（契约 §3，23 类）与薪资色阶。
 * 颜色值只在 tokens.css 的 --l1-* / --salary-* 里定义，这里按编码读取；中文名取自 dims/skill_l1.csv，
 * 运行时以 /api/market/dims 返回的 skillL1[].cn 为准（见 stores/dims.ts）。
 */
import { cssVar, mix, themeEpoch } from './cssVar';

export const skillL1List = [
  { code: 'lang', cn: '编程语言' },
  { code: 'backend', cn: '后端框架与中间件' },
  { code: 'frontend', cn: '前端与移动端' },
  { code: 'database', cn: '数据库' },
  { code: 'bigdata', cn: '大数据与数仓' },
  { code: 'analysis', cn: '数据分析与可视化' },
  { code: 'crawler', cn: '数据采集与爬虫' },
  { code: 'ai_ml', cn: '人工智能与机器学习' },
  { code: 'llm', cn: '大模型应用' },
  { code: 'devops', cn: '云原生与运维' },
  { code: 'security', cn: '信息安全' },
  { code: 'testing', cn: '软件测试' },
  { code: 'network', cn: '网络与通信' },
  { code: 'embedded', cn: '嵌入式与工控' },
  { code: 'chip', cn: '芯片与电路设计' },
  { code: 'robotics', cn: '机器人与无人机' },
  { code: 'design_tool', cn: '设计与仿真工具' },
  { code: 'desktop', cn: '桌面与图形引擎' },
  { code: 'enterprise', cn: '企业软件与行业系统' },
  { code: 'office', cn: '办公与协作工具' },
  { code: 'product_design', cn: '产品与设计' },
  { code: 'marketing_ops', cn: '市场与运营' },
  { code: 'domain', cn: '行业与业务知识' },
] as const;

export type SkillL1Code = (typeof skillL1List)[number]['code'];

const knownCodes = new Set<string>(skillL1List.map((x) => x.code));

/** 技能大类编码 → 颜色；未知或空编码返回「其他」灰 */
export function colorOfL1(code?: string | null): string {
  if (code && knownCodes.has(code)) return cssVar(`--l1-${code}`);
  return cssVar('--l1-other');
}

/** 技能大类编码 → 中文名（静态兜底；页面优先用 dims store 的 l1Name） */
export function nameOfL1(code?: string | null): string {
  return skillL1List.find((x) => x.code === code)?.cn ?? '其他';
}

/** 全部 23 色（含「其他」），供图例或 visualMap 使用 */
export function skillL1Palette(): { code: string; cn: string; color: string }[] {
  return [...skillL1List.map((x) => ({ ...x, color: colorOfL1(x.code) })), { code: 'other', cn: '其他', color: colorOfL1() }];
}

let stopsEpoch = -1;
let stopsCache: string[] | null = null;

/** 薪资色阶四个锚点：#1B3B8C → #2DD4E6 → #FFE066 → #FF7A45（按 themeEpoch 缓存） */
export function salaryStops(): string[] {
  const epoch = themeEpoch.value;
  if (!stopsCache || stopsEpoch !== epoch) {
    stopsCache = [cssVar('--salary-0'), cssVar('--salary-1'), cssVar('--salary-2'), cssVar('--salary-3')];
    stopsEpoch = epoch;
  }
  return stopsCache;
}

/** 把 0–1 映射到薪资色阶上的颜色（分段线性插值） */
export function salaryColor(t: number): string {
  const stops = salaryStops();
  const x = Math.min(Math.max(t, 0), 1) * (stops.length - 1);
  const i = Math.min(Math.floor(x), stops.length - 2);
  return mix(stops[i], stops[i + 1], x - i);
}
