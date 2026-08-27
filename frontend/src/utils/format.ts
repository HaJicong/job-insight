const categoryLabels: Record<string, string> = {
  llm_aigc: '大模型/AIGC',
  ai_algorithm: 'AI/算法',
  algorithm_ml: '算法/机器学习',
  data_engineer: '数据开发',
  data_bigdata: '数据/大数据',
  data_analysis: '数据分析',
  data: '数据岗位',
  backend: '后端开发',
  backend_dev: '后端开发',
  frontend: '前端开发',
  frontend_dev: '前端开发',
  software_dev: '软件开发',
  mobile_client_dev: '移动客户端',
  product_ops_design: '产品/运营/设计',
  test_ops_security: '测试/运维/安全',
  sales_marketing_support: '销售/市场/支持',
  hardware_chip_embedded: '硬件/芯片/嵌入式',
  other: '其他',
};

const educationLabels: Record<string, string> = {
  bachelor: '本科',
  master: '硕士',
  college: '大专',
  phd: '博士',
  unknown: '不限/未知',
};

const experienceLabels: Record<string, string> = {
  fresh: '应届/实习',
  fresh_or_intern: '应届/实习',
  'fresh graduate': '应届/实习',
  '1-3': '1-3 年',
  '1-3 years': '1-3 年',
  '3-5': '3-5 年',
  '3-5 years': '3-5 年',
  '5+': '5 年以上',
  '5+ years': '5 年以上',
  unknown: '不限/未知',
};

export function formatNumber(value?: number | string | null) {
  const numeric = Number(value ?? 0);
  if (!Number.isFinite(numeric)) return '-';
  return numeric.toLocaleString('zh-CN');
}

export function formatSalary(value?: number | string | null) {
  const numeric = Number(value ?? 0);
  if (!Number.isFinite(numeric) || numeric <= 0) return '-';
  return `${(numeric / 1000).toFixed(numeric >= 10000 ? 1 : 0)}K`;
}

export function formatPercent(value?: number | string | null, digits = 1) {
  const numeric = Number(value ?? 0);
  if (!Number.isFinite(numeric)) return '-';
  const normalized = numeric <= 1 ? numeric * 100 : numeric;
  return `${normalized.toFixed(digits)}%`;
}

export function categoryLabel(value?: string | null) {
  if (!value) return '-';
  return categoryLabels[value] || value;
}

export function educationLabel(value?: string | null) {
  if (!value) return '-';
  return educationLabels[value] || value;
}

export function experienceLabel(value?: string | null) {
  if (!value) return '-';
  return experienceLabels[value] || value;
}

export function compareLabel(dimension: string, value: string) {
  if (dimension === 'jobCategory') return categoryLabel(value);
  if (dimension === 'educationLevel') return educationLabel(value);
  if (dimension === 'experienceBucket') return experienceLabel(value);
  return value;
}

export function toBooleanValue(value: unknown): boolean {
  if (typeof value === 'boolean') return value;
  if (typeof value === 'number') return value !== 0;
  if (typeof value === 'string') return value === 'true' || value === '1';
  return false;
}

export function normalizeSkills(value: unknown): string[] {
  if (Array.isArray(value)) return value.map(String).filter(Boolean);
  if (typeof value !== 'string' || !value.trim()) return [];
  const text = value.trim();
  if (text.startsWith('[')) {
    try {
      const parsed = JSON.parse(text) as unknown;
      if (Array.isArray(parsed)) return parsed.map(String).filter(Boolean);
    } catch {
      // fall through to delimiter parsing
    }
  }
  return text
    .split(/[;；,，/、|]/)
    .map((item) => item.trim())
    .filter(Boolean);
}
