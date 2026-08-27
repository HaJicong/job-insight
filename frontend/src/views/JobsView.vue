<script setup lang="ts">
import { computed, h, onMounted, reactive, ref } from 'vue';
import { useRoute } from 'vue-router';
import type { DataTableColumns } from 'naive-ui';
import { useMessage } from 'naive-ui';
import { Filter, RefreshCw, RotateCcw, Search } from 'lucide-vue-next';
import { getCitySalary, getEducation, getJobCategories } from '@/api/dashboard';
import { getJobDetails } from '@/api/jobs';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatusPill from '@/components/common/StatusPill.vue';
import type { CategorySummary, CitySalarySummary, DimensionSummary, JobDetail, JobQuery, PageResult } from '@/types';
import { categoryLabel, educationLabel, formatSalary } from '@/utils/format';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const route = useRoute();
const loading = ref(false);
const errorMessage = ref('');
const drawerVisible = ref(false);
const selectedJob = ref<JobDetail | null>(null);
const pageResult = ref<PageResult<JobDetail>>({ records: [], page: 1, pageSize: 10, total: 0 });
const categories = ref<CategorySummary[]>([]);
const cities = ref<CitySalarySummary[]>([]);
const education = ref<DimensionSummary[]>([]);

const query = reactive<JobQuery>({
  page: 1,
  pageSize: 10,
  keyword: '',
  city: null,
  jobCategory: null,
  educationLevel: null,
  salaryMin: null,
  salaryMax: null,
  aiRelated: null,
  llmRelated: null,
  freshGraduateFriendly: null,
});

function queryBool(value: unknown): boolean | null {
  if (value === 'true' || value === '1' || value === true) return true;
  if (value === 'false' || value === '0' || value === false) return false;
  return null;
}

function queryNumber(value: unknown): number | null {
  if (typeof value !== 'string' && typeof value !== 'number') return null;
  const numeric = Number(value);
  return Number.isFinite(numeric) ? numeric : null;
}

function applyRouteFilters() {
  Object.assign(query, {
    keyword: typeof route.query.keyword === 'string' ? route.query.keyword : query.keyword,
    city: typeof route.query.city === 'string' ? route.query.city : query.city,
    jobCategory: typeof route.query.jobCategory === 'string' ? route.query.jobCategory : query.jobCategory,
    educationLevel: typeof route.query.educationLevel === 'string' ? route.query.educationLevel : query.educationLevel,
    salaryMin: queryNumber(route.query.salaryMin) ?? query.salaryMin,
    salaryMax: queryNumber(route.query.salaryMax) ?? query.salaryMax,
    aiRelated: queryBool(route.query.aiRelated) ?? query.aiRelated,
    llmRelated: queryBool(route.query.llmRelated) ?? query.llmRelated,
    freshGraduateFriendly: queryBool(route.query.freshGraduateFriendly) ?? query.freshGraduateFriendly,
  });
}

const categoryOptions = computed(() => categories.value.map((item) => ({ label: item.displayName || categoryLabel(item.jobCategory), value: item.jobCategory })));
const cityOptions = computed(() => cities.value.map((item) => ({ label: item.city, value: item.city })));
const educationOptions = computed(() => education.value.map((item) => ({ label: item.displayName || educationLabel(item.key), value: item.key })));

const boolOptions = [
  { label: '是', value: true },
  { label: '否', value: false },
];

interface JobContentSection {
  title: string;
  text: string;
}

const jobContentSections = computed<JobContentSection[]>(() => {
  if (!selectedJob.value) return [];
  return buildJobContentSections(selectedJob.value);
});

