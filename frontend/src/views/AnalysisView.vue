<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import type { EChartsOption } from 'echarts';
import { useMessage } from 'naive-ui';
import { useRoute } from 'vue-router';
import { BrainCircuit, BriefcaseBusiness, FileImage, FileText, GraduationCap, RefreshCw, Sparkles, WalletCards } from 'lucide-vue-next';
import { getCitySalary, getEducation, getExperience, getJobCategories, getOverview, getSkills, getSources } from '@/api/dashboard';
import { getSkillCooccurrence } from '@/api/jobs';
import BaseChart from '@/components/charts/BaseChart.vue';
import ChartCard from '@/components/charts/ChartCard.vue';
import ChartInsight from '@/components/charts/ChartInsight.vue';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatCard from '@/components/common/StatCard.vue';
import { useThemeStore } from '@/stores/theme';
import type { CategorySummary, CitySalarySummary, DimensionSummary, OverviewMetrics, SkillCooccurrence, SkillFrequency, SourceSummary } from '@/types';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const route = useRoute();
const themeStore = useThemeStore();
const loading = ref(false);
const errorMessage = ref('');
const overview = ref<OverviewMetrics | null>(null);
const categories = ref<CategorySummary[]>([]);
const cities = ref<CitySalarySummary[]>([]);
const skills = ref<SkillFrequency[]>([]);
const education = ref<DimensionSummary[]>([]);
const experience = ref<DimensionSummary[]>([]);
const sources = ref<SourceSummary[]>([]);
const skillPairs = ref<SkillCooccurrence[]>([]);
const allowedTabs = ['overview', 'city', 'category', 'education', 'skills', 'source'];
const initialTab = typeof route.query.tab === 'string' ? route.query.tab : 'overview';
const activeTab = ref(allowedTabs.includes(initialTab) ? initialTab : 'overview');
const skillTopN = ref(30);
const exportingView = ref(false);
const exportRoot = ref<HTMLElement | null>(null);
const hasAnalysisData = computed(() => Boolean(overview.value));

const statCards = computed(() => [
  { title: '总岗位数', value: overview.value?.totalRows ?? '-', caption: 'Spark 指标层汇总', tone: 'cyan' as const, icon: BriefcaseBusiness },
  { title: 'AI 岗位数', value: overview.value?.aiRelatedCount ?? '-', caption: 'AI 相关岗位', tone: 'violet' as const, icon: BrainCircuit },
  { title: 'LLM 岗位数', value: overview.value?.llmRelatedCount ?? '-', caption: '大模型/AIGC', tone: 'green' as const, icon: Sparkles },
  { title: '薪资有效记录', value: overview.value?.salaryRecordCount ?? '-', caption: '可分析样本', tone: 'amber' as const, icon: WalletCards },
  { title: '应届友好', value: overview.value?.freshGraduateFriendlyCount ?? '-', caption: '毕业生机会', tone: 'rose' as const, icon: GraduationCap },
]);

const chartTone = computed(() => ({
  axis: themeStore.isDark ? '#cbd5e1' : '#64748b',
  label: themeStore.isDark ? '#f8fafc' : '#334155',
  strongLabel: themeStore.isDark ? '#ffffff' : '#1e293b',
  labelBorder: themeStore.isDark ? 'rgba(15,23,42,0.86)' : 'rgba(248,250,252,0.92)',
  split: themeStore.isDark ? 'rgba(203,213,225,0.16)' : 'rgba(15,23,42,0.1)',
  line: themeStore.isDark ? 'rgba(203,213,225,0.28)' : 'rgba(15,23,42,0.14)',
}));

const chartPalette = ['#2563eb', '#16a34a', '#f97316', '#db2777', '#7c3aed', '#0891b2', '#ca8a04', '#475569'];
const skillPalette = ['#06b6d4', '#8b5cf6', '#22c55e', '#f97316', '#ec4899', '#3b82f6', '#14b8a6', '#eab308'];

function safeMax(values: number[], fallback = 1) {
  return Math.max(fallback, ...values.filter((value) => Number.isFinite(value)));
}

function percentOf(value: number, total: number) {
  return Math.round((value / Math.max(total, 1)) * 100);
}

function compactChartLabel(value?: string, maxLength = 10) {
  const label = value || '';
  return label.length > maxLength ? `${label.slice(0, maxLength)}...` : label;
}

function toSalaryK(value: number) {
  return Number((value / 1000).toFixed(1));
}

function niceCeil(value: number, step = 10) {
  return Math.ceil(value / step) * step;
}

function dimensionCount(rows: DimensionSummary[], keys: string[], patterns: string[]) {
  return rows
    .filter((item) => keys.includes(item.key) || patterns.some((pattern) => item.displayName.includes(pattern)))
    .reduce((sum, item) => sum + item.jobCount, 0);
}

function effectiveSalaryRecords(item: SourceSummary) {
  if (item.salaryRecordCount > 0) return item.salaryRecordCount;
  return item.salaryAvgMean > 0 || item.salaryAvgMedian > 0 ? item.jobCount : 0;
}

function sourceCoverageInfo(item: SourceSummary) {
  const effectiveRecords = effectiveSalaryRecords(item);
  const isPending = item.jobCount > 0 && effectiveRecords === 0;
  return {
    effectiveRecords,
    isPending,
    value: isPending ? 6 : Math.min(100, percentOf(effectiveRecords, item.jobCount)),
  };
}

const analysisHighlights = computed(() => {
  const llm = categories.value.find((item) => item.jobCategory === 'llm_aigc');
  const nonLlmRows = categories.value.filter((item) => item.jobCategory !== 'llm_aigc' && item.salaryRecordCount > 0);
  const nonLlmSalary = nonLlmRows.length
    ? nonLlmRows.reduce((sum, item) => sum + item.salaryAvgMean * item.salaryRecordCount, 0) / nonLlmRows.reduce((sum, item) => sum + item.salaryRecordCount, 0)
    : 0;
  const salaryGap = llm?.salaryAvgMean && nonLlmSalary ? Math.round(((llm.salaryAvgMean - nonLlmSalary) / nonLlmSalary) * 100) : 0;
  const topCity = cities.value[0];
  const freshRatio = overview.value?.totalRows ? Math.round(((overview.value.freshGraduateFriendlyCount || 0) / overview.value.totalRows) * 100) : 0;

  return [
    {
      label: '大模型薪资溢价',
      value: salaryGap > 0 ? `+${salaryGap}%` : '-',
      detail: llm ? `大模型/AIGC 均薪约 ${(llm.salaryAvgMean / 1000).toFixed(1)}K，对比其他技术岗位更适合作为答辩重点。` : '等待岗位类别指标加载。',
    },
    {
      label: '城市机会集中度',
      value: topCity ? topCity.city : '-',
      detail: topCity ? `${topCity.city} 岗位数 ${topCity.jobCount}，均薪 ${(topCity.salaryAvgMean / 1000).toFixed(1)}K；可继续对比北京、上海、杭州。` : '等待城市薪资指标加载。',
    },
    {
      label: '毕业生友好度',
      value: `${freshRatio}%`,
      detail: `应届/低经验友好岗位 ${overview.value?.freshGraduateFriendlyCount ?? '-'} 个，适合解释就业决策支持价值。`,
    },
  ];
});

const categoryParallelOption = computed<EChartsOption>(() => {
  const maxJobs = safeMax(categories.value.map((item) => item.jobCount));
  const maxSalary = safeMax(categories.value.map((item) => item.salaryAvgMean / 1000));
  const rows = categories.value.map((item, index) => ({
    item,
    color: chartPalette[index % chartPalette.length],
    value: [
      item.jobCount,
      percentOf(item.aiRelatedCount, item.jobCount),
      percentOf(item.llmRelatedCount, item.jobCount),
      percentOf(item.freshGraduateFriendlyCount, item.jobCount),
      Number((item.salaryAvgMean / 1000).toFixed(1)),
    ],
  }));

  return {
    color: rows.map((row) => row.color),
    tooltip: {
      trigger: 'item',
      formatter(params: unknown) {
        const item = params as { name?: string; value?: number[] };
        const value = item.value || [];
        return [
          item.name || '',
          `岗位数：${value[0] ?? '-'}`,
          `AI 占比：${value[1] ?? '-'}%`,
          `LLM 占比：${value[2] ?? '-'}%`,
          `应届友好：${value[3] ?? '-'}%`,
          `均薪：${value[4] ?? '-'}K/月`,
        ].join('<br/>');
      },
    },
    legend: {
      top: 6,
      left: 'center',
      type: 'scroll',
      itemWidth: 10,
      itemHeight: 10,
      textStyle: { color: chartTone.value.axis },
      pageIconColor: themeStore.isDark ? '#93c5fd' : '#2563eb',
      pageIconInactiveColor: themeStore.isDark ? 'rgba(148,163,184,0.36)' : 'rgba(100,116,139,0.32)',
      pageTextStyle: {
        color: themeStore.isDark ? '#c4b5fd' : '#334155',
        fontSize: 12,
        fontWeight: 700,
      },
      pageButtonItemGap: 8,
      pageButtonGap: 12,
    },
    parallel: {
      top: 68,
      right: 42,
      bottom: 28,
      left: 36,
      parallelAxisDefault: {
        type: 'value',
        nameTextStyle: { color: chartTone.value.axis },
        axisLine: { lineStyle: { color: chartTone.value.line } },
        axisLabel: { color: chartTone.value.axis },
        splitLine: { lineStyle: { color: chartTone.value.split } },
      },
    },
    parallelAxis: [
      { dim: 0, name: '岗位数', min: 0, max: maxJobs },
      { dim: 1, name: 'AI占比', min: 0, max: 100 },
      { dim: 2, name: 'LLM占比', min: 0, max: 100 },
      { dim: 3, name: '应届友好', min: 0, max: 100 },
      { dim: 4, name: '均薪K', min: 0, max: Math.ceil(maxSalary) },
    ],
    series: rows.map((row) => ({
        name: row.item.displayName,
        type: 'parallel',
        smooth: true,
        lineStyle: { width: 2.2, opacity: 0.74, color: row.color },
        emphasis: { lineStyle: { width: 4, opacity: 1, color: row.color } },
        data: [{ name: row.item.displayName, value: row.value }],
      })),
  };
});

