import { http, unwrap, withApiFallback } from '@/api/http';
import { categories, cities, delay, education, experience, skills } from '@/mock/data';
import type { CompareDimension, CompareItem } from '@/types';
import { compareLabel } from '@/utils/format';

type CompareRaw = Partial<CompareItem> & { item?: string; topSkills?: string[] };

function normalizeCompareItem(dimension: CompareDimension, row: CompareRaw): CompareItem {
  const key = String(row.key || row.item || '');
  return {
    key,
    label: compareLabel(dimension, key),
    jobCount: Number(row.jobCount ?? 0),
    salaryRecordCount: Number(row.salaryRecordCount ?? 0),
    salaryAvgMean: Number(row.salaryAvgMean ?? 0),
    salaryAvgMedian: Number(row.salaryAvgMedian ?? 0),
    aiRelatedCount: Number(row.aiRelatedCount ?? 0),
    llmRelatedCount: Number(row.llmRelatedCount ?? 0),
    freshGraduateFriendlyCount: Number(row.freshGraduateFriendlyCount ?? 0),
    topSkills: row.topSkills || [],
  };
}

function metricRowFor(dimension: CompareDimension, key: string): CompareRaw {
  if (dimension === 'city') {
    const row = cities.find((item) => item.city === key);
    if (row) {
      return {
        key,
        jobCount: row.jobCount,
        salaryRecordCount: row.salaryRecordCount,
        salaryAvgMean: row.salaryAvgMean,
        salaryAvgMedian: row.salaryAvgMedian,
        aiRelatedCount: Math.round(row.jobCount * 0.28),
        llmRelatedCount: Math.round(row.jobCount * 0.1),
        freshGraduateFriendlyCount: Math.round(row.jobCount * 0.2),
        topSkills: skills.slice(0, 4).map((item) => item.skill),
      };
    }
  }

  if (dimension === 'jobCategory') {
    const row = categories.find((item) => item.jobCategory === key);
    if (row) return { ...row, key, topSkills: skills.slice(0, 5).map((item) => item.skill) };
  }

  if (dimension === 'educationLevel') {
    const row = education.find((item) => item.key === key);
    if (row) {
      return {
        key,
        jobCount: row.jobCount,
        salaryRecordCount: row.salaryRecordCount,
        salaryAvgMean: row.salaryAvgMean,
        salaryAvgMedian: row.salaryAvgMedian,
        aiRelatedCount: Math.round(row.jobCount * 0.24),
        llmRelatedCount: Math.round(row.jobCount * 0.08),
        freshGraduateFriendlyCount: key === 'college' || key === 'bachelor' ? Math.round(row.jobCount * 0.26) : Math.round(row.jobCount * 0.08),
        topSkills: skills.slice(0, 4).map((item) => item.skill),
      };
    }
  }

  if (dimension === 'experienceBucket') {
    const row = experience.find((item) => item.key === key);
    if (row) {
      return {
        key,
        jobCount: row.jobCount,
        salaryRecordCount: row.salaryRecordCount,
        salaryAvgMean: row.salaryAvgMean,
        salaryAvgMedian: row.salaryAvgMedian,
        aiRelatedCount: Math.round(row.jobCount * 0.24),
        llmRelatedCount: Math.round(row.jobCount * 0.08),
        freshGraduateFriendlyCount: key === 'fresh' ? row.jobCount : Math.round(row.jobCount * 0.12),
        topSkills: skills.slice(0, 4).map((item) => item.skill),
      };
    }
  }

  return {
    key,
    jobCount: 0,
    salaryRecordCount: 0,
    salaryAvgMean: 0,
    salaryAvgMedian: 0,
    aiRelatedCount: 0,
    llmRelatedCount: 0,
    freshGraduateFriendlyCount: 0,
    topSkills: [],
  };
}

export function compareMetrics(dimension: CompareDimension, items: string[]): Promise<CompareItem[]> {
  return withApiFallback(
    () => unwrap<CompareRaw[]>(http.post('/api/compare', { dimension, items })),
    () => delay(items.map((key) => metricRowFor(dimension, key)), 260),
    { key: `compare-${dimension}`, label: '对比分析数据' },
  ).then((rows) => rows.map((row) => normalizeCompareItem(dimension, row)));
}
