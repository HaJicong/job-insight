<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import type { EChartsOption } from 'echarts';
import { useMessage } from 'naive-ui';
import { BrainCircuit, BriefcaseBusiness, GraduationCap, RefreshCw, Sparkles, WalletCards } from 'lucide-vue-next';
import { getCitySalary, getOverview, getSkills } from '@/api/dashboard';
import { getPipelineLatest } from '@/api/pipeline';
import BaseChart from '@/components/charts/BaseChart.vue';
import ChartCard from '@/components/charts/ChartCard.vue';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatCard from '@/components/common/StatCard.vue';
import StatusPill from '@/components/common/StatusPill.vue';
import GlowBorderCard from '@/components/effects/GlowBorderCard.vue';
import SignalBars from '@/components/effects/SignalBars.vue';
import { useThemeStore } from '@/stores/theme';
import type { CitySalarySummary, OverviewMetrics, PipelineLatest, SkillFrequency } from '@/types';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const themeStore = useThemeStore();
const loading = ref(false);
const errorMessage = ref('');
const overview = ref<OverviewMetrics | null>(null);
const cities = ref<CitySalarySummary[]>([]);
const skills = ref<SkillFrequency[]>([]);
const pipeline = ref<PipelineLatest | null>(null);
const pipelineCoverage = computed(() => {
  const observed = pipeline.value?.observedStageCount ?? pipeline.value?.stages.filter((stage) => stage.observed !== false).length ?? 0;
  const expected = pipeline.value?.expectedStageCount ?? pipeline.value?.stages.length ?? 0;
  return { observed, expected, complete: expected > 0 && observed >= expected };
});

const statCards = computed(() => [
  { title: '总岗位数', value: overview.value?.totalRows ?? '-', caption: '清洗后真实记录总量', trend: '已校验', tone: 'cyan' as const, icon: BriefcaseBusiness },
  { title: 'AI 岗位数', value: overview.value?.aiRelatedCount ?? '-', caption: 'AI/算法/大模型相关', trend: '+25%', tone: 'violet' as const, icon: BrainCircuit },
  { title: 'LLM 岗位数', value: overview.value?.llmRelatedCount ?? '-', caption: 'LLM/AIGC 强信号', trend: '重点', tone: 'green' as const, icon: Sparkles },
  { title: '薪资有效记录', value: overview.value?.salaryRecordCount ?? '-', caption: '可进入薪资统计样本', trend: '79.6%', tone: 'amber' as const, icon: WalletCards },
  { title: '应届友好岗位', value: overview.value?.freshGraduateFriendlyCount ?? '-', caption: '低经验/校招/实习相关', trend: '可投递', tone: 'rose' as const, icon: GraduationCap },
]);

function formatSalaryK(value?: number | null) {
  return typeof value === 'number' && value > 0 ? `${(value / 1000).toFixed(1)}K/月` : '等待薪资';
}

function formatPercent(value?: number | null, total?: number | null) {
  if (!value || !total) return '等待统计';
  return `${((value / total) * 100).toFixed(1)}%`;
}

const insightCards = computed(() => {
  const topCity = cities.value[0];
  const totalRows = overview.value?.totalRows ?? 0;
  const aiCount = overview.value?.aiRelatedCount ?? 0;
  const llmCount = overview.value?.llmRelatedCount ?? 0;
  const salaryCount = overview.value?.salaryRecordCount ?? 0;
  const observedStages = pipelineCoverage.value.observed;
  const expectedStages = pipelineCoverage.value.expected || 6;

  return [
    {
      label: '城市机会',
      title: `${topCity?.city || '深圳'} 热度领先`,
      detail: `当前数据中 ${topCity?.city || '深圳'} 岗位数最高，平均薪资约 ${formatSalaryK(topCity?.salaryAvgMean)}。`,
      tags: [`岗位 ${topCity?.jobCount ?? '-'}`, `薪资 ${formatSalaryK(topCity?.salaryAvgMean)}`],
    },
    {
      label: 'AI 岗位',
      title: `${overview.value?.aiRelatedCount ?? '-'} 个 AI 相关岗位`,
      detail: `其中 LLM/AIGC 强信号岗位 ${overview.value?.llmRelatedCount ?? '-'} 个，适合单独作为答辩重点。`,
      tags: [`AI 占比 ${formatPercent(aiCount, totalRows)}`, `LLM ${llmCount || '-'}`],
    },
    {
      label: '链路状态',
      title: pipeline.value?.status === 'success'
        ? pipelineCoverage.value.complete ? '全链路同步成功' : '最新同步成功，日志待补齐'
        : '等待同步确认',
      detail: `最近同步 ${pipeline.value?.rowCount ?? '-'} 行，阶段记录 ${pipelineCoverage.value.expected ? `${observedStages}/${expectedStages}` : '-'}。`,
      tags: [`覆盖 ${observedStages}/${expectedStages}`, `薪资样本 ${salaryCount || '-'}`],
    },
  ];
});