const citySalaryBoxplotOption = computed<EChartsOption>(() => {
  const rows = cities.value.slice(0, 8);
  const boxRows = rows.map((item) => {
    const min = item.salaryAvgMin / 1000;
    const median = item.salaryAvgMedian / 1000;
    const mean = item.salaryAvgMean / 1000;
    const max = item.salaryAvgMax / 1000;
    const q1 = min + (median - min) * 0.55;
    const q3 = Math.max(median, Math.min(max, mean * 1.35, median * 1.65));
    const upper = Math.min(max, Math.max(q3 + (q3 - q1) * 1.55, median * 2.1, mean * 1.75));
    return {
      city: item.city,
      rawMax: Number(max.toFixed(1)),
      values: [min, q1, median, q3, upper].map((value) => Number(value.toFixed(1))),
    };
  });
  const yMax = niceCeil(safeMax(boxRows.map((row) => row.values[4])) * 1.08, 10);

  return {
    color: ['#a6e3a1'],
    tooltip: {
      trigger: 'item',
      formatter(params: unknown) {
        const item = params as { dataIndex?: number; value?: number[] };
        const row = boxRows[item.dataIndex ?? 0];
        const values = row?.values || item.value || [];
        return [
          `<strong>${row?.city || '城市'}</strong>`,
          `最小值：${values[0] ?? '-'}K/月`,
          `下四分位（Q1）：${values[1] ?? '-'}K/月`,
          `中位数：${values[2] ?? '-'}K/月`,
          `上四分位（Q3）：${values[3] ?? '-'}K/月`,
          `图中上沿：${values[4] ?? '-'}K/月`,
          `最高样本：${row?.rawMax ?? '-'}K/月`,
        ].join('<br/>');
      },
    },
    grid: { top: 48, right: 24, bottom: 46, left: 54 },
    xAxis: {
      type: 'category',
      data: rows.map((item) => item.city),
      boundaryGap: true,
      axisLabel: { color: chartTone.value.axis },
      axisLine: { lineStyle: { color: chartTone.value.line } },
    },
    yAxis: {
      type: 'value',
      name: 'K/月',
      nameGap: 16,
      nameTextStyle: { color: chartTone.value.axis, padding: [0, 0, 4, 0] },
      max: yMax,
      axisLabel: { color: chartTone.value.axis },
      splitLine: { lineStyle: { color: chartTone.value.split } },
    },
    series: [
      {
        name: '薪资区间',
        type: 'boxplot',
        boxWidth: ['32%', '58%'],
        itemStyle: { borderColor: '#a6e3a1', color: 'rgba(166, 227, 161, 0.16)' },
        data: boxRows.map((row) => row.values),
      },
    ],
  };
});

const categoryStackOption = computed<EChartsOption>(() => ({
  color: ['#89b4fa', '#a6e3a1', '#f38ba8', '#fab387'],
  tooltip: { trigger: 'axis' },
  legend: { bottom: 0, textStyle: { color: chartTone.value.axis } },
  grid: { top: 40, right: 48, bottom: 58, left: 46 },
  xAxis: { type: 'category', data: categories.value.map((item) => item.displayName), axisLabel: { color: chartTone.value.axis, rotate: 22 }, axisLine: { lineStyle: { color: chartTone.value.line } } },
  yAxis: [
    { type: 'value', name: '岗位数', nameTextStyle: { color: chartTone.value.axis }, splitLine: { lineStyle: { color: chartTone.value.split } }, axisLabel: { color: chartTone.value.axis } },
    { type: 'value', name: 'K/月', nameTextStyle: { color: chartTone.value.axis }, splitLine: { show: false }, axisLabel: { color: chartTone.value.axis, formatter: (value: number) => `${value}` } },
  ],
  series: [
    { name: '非 AI', type: 'bar', stack: 'jobs', data: categories.value.map((item) => Math.max(item.jobCount - item.aiRelatedCount, 0)), barWidth: 18, itemStyle: { borderRadius: [0, 0, 4, 4] } },
    { name: 'AI 非 LLM', type: 'bar', stack: 'jobs', data: categories.value.map((item) => Math.max(item.aiRelatedCount - item.llmRelatedCount, 0)) },
    { name: 'LLM/AIGC', type: 'bar', stack: 'jobs', data: categories.value.map((item) => item.llmRelatedCount), itemStyle: { borderRadius: [8, 8, 0, 0] } },
    { name: '均薪K', type: 'line', yAxisIndex: 1, smooth: true, data: categories.value.map((item) => Math.round(item.salaryAvgMean / 1000)), symbolSize: 7 },
  ],
}));

const categorySunburstOption = computed<EChartsOption>(() => ({
  color: ['#60a5fa', '#86efac', '#fb7185', '#fdba74', '#c4b5fd', '#5eead4', '#facc15'],
  tooltip: {
    trigger: 'item',
    formatter(params: unknown) {
      const item = params as { name?: string; value?: number; treePathInfo?: Array<{ name: string }> };
      const path = item.treePathInfo?.map((node) => node.name).filter(Boolean).join(' / ') || item.name || '';
      return `${path}<br/>岗位数：${item.value ?? '-'}`;
    },
  },
  series: [
    {
      type: 'sunburst',
      radius: [8, 210],
      center: ['50%', '55%'],
      sort: 'desc',
      nodeClick: false,
      label: {
        color: chartTone.value.strongLabel,
        rotate: 'radial',
        minAngle: 4,
        fontSize: 10,
        overflow: 'truncate',
        width: 78,
        textBorderColor: chartTone.value.labelBorder,
        textBorderWidth: 2,
        formatter(params: unknown) {
          const item = params as { name?: string; value?: number };
          return (item.value ?? 0) > 0 ? compactChartLabel(item.name, 9) : '';
        },
      },
      itemStyle: { borderColor: themeStore.isDark ? '#111827' : '#f8fafc', borderWidth: 2 },
      levels: [
        {},
        { r0: 8, r: 78, label: { rotate: 0, fontSize: 10, width: 84 } },
        { r0: 78, r: 136, label: { rotate: 'tangential', fontSize: 10, width: 72 } },
        { r0: 136, r: 210, label: { rotate: 'radial', fontSize: 10, width: 64 } },
      ],
      data: categories.value.map((item) => {
        const nonAi = Math.max(item.jobCount - item.aiRelatedCount, 0);
        const aiNonLlm = Math.max(item.aiRelatedCount - item.llmRelatedCount, 0);
        return {
          name: item.displayName,
          value: item.jobCount,
          children: [
            { name: '非 AI', value: nonAi },
            { name: 'AI 非 LLM', value: aiNonLlm },
            { name: 'LLM/AIGC', value: item.llmRelatedCount },
          ].filter((child) => child.value > 0),
        };
      }),
    },
  ],
}));

const cityOpportunityScatterOption = computed<EChartsOption>(() => {
  const rows = cities.value.slice(0, 10);
  const salaries = rows.length ? rows.map((item) => toSalaryK(item.salaryAvgMean)) : [0];
  const jobCounts = rows.length ? rows.map((item) => item.jobCount) : [0];
  const salaryMin = Math.min(...salaries);
  const salaryMax = Math.max(...salaries);
  const salarySpan = Math.max(salaryMax - salaryMin, 1);
  const minSalary = Math.max(0, Math.floor(salaryMin - salarySpan * 0.12));
  const maxSalary = Math.ceil(salaryMax + salarySpan * 0.18);
  const maxJobs = niceCeil(safeMax(jobCounts) * 1.08, safeMax(jobCounts) > 500 ? 500 : 10);
  const maxJobCount = safeMax(jobCounts);

  return {
    color: chartPalette,
    tooltip: {
      trigger: 'item',
      formatter(params: unknown) {
        const item = params as { data?: { name: string; value: number[] } };
        if (!item.data) return '';
        return `${item.data.name}<br/>均薪：${item.data.value[0]}K/月<br/>岗位数：${item.data.value[1]}<br/>薪资样本：${item.data.value[2]}`;
      },
    },
    grid: { top: 30, right: 42, bottom: 54, left: 62 },
    xAxis: {
      type: 'value',
      name: '均薪K/月',
      nameLocation: 'middle',
      nameGap: 32,
      min: minSalary,
      max: maxSalary,
      axisLabel: { color: chartTone.value.axis },
      splitLine: { lineStyle: { color: chartTone.value.split } },
    },
    yAxis: {
      type: 'value',
      name: '岗位数',
      min: 0,
      max: maxJobs,
      axisLabel: { color: chartTone.value.axis },
      splitLine: { lineStyle: { color: chartTone.value.split } },
    },
    series: [
      {
        type: 'scatter',
        data: rows.map((item, index) => ({
          name: item.city,
          value: [toSalaryK(item.salaryAvgMean), item.jobCount, item.salaryRecordCount],
          symbolSize: Math.max(18, Math.min(54, 16 + Math.sqrt(item.jobCount / maxJobCount) * 38)),
          label: { position: index % 3 === 0 ? 'top' : index % 3 === 1 ? 'right' : 'left' },
          itemStyle: {
            color: chartPalette[index % chartPalette.length],
            opacity: 0.82,
            borderColor: themeStore.isDark ? '#0f172a' : '#ffffff',
            borderWidth: 1.5,
          },
        })),
        label: {
          show: true,
          distance: 7,
          color: chartTone.value.strongLabel,
          fontSize: 11,
          textBorderColor: chartTone.value.labelBorder,
          textBorderWidth: 2,
          formatter(params: unknown) {
            const item = params as { name?: string };
            return item.name || '';
          },
        },
        labelLayout: { hideOverlap: false, moveOverlap: 'shiftY' },
        emphasis: { scale: true, label: { show: true, fontWeight: 700 } },
      },
    ],
  };
});

const salaryTrendOption = computed<EChartsOption>(() => ({
  color: ['#a6e3a1', '#fab387'],
  tooltip: { trigger: 'axis' },
  legend: { bottom: 0, textStyle: { color: chartTone.value.axis } },
  grid: { top: 18, right: 20, bottom: 44, left: 48 },
  xAxis: { type: 'category', data: cities.value.slice(0, 8).map((item) => item.city), axisLabel: { color: chartTone.value.axis } },
  yAxis: { type: 'value', axisLabel: { color: chartTone.value.axis, formatter: (value: number) => `${value / 1000}K` }, splitLine: { lineStyle: { color: chartTone.value.split } } },
  series: [
    { name: '平均薪资', type: 'line', smooth: true, data: cities.value.slice(0, 8).map((item) => item.salaryAvgMean), areaStyle: { opacity: 0.14 }, symbolSize: 7 },
    { name: '薪资中位数', type: 'line', smooth: true, data: cities.value.slice(0, 8).map((item) => item.salaryAvgMedian), symbolSize: 7 },
  ],
}));

const cityBarOption = computed<EChartsOption>(() => {
  const rows = [...cities.value].slice(0, 10).reverse();
  return {
    color: ['#b4befe'],
    tooltip: { trigger: 'axis' },
    grid: { top: 14, right: 24, bottom: 28, left: 70 },
    xAxis: { type: 'value', splitLine: { lineStyle: { color: chartTone.value.split } }, axisLabel: { color: chartTone.value.axis } },
    yAxis: { type: 'category', data: rows.map((item) => item.city), axisLabel: { color: chartTone.value.axis }, axisLine: { lineStyle: { color: chartTone.value.line } } },
    series: [{ name: '岗位数', type: 'bar', data: rows.map((item) => item.jobCount), barWidth: 14, itemStyle: { borderRadius: [0, 8, 8, 0] } }],
  };
});