function buildJobContentSections(job: JobDetail): JobContentSection[] {
  const description = cleanContent(job.descriptionCleaned);
  const requirement = stripSectionLabel(cleanContent(job.requirementText), 'requirement');
  let responsibility = cleanContent(job.responsibilityText);

  if (requirement) {
    responsibility = removeRequirementPart(responsibility, requirement);
  }
  responsibility = stripSectionLabel(responsibility, 'responsibility');

  const hasSplitContent = Boolean(responsibility || requirement);
  const descriptionAddsValue =
    description &&
    !sameContent(description, responsibility) &&
    !sameContent(description, requirement) &&
    !contentCoveredBy(description, [responsibility, requirement]);

  const sections: JobContentSection[] = [];
  if (responsibility) {
    sections.push({ title: '岗位职责', text: formatContent(responsibility) });
  }
  if (requirement && !sameContent(requirement, responsibility)) {
    sections.push({ title: '任职要求', text: formatContent(requirement) });
  }
  if (!hasSplitContent && description) {
    sections.push({ title: '岗位描述', text: formatContent(stripSectionLabel(description, 'description')) });
  } else if (descriptionAddsValue) {
    sections.push({ title: '补充描述', text: formatContent(stripSectionLabel(description, 'description')) });
  }
  return sections.filter((section) => section.text);
}

