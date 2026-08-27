<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import type { EChartsOption } from 'echarts';
import { AlertTriangle, BrainCircuit, Database, RefreshCw, ShieldCheck, Sparkles } from 'lucide-vue-next';
import { useMessage } from 'naive-ui';
import { buildQualityIssues, getDataQualitySummary } from '@/api/quality';
import BaseChart from '@/components/charts/BaseChart.vue';
import ChartCard from '@/components/charts/ChartCard.vue';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatCard from '@/components/common/StatCard.vue';
import StatusPill from '@/components/common/StatusPill.vue';
import { useThemeStore } from '@/stores/theme';
import type { DataQualityMetric, QualityIssue } from '@/types';
import { formatNumber, formatPercent } from '@/utils/format';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const themeStore = useThemeStore();
const loading = ref(false);
const errorMessage = ref('');
const quality = ref<DataQualityMetric | null>(null);
const issues = ref<QualityIssue[]>([]);

const statCards = computed(() => [
  { title: '总数据量', value: quality.value?.totalRows ?? '-', caption: 'clean 明细层记录数', tone: 'cyan' as const, icon: Database },
  { title: '去重后岗位数', value: quality.value?.distinctJobIds ?? '-', caption: '稳定 job_id 数量', tone: 'green' as const, icon: ShieldCheck },
  { title: '重复数', value: quality.value?.duplicateCount ?? '-', caption: 'total - distinct', tone: 'amber' as const, icon: AlertTriangle },
  { title: 'AI 标志数量', value: quality.value?.aiRelatedCount ?? '-', caption: 'AI related jobs', tone: 'violet' as const, icon: BrainCircuit },
  { title: 'LLM 标志数量', value: quality.value?.llmRelatedCount ?? '-', caption: 'LLM/AIGC strong signal', tone: 'rose' as const, icon: Sparkles },
]);

const chartTone = computed(() => ({
  label: themeStore.isDark ? '#d4dbe5' : '#334155',
  muted: themeStore.isDark ? '#8e9bad' : '#64748b',
}));

const scoreOption = computed<EChartsOption>(() => ({
  color: ['#7dd3c7', 'rgba(148,163,184,0.16)'],
  tooltip: { trigger: 'item' },
  series: [
    {
      name: '数据质量',
      type: 'pie',
      radius: ['62%', '78%'],
      center: ['50%', '50%'],
      silent: true,
      label: { show: false },
      data: [
        { name: '质量评分', value: quality.value?.qualityScore ?? 0 },
        { name: '待优化', value: Math.max(100 - (quality.value?.qualityScore ?? 0), 0) },
      ],
    },
  ],
  graphic: [
    {
      type: 'text',
      left: 'center',
      top: '42%',
      style: {
        text: `${Math.round(quality.value?.qualityScore ?? 0)}`,
        fill: chartTone.value.label,
        fontSize: 42,
        fontWeight: 700,
      },
    },
    {
      type: 'text',
      left: 'center',
      top: '59%',
      style: {
        text: 'Quality Score',
        fill: chartTone.value.muted,
        fontSize: 13,
      },
    },
  ],
}));

const missingOption = computed<EChartsOption>(() => ({
  color: ['#d8b46a'],
  tooltip: { trigger: 'axis' },
  grid: { top: 18, right: 18, bottom: 28, left: 56 },
  xAxis: {
    type: 'category',
    data: ['城市', '学历', '经验', 'Skills'],
    axisLabel: { color: chartTone.value.muted },
  },
  yAxis: {
    type: 'value',
    splitLine: { lineStyle: { color: 'rgba(148,163,184,0.12)' } },
    axisLabel: { color: chartTone.value.muted },
  },
  series: [
    {
      type: 'bar',
      name: '缺失/为空',
      barWidth: 18,
      data: [
        quality.value?.cityMissingCount ?? 0,
        quality.value?.educationMissingCount ?? 0,
        quality.value?.experienceMissingCount ?? 0,
        quality.value?.skillsEmptyCount ?? 0,
      ],
      itemStyle: { borderRadius: [8, 8, 0, 0] },
    },
  ],
}));