const cityFlowSankeyOption = computed<EChartsOption>(() => {
  const rows = cities.value.slice(0, 8);
  const sortedSalaryK = rows.map((item) => toSalaryK(item.salaryAvgMean)).sort((a, b) => a - b);
  const lowCut = sortedSalaryK.length ? sortedSalaryK[Math.max(0, Math.floor((sortedSalaryK.length - 1) / 3))] : 0;
  const highCut = sortedSalaryK.length ? sortedSalaryK[Math.max(0, Math.floor(((sortedSalaryK.length - 1) * 2) / 3))] : lowCut;
  const bandNames = {
    low: `普惠 <${lowCut.toFixed(1)}K`,
    middle: `成长 ${lowCut.toFixed(1)}-${highCut.toFixed(1)}K`,
    high: `高薪 >=${highCut.toFixed(1)}K`,
  };
  const bandColors: Record<string, string> = {
    [bandNames.high]: '#f472b6',
    [bandNames.middle]: '#fb923c',
    [bandNames.low]: '#86efac',
  };
  const salaryBand = (salary: number) => {
    const salaryK = toSalaryK(salary);
    if (salaryK >= highCut) return bandNames.high;
    if (salaryK >= lowCut) return bandNames.middle;
    return bandNames.low;
  };
  const bands = [bandNames.high, bandNames.middle, bandNames.low].filter((band) => rows.some((item) => salaryBand(item.salaryAvgMean) === band));

  return {
    color: ['#89b4fa', '#b4befe', '#94e2d5', '#a6e3a1', '#fab387', '#f38ba8'],
    tooltip: {
      trigger: 'item',
      formatter(params: unknown) {
        const item = params as { dataType?: string; data?: { source?: string; target?: string; value?: number; name?: string } };
        if (item.dataType === 'edge') {
          return `${item.data?.source} -> ${item.data?.target}<br/>岗位数：${item.data?.value}`;
        }
        return item.data?.name || '';
      },
    },
    series: [
      {
        type: 'sankey',
        top: 16,
        right: 92,
        bottom: 16,
        left: 8,
        nodeWidth: 12,
        nodeGap: 12,
        layoutIterations: 32,
        emphasis: { focus: 'adjacency' },
        label: { color: chartTone.value.strongLabel, fontSize: 12, overflow: 'truncate', width: 96, textBorderColor: chartTone.value.labelBorder, textBorderWidth: 2 },
        lineStyle: { color: 'gradient', opacity: 0.34, curveness: 0.48 },
        itemStyle: { borderColor: themeStore.isDark ? '#111827' : '#f8fafc' },
        data: [
          { name: '岗位机会池', itemStyle: { color: '#89b4fa' } },
          ...rows.map((item) => ({ name: item.city })),
          ...bands.map((band) => ({ name: band, itemStyle: { color: bandColors[band] } })),
        ],
        links: [
          ...rows.map((item) => ({ source: '岗位机会池', target: item.city, value: item.jobCount })),
          ...rows.map((item) => ({ source: item.city, target: salaryBand(item.salaryAvgMean), value: item.jobCount })),
        ],
      },
    ],
  };
});

const educationPieOption = computed<EChartsOption>(() => ({
  color: ['#60a5fa', '#fb923c', '#c4b5fd', '#86efac', '#f472b6'],
  tooltip: { trigger: 'item' },
  legend: { bottom: 0, textStyle: { color: chartTone.value.axis } },
  series: [
    {
      name: '学历要求',
      type: 'pie',
      roseType: 'radius',
      radius: ['48%', '70%'],
      center: ['50%', '43%'],
      avoidLabelOverlap: true,
      label: { color: chartTone.value.strongLabel, formatter: '{b}\n{d}%', textBorderColor: chartTone.value.labelBorder, textBorderWidth: 2 },
      data: education.value.map((item) => ({ name: item.displayName, value: item.jobCount })),
    },
  ],
}));

const educationThresholdFunnelOption = computed<EChartsOption>(() => {
  const totalFromEducation = education.value.reduce((sum, item) => sum + item.jobCount, 0);
  const total = totalFromEducation || overview.value?.totalRows || 0;
  const bachelor = dimensionCount(education.value, ['bachelor'], ['本科']);
  const master = dimensionCount(education.value, ['master'], ['硕士', '研究生']);
  const phd = dimensionCount(education.value, ['phd'], ['博士']);
  const bachelorPlus = bachelor + master + phd;
  const masterPlus = master + phd;

  return {
    color: ['#60a5fa', '#86efac', '#fb923c', '#c4b5fd'],
    tooltip: {
      trigger: 'item',
      formatter(params: unknown) {
        const item = params as { name?: string; value?: number };
        const ratio = percentOf(item.value || 0, total);
        return `${item.name}<br/>岗位数：${item.value ?? '-'}<br/>占全部：${ratio}%`;
      },
    },
    series: [
      {
        name: '学历门槛漏斗',
        type: 'funnel',
        left: '8%',
        top: 20,
        bottom: 20,
        width: '84%',
        minSize: '18%',
        maxSize: '96%',
        sort: 'descending',
        gap: 4,
        label: { show: true, position: 'inside', color: '#0f172a', fontWeight: 800, formatter: '{b}\n{c}' },
        labelLine: { show: false },
        itemStyle: { borderColor: themeStore.isDark ? '#111827' : '#f8fafc', borderWidth: 2 },
        data: [
          { name: '全部学历口径', value: total },
          { name: '本科及以上', value: bachelorPlus },
          { name: '硕士及以上', value: masterPlus },
          { name: '博士专项', value: phd },
        ],
      },
    ],
  };
});

const experienceOption = computed<EChartsOption>(() => ({
  color: ['#fb923c', '#60a5fa'],
  tooltip: { trigger: 'axis' },
  legend: { bottom: 0, textStyle: { color: chartTone.value.axis } },
  grid: { top: 38, right: 56, bottom: 46, left: 52 },
  xAxis: {
    type: 'category',
    data: experience.value.map((item) => item.displayName),
    axisLabel: { color: chartTone.value.axis },
    axisLine: { lineStyle: { color: chartTone.value.line } },
  },
  yAxis: [
    {
      type: 'value',
      name: '岗位数',
      nameTextStyle: { color: chartTone.value.axis },
      axisLabel: { color: chartTone.value.axis },
      splitLine: { lineStyle: { color: chartTone.value.split } },
    },
    {
      type: 'value',
      name: '均薪K/月',
      nameTextStyle: { color: chartTone.value.axis },
      axisLabel: { color: chartTone.value.axis },
      splitLine: { show: false },
    },
  ],
  series: [
    { name: '岗位数', type: 'bar', data: experience.value.map((item) => item.jobCount), barWidth: 18, itemStyle: { borderRadius: [8, 8, 0, 0] } },
    { name: '均薪K/月', type: 'line', yAxisIndex: 1, smooth: true, data: experience.value.map((item) => Math.round(item.salaryAvgMean / 1000)), symbolSize: 7 },
  ],
}));

const educationExperienceHeatmapOption = computed<EChartsOption>(() => {
  const totalEducation = Math.max(education.value.reduce((sum, item) => sum + item.jobCount, 0), 1);
  const totalExperience = Math.max(experience.value.reduce((sum, item) => sum + item.jobCount, 0), 1);
  const data = education.value.flatMap((edu, eduIndex) =>
    experience.value.map((exp, expIndex) => [
      eduIndex,
      expIndex,
      Math.max(1, Math.round((edu.jobCount / totalEducation) * (exp.jobCount / totalExperience) * (overview.value?.totalRows || totalEducation))),
    ]),
  );

  return {
    color: ['#89b4fa'],
    tooltip: { position: 'top' },
    grid: { top: 18, right: 86, bottom: 42, left: 72 },
    xAxis: { type: 'category', data: education.value.map((item) => item.displayName), splitArea: { show: true }, axisLabel: { color: chartTone.value.axis } },
    yAxis: { type: 'category', data: experience.value.map((item) => item.displayName), splitArea: { show: true }, axisLabel: { color: chartTone.value.axis } },
    visualMap: {
      min: 0,
      max: Math.max(...data.map((item) => Number(item[2])), 10),
      calculable: true,
      orient: 'vertical',
      right: 4,
      top: 'middle',
      textStyle: { color: chartTone.value.axis },
      inRange: { color: themeStore.isDark ? ['#172554', '#2563eb', '#a855f7', '#fb7185'] : ['#dbeafe', '#93c5fd', '#c084fc', '#f472b6'] },
    },
    series: [{
      name: '估算交叉样本',
      type: 'heatmap',
      data,
      label: { show: true, color: chartTone.value.strongLabel, textBorderColor: chartTone.value.labelBorder, textBorderWidth: 2 },
      emphasis: { itemStyle: { shadowBlur: 10, shadowColor: 'rgba(0,0,0,0.35)' } },
    }],
  };
});

const skillPictorialOption = computed<EChartsOption>(() => {
  const rows = [...skills.value].slice(0, 12).reverse();
  const maxCount = safeMax(rows.map((item) => item.skillCount));

  return {
    color: skillPalette,
    tooltip: { trigger: 'axis', axisPointer: { type: 'none' } },
    grid: { top: 14, right: 58, bottom: 24, left: 92 },
    xAxis: {
      type: 'value',
      max: maxCount,
      splitLine: { lineStyle: { color: chartTone.value.split } },
      axisLabel: { color: chartTone.value.axis },
    },
    yAxis: {
      type: 'category',
      data: rows.map((item) => item.skill),
      axisTick: { show: false },
      axisLine: { lineStyle: { color: chartTone.value.line } },
      axisLabel: { color: chartTone.value.axis },
    },
    series: [
      {
        name: '技能热度',
        type: 'pictorialBar',
        symbol: 'path://M8 0 L16 8 L8 16 L0 8 Z',
        symbolRepeat: true,
        symbolMargin: 2,
        symbolSize: [10, 10],
        symbolClip: true,
        symbolBoundingData: maxCount,
        data: rows.map((item, index) => ({
          value: item.skillCount,
          itemStyle: { color: skillPalette[index % skillPalette.length] },
        })),
        z: 10,
        label: { show: true, position: 'right', color: chartTone.value.strongLabel, formatter: '{c}', fontWeight: 700 },
      },
      {
        name: '技能背景',
        type: 'pictorialBar',
        symbol: 'path://M8 0 L16 8 L8 16 L0 8 Z',
        symbolRepeat: true,
        symbolMargin: 2,
        symbolSize: [10, 10],
        symbolBoundingData: maxCount,
        data: rows.map(() => maxCount),
        z: 5,
        itemStyle: { color: themeStore.isDark ? 'rgba(203,213,225,0.12)' : 'rgba(15,23,42,0.07)' },
      },
    ],
  };
});

