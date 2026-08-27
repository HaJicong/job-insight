import { http, unwrap, withApiFallback } from '@/api/http';
import { delay, overview } from '@/mock/data';
import type { DataQualityMetric, QualityIssue } from '@/types';

interface DataQualityRaw {
  totalRows?: number;
  distinctJobIds?: number;
  duplicateCount?: number;
  salaryParseSuccessRate?: number;
  salaryParseRate?: number;
  cityMissingCount?: number;
  educationMissingCount?: number;
  experienceMissingCount?: number;
  skillsEmptyCount?: number;
  aiRelatedCount?: number;
  llmRelatedCount?: number;
  qualityScore?: number;
  syncedAt?: string;
}

function statusFor(score: number): DataQualityMetric['status'] {
  if (score >= 90) return 'excellent';
  if (score >= 80) return 'good';
  if (score >= 65) return 'warning';
  return 'risk';
}

function normalizeQuality(raw: DataQualityRaw): DataQualityMetric {
  const totalRows = Number(raw.totalRows ?? 0);
  const distinctJobIds = Number(raw.distinctJobIds ?? 0);
  const duplicateCount = Number(raw.duplicateCount ?? Math.max(totalRows - distinctJobIds, 0));
  const salaryParseRate = Number(raw.salaryParseSuccessRate ?? raw.salaryParseRate ?? 0);
  const cityMissingCount = Number(raw.cityMissingCount ?? 0);
  const educationMissingCount = Number(raw.educationMissingCount ?? 0);
  const experienceMissingCount = Number(raw.experienceMissingCount ?? 0);
  const skillsEmptyCount = Number(raw.skillsEmptyCount ?? 0);
  const qualityScore = Number(raw.qualityScore ?? Math.max(0, Math.min(100, (salaryParseRate <= 1 ? salaryParseRate * 45 : salaryParseRate * 0.45) + 45)));
  return {
    totalRows,
    distinctJobIds,
    duplicateCount,
    salaryParseRate,
    cityMissingCount,
    educationMissingCount,
    experienceMissingCount,
    skillsEmptyCount,
    aiRelatedCount: Number(raw.aiRelatedCount ?? 0),
    llmRelatedCount: Number(raw.llmRelatedCount ?? 0),
    qualityScore,
    status: statusFor(qualityScore),
    syncedAt: raw.syncedAt || '',
  };
}

export function getDataQualitySummary(): Promise<DataQualityMetric> {
  return withApiFallback(
    () => unwrap<DataQualityRaw>(http.get('/api/data-quality/summary')).then(normalizeQuality),
    () => delay(normalizeQuality({
      totalRows: overview.totalRows,
      distinctJobIds: overview.distinctJobIds,
      duplicateCount: 0,
      salaryParseSuccessRate: overview.salaryRecordCount / overview.totalRows,
      cityMissingCount: 0,
      educationMissingCount: 18,
      experienceMissingCount: 14,
      skillsEmptyCount: 23,
      aiRelatedCount: overview.aiRelatedCount,
      llmRelatedCount: overview.llmRelatedCount,
      syncedAt: overview.syncedAt,
    })),
    { key: 'data-quality-summary', label: '数据质量概览' },
  );
}

export function buildQualityIssues(metric: DataQualityMetric): QualityIssue[] {
  return [
    { key: 'duplicate', label: '重复记录', count: metric.duplicateCount, severity: metric.duplicateCount > 0 ? 'medium' : 'low', suggestion: '复核 job_id 与来源岗位 ID' },
    { key: 'city', label: '城市缺失', count: metric.cityMissingCount, severity: metric.cityMissingCount > 0 ? 'medium' : 'low', suggestion: '补充 location 解析规则' },
    { key: 'education', label: '学历缺失', count: metric.educationMissingCount, severity: metric.educationMissingCount > 20 ? 'medium' : 'low', suggestion: '完善学历枚举映射' },
    { key: 'experience', label: '经验缺失', count: metric.experienceMissingCount, severity: metric.experienceMissingCount > 20 ? 'medium' : 'low', suggestion: '加强经验文本标准化' },
    { key: 'skills', label: '技能为空', count: metric.skillsEmptyCount, severity: metric.skillsEmptyCount > 50 ? 'high' : metric.skillsEmptyCount > 0 ? 'medium' : 'low', suggestion: '扩充技能词典与 JD 分段' },
  ];
}