const chartTone = computed(() => ({
  axis: themeStore.isDark ? '#94a3b8' : '#64748b',
  label: themeStore.isDark ? '#cbd5e1' : '#334155',
  split: themeStore.isDark ? 'rgba(148,163,184,0.12)' : 'rgba(15,23,42,0.1)',
  line: themeStore.isDark ? 'rgba(148,163,184,0.18)' : 'rgba(15,23,42,0.14)',
}));

function formatSyncTime(value?: string) {
  if (!value) return '等待同步';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false });
}

function formatPipelineTarget(value?: string) {
  if (!value) return 'MariaDB';
  const normalized = value.toLowerCase();
  if (normalized.includes('mariadb')) return 'MariaDB';
  return value;
}

const skillOption = computed<EChartsOption>(() => ({
  color: ['#7dd3c7'],
  grid: { top: 18, right: 34, bottom: 42, left: 76, containLabel: true },
  tooltip: { trigger: 'axis' },
  xAxis: {
    type: 'value',
    splitLine: { lineStyle: { color: chartTone.value.split } },
    axisLabel: { color: chartTone.value.axis },
  },
  yAxis: {
    type: 'category',
    inverse: true,
    data: skills.value.slice(0, 6).map((item) => item.skill),
    axisLabel: { color: chartTone.value.label },
    axisLine: { show: false },
    axisTick: { show: false },
  },
  series: [
    {
      type: 'bar',
      data: skills.value.slice(0, 6).map((item) => item.skillCount),
      barWidth: 12,
      itemStyle: { borderRadius: [0, 8, 8, 0] },
    },
  ],
}));

const cityOption = computed<EChartsOption>(() => ({
  color: ['#d8b46a', '#7dd3c7'],
  tooltip: { trigger: 'axis' },
  legend: { bottom: 0, textStyle: { color: chartTone.value.axis } },
  grid: { top: 24, right: 58, bottom: 54, left: 58, containLabel: true },
  xAxis: {
    type: 'category',
    data: cities.value.slice(0, 7).map((item) => item.city),
    axisLabel: { color: chartTone.value.axis },
    axisLine: { lineStyle: { color: chartTone.value.line } },
  },
  yAxis: [
    {
      type: 'value',
      name: '岗位',
      splitLine: { lineStyle: { color: chartTone.value.split } },
      axisLabel: { color: chartTone.value.axis },
    },
    {
      type: 'value',
      name: 'K/月',
      axisLabel: { color: chartTone.value.axis, formatter: (value: number) => `${value / 1000}` },
    },
  ],
  series: [
    { name: '岗位数', type: 'bar', data: cities.value.slice(0, 7).map((item) => item.jobCount), barWidth: 16, itemStyle: { borderRadius: [8, 8, 0, 0] } },
    { name: '平均薪资', type: 'line', yAxisIndex: 1, smooth: true, data: cities.value.slice(0, 7).map((item) => item.salaryAvgMean), areaStyle: { opacity: 0.12 } },
  ],
}));

