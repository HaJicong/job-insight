/**
 * 治理中心的枚举中文名（与后端 AdminService 的取值一致：TYPES / GROUPS / 候选状态 / 别名动作）。
 */
import type { AliasAction, AliasStatus, CandidateStatus } from '@/api/types';

export const skillTypeOptions = [
  { label: '编程语言 language', value: 'language' },
  { label: '框架 / 库 framework', value: 'framework' },
  { label: '工具 / 平台 tool', value: 'tool' },
  { label: '方法 / 理论 method', value: 'method' },
  { label: '领域知识 knowledge', value: 'knowledge' },
  { label: '证书 cert', value: 'cert' },
];

export const emergingOptions = [
  { label: '非新兴 none', value: 'none' },
  { label: 'AI 工具 ai_tool', value: 'ai_tool' },
  { label: '大模型应用 llm_app', value: 'llm_app' },
  { label: 'AI 核心 ai_core', value: 'ai_core' },
  { label: '大数据基础 bigdata_base', value: 'bigdata_base' },
];

export const candidateStatusText: Record<CandidateStatus, string> = {
  pending: '待处理',
  approved: '已入库',
  merged: '已并入',
  blocked: '已拉黑',
  rejected: '已驳回',
};

export const candidateStatusTone: Record<CandidateStatus, 'brand' | 'ok' | 'violet' | 'risk' | 'muted'> = {
  pending: 'brand',
  approved: 'ok',
  merged: 'violet',
  blocked: 'risk',
  rejected: 'muted',
};

export const aliasStatusText: Record<AliasStatus, string> = { pending: '待审批', approved: '已生效', rejected: '已驳回' };
export const aliasActionText: Record<AliasAction, string> = { alias: '别名', block: '黑名单' };

/** T2 建议类型（ji_ads.skill_candidate.suggest_type）→ 文案与推荐动作 */
export const suggestMeta: Record<string, { label: string; action: 'approve_new' | 'merge' | 'block' }> = {
  new: { label: '新技能并归类', action: 'approve_new' },
  alias: { label: '并入已有技能', action: 'merge' },
  block: { label: '拉黑（非技能）', action: 'block' },
};
