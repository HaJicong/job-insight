<script setup lang="ts">
/**
 * S4 岗位匹配：用我的技能档案逐岗计算匹配度（必备 1、加分 0.5），按匹配分排序分页。
 * 筛选：岗位类别、城市档、城市、仅应届友好、θ（缺省取档案目标）；θ 只决定「可投」标识，不改变排序。
 * 每条岗位卡：匹配分环、已具备 / 缺失双色技能条、薪资与同城同类分位、应届友好 / 经验门槛偏高 / 学历不达标（置灰）、收藏与对比；点开详情抽屉。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, NInput, NPagination, NRadioButton, NRadioGroup, NSelect, NSlider, NSwitch } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import {
  AlertTriangle,
  Award,
  BarChart3,
  BookmarkCheck,
  Check,
  ChevronRight,
  Database,
  Layers,
  RotateCcw,
  Search,
  SearchX,
  Server,
  Sparkles,
  Stethoscope,
} from 'lucide-vue-next';
import { matchJobs } from '@/api/jobs';
import { getCityOpportunity } from '@/api/market';
import type { CityOpportunity, JobMatch, JobMatchSort, Page, Profile } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import CompareDockBar from '@/components/job/CompareDockBar.vue';
import JobDetailDrawer from '@/components/job/JobDetailDrawer.vue';
import JobMatchCard from './components/JobMatchCard.vue';
import { regionOptions } from '@/components/job/labels';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { useShortlistStore } from '@/stores/shortlist';
import { formatNumber } from '@/utils/format';

const router = useRouter();
const career = useCareerStore();
const dims = useDimsStore();
const shortlist = useShortlistStore();

const filters = reactive({
  category: null as string | null,
  tier: 'ALL',
  city: null as string | null,
  freshOnly: false,
  theta: 0.6,
  eligibleOnly: false,
  eduOkOnly: false,
  hideExpWarn: false,
  minSalary: null as number | null,
  keyword: '',
  sort: 'match' as JobMatchSort,
});
const minSalaryOptions = [
  { label: '不限', value: 0 },
  { label: '8K+', value: 8000 },
  { label: '12K+', value: 12000 },
  { label: '15K+', value: 15000 },
  { label: '20K+', value: 20000 },
  { label: '25K+', value: 25000 },
];
const sortOptions: { label: string; value: JobMatchSort }[] = [
  { label: '匹配度优先', value: 'match' },
  { label: '月薪最高', value: 'salary' },
  { label: '同城薪资分位', value: 'salaryPct' },
  { label: '最新发布', value: 'recent' },
];
const sortSummaryMap: Record<JobMatchSort, string> = {
  match: '按匹配分排序',
  salary: '按月薪降序',
  salaryPct: '按同城分位降序',
  recent: '按最新发布排序',
};
const sortSummaryLabel = computed(() => sortSummaryMap[filters.sort]);
const page = ref(1);
const size = 10;

const profile = ref<Profile | null>(null);
const cities = ref<CityOpportunity[]>([]);
const result = ref<Page<JobMatch> | null>(null);
const jobTitleMap = reactive<Record<string, string>>({});
const loading = ref(true);
const error = ref('');
let seq = 0;
let ready = false;
let alive = true;

onBeforeUnmount(() => {
  alive = false;
});

const categoryOptions = computed(() => [
  { label: '全部类别', value: '' },
  ...[...(dims.dims?.categories ?? [])].sort((a, b) => a.sortNo - b.sortNo).map((c) => ({ label: c.cn, value: c.code })),
]);
const cityOptions = computed(() =>
  cities.value
    .filter((c) => filters.tier === 'ALL' || c.cityTier === filters.tier)
    .sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0))
    .map((c) => ({ label: `${c.city}${c.jobCnt ? ` · ${formatNumber(c.jobCnt)}` : ''}`, value: c.city })),
);
const noSkills = computed(() => profile.value != null && !profile.value.skills.length);

const quickPresets = [
  { key: 'bigdata', label: '大数据开发应届生', tagline: 'SQL · Spark · Hive · Flink', accent: 'var(--l1-bigdata)', icon: Database },
  { key: 'llm', label: 'AI 大模型应用工程师', tagline: 'Python · PyTorch · LangChain · RAG', accent: 'var(--l1-llm)', icon: Sparkles },
  { key: 'backend', label: 'Java 后端开发应届生', tagline: 'Java · Spring Boot · MySQL · Redis', accent: 'var(--l1-backend)', icon: Server },
  { key: 'analyst', label: '商业数据分析师', tagline: 'SQL · Python · Tableau · Pandas', accent: 'var(--l1-analysis)', icon: BarChart3 },
] as const;

const emptyFilterDescription = computed(() => {
  const extra: string[] = [];
  if (filters.tier !== 'ALL') extra.push('城市档');
  if (filters.city) extra.push('城市');
  if (filters.freshOnly) extra.push('仅应届友好');
  if (filters.eligibleOnly) extra.push('仅看可投');
  if (filters.eduOkOnly) extra.push('学历达标');
  if (filters.hideExpWarn) extra.push('隐藏社招');
  if (filters.minSalary) extra.push(`月薪 ≥ ${Math.round(filters.minSalary / 1000)}K`);
  if (filters.keyword.trim()) extra.push(`关键词「${filters.keyword.trim()}」`);
  if (extra.length) {
    return `放宽「${extra.join(' / ')}」${filters.category ? '或切换岗位类别' : ''}试试`;
  }
  return '当前方向暂无匹配岗位，试试切换岗位类别或降低匹配阈值 θ';
});

async function fetchPage() {
  const my = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const kw = filters.keyword.trim();
    const r = await matchJobs({
      category: filters.category || undefined,
      tier: filters.tier === 'ALL' ? undefined : filters.tier,
      city: filters.city || undefined,
      freshOnly: filters.freshOnly || undefined,
      theta: filters.theta,
      eligibleOnly: filters.eligibleOnly || undefined,
      eduOkOnly: filters.eduOkOnly || undefined,
      hideExpWarn: filters.hideExpWarn || undefined,
      minSalary: filters.minSalary ?? undefined,
      keyword: kw || undefined,
      sort: filters.sort,
      page: page.value,
      size,
    });
    if (alive && my === seq) {
      result.value = r;
      for (const item of r.items) {
        jobTitleMap[item.jobId] = item.jobTitle;
      }
    }
  } catch (e) {
    if (alive && my === seq) error.value = (e as Error).message;
  } finally {
    if (alive && my === seq) loading.value = false;
  }
}

const refetch = useDebounceFn(() => {
  page.value = 1;
  void fetchPage();
}, 400);

watch(
  () => [
    filters.category,
    filters.tier,
    filters.city,
    filters.freshOnly,
    filters.eligibleOnly,
    filters.eduOkOnly,
    filters.hideExpWarn,
    filters.minSalary,
    filters.keyword,
    filters.sort,
  ],
  () => {
    if (!ready || noSkills.value) return;
    void refetch();
  },
);
watch(
  () => filters.theta,
  () => {
    if (!ready || noSkills.value || !filters.eligibleOnly) return;
    void refetch();
  },
);
// 换城市档后，已选城市不在该档就清掉
watch(
  () => filters.tier,
  () => {
    if (filters.city && !cityOptions.value.some((c) => c.value === filters.city)) filters.city = null;
  },
);

const listEl = ref<HTMLElement | null>(null);
function onPage(p: number) {
  page.value = p;
  void fetchPage();
  listEl.value?.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function resetFilters() {
  const wasPaged = page.value !== 1;
  page.value = 1;
  const t = profile.value?.target;
  filters.category = t?.category || null;
  filters.tier = t?.regionScope || 'ALL';
  filters.city = null;
  filters.freshOnly = false;
  filters.theta = 0.6;
  filters.eligibleOnly = false;
  filters.eduOkOnly = false;
  filters.hideExpWarn = false;
  filters.minSalary = null;
  filters.keyword = '';
  filters.sort = 'match';
  if (wasPaged && ready && !noSkills.value) {
    void refetch();
  }
}

const pageStats = computed(() => {
  const items = result.value?.items ?? [];
  return {
    eligible: items.filter((j) => j.matchScore >= filters.theta && j.eduOk).length,
    high: items.filter((j) => Math.round(j.matchScore * 100) >= 80 && j.eduOk).length,
    fresh: items.filter((j) => j.isFreshFriendly).length,
  };
});

const drawer = ref(false);
const drawerJob = ref<string | null>(null);
function openJob(id: string) {
  drawerJob.value = id;
  drawer.value = true;
}

onMounted(() => {
  void shortlist.ensureLoaded();
  void dims.loadDims().catch(() => undefined);
  void dims.loadSkills().catch(() => undefined);
  void getCityOpportunity()
    .then((c) => {
      if (alive) cities.value = c;
    })
    .catch(() => undefined);

  void career
    .loadProfile()
    .then((p) => {
      if (!alive) return;
      profile.value = p;
      filters.category = p.target?.category || null;
      filters.tier = p.target?.regionScope || 'ALL';
    })
    .catch(() => undefined)
    .finally(async () => {
      if (!alive) return;
      await nextTick();
      if (!alive) return;
      ready = true;
      if (noSkills.value) {
        loading.value = false;
        error.value = '';
      } else {
        await fetchPage();
      }
    });
});
</script>

<template>
  <div class="jb">
    <PageHeader eyebrow="S4 · Job Match" title="岗位匹配" description="用你的技能档案逐岗计算匹配度（必备技能计 1、加分计 0.5），按匹配分排序；学历不达标的岗位置灰，经验门槛偏高的单独标出。">
      <template #actions>
        <n-button secondary @click="router.push('/app/shortlist')">
          <template #icon><BookmarkCheck :size="16" /></template>
          <span>意向备选池</span>
          <span v-if="shortlist.counts.all > 0" class="jb__pool-badge num">{{ shortlist.counts.all }}</span>
        </n-button>
        <n-button secondary @click="router.push('/app/check')">
          <template #icon><Stethoscope :size="16" /></template>
          编辑技能档案
        </n-button>
      </template>
    </PageHeader>

    <!-- 筛选 -->
    <GlassCard class="jb__filters" padding="sm">
      <div class="jb__filter-grid">
        <label class="jb__field">
          <span>岗位类别</span>
          <n-select :value="filters.category ?? ''" :options="categoryOptions" filterable @update:value="filters.category = $event || null" />
        </label>
        <div class="jb__field">
          <span>城市档</span>
          <n-radio-group v-model:value="filters.tier" size="small" class="jb__tiers">
            <n-radio-button v-for="r in regionOptions" :key="r.value" :value="r.value" :label="r.value === 'ALL' ? '全部' : r.value" />
          </n-radio-group>
        </div>
        <label class="jb__field">
          <span>城市</span>
          <n-select v-model:value="filters.city" :options="cityOptions" filterable clearable placeholder="全部城市" />
        </label>
        <div class="jb__field jb__field--switch">
          <span>仅应届友好</span>
          <n-switch v-model:value="filters.freshOnly" />
        </div>
        <div class="jb__field jb__field--theta">
          <span class="jb__theta-label">匹配阈值 θ <b class="jb__theta-pill num">{{ filters.theta.toFixed(2) }}</b></span>
          <n-slider v-model:value="filters.theta" :min="0.3" :max="0.9" :step="0.05" :tooltip="false" />
        </div>
        <n-button quaternary size="small" class="jb__reset" @click="resetFilters">
          <template #icon><RotateCcw :size="14" /></template>
          恢复档案目标
        </n-button>
      </div>

      <div class="jb__filter-row2">
        <div class="jb__row2-controls">
          <n-input
            v-model:value="filters.keyword"
            size="small"
            clearable
            :maxlength="100"
            placeholder="搜索岗位或公司关键词"
            class="jb__kw-input"
          >
            <template #prefix><Search :size="14" class="jb__kw-icon" /></template>
          </n-input>
          <label class="jb__inline-field">
            <span>最低月薪</span>
            <n-select
              size="small"
              class="jb__sal-select"
              :value="filters.minSalary ?? 0"
              :options="minSalaryOptions"
              @update:value="filters.minSalary = $event || null"
            />
          </label>
          <label class="jb__inline-field">
            <span>排序</span>
            <n-select
              v-model:value="filters.sort"
              size="small"
              class="jb__sort-select"
              :options="sortOptions"
            />
          </label>
        </div>

        <div class="jb__row2-toggles" role="group" aria-label="快捷过滤条件">
          <button
            type="button"
            class="jb__chip"
            :class="{ 'is-on is-ok': filters.eligibleOnly }"
            :aria-pressed="filters.eligibleOnly"
            title="仅显示学历达标且匹配度 ≥ θ 的当前可投岗位"
            @click="filters.eligibleOnly = !filters.eligibleOnly"
          >
            <Check v-if="filters.eligibleOnly" :size="12" :stroke-width="2.6" />
            <i v-else class="jb__chip-dot" />
            <span>仅看可投</span>
          </button>
          <button
            type="button"
            class="jb__chip"
            :class="{ 'is-on': filters.eduOkOnly }"
            :aria-pressed="filters.eduOkOnly"
            title="仅显示学历达标的岗位"
            @click="filters.eduOkOnly = !filters.eduOkOnly"
          >
            <Check v-if="filters.eduOkOnly" :size="12" :stroke-width="2.6" />
            <i v-else class="jb__chip-dot" />
            <span>学历达标</span>
          </button>
          <button
            type="button"
            class="jb__chip"
            :class="{ 'is-on': filters.hideExpWarn }"
            :aria-pressed="filters.hideExpWarn"
            title="隐藏经验要求下限超过 1 年的社招岗位"
            @click="filters.hideExpWarn = !filters.hideExpWarn"
          >
            <Check v-if="filters.hideExpWarn" :size="12" :stroke-width="2.6" />
            <i v-else class="jb__chip-dot" />
            <span>隐藏社招</span>
          </button>
        </div>
      </div>
    </GlassCard>

    <div v-if="noSkills" class="jb__warn">
      <AlertTriangle :size="16" />
      <span>技能档案为空，当前无法计算岗位匹配分，请先建立档案或载入典型画像。</span>
      <n-button size="tiny" type="warning" secondary @click="router.push('/app/check')">去技能体检</n-button>
    </div>

    <!-- 遥测汇总栏 -->
    <div v-if="!noSkills" ref="listEl" class="jb__summary">
      <div class="jb__telemetry">
        <span class="jb-pill is-total">
          <Layers :size="13" />
          岗位总数
          <b class="num-cond"><CountUpNumber :value="result?.total ?? null" :duration="700" /></b>
          <small>{{ sortSummaryLabel }}</small>
        </span>
        <template v-if="result?.items.length">
          <span class="jb-pill is-ok num">
            <Check :size="13" :stroke-width="2.8" />
            本页可投 <b class="num-cond">{{ pageStats.eligible }}</b><small>/ {{ result.items.length }}</small>
          </span>
          <span v-if="pageStats.high" class="jb-pill is-high num">
            <Award :size="13" />
            高匹配优选 <b class="num-cond">{{ pageStats.high }}</b>
          </span>
          <span class="jb-pill is-fresh num">
            <Sparkles :size="13" />
            应届友好 <b class="num-cond">{{ pageStats.fresh }}</b>
          </span>
        </template>
      </div>
      <span class="jb__legend">
        <span class="jb__legend-item"><i class="is-have" />已具备</span>
        <span class="jb__legend-item"><i class="is-req" />缺失必备</span>
        <span class="jb__legend-item"><i class="is-pref" />缺失加分</span>
      </span>
    </div>

    <!-- 列表 -->
    <GlassCard v-if="noSkills" class="jb__guide" tone="brand" padding="lg">
      <div class="jb__guide-body">
        <div class="jb__guide-head">
          <span class="jb__guide-icon"><Stethoscope :size="22" /></span>
          <div class="jb__guide-copy">
            <h2>先告诉我你会什么</h2>
            <p>岗位匹配度按你的技能档案逐岗计算（必备计 1、加分计 0.5）；档案为空时无法排出可投岗位。选一个典型应届画像快速体验，或前往技能体检添加技能。</p>
          </div>
          <n-button type="primary" class="jb__guide-cta" @click="router.push('/app/check')">
            <template #icon><Stethoscope :size="16" /></template>
            去技能体检
          </n-button>
        </div>
        <div class="jb__preset-grid">
          <RouterLink
            v-for="p in quickPresets"
            :key="p.key"
            :to="`/app/check?preset=${p.key}`"
            class="jb__preset"
            :style="{ '--p-c': p.accent }"
          >
            <span class="jb__preset-icon"><component :is="p.icon" :size="16" /></span>
            <span class="jb__preset-text">
              <span class="jb__preset-name">{{ p.label }}</span>
              <span class="jb__preset-tags">{{ p.tagline }}</span>
            </span>
            <ChevronRight :size="15" class="jb__preset-go" />
          </RouterLink>
        </div>
      </div>
    </GlassCard>
    <EmptyState v-else-if="error" :icon="AlertTriangle" title="岗位匹配加载失败" :description="error">
      <n-button size="small" @click="fetchPage">重试</n-button>
    </EmptyState>
    <div v-else-if="loading && !result" class="jb__grid">
      <SkeletonBlock v-for="n in 6" :key="n" :height="220" radius="var(--radius-card)" />
    </div>
    <EmptyState v-else-if="result && !result.items.length" :icon="SearchX" title="没有符合筛选的岗位" :description="emptyFilterDescription">
      <n-button size="small" @click="resetFilters">恢复档案目标</n-button>
    </EmptyState>
    <TransitionGroup v-else-if="result" name="list" tag="div" class="jb__grid" :class="{ 'is-busy': loading }">
      <JobMatchCard v-for="(j, i) in result.items" :key="j.jobId" :job="j" :theta="filters.theta" :style="{ '--i': i }" @open="openJob(j.jobId)" />
    </TransitionGroup>

    <div v-if="!noSkills && result && result.total > size" class="jb__pager">
      <n-pagination :page="page" :page-size="size" :item-count="result.total" :page-slot="7" @update:page="onPage" />
    </div>

    <CompareDockBar :job-titles="jobTitleMap" />
    <JobDetailDrawer v-model:show="drawer" :job-id="drawerJob" />
  </div>
</template>

<style scoped>
.jb__pool-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  margin-left: 6px;
  padding: 0 5px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--brand) 18%, var(--surface-sunken));
  border: 1px solid color-mix(in srgb, var(--brand) 42%, transparent);
  font-size: 11px;
  font-weight: 700;
  color: var(--brand);
}
.jb__filters {
  margin-bottom: 16px;
}
.jb__filter-grid {
  display: grid;
  grid-template-columns: minmax(160px, 1.1fr) auto minmax(150px, 1fr) auto minmax(180px, 1.1fr) auto;
  align-items: start;
  gap: 14px 20px;
}
@media (max-width: 1380px) {
  .jb__filter-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 640px) {
  .jb__filter-grid {
    grid-template-columns: 1fr;
  }
}
.jb__field {
  /* 标签行 + 控件行固定高度，不同控件的标签与控件各自对齐 */
  display: grid;
  grid-template-rows: 18px 34px;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.jb__field b {
  margin-left: 4px;
  color: var(--gap);
}
.jb__theta-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.jb__theta-pill {
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: color-mix(in srgb, var(--gap) 12%, transparent);
  font-size: 12px;
  line-height: 17px;
}
.jb__field--switch {
  justify-items: start;
}
.jb__tiers {
  display: flex;
  white-space: nowrap;
}
.jb__reset {
  align-self: end;
  justify-self: end;
  margin-bottom: 4px;
}
.jb__filter-row2 {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.jb__row2-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  flex: 1 1 460px;
  min-width: 0;
}
.jb__kw-input {
  width: 230px;
  max-width: 100%;
}
.jb__kw-icon {
  color: var(--text-3);
}
.jb__inline-field {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.jb__sal-select {
  width: 94px;
}
.jb__sort-select {
  width: 132px;
}
.jb__row2-toggles {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.jb__chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 11px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.jb__chip:hover {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-2, var(--bg-2));
}
.jb__chip-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--text-3);
  opacity: 0.7;
}
.jb__chip.is-on {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 48%, var(--line));
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
  font-weight: 600;
}
.jb__chip.is-on.is-ok {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 48%, var(--line));
  background: color-mix(in srgb, var(--ok) 12%, var(--surface-sunken));
}
@media (max-width: 640px) {
  .jb__kw-input {
    width: 100%;
  }
}
.jb__warn {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 16px;
  padding: 10px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: color-mix(in srgb, var(--gap) 10%, transparent);
  font-size: var(--fs-12);
  color: var(--gap);
}
.jb__warn span {
  flex: 1;
}
.jb__summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  margin-bottom: 16px;
  padding: 10px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--specular-top);
  scroll-margin-top: calc(var(--topbar-h) + 16px);
}
.jb__telemetry {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.jb-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 11px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.jb-pill b {
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.jb-pill small {
  font-size: 12px;
  color: var(--text-3);
}
.jb-pill.is-total {
  border-color: color-mix(in srgb, var(--brand) 34%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
  color: var(--brand);
}
.jb-pill.is-total b {
  font-size: var(--fs-20);
  color: var(--text-1);
}
.jb-pill.is-ok {
  border-color: color-mix(in srgb, var(--ok) 34%, transparent);
  background: color-mix(in srgb, var(--ok) 10%, var(--surface-2, var(--bg-2)));
  color: var(--ok);
}
.jb-pill.is-ok b {
  color: var(--ok);
}
.jb-pill.is-high {
  border-color: color-mix(in srgb, var(--brand) 34%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
  color: var(--brand);
}
.jb-pill.is-high b {
  color: var(--text-1);
}
.jb-pill.is-fresh {
  border-color: color-mix(in srgb, var(--brand) 34%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
  color: var(--brand);
}
.jb-pill.is-fresh b {
  color: var(--text-1);
}
.jb__legend {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-left: auto;
  font-size: 12px;
  color: var(--text-2);
}
.jb__legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.jb__legend i {
  width: 14px;
  height: 7px;
  border-radius: 2.5px;
}
.jb__legend i.is-have {
  background: var(--ok);
}
.jb__legend i.is-req {
  background: var(--gap);
}
.jb__legend i.is-pref {
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: repeating-linear-gradient(135deg, color-mix(in srgb, var(--gap) 76%, transparent) 0 3px, transparent 3px 5px);
}
.jb__guide-body {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.jb__guide-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
@media (max-width: 760px) {
  .jb__guide-head {
    flex-direction: column;
  }
}
.jb__guide-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 46px;
  height: 46px;
  border-radius: var(--radius-ctl);
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
  border: 1px solid color-mix(in srgb, var(--brand) 36%, transparent);
}
.jb__guide-copy {
  flex: 1;
  min-width: 0;
}
.jb__guide-copy h2 {
  margin: 0 0 6px;
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--text-1);
}
.jb__guide-copy p {
  margin: 0;
  max-width: 680px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--text-2);
}
.jb__guide-cta {
  flex-shrink: 0;
  align-self: center;
}
@media (max-width: 760px) {
  .jb__guide-cta {
    align-self: flex-start;
  }
}
.jb__preset-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 1180px) {
  .jb__preset-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 580px) {
  .jb__preset-grid {
    grid-template-columns: 1fr;
  }
}
.jb__preset {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 10px 14px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  color: var(--text-1);
  text-decoration: none;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.jb__preset:hover {
  transform: translateY(-1px);
  border-color: color-mix(in srgb, var(--p-c) 56%, var(--line-strong));
  background: var(--surface-2, var(--bg-2));
  box-shadow: var(--shadow-card);
}
.jb__preset-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  color: var(--p-c);
  background: color-mix(in srgb, var(--p-c) 14%, var(--surface-sunken));
  border: 1px solid color-mix(in srgb, var(--p-c) 36%, transparent);
}
.jb__preset-text {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}
.jb__preset-name {
  overflow: hidden;
  font-size: 12.5px;
  font-weight: 600;
  line-height: 18px;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jb__preset-tags {
  overflow: hidden;
  font-size: 12px;
  line-height: 16px;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jb__preset-go {
  flex-shrink: 0;
  color: var(--text-3);
  transition:
    transform var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.jb__preset:hover .jb__preset-go {
  transform: translateX(2px);
  color: var(--p-c);
}
.jb__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  transition: opacity var(--dur-2) var(--ease);
}
.jb__grid.is-busy {
  opacity: 0.6;
}
@media (max-width: 1100px) {
  .jb__grid {
    grid-template-columns: 1fr;
  }
}
.jb__pager {
  display: flex;
  justify-content: center;
  margin-top: 24px;
}
.list-enter-active {
  transition:
    opacity var(--dur-3) var(--ease),
    transform var(--dur-3) var(--ease);
  transition-delay: calc(var(--i) * 40ms);
}
.list-enter-from {
  opacity: 0;
  transform: translateY(10px);
}
.list-leave-active {
  display: none;
}
</style>