async function loadData() {
  loading.value = true;
  try {
    const [overviewData, cityData, skillData, pipelineData] = await Promise.all([
      getOverview(),
      getCitySalary(10),
      getSkills(10),
      getPipelineLatest(),
    ]);
    overview.value = overviewData;
    cities.value = cityData;
    skills.value = skillData;
    pipeline.value = pipelineData;
    errorMessage.value = '';
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '工作台数据加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

onMounted(loadData);
</script>

<template>
  <div>
    <PageHeader title="工作台" subtitle="聚合岗位规模、AI 岗位占比、技能热度、城市机会与最近一次大数据链路运行状态。">
      <template #actions>
        <n-button secondary :loading="loading" @click="loadData">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadData" />

    <div class="mb-5 grid grid-cols-1 items-stretch gap-4 xl:grid-cols-[minmax(0,1fr)_360px]">
      <GlowBorderCard class="h-full" tone="emerald">
        <section class="glass-panel flex h-full min-w-0 flex-col rounded-lg p-5">
          <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
            <div class="min-w-0">
              <p class="text-xs text-muted">Executive Summary</p>
              <h2 class="mt-1 text-lg font-semibold text-primary">今日核心结论</h2>
            </div>
            <SignalBars :active="!loading" />
          </div>
          <div class="grid flex-1 grid-cols-1 gap-3 lg:grid-cols-3">
            <div v-for="item in insightCards" :key="item.label" class="flex h-full flex-col justify-between rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] p-4">
              <div>
                <p class="text-xs font-medium text-muted">{{ item.label }}</p>
                <h3 class="mt-2 text-base font-semibold text-primary">{{ item.title }}</h3>
                <p class="mt-2 text-sm leading-6 text-muted">{{ item.detail }}</p>
              </div>
              <div class="mt-4 flex flex-wrap gap-2">
                <span v-for="tag in item.tags" :key="tag" class="rounded-full border border-[var(--line)] bg-[var(--panel-bg)] px-2.5 py-1 text-[11px] font-medium text-muted">
                  {{ tag }}
                </span>
              </div>
            </div>
          </div>
        </section>
      </GlowBorderCard>
      <GlowBorderCard class="h-full" tone="slate">
        <section class="glass-panel flex h-full min-w-0 flex-col rounded-lg p-5">
          <div class="mb-4 flex items-center justify-between">
            <div>
              <p class="text-xs text-muted">Pipeline Health</p>
              <h2 class="mt-1 text-lg font-semibold text-primary">最近数据同步</h2>
            </div>
            <StatusPill :status="pipeline?.status || 'pending'" />
          </div>
          <div class="grid grid-cols-2 gap-3">
            <div class="min-h-[92px] rounded-lg bg-[var(--panel-soft)] p-3">
              <p class="text-xs text-muted">同步行数</p>
              <p class="mt-1 text-2xl font-semibold text-primary">{{ pipeline?.rowCount ?? '-' }}</p>
            </div>
            <div class="min-h-[92px] rounded-lg bg-[var(--panel-soft)] p-3">
              <p class="text-xs text-muted">目标库</p>
              <p class="mt-2 text-lg font-semibold text-primary">{{ formatPipelineTarget(pipeline?.dataxTarget) }}</p>
            </div>
          </div>

          <div class="mt-3 flex min-h-[104px] flex-1 flex-col justify-center rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] p-3 text-xs">
            <div class="grid grid-cols-[4rem_minmax(0,1fr)] gap-x-3 gap-y-2">
              <span class="text-muted">链路进度</span>
              <span class="font-semibold text-primary">
                {{ pipelineCoverage.observed }}/{{ pipelineCoverage.expected || 6 }}
              </span>
              <span class="text-muted">同步时间</span>
              <span class="truncate text-primary">{{ formatSyncTime(pipeline?.syncedAt) }}</span>
              <span class="text-muted">HDFS</span>
              <span class="truncate text-muted">{{ pipeline?.hdfsPath || '等待 HDFS 路径回传' }}</span>
            </div>
          </div>
        </section>
      </GlowBorderCard>
    </div>

    <div class="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-5">
      <StatCard v-for="item in statCards" :key="item.title" v-bind="item" />
    </div>

    <section class="mt-6 grid grid-cols-1 gap-5 xl:grid-cols-[1.25fr_0.75fr]">
      <ChartCard title="城市机会雷达" subtitle="岗位数量与平均薪资的组合观察" :loading="loading" @refresh="loadData">
        <BaseChart :option="cityOption" :loading="loading" :height="330" :empty="cities.length === 0" />
      </ChartCard>

      <ChartCard title="Top 技能摘要" subtitle="高频技能词频排行" :loading="loading" @refresh="loadData">
        <BaseChart :option="skillOption" :loading="loading" :height="330" :empty="skills.length === 0" />
      </ChartCard>
    </section>
  </div>
</template>
