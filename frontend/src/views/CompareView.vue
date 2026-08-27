<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import type { EChartsOption } from 'echarts';
import { useMessage } from 'naive-ui';
import { GitCompareArrows, RefreshCw } from 'lucide-vue-next';
import { compareMetrics } from '@/api/compare';
import { getCitySalary, getEducation, getExperience, getJobCategories } from '@/api/dashboard';
import BaseChart from '@/components/charts/BaseChart.vue';
import ChartCard from '@/components/charts/ChartCard.vue';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import { useThemeStore } from '@/stores/theme';
import type { CategorySummary, CitySalarySummary, CompareDimension, CompareItem, DimensionSummary } from '@/types';
import { compareLabel, formatSalary } from '@/utils/format';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const route = useRoute();
const themeStore = useThemeStore();
const loading = ref(false);
const optionLoading = ref(false);
const errorMessage = ref('');
const dimension = ref<CompareDimension>('city');
const selectedItems = ref<string[]>([]);
const compareRows = ref<CompareItem[]>([]);
const categories = ref<CategorySummary[]>([]);
const cities = ref<CitySalarySummary[]>([]);
const education = ref<DimensionSummary[]>([]);
const experience = ref<DimensionSummary[]>([]);

const dimensionOptions = [
  { label: '城市', value: 'city' },
  { label: '岗位类别', value: 'jobCategory' },
  { label: '学历', value: 'educationLevel' },
  { label: '经验', value: 'experienceBucket' },
] satisfies Array<{ label: string; value: CompareDimension }>;

const compareChartTheme = computed(() =>
  themeStore.isDark
    ? {
        radarColors: ['#5eead4', '#a78bfa', '#fb7185', '#fbbf24'],
        radarLabel: '#cbd5e1',
        radarMuted: '#a7b3c7',
        radarLine: 'rgba(203,213,225,0.22)',
        radarArea: ['rgba(94,234,212,0.06)', 'rgba(167,139,250,0.04)'],
      }
    : {
        radarColors: ['#0f766e', '#6d5bd0', '#be185d', '#b45309'],
        radarLabel: '#334155',
        radarMuted: '#64748b',
        radarLine: 'rgba(71,85,105,0.2)',
        radarArea: ['rgba(15,118,110,0.05)', 'rgba(109,91,208,0.035)'],
      },
);

function isCompareDimension(value: unknown): value is CompareDimension {
  return value === 'city' || value === 'jobCategory' || value === 'educationLevel' || value === 'experienceBucket';
}

function routeItems(): string[] {
  const raw = route.query.items;
  if (Array.isArray(raw)) return raw.filter((item): item is string => typeof item === 'string').slice(0, 4);
  if (typeof raw === 'string') return raw.split(',').map((item) => item.trim()).filter(Boolean).slice(0, 4);
  return [];
}

const objectOptions = computed(() => {
  if (dimension.value === 'city') return cities.value.map((item) => ({ label: item.city, value: item.city }));
  if (dimension.value === 'jobCategory') return categories.value.map((item) => ({ label: item.displayName, value: item.jobCategory }));
  if (dimension.value === 'educationLevel') return education.value.map((item) => ({ label: item.displayName, value: item.key }));
  return experience.value.map((item) => ({ label: item.displayName, value: item.key }));
});

