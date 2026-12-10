/**
 * 求职服务各页共用的枚举中文名（技能类型、抽取方式、人工校验状态等）。
 * 后端给出未登记的值时原样显示，不猜测含义。
 */

const skillTypeMap: Record<string, string> = {
  language: '编程语言',
  framework: '框架',
  library: '库',
  tool: '工具',
  platform: '平台',
  database: '数据库',
  method: '方法',
  concept: '概念',
  domain: '领域知识',
  soft: '软技能',
  soft_skill: '软技能',
  cert: '证书',
  certificate: '证书',
  protocol: '协议',
  hardware: '硬件',
};

/** 技能类型（dim_skill.skill_type）→ 中文 */
export function skillTypeLabel(type?: string | null): string {
  if (!type) return '';
  return skillTypeMap[type] ?? type;
}

const extractMethodMap: Record<string, string> = {
  llm: '大模型抽取',
  rule: '规则抽取',
  both: '大模型 + 规则一致',
  dict: '字典匹配',
  regex: '正则匹配',
  human: '人工标注',
  manual: '人工标注',
  vote: '多模型投票',
  demo: '演示数据生成',
};

/** 抽取方式（dwd_job_skill.extract_method）→ 中文 */
export function extractMethodLabel(method?: string | null): string {
  if (!method) return '未记录';
  return extractMethodMap[method] ?? method;
}

export type ReviewTone = 'ok' | 'gap' | 'risk' | 'muted' | 'brand';

const reviewMap: Record<string, { text: string; tone: ReviewTone }> = {
  unreviewed: { text: '未进入抽检', tone: 'muted' },
  pending: { text: '待人工校验', tone: 'gap' },
  confirmed: { text: '人工确认', tone: 'ok' },
  corrected: { text: '人工更正', tone: 'brand' },
  rejected: { text: '人工驳回', tone: 'risk' },
  added: { text: '人工补充', tone: 'brand' },
};

/** 人工校验状态 → 中文与色调 */
export function reviewStatusOf(status?: string | null): { text: string; tone: ReviewTone } {
  if (!status) return { text: '未记录', tone: 'muted' };
  return reviewMap[status] ?? { text: status, tone: 'muted' };
}

/** 类别来源（categorySource）→ 中文 */
export function categorySourceLabel(source?: string | null): string {
  if (!source) return '';
  return ({ llm: '大模型判定', rule: '规则判定', title: '按标题判定', demo: '演示数据' } as Record<string, string>)[source] ?? source;
}

/** 地区档（regionScope）→ 中文 */
export function regionLabel(scope?: string | null): string {
  if (!scope || scope === 'ALL') return '全国';
  return scope === '其他' ? '其他城市' : `${scope}城市`;
}

export const regionOptions = [
  { label: '全国', value: 'ALL' },
  { label: '一线城市', value: '一线' },
  { label: '新一线城市', value: '新一线' },
  { label: '其他城市', value: '其他' },
] as const;

/** 学历下拉：只列有序学历（rank > 0），按 sortNo；字典为空时给出常见四档 */
export function educationOptions(educations?: { level: string; rank: number; sortNo: number }[] | null) {
  const list = (educations ?? []).filter((e) => e.rank > 0).sort((a, b) => a.sortNo - b.sortNo);
  const levels = list.length ? list.map((e) => e.level) : ['大专', '本科', '硕士', '博士'];
  return levels.map((l) => ({ label: l, value: l }));
}

/** AI 新兴技能组（dim_skill.emerging_group）→ 中文 */
export const emergingGroupLabel: Record<string, string> = {
  ai_core: 'AI 核心技术',
  llm_app: '大模型应用',
  ai_tool: 'AI 工具使用',
  bigdata_base: '大数据基础',
};