function cleanContent(value?: string): string {
  return (value || '').replace(/\r/g, '').replace(/[ \t]+/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
}

function removeRequirementPart(text: string, requirement: string): string {
  if (!text) return '';
  let result = text;
  if (requirement && result.includes(requirement)) {
    result = result.replace(requirement, '');
  }
  const markerIndex = result.search(/任职要求|任职资格|岗位要求|职位要求/);
  if (markerIndex >= 0 && requirement) {
    result = result.slice(0, markerIndex);
  }
  return result.replace(/[;；,，\s]+$/g, '').trim();
}

function stripSectionLabel(text: string, type: 'description' | 'responsibility' | 'requirement'): string {
  if (!text) return '';
  const patterns = {
    description: /^(岗位描述|职位描述|工作描述|岗位详情)[:：]?\s*/i,
    responsibility: /^(岗位职责|工作职责|职位职责|职责描述)[:：]?\s*/i,
    requirement: /^(任职要求|任职资格|岗位要求|职位要求)[:：]?\s*/i,
  };
  return text.replace(patterns[type], '').trim();
}

function formatContent(text: string): string {
  return text
    .replace(/[;；]\s*(?=\d+[.、])/g, '\n')
    .replace(/。\s*(?=\d+[.、])/g, '。\n')
    .replace(/\s+(?=\d+[.、])/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

function comparableContent(text?: string): string {
  return (text || '').replace(/\s+/g, '').replace(/[，,。.;；:：、]/g, '').toLowerCase();
}

function sameContent(left?: string, right?: string): boolean {
  const a = comparableContent(left);
  const b = comparableContent(right);
  return Boolean(a && b && a === b);
}

function contentCoveredBy(text: string, parts: string[]): boolean {
  const source = comparableContent(text);
  const usefulParts = parts.map(comparableContent).filter((part) => part.length >= 12);
  if (!source || usefulParts.length === 0) return false;
  const coveredLength = usefulParts.reduce((sum, part) => (source.includes(part) ? sum + part.length : sum), 0);
  return coveredLength / source.length >= 0.75;
}

const columns: DataTableColumns<JobDetail> = [
  {
    title: '岗位',
    key: 'jobTitle',
    minWidth: 230,
    render(row) {
      return h('button', { class: 'text-left', onClick: () => openDetail(row) }, [
        h('p', { class: 'max-w-[260px] truncate text-sm font-semibold text-primary' }, row.jobTitle),
        h('p', { class: 'mt-1 max-w-[260px] truncate text-xs text-muted' }, row.companyName),
      ]);
    },
  },
  { title: '城市', key: 'city', width: 100, render: (row) => h('span', { class: 'font-medium text-secondary' }, row.city || '-') },
  { title: '类别', key: 'categoryLabel', width: 140, render: (row) => h('span', { class: 'rounded-full bg-emerald-100/10 px-2.5 py-1 text-xs text-emerald-100' }, row.categoryLabel) },
  { title: '薪资', key: 'salaryAvg', width: 130, render: (row) => h('span', { class: 'font-semibold text-amber-100' }, row.salaryText || formatSalary(row.salaryAvg)) },
  { title: '学历', key: 'educationLevel', width: 110, render: (row) => educationLabel(row.educationLevel) },
  { title: '经验', key: 'experienceText', width: 120, ellipsis: { tooltip: true } },
  {
    title: 'Skills',
    key: 'skills',
    minWidth: 260,
    render(row) {
      return h('div', { class: 'flex max-w-[330px] flex-wrap gap-1.5' }, row.skills.slice(0, 4).map((skill) => h('span', { class: 'rounded-full border border-[var(--line)] bg-[var(--panel-soft)] px-2 py-0.5 text-xs text-secondary' }, skill)));
    },
  },
  {
    title: '标志',
    key: 'flags',
    width: 190,
    render(row) {
      return h('div', { class: 'flex flex-wrap gap-1.5' }, [
        row.isAiRelated ? h(StatusPill, { status: 'success', label: 'AI' }) : null,
        row.isLlmRelated ? h(StatusPill, { status: 'warning', label: 'LLM' }) : null,
        row.isFreshGraduateFriendly ? h(StatusPill, { status: 'running', label: '应届' }) : null,
      ]);
    },
  },
];

async function loadOptions() {
  try {
    const [categoryData, cityData, educationData] = await Promise.all([getJobCategories(), getCitySalary(100), getEducation()]);
    categories.value = categoryData;
    cities.value = cityData;
    education.value = educationData;
  } catch {
    // Option lists are progressive enhancement; table errors are handled separately.
  }
}

async function loadJobs() {
  loading.value = true;
  try {
    pageResult.value = await getJobDetails(query);
    errorMessage.value = '';
  } catch (error) {
    pageResult.value = { records: [], page: query.page || 1, pageSize: query.pageSize || 10, total: 0 };
    errorMessage.value = getErrorMessage(error, '岗位明细加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

function resetQuery() {
  Object.assign(query, {
    page: 1,
    pageSize: 10,
    keyword: '',
    city: null,
    jobCategory: null,
    educationLevel: null,
    salaryMin: null,
    salaryMax: null,
    aiRelated: null,
    llmRelated: null,
    freshGraduateFriendly: null,
  });
  loadJobs();
}

function openDetail(row: JobDetail) {
  selectedJob.value = row;
  drawerVisible.value = true;
}

function handlePageChange(page: number) {
  query.page = page;
  loadJobs();
}

function handlePageSizeChange(pageSize: number) {
  query.pageSize = pageSize;
  query.page = 1;
  loadJobs();
}

onMounted(() => {
  applyRouteFilters();
  void loadOptions();
  void loadJobs();
});
</script>

<template>
  <div>
    <PageHeader title="岗位明细" subtitle="清洗明细层岗位检索、筛选与详情查看。">
      <template #actions>
        <n-button secondary :loading="loading" @click="loadJobs">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadJobs" />

    <section class="glass-panel rounded-lg p-5">
      <div class="mb-5 grid grid-cols-1 items-end gap-3 md:grid-cols-2 xl:grid-cols-[1.25fr_repeat(4,minmax(140px,0.7fr))_auto_auto]">
        <n-form-item label="搜索" :show-feedback="false">
          <n-input v-model:value="query.keyword" clearable placeholder="岗位、公司、技能" @keyup.enter="() => { query.page = 1; loadJobs(); }">
            <template #prefix>
              <Search :size="16" />
            </template>
          </n-input>
        </n-form-item>
        <n-form-item label="城市" :show-feedback="false">
          <n-select v-model:value="query.city" clearable filterable placeholder="全部" :options="cityOptions" />
        </n-form-item>
        <n-form-item label="类别" :show-feedback="false">
          <n-select v-model:value="query.jobCategory" clearable filterable placeholder="全部" :options="categoryOptions" />
        </n-form-item>
        <n-form-item label="学历" :show-feedback="false">
          <n-select v-model:value="query.educationLevel" clearable placeholder="全部" :options="educationOptions" />
        </n-form-item>
        <n-form-item label="AI" :show-feedback="false">
          <n-select v-model:value="query.aiRelated" clearable placeholder="全部" :options="boolOptions" />
        </n-form-item>
        <n-button secondary @click="resetQuery">
          <template #icon>
            <RotateCcw :size="16" />
          </template>
          重置
        </n-button>
        <n-button type="primary" :loading="loading" @click="() => { query.page = 1; loadJobs(); }">
          <template #icon>
            <Filter :size="16" />
          </template>
          筛选
        </n-button>
      </div>

      <div class="mb-5 grid grid-cols-1 gap-3 md:grid-cols-2 xl:grid-cols-5">
        <n-form-item label="最低薪资" :show-feedback="false">
          <n-input-number v-model:value="query.salaryMin" clearable placeholder="元/月" />
        </n-form-item>
        <n-form-item label="最高薪资" :show-feedback="false">
          <n-input-number v-model:value="query.salaryMax" clearable placeholder="元/月" />
        </n-form-item>
        <n-form-item label="LLM" :show-feedback="false">
          <n-select v-model:value="query.llmRelated" clearable placeholder="全部" :options="boolOptions" />
        </n-form-item>
        <n-form-item label="应届友好" :show-feedback="false">
          <n-select v-model:value="query.freshGraduateFriendly" clearable placeholder="全部" :options="boolOptions" />
        </n-form-item>
        <div class="flex items-end justify-start text-sm text-muted xl:justify-end">共 {{ pageResult.total }} 条</div>
      </div>

      <n-data-table
        :columns="columns"
        :data="pageResult.records"
        :loading="loading"
        :bordered="false"
        remote
        :scroll-x="1280"
        :pagination="{
          page: query.page,
          pageSize: query.pageSize,
          itemCount: pageResult.total,
          pageSizes: [10, 20, 50],
          showSizePicker: true,
          prefix: () => `共 ${pageResult.total} 条`,
          onChange: handlePageChange,
          onUpdatePageSize: handlePageSizeChange,
        }"
      />
    </section>

    <n-drawer v-model:show="drawerVisible" :width="560">
      <n-drawer-content :title="selectedJob?.jobTitle || '岗位详情'" closable>
        <div v-if="selectedJob" class="space-y-5">
          <div class="rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] p-4">
            <p class="text-sm text-muted">{{ selectedJob.companyName }}</p>
            <div class="mt-3 flex flex-wrap gap-2">
              <StatusPill v-if="selectedJob.isAiRelated" status="success" label="AI" />
              <StatusPill v-if="selectedJob.isLlmRelated" status="warning" label="LLM" />
              <StatusPill v-if="selectedJob.isFreshGraduateFriendly" status="running" label="应届友好" />
            </div>
          </div>
          <div class="grid grid-cols-2 gap-3 text-sm">
            <div class="rounded-lg bg-[var(--panel-soft)] p-3"><span class="text-muted">城市</span><p class="mt-1 font-semibold text-primary">{{ selectedJob.city }}</p></div>
            <div class="rounded-lg bg-[var(--panel-soft)] p-3"><span class="text-muted">类别</span><p class="mt-1 font-semibold text-primary">{{ selectedJob.categoryLabel }}</p></div>
            <div class="rounded-lg bg-[var(--panel-soft)] p-3"><span class="text-muted">薪资</span><p class="mt-1 font-semibold text-amber-100">{{ selectedJob.salaryText || formatSalary(selectedJob.salaryAvg) }}</p></div>
            <div class="rounded-lg bg-[var(--panel-soft)] p-3"><span class="text-muted">学历/经验</span><p class="mt-1 font-semibold text-primary">{{ educationLabel(selectedJob.educationLevel) }} / {{ selectedJob.experienceText || '-' }}</p></div>
          </div>
          <div>
            <p class="mb-2 text-sm text-muted">Skills</p>
            <div class="flex flex-wrap gap-2">
              <span v-for="skill in selectedJob.skills" :key="skill" class="rounded-full border border-[var(--line)] bg-[var(--panel-soft)] px-3 py-1 text-xs text-secondary">{{ skill }}</span>
            </div>
          </div>
          <div v-if="jobContentSections.length" class="space-y-3 text-sm">
            <div v-for="section in jobContentSections" :key="section.title">
              <p class="mb-2 text-muted">{{ section.title }}</p>
              <p class="whitespace-pre-line rounded-lg bg-[var(--panel-soft)] p-3 leading-6 text-secondary">{{ section.text }}</p>
            </div>
          </div>
          <div v-if="selectedJob.jobUrl">
            <a class="text-sm text-emerald-100 hover:underline" :href="selectedJob.jobUrl" target="_blank" rel="noreferrer">打开原始岗位链接</a>
          </div>
        </div>
      </n-drawer-content>
    </n-drawer>
  </div>
</template>