const barOption = computed<EChartsOption>(() => ({
  color: ['#7dd3c7', '#f2c96d'],
  tooltip: { trigger: 'axis' },
  legend: { bottom: 0, textStyle: { color: '#8e9bad' } },
  grid: { top: 22, right: 64, bottom: 58, left: 58, containLabel: true },
  xAxis: {
    type: 'category',
    data: compareRows.value.map((item) => item.label),
    axisLabel: { color: '#8e9bad', hideOverlap: true, margin: 14 },
    axisLine: { lineStyle: { color: 'rgba(148,163,184,0.36)' } },
  },
  yAxis: [
    {
      type: 'value',
      axisLabel: { color: '#8e9bad', margin: 10 },
      splitLine: { lineStyle: { color: 'rgba(148,163,184,0.12)' } },
    },
    {
      type: 'value',
      axisLabel: { color: '#f2c96d', formatter: '{value}K', margin: 10 },
      splitLine: { show: false },
    },
  ],
  series: [
    { name: '岗位数', type: 'bar', data: compareRows.value.map((item) => item.jobCount), barWidth: 18, itemStyle: { borderRadius: [8, 8, 0, 0] } },
    {
      name: '平均薪资(K/月)',
      type: 'line',
      yAxisIndex: 1,
      smooth: true,
      data: compareRows.value.map((item) => Number((item.salaryAvgMean / 1000).toFixed(1))),
      symbolSize: 8,
      lineStyle: { width: 3 },
    },
  ],
}));

const radarMax = computed(() => {
  const maxJob = Math.max(...compareRows.value.map((item) => item.jobCount), 1);
  const maxSalary = Math.max(...compareRows.value.map((item) => item.salaryAvgMean / 1000), 1);
  const maxAi = Math.max(...compareRows.value.map((item) => item.aiRelatedCount), 1);
  const maxLlm = Math.max(...compareRows.value.map((item) => item.llmRelatedCount), 1);
  const maxFresh = Math.max(...compareRows.value.map((item) => item.freshGraduateFriendlyCount), 1);
  return { maxJob, maxSalary, maxAi, maxLlm, maxFresh };
});

const radarOption = computed<EChartsOption>(() => ({
  color: compareChartTheme.value.radarColors,
  tooltip: { trigger: 'item' },
  legend: {
    bottom: 0,
    itemWidth: 16,
    itemHeight: 9,
    textStyle: { color: compareChartTheme.value.radarMuted, fontWeight: 500 },
  },
  radar: {
    radius: '64%',
    center: ['50%', '48%'],
    indicator: [
      { name: '岗位数', max: radarMax.value.maxJob },
      { name: '均薪K', max: radarMax.value.maxSalary },
      { name: 'AI', max: radarMax.value.maxAi },
      { name: 'LLM', max: radarMax.value.maxLlm },
      { name: '应届友好', max: radarMax.value.maxFresh },
    ],
    axisName: { color: compareChartTheme.value.radarLabel, fontSize: 12, fontWeight: 500 },
    axisLine: { lineStyle: { color: compareChartTheme.value.radarLine } },
    splitLine: { lineStyle: { color: compareChartTheme.value.radarLine } },
    splitArea: { areaStyle: { color: compareChartTheme.value.radarArea } },
  },
  series: [
    {
      type: 'radar',
      symbolSize: 7,
      lineStyle: { width: 2.5 },
      areaStyle: { opacity: 0.06 },
      emphasis: { lineStyle: { width: 3.5 }, areaStyle: { opacity: 0.12 } },
      data: compareRows.value.map((item) => ({
        name: item.label,
        value: [item.jobCount, item.salaryAvgMean / 1000, item.aiRelatedCount, item.llmRelatedCount, item.freshGraduateFriendlyCount],
      })),
    },
  ],
}));

async function loadOptions() {
  optionLoading.value = true;
  try {
    const [cityData, categoryData, educationData, experienceData] = await Promise.all([getCitySalary(20), getJobCategories(), getEducation(), getExperience()]);
    cities.value = cityData;
    categories.value = categoryData;
    education.value = educationData;
    experience.value = experienceData;
    const requestedItems = routeItems();
    selectedItems.value = requestedItems.length >= 2 ? requestedItems : objectOptions.value.slice(0, 3).map((item) => item.value);
    await loadCompare();
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '对比选项加载失败');
    message.error(errorMessage.value);
  } finally {
    optionLoading.value = false;
  }
}