async function loadData() {
  loading.value = true;
  try {
    const metric = await getDataQualitySummary();
    quality.value = metric;
    issues.value = buildQualityIssues(metric);
    errorMessage.value = '';
  } catch (error) {
    quality.value = null;
    issues.value = [];
    errorMessage.value = getErrorMessage(error, '数据质量指标加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

onMounted(loadData);
</script>

<template>
  <div>
    <PageHeader title="数据质量中心" subtitle="清洗结果、缺失情况与指标可用性状态。">
      <template #actions>
        <n-button type="primary" :loading="loading" @click="loadData">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadData" />

    <div class="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-5">
      <StatCard v-for="item in statCards" :key="item.title" v-bind="item" />
    </div>

    <section class="mt-6 grid grid-cols-1 gap-5 xl:grid-cols-[0.8fr_1.2fr]">
      <ChartCard title="质量评分" subtitle="综合薪资解析、缺失字段和重复记录" :loading="loading" @refresh="loadData">
        <div class="flex flex-col gap-6 lg:flex-row lg:items-center">
          <BaseChart :option="scoreOption" :height="270" :loading="loading" :empty="!quality" />
          <div class="w-full space-y-4 lg:min-w-[220px]">
            <StatusPill v-if="quality" :status="quality.status === 'risk' ? 'failed' : quality.status === 'warning' ? 'warning' : 'success'" :label="quality.status === 'excellent' ? '优秀' : quality.status === 'good' ? '良好' : quality.status === 'warning' ? '需关注' : '风险'" />
            <div>
              <p class="text-xs text-muted">薪资解析成功率</p>
              <n-progress type="line" :percentage="Math.round((quality?.salaryParseRate || 0) * 100)" :height="10" :border-radius="8" :fill-border-radius="8" />
              <p class="mt-1 text-sm font-semibold text-primary">{{ formatPercent(quality?.salaryParseRate || 0) }}</p>
            </div>
            <div>
              <p class="text-xs text-muted">去重完整度</p>
              <n-progress type="line" :percentage="quality ? Math.round((quality.distinctJobIds / Math.max(quality.totalRows, 1)) * 100) : 0" :height="10" :border-radius="8" :fill-border-radius="8" />
              <p class="mt-1 text-sm font-semibold text-primary">{{ quality ? formatPercent(quality.distinctJobIds / Math.max(quality.totalRows, 1)) : '-' }}</p>
            </div>
          </div>
        </div>
      </ChartCard>

      <ChartCard title="缺失与异常分布" subtitle="城市、学历、经验、skills 空值情况" :loading="loading" @refresh="loadData">
        <BaseChart :option="missingOption" :height="270" :loading="loading" :empty="!quality" />
      </ChartCard>
    </section>

    <section class="glass-panel mt-6 rounded-lg p-5">
      <div class="mb-4 flex items-center justify-between">
        <h2 class="text-lg font-semibold text-primary">异常项列表</h2>
        <span class="text-sm text-muted">Synced: {{ quality?.syncedAt || '-' }}</span>
      </div>
      <div class="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-5">
        <div v-for="issue in issues" :key="issue.key" class="rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] p-4">
          <div class="mb-3 flex items-center justify-between">
            <p class="text-sm font-medium text-secondary">{{ issue.label }}</p>
            <StatusPill :status="issue.severity === 'high' ? 'failed' : issue.severity === 'medium' ? 'warning' : 'success'" :label="issue.severity === 'low' ? '正常' : issue.severity === 'medium' ? '关注' : '高风险'" />
          </div>
          <p class="text-2xl font-semibold text-primary">{{ formatNumber(issue.count) }}</p>
          <p class="mt-2 truncate text-xs text-muted">{{ issue.suggestion }}</p>
        </div>
      </div>
    </section>
  </div>
</template>