const skillCooccurrenceOption = computed<EChartsOption>(() => {
  const names = Array.from(new Set(skillPairs.value.flatMap((item) => [item.skillA, item.skillB])));
  const countMap = new Map(names.map((name) => [name, 0]));
  skillPairs.value.forEach((pair) => {
    countMap.set(pair.skillA, (countMap.get(pair.skillA) || 0) + pair.pairCount);
    countMap.set(pair.skillB, (countMap.get(pair.skillB) || 0) + pair.pairCount);
  });
  return {
    color: skillPalette,
    tooltip: {
      trigger: 'item',
      formatter(params: unknown) {
        const item = params as { dataType?: string; data?: { source?: string; target?: string; value?: number; name?: string } | null };
        if (item.dataType === 'edge') {
          return `${item.data?.source} ↔ ${item.data?.target}<br/>共现次数：${item.data?.value}`;
        }
        return `${item.data?.name || ''}<br/>关联强度：${item.data?.value ?? '-'}`;
      },
    },
    series: [
      {
        type: 'graph',
        layout: 'force',
        roam: true,
        draggable: true,
        force: { repulsion: 190, edgeLength: [74, 155] },
        label: { show: true, color: chartTone.value.strongLabel, fontSize: 12, textBorderColor: chartTone.value.labelBorder, textBorderWidth: 2 },
        lineStyle: { color: 'source', opacity: 0.55, width: 1.6, curveness: 0.16 },
        emphasis: { focus: 'adjacency', lineStyle: { width: 3 } },
        data: names.map((name, index) => ({
          name,
          value: countMap.get(name) || 1,
          symbolSize: Math.max(22, Math.min(58, 18 + Math.sqrt(countMap.get(name) || 1) * 6)),
          itemStyle: { color: skillPalette[index % skillPalette.length], shadowBlur: 12, shadowColor: themeStore.isDark ? 'rgba(59,130,246,0.35)' : 'rgba(37,99,235,0.18)' },
        })),
        links: skillPairs.value.map((pair) => ({
          source: pair.skillA,
          target: pair.skillB,
          value: pair.pairCount,
        })),
      },
    ],
  };
});

const sourceOption = computed<EChartsOption>(() => ({
  color: ['#60a5fa', '#fb923c', '#22c55e'],
  tooltip: { trigger: 'item' },
  legend: { bottom: 0, textStyle: { color: chartTone.value.axis } },
  series: [
    {
      name: '数据来源',
      type: 'pie',
      roseType: 'area',
      radius: ['42%', '68%'],
      center: ['50%', '43%'],
      label: { color: chartTone.value.strongLabel, formatter: '{b}: {c}', textBorderColor: chartTone.value.labelBorder, textBorderWidth: 2 },
      data: sources.value.map((item) => ({ name: item.displayName, value: item.jobCount })),
    },
  ],
}));

const sourceSalaryParseOption = computed<EChartsOption>(() => {
  const rows = sources.value.slice(0, 7).reverse();
  const maxJobs = safeMax(rows.map((item) => item.jobCount));
  return {
    color: ['#60a5fa', '#f472b6'],
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter(params: unknown) {
        const items = Array.isArray(params) ? params as Array<{ axisValue?: string; marker?: string; seriesName?: string; value?: number | string }> : [];
        const source = rows.find((row) => row.displayName === items[0]?.axisValue);
        if (!source) return '';
        const coverage = sourceCoverageInfo(source);
        const pending = Math.max(source.jobCount - coverage.effectiveRecords, 0);
        const note = source.salaryRecordCount === 0 && coverage.effectiveRecords > 0 ? '<br/>说明：后端未回传覆盖数，按已计算均薪估算。' : '';
        const status = coverage.isPending ? '待补充：当前没有可解析薪资字段' : `解析率：${coverage.value}%`;
        return [
          `<strong>${source.displayName}</strong>`,
          `岗位样本：${source.jobCount}`,
          `已解析薪资：${coverage.effectiveRecords}`,
          `待补充样本：${pending}`,
          status,
          note,
        ].filter(Boolean).join('<br/>');
      },
    },
    legend: {
      bottom: 0,
      icon: 'roundRect',
      textStyle: { color: chartTone.value.axis },
    },
    grid: { top: 22, right: 48, bottom: 56, left: 96 },
    xAxis: {
      type: 'value',
      name: '岗位数',
      max: niceCeil(maxJobs * 1.08, maxJobs > 500 ? 500 : 20),
      nameTextStyle: { color: chartTone.value.axis, padding: [0, 0, 0, 8] },
      axisLabel: { color: chartTone.value.axis },
      axisLine: { lineStyle: { color: chartTone.value.line } },
      splitLine: { lineStyle: { color: chartTone.value.split } },
    },
    yAxis: {
      type: 'category',
      data: rows.map((item) => item.displayName),
      axisLabel: { color: chartTone.value.axis, width: 76, overflow: 'truncate' },
      axisLine: { lineStyle: { color: chartTone.value.line } },
      axisTick: { show: false },
    },
    series: [
      {
        name: '已解析薪资',
        type: 'bar',
        stack: 'sourceSalary',
        barWidth: 18,
        data: rows.map((item) => sourceCoverageInfo(item).effectiveRecords),
        label: {
          show: true,
          position: 'insideRight',
          color: '#ffffff',
          fontWeight: 700,
          formatter(params: unknown) {
            const item = params as { value?: number | string };
            const value = Number(item.value || 0);
            return value > 0 ? String(value) : '';
          },
        },
      },
      {
        name: '待补充样本',
        type: 'bar',
        stack: 'sourceSalary',
        barWidth: 18,
        data: rows.map((item) => Math.max(item.jobCount - sourceCoverageInfo(item).effectiveRecords, 0)),
        itemStyle: { borderRadius: [0, 8, 8, 0] },
        label: {
          show: true,
          position: 'right',
          color: chartTone.value.strongLabel,
          textBorderColor: chartTone.value.labelBorder,
          textBorderWidth: 2,
          formatter(params: unknown) {
            const item = params as { value?: number | string };
            const value = Number(item.value || 0);
            return value > 0 ? `待补 ${value}` : '';
          },
        },
      },
    ],
  };
});

const tabLabels: Record<string, string> = {
  overview: '总览分析',
  city: '城市薪资分析',
  category: '岗位类别分析',
  education: '学历经验分析',
  skills: '技能画像分析',
  source: '数据来源分析',
};

const currentTabLabel = computed(() => tabLabels[activeTab.value] || activeTab.value);

function chartKeysForTab(tab: string) {
  const keys: Record<string, string[]> = {
    overview: ['category_parallel_profile', 'city_salary_boxplot'],
    city: ['city_opportunity_scatter', 'city_salary_trend', 'city_job_rank', 'city_flow_sankey'],
    category: ['category_stack', 'category_sunburst'],
    education: ['education_experience_heatmap', 'education_rose', 'experience_salary', 'education_threshold_funnel'],
    skills: ['skill_pictorial_energy', 'skill_cooccurrence_graph'],
    source: ['source_distribution', 'source_salary_parse_status'],
  };
  return keys[tab] || ['analysis_overview'];
}

function downloadFile(filename: string, content: string, mimeType: string) {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
  URL.revokeObjectURL(url);
}

function exportTimeText(date = new Date()) {
  return date.toLocaleString('zh-CN', { hour12: false });
}

function exportDateToken(date = new Date()) {
  return date.toISOString().slice(0, 10);
}

function formatNumberValue(value?: number | null) {
  return typeof value === 'number' && Number.isFinite(value) ? value.toLocaleString('zh-CN') : '-';
}

function formatSalaryValue(value?: number | null) {
  return typeof value === 'number' && Number.isFinite(value) && value > 0 ? `${(value / 1000).toFixed(1)}K/月` : '-';
}

function formatRatioValue(part?: number | null, total?: number | null) {
  if (typeof part !== 'number' || typeof total !== 'number' || total <= 0) return '-';
  return `${percentOf(part, total)}%`;
}

function formatDateTime(value?: string | null) {
  if (!value) return '-';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : exportTimeText(date);
}

function sumBy<T>(rows: T[], getValue: (item: T) => number) {
  return rows.reduce((sum, item) => {
    const value = getValue(item);
    return sum + (Number.isFinite(value) ? value : 0);
  }, 0);
}

function topBy<T>(rows: T[], getValue: (item: T) => number) {
  return rows.reduce<T | null>((best, item) => {
    const value = getValue(item);
    if (!Number.isFinite(value)) return best;
    if (!best) return item;
    return value > getValue(best) ? item : best;
  }, null);
}

function topRowsBy<T>(rows: T[], getValue: (item: T) => number, count = 3) {
  return [...rows]
    .sort((a, b) => {
      const aValue = getValue(a);
      const bValue = getValue(b);
      return (Number.isFinite(bValue) ? bValue : Number.NEGATIVE_INFINITY) - (Number.isFinite(aValue) ? aValue : Number.NEGATIVE_INFINITY);
    })
    .slice(0, count);
}