async function loadCompare() {
  if (selectedItems.value.length < 2) {
    compareRows.value = [];
    return;
  }
  loading.value = true;
  try {
    compareRows.value = await compareMetrics(dimension.value, selectedItems.value.slice(0, 4));
    errorMessage.value = '';
  } catch (error) {
    compareRows.value = [];
    errorMessage.value = getErrorMessage(error, '对比分析加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

watch(dimension, () => {
  selectedItems.value = objectOptions.value.slice(0, 3).map((item) => item.value);
  void loadCompare();
});

onMounted(loadOptions);

if (isCompareDimension(route.query.dimension)) {
  dimension.value = route.query.dimension;
}
</script>

<template>
  <div>
    <PageHeader title="对比分析" subtitle="城市、岗位类别、学历、经验维度的横向指标对照。">
      <template #actions>
        <n-button type="primary" :loading="loading || optionLoading" @click="loadCompare">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新对比
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadCompare" />

    <section class="glass-panel mb-6 rounded-lg p-5">
      <div class="grid grid-cols-1 items-end gap-4 lg:grid-cols-[220px_1fr_auto]">
        <n-form-item label="对比维度" :show-feedback="false">
          <n-select v-model:value="dimension" :options="dimensionOptions" />
        </n-form-item>
        <n-form-item label="对比对象（2-4 个）" :show-feedback="false">
          <n-select v-model:value="selectedItems" multiple filterable :max-tag-count="4" :max-tag-text-length="12" :options="objectOptions" />
        </n-form-item>
        <n-button type="primary" :disabled="selectedItems.length < 2" :loading="loading" @click="loadCompare">
          <template #icon>
            <GitCompareArrows :size="16" />
          </template>
          对比
        </n-button>
      </div>
    </section>

    <EmptyState v-if="!loading && compareRows.length === 0" title="暂无对比数据" description="请选择 2-4 个对象，或等待后端指标表补齐。" />

    <div v-else class="space-y-6">
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <section v-for="item in compareRows" :key="item.key" class="glass-panel card-hover rounded-lg p-5">
          <p class="truncate text-sm text-muted">{{ compareLabel(dimension, item.key) }}</p>
          <p class="mt-3 text-3xl font-semibold text-primary">{{ item.jobCount }}</p>
          <div class="premium-divider my-4"></div>
          <div class="grid grid-cols-2 gap-3 text-xs">
            <span class="text-muted">均薪</span><span class="text-right font-semibold text-amber-100">{{ formatSalary(item.salaryAvgMean) }}</span>
            <span class="text-muted">中位数</span><span class="text-right font-semibold text-secondary">{{ formatSalary(item.salaryAvgMedian) }}</span>
            <span class="text-muted">AI</span><span class="text-right font-semibold text-emerald-100">{{ item.aiRelatedCount }}</span>
            <span class="text-muted">LLM</span><span class="compare-llm-value text-right font-semibold">{{ item.llmRelatedCount }}</span>
          </div>
        </section>
      </div>

      <div class="grid grid-cols-1 gap-5 xl:grid-cols-2">
        <ChartCard title="岗位数 / 平均薪资" subtitle="规模与薪资强度对照" :loading="loading" @refresh="loadCompare">
          <BaseChart :option="barOption" :loading="loading" :empty="compareRows.length === 0" />
        </ChartCard>
        <ChartCard title="综合雷达图" subtitle="岗位数、薪资、AI、LLM、应届友好" :loading="loading" @refresh="loadCompare">
          <BaseChart :option="radarOption" :loading="loading" :empty="compareRows.length === 0" />
        </ChartCard>
      </div>
    </div>
  </div>
</template>

<style scoped>
.compare-llm-value {
  color: var(--compare-llm-value);
  text-shadow: var(--compare-llm-shadow);
}

:global(:root[data-theme='dark']) {
  --compare-llm-value: #fda4af;
  --compare-llm-shadow: 0 0 12px rgba(244, 63, 94, 0.18);
}

:global(:root[data-theme='light']) {
  --compare-llm-value: #be123c;
  --compare-llm-shadow: none;
}
</style>
