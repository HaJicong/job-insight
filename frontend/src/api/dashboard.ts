import { http, unwrap, withApiFallback } from '@/api/http';
import { categories, cities, delay, education, experience, overview, skills, sources } from '@/mock/data';
import type { CategorySummary, CitySalarySummary, DimensionSummary, OverviewMetrics, SkillFrequency, SourceSummary } from '@/types';

type SourceSummaryRaw = Partial<SourceSummary> & {
  source_key?: unknown;
  sourceName?: unknown;
  source_name?: unknown;
  display_name?: unknown;
  job_count?: unknown;
  count?: unknown;
  total?: unknown;
  salary_record_count?: unknown;
  salary_count?: unknown;
  validSalaryCount?: unknown;
  valid_salary_count?: unknown;
  salary_avg_mean?: unknown;
  salaryMean?: unknown;
  salary_mean?: unknown;
  avgSalary?: unknown;
  avg_salary?: unknown;
  salary_avg_median?: unknown;
  salaryMedian?: unknown;
  salary_median?: unknown;
  medianSalary?: unknown;
  median_salary?: unknown;
  salaryCoverageRate?: unknown;
  salary_coverage_rate?: unknown;
  salaryRecordRate?: unknown;
  salary_record_rate?: unknown;
  coverageRate?: unknown;
  coverage_rate?: unknown;
  synced_at?: unknown;
};

