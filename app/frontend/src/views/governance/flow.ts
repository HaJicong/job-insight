/**
 * Azkaban 主 Flow（azkaban/jobinsight_main.flow）的节点与依赖，写成前端常量供调度 DAG 与甘特图使用。
 * col / row 是 DAG 画布上的手工布局：按数仓分层分列，避免连线穿过节点。改 .flow 时同步这里。
 */
import type { PipelineRun } from '@/api/types';

export interface FlowNode {
  name: string;
  titleCn: string;
  deps: string[];
  col: number;
  row: number;
}

export const flowColumns = ['ODS · DIM', 'DWD 标准化', '大模型抽取', 'DWD 宽表', 'DWS 汇总', 'ADS 集市', '质量 · 回流'];

export const flowLaneTones = [
  'var(--brand)',
  'var(--l1-backend)',
  'var(--l1-llm)',
  'var(--brand-2)',
  'var(--l1-ai_ml)',
  'var(--ok)',
  'var(--gap)',
];

export const mainFlow: FlowNode[] = [
  { name: 'check_env', titleCn: '集群环境自检', deps: [], col: 0, row: 1 },
  { name: 'ingest_ods', titleCn: 'DataX 源表入仓', deps: ['check_env'], col: 0, row: 2 },
  { name: 'dim_load', titleCn: '23类种子维表装载', deps: ['ingest_ods'], col: 0, row: 3 },
  { name: 'dwd_job_base', titleCn: '岗位基础明细清洗', deps: ['dim_load'], col: 1, row: 3 },
  { name: 'dwd_text_enrich', titleCn: 'JD 文本分句规范化', deps: ['dwd_job_base'], col: 1, row: 1 },
  { name: 'build_window', titleCn: '发布时间窗口切分', deps: ['dwd_job_base'], col: 1, row: 5 },
  { name: 'llm_input', titleCn: '批处理分片准备', deps: ['dwd_text_enrich'], col: 2, row: 1 },
  { name: 'llm_extract', titleCn: '多大模型并发抽取', deps: ['llm_input'], col: 2, row: 2 },
  { name: 'llm_ground', titleCn: '原文 Span 证据锚定', deps: ['llm_extract'], col: 2, row: 3 },
  { name: 'skill_suggest', titleCn: '新技能候选发现', deps: ['llm_ground'], col: 2, row: 4 },
  { name: 'dwd_job_detail', titleCn: 'DWD 岗位大宽表', deps: ['llm_ground', 'build_window'], col: 3, row: 5 },
  { name: 'dwd_job_skill', titleCn: 'DWD 岗位技能桥表', deps: ['dwd_job_detail', 'skill_suggest'], col: 3, row: 4 },
  { name: 'dws_build', titleCn: 'DWS 多维轻度汇总', deps: ['dwd_job_skill'], col: 4, row: 3 },
  { name: 'ads_market', titleCn: 'ADS 市场概览集市', deps: ['dws_build'], col: 5, row: 0 },
  { name: 'ads_skill', titleCn: 'ADS 技能热度集市', deps: ['dws_build'], col: 5, row: 1 },
  { name: 'skill_community', titleCn: 'Louvain 技能社区', deps: ['ads_skill'], col: 5, row: 2 },
  { name: 'ads_community', titleCn: 'ADS 共现星图网络', deps: ['skill_community'], col: 5, row: 3 },
  { name: 'ads_emerging', titleCn: 'ADS 新兴置信趋势', deps: ['dws_build'], col: 5, row: 4 },
  { name: 'ads_student', titleCn: 'ADS 求职体检集市', deps: ['dws_build'], col: 5, row: 5 },
  { name: 'dq_check', titleCn: '双擎 DQ 质量门禁', deps: ['ads_market', 'ads_community', 'ads_emerging', 'ads_student'], col: 6, row: 2 },
  { name: 'export_mariadb', titleCn: '影子表原子回流', deps: ['dq_check'], col: 6, row: 3 },
  { name: 'report_and_refresh', titleCn: '缓存刷新与归档', deps: ['export_mariadb'], col: 6, row: 4 },
];

export const mainFlowNames = new Set(mainFlow.map((n) => n.name));

/** 拓扑序（.flow 文件里的书写顺序本身就是拓扑序，按 DAG 层级再稳定排序一次） */
export const topoOrder: string[] = (() => {
  const depth = new Map<string, number>();
  const byName = new Map(mainFlow.map((n) => [n.name, n]));
  const d = (name: string): number => {
    if (depth.has(name)) return depth.get(name)!;
    const v = Math.max(-1, ...byName.get(name)!.deps.map(d)) + 1;
    depth.set(name, v);
    return v;
  };
  return mainFlow.map((n, i) => ({ n: n.name, d: d(n.name), i })).sort((a, b) => a.d - b.d || a.i - b.i).map((x) => x.n);
})();

export type NodeState = 'done' | 'fail' | 'skip' | 'running' | 'idle';

export interface NodeRun {
  state: NodeState;
  start?: number;
  end?: number;
  detail?: string;
  events: PipelineRun[];
}

/** 把 pipeline_run_log 归并成「dt → 节点 → 状态与起止时间」；只看主 Flow 的节点与 YYYY-MM-DD 的 dt */
export function summarizeRuns(runs: PipelineRun[]): Map<string, Map<string, NodeRun>> {
  const out = new Map<string, Map<string, NodeRun>>();
  const sorted = [...runs]
    .filter((r) => r.dt && /^\d{4}-\d{2}-\d{2}$/.test(r.dt) && mainFlowNames.has(r.node))
    .sort((a, b) => Date.parse(a.loggedAt) - Date.parse(b.loggedAt));
  for (const r of sorted) {
    if (!out.has(r.dt)) out.set(r.dt, new Map());
    const nodes = out.get(r.dt)!;
    const cur = nodes.get(r.node) ?? { state: 'idle' as NodeState, events: [] };
    const t = Date.parse(r.loggedAt);
    cur.events.push(r);
    switch (r.event) {
      case 'start':
        cur.state = 'running';
        cur.start = t;
        cur.end = undefined;
        break;
      case 'done':
        cur.state = 'done';
        cur.start ??= t;
        cur.end = t;
        break;
      case 'fail':
        cur.state = 'fail';
        cur.end = t;
        break;
      case 'skip':
        cur.state = 'skip';
        cur.start ??= t;
        cur.end = t;
        break;
      default:
        break;
    }
    if (r.detail) cur.detail = r.detail;
    nodes.set(r.node, cur);
  }
  return out;
}

export const stateText: Record<NodeState, string> = { done: '完成', fail: '失败', skip: '跳过', running: '运行中', idle: '未运行' };