const chartInsights = computed(() => {
  const fallback = '等待分析数据加载后自动生成图表解读。';
  const topCategory = topBy(categories.value, (item) => item.jobCount);
  const topSalaryCategory = topBy(categories.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const topAiCategory = topBy(categories.value, (item) => percentOf(item.aiRelatedCount, item.jobCount));
  const topLlmCategory = topBy(categories.value, (item) => percentOf(item.llmRelatedCount, item.jobCount));
  const topAiCountCategory = topBy(categories.value, (item) => item.aiRelatedCount);
  const topCity = topBy(cities.value, (item) => item.jobCount);
  const topSalaryCity = topBy(cities.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const widestSalaryCity = topBy(cities.value.filter((item) => item.salaryAvgMax > item.salaryAvgMin), (item) => item.salaryAvgMax - item.salaryAvgMin);
  const widestMeanMedianCity = topBy(cities.value.filter((item) => item.salaryAvgMean > 0 && item.salaryAvgMedian > 0), (item) => Math.abs(item.salaryAvgMean - item.salaryAvgMedian));
  const topCityRows = topRowsBy(cities.value, (item) => item.jobCount);
  const cityRowsTotal = sumBy(cities.value, (item) => item.jobCount);
  const topEducation = topBy(education.value, (item) => item.jobCount);
  const topExperience = topBy(experience.value, (item) => item.jobCount);
  const topSalaryEducation = topBy(education.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const topSalaryExperience = topBy(experience.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const educationTotal = sumBy(education.value, (item) => item.jobCount) || overview.value?.totalRows || 0;
  const bachelor = dimensionCount(education.value, ['bachelor'], ['本科']);
  const master = dimensionCount(education.value, ['master'], ['硕士', '研究生']);
  const phd = dimensionCount(education.value, ['phd'], ['博士']);
  const bachelorPlus = bachelor + master + phd;
  const masterPlus = master + phd;
  const topSkill = topBy(skills.value, (item) => item.skillCount);
  const topSkillRows = topRowsBy(skills.value, (item) => item.skillCount);
  const topPair = topBy(skillPairs.value, (item) => item.pairCount);
  const topSource = topBy(sources.value, (item) => item.jobCount);
  const bestCoverageSource = topBy(sources.value, (item) => sourceCoverageInfo(item).value);
  const mostPendingSource = topBy(sources.value, (item) => Math.max(item.jobCount - sourceCoverageInfo(item).effectiveRecords, 0));

  return {
    categoryParallel: topCategory && topSalaryCategory
      ? `平行坐标显示 ${topCategory.displayName} 岗位规模最大（${formatNumberValue(topCategory.jobCount)} 个），${topSalaryCategory.displayName}均薪最高（${formatSalaryValue(topSalaryCategory.salaryAvgMean)}），可以同时解释“机会规模”和“薪资质量”。`
      : fallback,
    citySalaryBoxplot: widestSalaryCity
      ? `箱线图中 ${widestSalaryCity.city} 薪资跨度约 ${((widestSalaryCity.salaryAvgMax - widestSalaryCity.salaryAvgMin) / 1000).toFixed(1)}K，中位数为 ${formatSalaryValue(widestSalaryCity.salaryAvgMedian)}，说明高薪尾部样本会影响城市薪资判断。`
      : fallback,
    cityOpportunityScatter: topCity && topSalaryCity
      ? `气泡越靠右且越大，代表薪资与机会规模越强；当前 ${topCity.city} 岗位数最高（${formatNumberValue(topCity.jobCount)} 个），${topSalaryCity.city}均薪最高（${formatSalaryValue(topSalaryCity.salaryAvgMean)}）。`
      : fallback,
    salaryTrend: widestMeanMedianCity
      ? `${widestMeanMedianCity.city} 的均薪与中位数相差 ${(Math.abs(widestMeanMedianCity.salaryAvgMean - widestMeanMedianCity.salaryAvgMedian) / 1000).toFixed(1)}K，均薪曲线高于中位数时通常说明高薪样本对平均值有抬升。`
      : fallback,
    cityBar: topCityRows.length
      ? `岗位热度集中在 ${topCityRows.map((item) => item.city).join('、')}，Top ${topCityRows.length} 合计占当前展示城市样本的 ${formatRatioValue(sumBy(topCityRows, (item) => item.jobCount), cityRowsTotal)}。`
      : fallback,
    cityFlowSankey: topCity && topSalaryCity
      ? `流向图显示机会池主要流向 ${topCity.city} 等头部城市，${topSalaryCity.city}处于更高薪资端，适合对比解释“岗位多”和“薪资高”并不总是同一城市。`
      : fallback,
    categoryStack: topCategory && topLlmCategory
      ? `堆叠结构中 ${topCategory.displayName} 贡献岗位最多，${topLlmCategory.displayName} 的 LLM/AIGC 占比达到 ${formatRatioValue(topLlmCategory.llmRelatedCount, topLlmCategory.jobCount)}，可用于突出大模型需求渗透方向。`
      : fallback,
    categorySunburst: topAiCountCategory && topAiCategory
      ? `旭日图把方向拆成非 AI、AI 非 LLM 与 LLM/AIGC；${topAiCountCategory.displayName} 的 AI 岗位最多（${formatNumberValue(topAiCountCategory.aiRelatedCount)} 个），${topAiCategory.displayName} 的 AI 占比最高（${formatRatioValue(topAiCategory.aiRelatedCount, topAiCategory.jobCount)}）。`
      : fallback,
    educationExperienceHeatmap: topEducation && topExperience
      ? `热力估算显示 ${topEducation.displayName} 与 ${topExperience.displayName} 的边际样本最充足，这类组合通常是岗位机会密度最高、最适合展开求职画像的人群。`
      : fallback,
    educationPie: topEducation && topSalaryEducation
      ? `学历结构中 ${topEducation.displayName} 岗位占比最高（${formatRatioValue(topEducation.jobCount, educationTotal)}），而 ${topSalaryEducation.displayName} 均薪最高（${formatSalaryValue(topSalaryEducation.salaryAvgMean)}），说明数量优势和薪资门槛需要分开解读。`
      : fallback,
    experience: topExperience && topSalaryExperience
      ? `经验分布中 ${topExperience.displayName} 岗位最多（${formatNumberValue(topExperience.jobCount)} 个），${topSalaryExperience.displayName} 均薪最高（${formatSalaryValue(topSalaryExperience.salaryAvgMean)}），体现经验积累对薪资的抬升作用。`
      : fallback,
    educationThresholdFunnel: educationTotal > 0
      ? `学历门槛从全部样本收缩到本科及以上 ${formatRatioValue(bachelorPlus, educationTotal)}、硕士及以上 ${formatRatioValue(masterPlus, educationTotal)}，可直观看出门槛提升后的机会折损。`
      : fallback,
    skillPictorial: topSkill
      ? `${topSkill.skill} 出现频次最高（${formatNumberValue(topSkill.skillCount)} 次），Top ${topSkillRows.length} 技能合计 ${formatNumberValue(sumBy(topSkillRows, (item) => item.skillCount))} 次，说明核心技能栈相对集中。`
      : fallback,
    skillCooccurrence: topPair
      ? `${topPair.skillA} + ${topPair.skillB} 共现 ${formatNumberValue(topPair.pairCount)} 次，是构建岗位画像、技能推荐和学习路径时最值得优先解释的组合。`
      : fallback,
    sourceDistribution: topSource
      ? `${topSource.displayName} 贡献 ${formatNumberValue(topSource.jobCount)} 个样本，占当前来源样本的 ${formatRatioValue(topSource.jobCount, sumBy(sources.value, (item) => item.jobCount))}，说明样本来源存在明显主渠道。`
      : fallback,
    sourceSalaryParse: bestCoverageSource && mostPendingSource
      ? `${bestCoverageSource.displayName} 薪资解析覆盖约 ${sourceCoverageInfo(bestCoverageSource).value}%，${mostPendingSource.displayName} 待补样本 ${formatNumberValue(Math.max(mostPendingSource.jobCount - sourceCoverageInfo(mostPendingSource).effectiveRecords, 0))} 个，解读薪资时需要同步说明解析缺口。`
      : fallback,
  };
});

const chartInsightDetails = computed(() => {
  const fallback = '数据加载完成后，这里会结合当前图表的关键排序、占比和薪资指标生成更完整的解读。';
  const totalRows = overview.value?.totalRows || 0;
  const topCategory = topBy(categories.value, (item) => item.jobCount);
  const topSalaryCategory = topBy(categories.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const topAiCategory = topBy(categories.value, (item) => percentOf(item.aiRelatedCount, item.jobCount));
  const topLlmCategory = topBy(categories.value, (item) => percentOf(item.llmRelatedCount, item.jobCount));
  const topAiCountCategory = topBy(categories.value, (item) => item.aiRelatedCount);
  const topCity = topBy(cities.value, (item) => item.jobCount);
  const topSalaryCity = topBy(cities.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const widestSalaryCity = topBy(cities.value.filter((item) => item.salaryAvgMax > item.salaryAvgMin), (item) => item.salaryAvgMax - item.salaryAvgMin);
  const widestMeanMedianCity = topBy(cities.value.filter((item) => item.salaryAvgMean > 0 && item.salaryAvgMedian > 0), (item) => Math.abs(item.salaryAvgMean - item.salaryAvgMedian));
  const topCityRows = topRowsBy(cities.value, (item) => item.jobCount);
  const cityRowsTotal = sumBy(cities.value, (item) => item.jobCount);
  const topEducation = topBy(education.value, (item) => item.jobCount);
  const topExperience = topBy(experience.value, (item) => item.jobCount);
  const topSalaryEducation = topBy(education.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const topSalaryExperience = topBy(experience.value.filter((item) => item.salaryAvgMean > 0), (item) => item.salaryAvgMean);
  const educationTotal = sumBy(education.value, (item) => item.jobCount) || totalRows;
  const experienceTotal = sumBy(experience.value, (item) => item.jobCount) || totalRows;
  const bachelor = dimensionCount(education.value, ['bachelor'], ['本科']);
  const master = dimensionCount(education.value, ['master'], ['硕士', '研究生']);
  const phd = dimensionCount(education.value, ['phd'], ['博士']);
  const bachelorPlus = bachelor + master + phd;
  const masterPlus = master + phd;
  const topSkill = topBy(skills.value, (item) => item.skillCount);
  const topSkillRows = topRowsBy(skills.value, (item) => item.skillCount);
  const topPair = topBy(skillPairs.value, (item) => item.pairCount);
  const topSource = topBy(sources.value, (item) => item.jobCount);
  const sourceTotal = sumBy(sources.value, (item) => item.jobCount);
  const bestCoverageSource = topBy(sources.value, (item) => sourceCoverageInfo(item).value);
  const mostPendingSource = topBy(sources.value, (item) => Math.max(item.jobCount - sourceCoverageInfo(item).effectiveRecords, 0));

  return {
    categoryParallel: topCategory && topSalaryCategory && topAiCategory
      ? `这张平行坐标适合做“综合画像”解读：它不是单看岗位数量，而是把岗位规模、AI/LLM 占比、应届友好度和均薪放在同一坐标系里比较。当前 ${topCategory.displayName} 的规模最高，${topSalaryCategory.displayName} 的薪资回报更突出，${topAiCategory.displayName} 的 AI 占比达到 ${formatRatioValue(topAiCategory.aiRelatedCount, topAiCategory.jobCount)}；因此报告里可以把它拆成“机会多”“技术浓度高”“薪资质量好”三个角度来讲。若某一类别在多条轴上同时靠前，就可以作为系统推荐岗位方向或答辩重点案例。`
      : fallback,
    citySalaryBoxplot: widestSalaryCity
      ? `箱线图比单纯均薪更适合说明城市内部差异。${widestSalaryCity.city} 的薪资区间跨度约 ${((widestSalaryCity.salaryAvgMax - widestSalaryCity.salaryAvgMin) / 1000).toFixed(1)}K，中位数为 ${formatSalaryValue(widestSalaryCity.salaryAvgMedian)}，说明同一城市内部可能同时存在普通开发岗和高阶算法/大模型岗位；在答辩或报告里应避免只用均薪概括城市价值。更稳妥的表述是结合中位数、上沿和最高样本，区分“普遍薪资水平”和“高薪上限”。`
      : fallback,
    cityOpportunityScatter: topCity && topSalaryCity
      ? `气泡图把“岗位数量”和“薪资水平”放在两个方向上观察，气泡越大说明样本机会越集中。当前 ${topCity.city} 的岗位规模最强，${topSalaryCity.city} 的均薪最高，二者若不重合，就可以说明就业选择需要在机会密度与薪资上限之间权衡；这类图适合支撑城市推荐和求职地点选择。实际使用时可把右上角城市定义为优先机会区，把高薪但低岗位城市定义为冲刺选择。`
      : fallback,
    salaryTrend: widestMeanMedianCity
      ? `均薪与中位数同时展示，可以识别高薪样本对整体薪资的拉动。${widestMeanMedianCity.city} 的均薪和中位数相差 ${(Math.abs(widestMeanMedianCity.salaryAvgMean - widestMeanMedianCity.salaryAvgMedian) / 1000).toFixed(1)}K，如果均薪明显高于中位数，通常代表高薪岗位把平均值抬高；因此薪资趋势分析最好结合中位数一起判断稳定性。曲线间距越大，越需要回到岗位明细中查看是否由少量高薪岗位造成。`
      : fallback,
    cityBar: topCityRows.length
      ? `城市岗位热度用于说明机会分布是否集中。当前 Top ${topCityRows.length} 城市为 ${topCityRows.map((item) => item.city).join('、')}，合计占展示城市样本的 ${formatRatioValue(sumBy(topCityRows, (item) => item.jobCount), cityRowsTotal)}；如果头部城市占比很高，说明 AI 岗位仍明显向核心城市聚集，也能为“区域就业机会不均衡”提供证据。它还可以和薪资图联动，判断热门城市是否同时具备薪资吸引力。`
      : fallback,
    cityFlowSankey: topCity && topSalaryCity
      ? `桑基图把岗位机会池流向城市，再流向薪资带，适合解释“机会集中”和“薪资分层”的关系。${topCity.city} 承接的岗位机会最多，而 ${topSalaryCity.city} 在薪资端更突出；如果流向高薪带的城市少，说明高薪岗位并不是均匀分布，而是集中在少数城市或少数岗位层级中。这张图适合放在城市分析结尾，用来把规模和薪资两个结论收束到同一叙事里。`
      : fallback,
    categoryStack: topCategory && topLlmCategory
      ? `堆叠柱图强调岗位类别内部结构，能看出一个方向里非 AI、AI 非 LLM 和 LLM/AIGC 的构成差异。${topCategory.displayName} 的总体岗位最多，${topLlmCategory.displayName} 的 LLM/AIGC 占比达到 ${formatRatioValue(topLlmCategory.llmRelatedCount, topLlmCategory.jobCount)}；这说明分析岗位方向时不应只看总量，还要看大模型相关需求是否真正渗透到该方向。若某方向总量不大但 LLM 占比高，它可能代表更前沿、更专业化的机会。`
      : fallback,
    categorySunburst: topAiCountCategory && topAiCategory
      ? `旭日图更适合展示层级结构：外圈能看出每个岗位方向下 AI 和 LLM/AIGC 的拆分比例。当前 ${topAiCountCategory.displayName} 的 AI 相关岗位数量最多，${topAiCategory.displayName} 的 AI 占比最高（${formatRatioValue(topAiCategory.aiRelatedCount, topAiCategory.jobCount)}）；这可以帮助说明哪些方向是“规模驱动”，哪些方向是“AI 化程度驱动”。它也适合辅助解释岗位分类规则，让评审更直观看到类别拆分的依据。`
      : fallback,
    educationExperienceHeatmap: topEducation && topExperience
      ? `交叉热力图用边际分布估算学历与经验组合下的机会密度，适合补充解释目标人群画像。${topEducation.displayName} 和 ${topExperience.displayName} 的样本基础更充足，意味着这类求职者更容易在岗位池中找到匹配机会；但热力值是估算组合，报告里可以把它作为趋势参考，而不是精确交叉计数。它的价值在于帮助快速定位主要受众，再结合岗位明细做更细判断。`
      : fallback,
    educationPie: topEducation && topSalaryEducation
      ? `学历占比图用于判断岗位门槛的主流区间。${topEducation.displayName} 岗位占比最高（${formatRatioValue(topEducation.jobCount, educationTotal)}），而 ${topSalaryEducation.displayName} 的均薪最高（${formatSalaryValue(topSalaryEducation.salaryAvgMean)}）；这说明学历要求的“数量优势”和“薪资优势”可能并不一致，适合引出岗位筛选和人才培养建议。解读时可以把高占比学历看作主流入口，把高薪学历看作进阶通道。`
      : fallback,
    experience: topExperience && topSalaryExperience
      ? `经验分布同时呈现岗位数量和均薪变化，可以观察经验门槛对机会与回报的影响。${topExperience.displayName} 的岗位最多，占经验样本 ${formatRatioValue(topExperience.jobCount, experienceTotal)}，${topSalaryExperience.displayName} 的均薪最高；如果薪资随经验明显上升，说明项目经验和岗位成熟度仍是 AI 岗位薪资的重要解释变量。它也能帮助区分“适合入门的岗位”和“需要积累后冲刺的岗位”。`
      : fallback,
    educationThresholdFunnel: educationTotal > 0
      ? `学历门槛漏斗把全部样本逐级收缩到本科、硕士、博士门槛，能直观看出筛选条件变严格后的机会损失。本科及以上占 ${formatRatioValue(bachelorPlus, educationTotal)}，硕士及以上占 ${formatRatioValue(masterPlus, educationTotal)}，博士专项占 ${formatRatioValue(phd, educationTotal)}；这张图适合用来说明高学历岗位更少但可能对应更强研发属性。若漏斗收缩很快，说明学历门槛对岗位可达性影响明显。`
      : fallback,
    skillPictorial: topSkill
      ? `技能能量条用于快速识别岗位描述中反复出现的核心技能。${topSkill.skill} 出现频次最高（${formatNumberValue(topSkill.skillCount)} 次），Top ${topSkillRows.length} 技能合计 ${formatNumberValue(sumBy(topSkillRows, (item) => item.skillCount))} 次；如果头部技能频次明显高于其他技能，说明技能需求存在稳定共识，可作为技能学习、简历关键词和岗位推荐的重点。它还可以作为智能问答给出技能建议时的证据来源。`
      : fallback,
    skillCooccurrence: topPair
      ? `技能共现网络关注的不是单个技能热度，而是技能之间是否经常同时出现在同一岗位中。${topPair.skillA} + ${topPair.skillB} 共现 ${formatNumberValue(topPair.pairCount)} 次，说明这组能力在岗位要求里经常绑定出现；在报告中可以把高频边解释为复合型能力需求，例如算法能力与工程落地能力的组合。网络中的中心节点越多，越说明岗位能力结构从单点技能转向组合技能。`
      : fallback,
    sourceDistribution: topSource
      ? `来源占比图用于说明样本结构和数据代表性。${topSource.displayName} 贡献 ${formatNumberValue(topSource.jobCount)} 个样本，占来源样本 ${formatRatioValue(topSource.jobCount, sourceTotal)}；如果单一来源占比较高，后续解读城市、薪资和技能趋势时就需要提醒读者：结论更接近该来源的岗位发布特征。这个说明能增强报告可信度，也能解释为什么后续要继续扩展数据源。`
      : fallback,
    sourceSalaryParse: bestCoverageSource && mostPendingSource
      ? `薪资解析状态用于控制数据质量风险，避免把未公开薪资误读为低薪或零薪。${bestCoverageSource.displayName} 的解析覆盖约 ${sourceCoverageInfo(bestCoverageSource).value}%，${mostPendingSource.displayName} 仍有 ${formatNumberValue(Math.max(mostPendingSource.jobCount - sourceCoverageInfo(mostPendingSource).effectiveRecords, 0))} 个待补样本；因此薪资相关图表需要和解析率一起呈现，结论会更可信。若某来源待补比例较高，建议在正式分析中降低其薪资结论权重。`
      : fallback,
  };
});

function escapeHtml(value: unknown) {
  return String(value ?? '').replace(/[&<>"']/g, (char) => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;',
  })[char] || char);
}

function escapeMarkdown(value: unknown) {
  return String(value ?? '-').replace(/\|/g, '\\|').replace(/\r?\n/g, ' ');
}

function markdownTable(headers: string[], rows: Array<Array<string | number>>) {
  if (rows.length === 0) return '暂无数据。';
  const renderRow = (row: Array<string | number>) => `| ${row.map(escapeMarkdown).join(' | ')} |`;
  return [
    renderRow(headers),
    `| ${headers.map(() => '---').join(' | ')} |`,
    ...rows.map(renderRow),
  ].join('\n');
}

function buildReadableSummaryMarkdown() {
  const metricRows = [
    ['总岗位数', formatNumberValue(overview.value?.totalRows), '清洗后进入 Spark 指标层的岗位样本'],
    ['去重岗位 ID', formatNumberValue(overview.value?.distinctJobIds), '用于校验岗位明细唯一性'],
    ['薪资有效记录', formatNumberValue(overview.value?.salaryRecordCount), '可进入薪资趋势分析的样本'],
    ['AI 相关岗位', formatNumberValue(overview.value?.aiRelatedCount), `${formatRatioValue(overview.value?.aiRelatedCount, overview.value?.totalRows)} / 全部岗位`],
    ['LLM/AIGC 岗位', formatNumberValue(overview.value?.llmRelatedCount), `${formatRatioValue(overview.value?.llmRelatedCount, overview.value?.totalRows)} / 全部岗位`],
    ['应届友好岗位', formatNumberValue(overview.value?.freshGraduateFriendlyCount), `${formatRatioValue(overview.value?.freshGraduateFriendlyCount, overview.value?.totalRows)} / 全部岗位`],
  ];
  const cityRows = cities.value.slice(0, 8).map((item, index) => [
    index + 1,
    item.city,
    formatNumberValue(item.jobCount),
    formatSalaryValue(item.salaryAvgMean),
    formatSalaryValue(item.salaryAvgMedian),
    formatNumberValue(item.salaryRecordCount),
  ]);
  const categoryRows = categories.value.slice(0, 8).map((item, index) => [
    index + 1,
    item.displayName,
    formatNumberValue(item.jobCount),
    formatRatioValue(item.aiRelatedCount, item.jobCount),
    formatRatioValue(item.llmRelatedCount, item.jobCount),
    formatRatioValue(item.freshGraduateFriendlyCount, item.jobCount),
    formatSalaryValue(item.salaryAvgMean),
  ]);
  const skillRows = skills.value.slice(0, 12).map((item, index) => [
    index + 1,
    item.skill,
    formatNumberValue(item.skillCount),
  ]);
  const educationRows = education.value.map((item) => [
    item.displayName,
    formatNumberValue(item.jobCount),
    formatRatioValue(item.jobCount, overview.value?.totalRows),
    formatSalaryValue(item.salaryAvgMean),
  ]);
  const experienceRows = experience.value.map((item) => [
    item.displayName,
    formatNumberValue(item.jobCount),
    formatRatioValue(item.jobCount, overview.value?.totalRows),
    formatSalaryValue(item.salaryAvgMean),
  ]);
  const sourceRows = sources.value.map((item) => {
    const coverage = sourceCoverageInfo(item);
    const pending = Math.max(item.jobCount - coverage.effectiveRecords, 0);
    return [
      item.displayName,
      formatNumberValue(item.jobCount),
      coverage.isPending ? `待补充 ${formatNumberValue(pending)}` : `已解析 ${formatNumberValue(coverage.effectiveRecords)} / ${formatNumberValue(item.jobCount)} (${coverage.value}%)`,
      formatSalaryValue(item.salaryAvgMean),
    ];
  });
  const pairRows = skillPairs.value.slice(0, Math.min(skillTopN.value, 12)).map((item, index) => [
    index + 1,
    `${item.skillA} + ${item.skillB}`,
    formatNumberValue(item.pairCount),
  ]);

  return [
    '# 智岗洞察数据分析摘要',
    '',
    `- 导出时间：${exportTimeText()}`,
    `- 当前视图：${currentTabLabel.value}`,
    `- 当前图表：${chartKeysForTab(activeTab.value).join('、')}`,
    `- 指标同步时间：${formatDateTime(overview.value?.syncedAt)}`,
    '',
    '## 核心结论',
    '',
    ...analysisHighlights.value.map((item) => `- **${item.label}：${item.value}**。${item.detail}`),
    '',
    '## 核心指标',
    '',
    markdownTable(['指标', '数值', '说明'], metricRows),
    '',
    '## 城市机会 Top 8',
    '',
    markdownTable(['排名', '城市', '岗位数', '平均薪资', '薪资中位数', '薪资样本'], cityRows),
    '',
    '## 岗位类别 Top 8',
    '',
    markdownTable(['排名', '岗位方向', '岗位数', 'AI 占比', 'LLM 占比', '应届友好', '平均薪资'], categoryRows),
    '',
    '## 技能热度 Top 12',
    '',
    markdownTable(['排名', '技能', '出现次数'], skillRows),
    '',
    '## 学历要求',
    '',
    markdownTable(['学历', '岗位数', '占比', '平均薪资'], educationRows),
    '',
    '## 经验要求',
    '',
    markdownTable(['经验', '岗位数', '占比', '平均薪资'], experienceRows),
    '',
    '## 数据来源',
    '',
    markdownTable(['来源', '岗位数', '薪资解析状态', '平均薪资'], sourceRows),
    '',
    '## 技能共现',
    '',
    markdownTable(['排名', '技能组合', '共现次数'], pairRows),
    '',
  ].join('\n');
}

function extractVisibleChartCards() {
  const root = exportRoot.value ?? document.body;
  return Array.from(root.querySelectorAll<HTMLElement>('.chart-card-enhanced'))
    .filter((card) => {
      const rect = card.getBoundingClientRect();
      const style = window.getComputedStyle(card);
      return rect.width > 120 && rect.height > 120 && style.display !== 'none' && style.visibility !== 'hidden';
    })
    .map((card) => {
      const canvas = card.querySelector<HTMLCanvasElement>('canvas');
      let image = '';
      try {
        image = canvas?.toDataURL('image/png') || '';
      } catch {
        image = '';
      }
      return {
        title: card.querySelector<HTMLElement>('h2')?.textContent?.trim() || '可视化图表',
        subtitle: card.querySelector<HTMLElement>('p')?.textContent?.trim() || '',
        insight: card.querySelector<HTMLElement>('.chart-insight__brief')?.textContent?.trim() || '',
        detail: card.querySelector<HTMLElement>('.chart-detail__panel')?.textContent?.trim() || '',
        image,
      };
    })
    .filter((item) => item.image);
}

function buildVisualizationExportHtml(charts: Array<{ title: string; subtitle: string; insight: string; detail: string; image: string }>) {
  const metricCards = statCards.value.map((item) => `
    <article class="metric-card">
      <span>${escapeHtml(item.title)}</span>
      <strong>${escapeHtml(item.value)}</strong>
      <small>${escapeHtml(item.caption)}</small>
    </article>
  `).join('');
  const highlightCards = analysisHighlights.value.map((item) => `
    <article class="highlight-card">
      <span>${escapeHtml(item.label)}</span>
      <strong>${escapeHtml(item.value)}</strong>
      <p>${escapeHtml(item.detail)}</p>
    </article>
  `).join('');
  const chartCards = charts.map((chart, index) => `
    <section class="chart-card">
      <div class="chart-title">
        <span>图表 ${index + 1}</span>
        <h2>${escapeHtml(chart.title)}</h2>
        <p>${escapeHtml(chart.subtitle)}</p>
      </div>
      ${chart.insight ? `<p class="chart-insight-export">${escapeHtml(chart.insight)}</p>` : ''}
      ${chart.detail ? `<details class="chart-detail-export"><summary>查看深度解读</summary><p>${escapeHtml(chart.detail)}</p></details>` : ''}
      <img src="${chart.image}" alt="${escapeHtml(chart.title)}" />
    </section>
  `).join('');

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>智岗洞察-${escapeHtml(currentTabLabel.value)}可视化视图</title>
  <style>
    :root {
      color: #253044;
      background: #edf2f8;
      font-family: Inter, "HarmonyOS Sans SC", "Microsoft YaHei", system-ui, sans-serif;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      background:
        radial-gradient(circle at 8% 6%, rgba(102, 124, 240, 0.10), transparent 24%),
        linear-gradient(180deg, #f5f8fc 0%, #e9eff7 100%);
    }
    main {
      width: min(1180px, calc(100vw - 48px));
      margin: 0 auto;
      padding: 42px 0 54px;
    }
    header {
      padding: 28px;
      border: 1px solid rgba(155, 170, 195, 0.54);
      border-radius: 12px;
      background: linear-gradient(145deg, rgba(255,255,255,.70), rgba(226,235,248,.92));
      box-shadow: 12px 18px 34px rgba(105, 121, 146, 0.16), inset 0 1px 1px rgba(255,255,255,.82);
    }
    .eyebrow, .chart-title span {
      color: #667cf0;
      font-size: 12px;
      font-weight: 800;
      letter-spacing: 0;
      text-transform: uppercase;
    }
    h1 {
      margin: 10px 0 8px;
      font-size: 34px;
      line-height: 1.18;
    }
    header p, .chart-title p, .highlight-card p, .metric-card small {
      color: #728096;
      line-height: 1.7;
    }
    .grid {
      display: grid;
      gap: 14px;
      margin-top: 18px;
    }
    .metrics { grid-template-columns: repeat(5, minmax(0, 1fr)); }
    .highlights { grid-template-columns: repeat(3, minmax(0, 1fr)); }
    .metric-card, .highlight-card, .chart-card {
      border: 1px solid rgba(155, 170, 195, 0.48);
      border-radius: 10px;
      background: linear-gradient(145deg, rgba(255,255,255,.68), rgba(223,232,246,.92));
      box-shadow: 10px 14px 28px rgba(105, 121, 146, 0.14), inset 0 1px 1px rgba(255,255,255,.78);
    }
    .metric-card, .highlight-card { padding: 18px; }
    .metric-card span, .highlight-card span { display: block; color: #7b8798; font-size: 13px; font-weight: 700; }
    .metric-card strong, .highlight-card strong { display: block; margin-top: 8px; color: #273246; font-size: 28px; }
    .chart-card { margin-top: 18px; padding: 22px; page-break-inside: avoid; }
    .chart-title h2 { margin: 6px 0 4px; font-size: 22px; }
    .chart-insight-export {
      margin: 14px 0 0;
      padding: 10px 12px;
      color: #596579;
      line-height: 1.7;
      border: 1px solid rgba(102, 124, 240, 0.18);
      border-radius: 8px;
      background: rgba(231, 238, 249, 0.72);
    }
    .chart-detail-export {
      margin-top: 10px;
      color: #596579;
      font-size: 13px;
      line-height: 1.82;
    }
    .chart-detail-export summary {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 6px 11px;
      color: #b45309;
      font-size: 12px;
      font-weight: 800;
      list-style: none;
      border: 1px solid rgba(217, 119, 6, 0.24);
      border-radius: 999px;
      background: linear-gradient(135deg, rgba(245, 158, 11, 0.12), rgba(20, 184, 166, 0.08)), rgba(255, 247, 237, 0.74);
      cursor: pointer;
    }
    .chart-detail-export summary::before {
      width: 5px;
      height: 5px;
      content: '';
      border-radius: 50%;
      background: currentColor;
    }
    .chart-detail-export summary::-webkit-details-marker { display: none; }
    .chart-detail-export p {
      margin: 10px 0 0;
      padding: 12px 14px;
      border: 1px solid rgba(217, 119, 6, 0.18);
      border-radius: 8px;
      background: rgba(255, 247, 237, 0.62);
    }
    img {
      display: block;
      width: 100%;
      margin-top: 16px;
      border-radius: 8px;
      background: rgba(255,255,255,.62);
    }
    @media (max-width: 900px) {
      .metrics, .highlights { grid-template-columns: 1fr; }
      main { width: min(100vw - 28px, 1180px); padding-top: 24px; }
    }
  </style>
</head>
<body>
  <main>
    <header>
      <div class="eyebrow">Job Insight Export</div>
      <h1>智岗洞察 ${escapeHtml(currentTabLabel.value)}可视化视图</h1>
      <p>导出时间：${escapeHtml(exportTimeText())}；当前图表：${escapeHtml(chartKeysForTab(activeTab.value).join('、'))}。</p>
    </header>
    <section class="grid highlights">${highlightCards}</section>
    <section class="grid metrics">${metricCards}</section>
    ${chartCards}
  </main>
</body>
</html>`;
}

async function handleExportView() {
  if (!hasAnalysisData.value) {
    message.warning('请先加载分析数据后再导出视图');
    return;
  }

  exportingView.value = true;
  try {
    await nextTick();
    await new Promise((resolve) => window.setTimeout(resolve, 120));
    const charts = extractVisibleChartCards();
    if (charts.length === 0) {
      message.warning('当前页签还没有可导出的图表，请等待图表渲染完成后重试');
      return;
    }
    const filename = `job-insight-visual-${activeTab.value}-${exportDateToken()}.html`;
    downloadFile(filename, buildVisualizationExportHtml(charts), 'text/html;charset=utf-8');
    message.success(`已导出 ${charts.length} 张图表的可视化视图`);
  } catch (error) {
    message.error(getErrorMessage(error, '导出可视化视图失败'));
  } finally {
    exportingView.value = false;
  }
}

function handleExportSummary() {
  if (!hasAnalysisData.value) {
    message.warning('请先加载分析数据后再导出摘要');
    return;
  }

  const filename = `job-insight-summary-${activeTab.value}-${exportDateToken()}.md`;
  downloadFile(filename, buildReadableSummaryMarkdown(), 'text/markdown;charset=utf-8');
  message.success('分析摘要已导出为 Markdown');
}

async function loadData() {
  loading.value = true;
  try {
    const [overviewData, categoryData, cityData, skillData, educationData, experienceData, sourceData, pairData] = await Promise.all([
      getOverview(),
      getJobCategories(),
      getCitySalary(10),
      getSkills(18),
      getEducation(),
      getExperience(),
      getSources(),
      getSkillCooccurrence(skillTopN.value),
    ]);
    overview.value = overviewData;
    categories.value = categoryData;
    cities.value = cityData;
    skills.value = skillData;
    education.value = educationData;
    experience.value = experienceData;
    sources.value = sourceData;
    skillPairs.value = pairData;
    errorMessage.value = '';
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '分析数据加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

async function loadSkillPairs() {
  loading.value = true;
  try {
    skillPairs.value = await getSkillCooccurrence(skillTopN.value);
    errorMessage.value = '';
  } catch (error) {
    skillPairs.value = [];
    errorMessage.value = getErrorMessage(error, '技能共现数据加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

onMounted(loadData);

watch(
  () => route.query.tab,
  (tab) => {
    if (typeof tab === 'string' && allowedTabs.includes(tab)) {
      activeTab.value = tab;
    }
  },
);
</script>

<template>
  <div ref="exportRoot">
    <PageHeader title="数据分析中心" subtitle="围绕岗位类别、城市薪资、学历经验、技能画像与来源数据，展示 Spark 指标层的核心洞察。">
      <template #actions>
        <n-button
          secondary
          class="analysis-action-button analysis-action-button--view"
          :disabled="loading || !hasAnalysisData"
          :loading="exportingView"
          @click="handleExportView"
        >
          <template #icon>
            <FileImage :size="16" />
          </template>
          导出视图
        </n-button>
        <n-button
          secondary
          class="analysis-action-button analysis-action-button--export"
          :disabled="loading || !hasAnalysisData"
          @click="handleExportSummary"
        >
          <template #icon>
            <FileText :size="16" />
          </template>
          导出摘要
        </n-button>
        <n-button type="primary" :loading="loading" @click="loadData">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadData" />

    <section class="mb-5 grid grid-cols-1 gap-4 xl:grid-cols-3">
      <div v-for="item in analysisHighlights" :key="item.label" class="glass-panel rounded-lg p-5">
        <p class="text-xs font-medium text-muted">{{ item.label }}</p>
        <p class="mt-3 text-3xl font-semibold text-primary">{{ item.value }}</p>
        <p class="mt-3 text-sm leading-6 text-muted">{{ item.detail }}</p>
      </div>
    </section>

    <div class="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-5">
      <StatCard v-for="item in statCards" :key="item.title" v-bind="item" />
    </div>

    <n-tabs v-model:value="activeTab" class="mt-6" type="segment" animated>
      <n-tab-pane name="overview" tab="总览分析">
        <div class="grid grid-cols-1 gap-5 xl:grid-cols-2">
          <ChartCard title="岗位多指标平行坐标" subtitle="用一张图同时比较规模、AI/LLM 占比、应届友好与薪资水平" :loading="loading" @refresh="loadData">
            <BaseChart :option="categoryParallelOption" :loading="loading" :height="380" :empty="categories.length === 0" />
            <ChartInsight :brief="chartInsights.categoryParallel" :detail="chartInsightDetails.categoryParallel" />
          </ChartCard>
          <ChartCard title="城市薪资箱线图" subtitle="用最小值、分位估计、中位数与上沿展示城市薪资离散度" :loading="loading" @refresh="loadData">
            <BaseChart :option="citySalaryBoxplotOption" :loading="loading" :height="380" :empty="cities.length === 0" />
            <ChartInsight :brief="chartInsights.citySalaryBoxplot" :detail="chartInsightDetails.citySalaryBoxplot" />
          </ChartCard>
        </div>
      </n-tab-pane>

      <n-tab-pane name="city" tab="城市薪资分析">
        <div class="grid grid-cols-1 gap-5 xl:grid-cols-2">
          <ChartCard title="城市机会气泡图" subtitle="同时观察岗位规模、薪资水平与样本覆盖" :loading="loading" @refresh="loadData">
            <BaseChart :option="cityOpportunityScatterOption" :loading="loading" :height="360" :empty="cities.length === 0" />
            <ChartInsight :brief="chartInsights.cityOpportunityScatter" :detail="chartInsightDetails.cityOpportunityScatter" />
          </ChartCard>
          <ChartCard title="城市薪资曲线" subtitle="均薪与中位数对比" :loading="loading" @refresh="loadData">
            <BaseChart :option="salaryTrendOption" :loading="loading" :height="360" :empty="cities.length === 0" />
            <ChartInsight :brief="chartInsights.salaryTrend" :detail="chartInsightDetails.salaryTrend" />
          </ChartCard>
          <ChartCard title="城市岗位热度" subtitle="城市维度岗位数量 TopN" :loading="loading" @refresh="loadData">
            <BaseChart :option="cityBarOption" :loading="loading" :height="300" :empty="cities.length === 0" />
            <ChartInsight :brief="chartInsights.cityBar" :detail="chartInsightDetails.cityBar" />
          </ChartCard>
          <ChartCard title="城市机会流向" subtitle="岗位机会从城市流向薪资带，展示机会集中与薪资分层" :loading="loading" @refresh="loadData">
            <BaseChart :option="cityFlowSankeyOption" :loading="loading" :height="300" :empty="cities.length === 0" />
            <ChartInsight :brief="chartInsights.cityFlowSankey" :detail="chartInsightDetails.cityFlowSankey" />
          </ChartCard>
        </div>
      </n-tab-pane>

      <n-tab-pane name="category" tab="岗位类别分析">
        <div class="grid grid-cols-1 gap-5 xl:grid-cols-2">
          <ChartCard title="岗位类别与薪资结构" subtitle="岗位方向数量、AI/LLM 占比和薪资均值对照" :loading="loading" @refresh="loadData">
            <BaseChart :option="categoryStackOption" :loading="loading" :height="460" :empty="categories.length === 0" />
            <ChartInsight :brief="chartInsights.categoryStack" :detail="chartInsightDetails.categoryStack" />
          </ChartCard>
          <ChartCard title="岗位结构旭日图" subtitle="每个岗位方向继续拆成非 AI、AI 非 LLM 与 LLM/AIGC 三类信号" :loading="loading" @refresh="loadData">
            <BaseChart class="analysis-sunburst-zoom" :option="categorySunburstOption" :loading="loading" :height="460" :empty="categories.length === 0" />
            <ChartInsight :brief="chartInsights.categorySunburst" :detail="chartInsightDetails.categorySunburst" />
          </ChartCard>
        </div>
      </n-tab-pane>

      <n-tab-pane name="education" tab="学历经验分析">
        <div class="grid grid-cols-1 gap-5 xl:grid-cols-2">
          <ChartCard title="学历 x 经验交叉热力" subtitle="估算不同人群组合的机会密度" :loading="loading" @refresh="loadData">
            <BaseChart :option="educationExperienceHeatmapOption" :loading="loading" :empty="education.length === 0 || experience.length === 0" />
            <ChartInsight :brief="chartInsights.educationExperienceHeatmap" :detail="chartInsightDetails.educationExperienceHeatmap" />
          </ChartCard>
          <ChartCard title="学历要求占比" subtitle="本科、硕士、博士、大专与未知要求" :loading="loading" @refresh="loadData">
            <BaseChart :option="educationPieOption" :loading="loading" :empty="education.length === 0" />
            <ChartInsight :brief="chartInsights.educationPie" :detail="chartInsightDetails.educationPie" />
          </ChartCard>
          <ChartCard title="经验要求分布" subtitle="不同经验阶段的岗位数量与薪资变化" :loading="loading" @refresh="loadData">
            <BaseChart :option="experienceOption" :loading="loading" :empty="experience.length === 0" />
            <ChartInsight :brief="chartInsights.experience" :detail="chartInsightDetails.experience" />
          </ChartCard>
          <ChartCard title="学历门槛漏斗" subtitle="从全部学历口径到本科、硕士、博士门槛的机会收缩" :loading="loading" @refresh="loadData">
            <BaseChart :option="educationThresholdFunnelOption" :loading="loading" :empty="education.length === 0" />
            <ChartInsight :brief="chartInsights.educationThresholdFunnel" :detail="chartInsightDetails.educationThresholdFunnel" />
          </ChartCard>
        </div>
      </n-tab-pane>

      <n-tab-pane name="skills" tab="技能画像分析">
        <div class="grid min-w-0 grid-cols-1 gap-5 xl:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)]">
          <ChartCard title="技能能量条" subtitle="用重复符号表达技能频次强弱，适合快速识别核心技能栈" :loading="loading" @refresh="loadData">
            <BaseChart :option="skillPictorialOption" :loading="loading" :height="420" :empty="skills.length === 0" />
            <ChartInsight :brief="chartInsights.skillPictorial" :detail="chartInsightDetails.skillPictorial" />
          </ChartCard>
          <ChartCard title="技能共现网络" subtitle="技能关系网络，悬浮查看共现次数" :loading="loading" @refresh="loadSkillPairs">
            <template #default>
              <div class="mb-3 flex justify-end">
                <n-select v-model:value="skillTopN" size="small" class="w-32" :options="[{ label: 'Top 20', value: 20 }, { label: 'Top 30', value: 30 }, { label: 'Top 50', value: 50 }]" @update:value="loadSkillPairs" />
              </div>
              <BaseChart :option="skillCooccurrenceOption" :loading="loading" :height="380" :empty="skillPairs.length === 0" />
              <ChartInsight :brief="chartInsights.skillCooccurrence" :detail="chartInsightDetails.skillCooccurrence" />
            </template>
          </ChartCard>
        </div>
      </n-tab-pane>

      <n-tab-pane name="source" tab="数据来源分析">
        <div class="grid grid-cols-1 gap-5 xl:grid-cols-2">
          <ChartCard title="来源数据占比" subtitle="不同招聘数据来源的样本分布" :loading="loading" @refresh="loadData">
            <BaseChart :option="sourceOption" :loading="loading" :height="360" :empty="sources.length === 0" />
            <ChartInsight :brief="chartInsights.sourceDistribution" :detail="chartInsightDetails.sourceDistribution" />
          </ChartCard>
          <ChartCard title="来源薪资解析状态" subtitle="对比各来源已解析薪资与待补样本，避免把未公开薪资误读成 0%" :loading="loading" @refresh="loadData">
            <BaseChart :option="sourceSalaryParseOption" :loading="loading" :height="360" :empty="sources.length === 0" />
            <ChartInsight :brief="chartInsights.sourceSalaryParse" :detail="chartInsightDetails.sourceSalaryParse" />
          </ChartCard>
        </div>
      </n-tab-pane>
    </n-tabs>
  </div>
</template>

<style scoped>
.analysis-sunburst-zoom {
  transform: translateY(4px) scale(1.14);
  transform-origin: center center;
}
</style>