const categoryLabels: Record<string, string> = {
  llm_aigc: '大模型/AIGC',
  ai_algorithm: 'AI/算法',
  data_engineer: '数据开发',
  data_bigdata: '数据/大数据',
  algorithm_ml: '算法/机器学习',
  backend: '后端开发',
  backend_dev: '后端开发',
  frontend: '前端开发',
  frontend_dev: '前端开发',
  mobile_client_dev: '移动客户端',
  software_dev: '软件开发',
  data_analysis: '数据分析',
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

const sourceLabels: Record<string, string> = {
  zhilian: '智联招聘',
  tencent: '腾讯招聘',
  tencent_jobs: '腾讯招聘',
};

function isRawKeyLike(value?: string | null) {
  return !value || /^[a-z0-9_+\-\s/]+$/i.test(value);
}

function labelFromMap(key: string, displayName: string | undefined, labels: Record<string, string>) {
  const rawLabel = (displayName || '').trim();
  const mapped = labels[key];
  if (mapped && (isRawKeyLike(rawLabel) || rawLabel === key)) return mapped;
  return rawLabel || mapped || key;
}

function numberFrom(row: Record<string, unknown>, keys: string[]) {
  for (const key of keys) {
    const value = row[key];
    if (typeof value === 'number' && Number.isFinite(value)) return value;
    if (typeof value === 'string' && value.trim() !== '') {
      const parsed = Number(value);
      if (Number.isFinite(parsed)) return parsed;
    }
  }
  return 0;
}

function percentFrom(row: Record<string, unknown>, keys: string[]) {
  const value = numberFrom(row, keys);
  if (value <= 0) return 0;
  return value <= 1 ? value * 100 : value;
}

function stringFrom(value: unknown) {
  return value == null ? '' : String(value);
}

function normalizeEducationKey(value?: string | null) {
  const raw = String(value || '').trim().toLowerCase();
  if (!raw) return 'unknown';
  if (raw.includes('phd') || raw.includes('doctor') || raw.includes('博士')) return 'phd';
  if (raw.includes('master') || raw.includes('硕士') || raw.includes('研究生')) return 'master';
  if (raw.includes('bachelor') || raw.includes('本科')) return 'bachelor';
  if (raw.includes('college') || raw.includes('associate') || raw.includes('大专') || raw.includes('专科')) return 'college';
  if (raw.includes('unknown') || raw.includes('不限') || raw.includes('无要求') || raw.includes('不限/未知')) return 'unknown';
  return raw;
}

function normalizeExperienceKey(value?: string | null) {
  const raw = String(value || '').trim().toLowerCase();
  if (!raw) return 'unknown';
  if (raw.includes('fresh') || raw.includes('应届') || raw.includes('实习')) return 'fresh';
  if (raw.includes('1-3') || raw.includes('1~3') || raw.includes('1 年') || raw.includes('3 年')) return '1-3';
  if (raw.includes('3-5') || raw.includes('3~5') || raw.includes('5 年')) return '3-5';
  if (raw.includes('5+') || raw.includes('5年以上') || raw.includes('5 年以上')) return '5+';
  if (raw.includes('unknown') || raw.includes('不限') || raw.includes('无要求')) return 'unknown';
  return raw;
}

function normalizeCategories(rows: CategorySummary[]): CategorySummary[] {
  return rows.map((row) => ({
    ...row,
    displayName: labelFromMap(row.jobCategory, row.displayName, categoryLabels),
  }));
}

function normalizeEducation(rows: Array<DimensionSummary & { educationLevel?: string }>): DimensionSummary[] {
  return rows.map((row) => {
    const key = normalizeEducationKey(row.key || row.educationLevel || row.displayName);
    return { ...row, key, displayName: labelFromMap(key, row.displayName, educationLabels) };
  });
}

function normalizeExperience(rows: Array<DimensionSummary & { experienceBucket?: string }>): DimensionSummary[] {
  return rows.map((row) => {
    const key = normalizeExperienceKey(row.key || row.experienceBucket || row.displayName);
    return { ...row, key, displayName: labelFromMap(key, row.displayName, {
      fresh: '应届/实习',
      '1-3': '1-3 年',
      '3-5': '3-5 年',
      '5+': '5 年以上',
      unknown: '不限/未知',
    }) };
  });
}

function normalizeSources(rows: SourceSummaryRaw[]): SourceSummary[] {
  return rows.map((row) => {
    const source = String(row.source || row.source_key || row.sourceName || row.source_name || 'unknown');
    const raw = row as Record<string, unknown>;
    const jobCount = numberFrom(raw, ['jobCount', 'job_count', 'count', 'total']);
    const rawSalaryRecordCount = numberFrom(raw, [
      'salaryRecordCount',
      'salary_record_count',
      'salaryRecords',
      'salary_records',
      'salary_records_count',
      'salary_count',
      'validSalaryCount',
      'valid_salary_count',
    ]);
    const salaryCoveragePercent = percentFrom(raw, [
      'salaryCoverageRate',
      'salary_coverage_rate',
      'salaryRecordRate',
      'salary_record_rate',
      'coverageRate',
      'coverage_rate',
    ]);
    const salaryRecordCount = rawSalaryRecordCount > 0
      ? rawSalaryRecordCount
      : Math.round((Math.min(salaryCoveragePercent, 100) / 100) * jobCount);
    const salaryAvgMean = numberFrom(raw, ['salaryAvgMean', 'salary_avg_mean', 'salaryMean', 'salary_mean', 'avgSalary', 'avg_salary']);
    const salaryAvgMedian = numberFrom(raw, ['salaryAvgMedian', 'salary_avg_median', 'salaryMedian', 'salary_median', 'medianSalary', 'median_salary']);

    return {
      ...row,
      source,
      displayName: labelFromMap(source, String(row.displayName || row.display_name || ''), sourceLabels),
      jobCount,
      salaryRecordCount,
      salaryAvgMean,
      salaryAvgMedian,
      syncedAt: stringFrom(row.syncedAt || row.synced_at),
    };
  });
}

export function getOverview(): Promise<OverviewMetrics> {
  return withApiFallback(
    () => unwrap<OverviewMetrics>(http.get('/api/overview')),
    () => delay(overview),
    { key: 'overview', label: '工作台概览' },
  );
}

export function getJobCategories(): Promise<CategorySummary[]> {
  return withApiFallback(
    () => unwrap<CategorySummary[]>(http.get('/api/jobs/category')).then(normalizeCategories),
    () => delay(normalizeCategories(categories)),
    { key: 'job-category', label: '岗位类别分析' },
  );
}

export function getCitySalary(limit = 20): Promise<CitySalarySummary[]> {
  return withApiFallback(
    () => unwrap<CitySalarySummary[]>(http.get('/api/jobs/city', { params: { limit } })),
    () => delay(cities.slice(0, limit)),
    { key: 'city-salary', label: '城市薪资分析' },
  );
}

export function getSkills(limit = 20): Promise<SkillFrequency[]> {
  return withApiFallback(
    () => unwrap<SkillFrequency[]>(http.get('/api/jobs/skills', { params: { limit } })),
    () => delay(skills.slice(0, limit)),
    { key: 'skill-frequency', label: '技能词频分析' },
  );
}

export function getEducation(): Promise<DimensionSummary[]> {
  return withApiFallback(
    () => unwrap<Array<DimensionSummary & { educationLevel?: string }>>(http.get('/api/jobs/education')).then(normalizeEducation),
    () => delay(normalizeEducation(education)),
    { key: 'education-analysis', label: '学历要求分析' },
  );
}

export function getExperience(): Promise<DimensionSummary[]> {
  return withApiFallback(
    () => unwrap<Array<DimensionSummary & { experienceBucket?: string }>>(http.get('/api/jobs/experience')).then(normalizeExperience),
    () => delay(normalizeExperience(experience)),
    { key: 'experience-analysis', label: '经验要求分析' },
  );
}

export function getSources(): Promise<SourceSummary[]> {
  return withApiFallback(
    () => unwrap<SourceSummaryRaw[]>(http.get('/api/jobs/source')).then(normalizeSources),
    () => delay(normalizeSources(sources)),
    { key: 'source-analysis', label: '数据来源分析' },
  );
}
