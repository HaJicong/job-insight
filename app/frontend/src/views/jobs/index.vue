<script setup lang="ts">
/**
 * S4 岗位匹配：用我的技能档案逐岗计算匹配度（必备 1、加分 0.5），按匹配分排序分页。
 * 筛选：岗位类别、城市档、城市、仅应届友好、θ（缺省取档案目标）；θ 只决定「可投」标识，不改变排序。
 * 每条岗位卡：匹配分环、已具备 / 缺失双色技能条、薪资与同城同类分位、应届友好 / 经验门槛偏高 / 学历不达标（置灰）；点开详情抽屉。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, NPagination, NRadioButton, NRadioGroup, NSelect, NSlider, NSwitch } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import { AlertTriangle, RotateCcw, SearchX, Stethoscope } from 'lucide-vue-next';
import { getProfile } from '@/api/career';
import { matchJobs } from '@/api/jobs';
import { getCityOpportunity } from '@/api/market';
import type { CityOpportunity, JobMatch, Page, Profile } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import JobDetailDrawer from '@/components/job/JobDetailDrawer.vue';
import JobMatchCard from './components/JobMatchCard.vue';
import { regionOptions } from '@/components/job/labels';
import { useDimsStore } from '@/stores/dims';
import { formatNumber } from '@/utils/format';

const router = useRouter();
const dims = useDimsStore();

const filters = reactive({ category: null as string | null, tier: 'ALL', city: null as string | null, freshOnly: false, theta: 0.6 });
const page = ref(1);
const size = 10;

const profile = ref<Profile | null>(null);
const cities = ref<CityOpportunity[]>([]);
const result = ref<Page<JobMatch> | null>(null);
const loading = ref(true);
const error = ref('');
let seq = 0;
let ready = false;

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

async function fetchPage() {
  const my = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const r = await matchJobs({
      category: filters.category || undefined,
      tier: filters.tier === 'ALL' ? undefined : filters.tier,
      city: filters.city || undefined,
      freshOnly: filters.freshOnly || undefined,
      theta: filters.theta,
      page: page.value,
      size,
    });
    if (my === seq) result.value = r;
  } catch (e) {
    if (my === seq) error.value = (e as Error).message;
  } finally {
    if (my === seq) loading.value = false;
  }
}

const refetch = useDebounceFn(() => {
  page.value = 1;
  void fetchPage();
}, 400);

watch(
  () => [filters.category, filters.tier, filters.city, filters.freshOnly, filters.theta],
  () => {
    if (ready) void refetch();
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
  const t = profile.value?.target;
  filters.category = t?.category || null;
  filters.tier = t?.regionScope || 'ALL';
  filters.city = null;
  filters.freshOnly = false;
  filters.theta = 0.6;
}

const pageStats = computed(() => {
  const items = result.value?.items ?? [];
  return {
    eligible: items.filter((j) => j.matchScore >= filters.theta && j.eduOk).length,
    fresh: items.filter((j) => j.isFreshFriendly).length,
  };
});

const drawer = ref(false);
const drawerJob = ref<string | null>(null);
function openJob(id: string) {
  drawerJob.value = id;
  drawer.value = true;
}

onMounted(async () => {
  const [p, c] = await Promise.allSettled([getProfile(), getCityOpportunity(), dims.loadDims(), dims.loadSkills()]);
  if (p.status === 'fulfilled') {
    profile.value = p.value;
    filters.category = p.value.target?.category || null;
    filters.tier = p.value.target?.regionScope || 'ALL';
  }
  if (c.status === 'fulfilled') cities.value = c.value;
  await fetchPage();
  ready = true;
});
</script>

<template>
  <div class="jb">
    <PageHeader eyebrow="S4 · Job Match" title="岗位匹配" description="用你的技能档案逐岗计算匹配度（必备技能计 1、加分计 0.5），按匹配分排序；学历不达标的岗位置灰，经验门槛偏高的单独标出。">
      <template #actions>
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
          <span>匹配阈值 θ <b class="num">{{ filters.theta.toFixed(2) }}</b></span>
          <n-slider v-model:value="filters.theta" :min="0.3" :max="0.9" :step="0.05" :tooltip="false" />
        </div>
        <n-button quaternary size="small" class="jb__reset" @click="resetFilters">
          <template #icon><RotateCcw :size="14" /></template>
          恢复档案目标
        </n-button>
      </div>
    </GlassCard>

    <div v-if="noSkills" class="jb__warn">
      <AlertTriangle :size="16" />
      <span>技能档案还是空的，所有岗位的匹配分都会是 0。先去技能体检添加你掌握的技能。</span>
      <n-button size="tiny" type="warning" secondary @click="router.push('/app/check')">去添加</n-button>
    </div>

    <!-- 汇总 -->
    <div ref="listEl" class="jb__summary">
      <span>共 <b class="num"><CountUpNumber :value="result?.total ?? null" :duration="700" /></b> 个岗位按匹配分排序</span>
      <span v-if="result?.items.length" class="jb__summary-sub num">
        本页可投 {{ pageStats.eligible }} / {{ result.items.length }} · 应届友好 {{ pageStats.fresh }}
      </span>
      <span class="jb__legend">
        <i class="is-have" />已具备
        <i class="is-req" />缺失必备
        <i class="is-pref" />缺失加分
      </span>
    </div>

    <!-- 列表 -->
    <EmptyState v-if="error" :icon="AlertTriangle" title="岗位匹配加载失败" :description="error">
      <n-button size="small" @click="fetchPage">重试</n-button>
    </EmptyState>
    <div v-else-if="loading && !result" class="jb__grid">
      <SkeletonBlock v-for="n in 6" :key="n" :height="200" radius="var(--radius-card)" />
    </div>
    <EmptyState v-else-if="result && !result.items.length" :icon="SearchX" title="没有符合筛选的岗位" description="放宽城市档、城市或取消「仅应届友好」试试">
      <n-button size="small" @click="resetFilters">恢复档案目标</n-button>
    </EmptyState>
    <TransitionGroup v-else-if="result" name="list" tag="div" class="jb__grid" :class="{ 'is-busy': loading }">
      <JobMatchCard v-for="(j, i) in result.items" :key="j.jobId" :job="j" :theta="filters.theta" :style="{ '--i': i }" @open="openJob(j.jobId)" />
    </TransitionGroup>

    <div v-if="result && result.total > size" class="jb__pager">
      <n-pagination :page="page" :page-size="size" :item-count="result.total" :page-slot="7" @update:page="onPage" />
    </div>

    <JobDetailDrawer v-model:show="drawer" :job-id="drawerJob" />
  </div>
</template>

<style scoped>
.jb__filters {
  margin-bottom: 16px;
}
.jb__filter-grid {
  display: grid;
  grid-template-columns: minmax(160px, 1.1fr) auto minmax(150px, 1fr) auto minmax(180px, 1.1fr) auto;
  align-items: start;
  gap: 14px 20px;
}
@media (max-width: 1280px) {
  .jb__filter-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
@media (max-width: 640px) {
  .jb__filter-grid { grid-template-columns: 1fr; }
}
.jb__field {
  /* 标签行 + 控件行固定高度，不同控件的标签与控件各自对齐 */
  display: grid;
  grid-template-rows: 18px 34px;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.jb__field b {
  margin-left: 4px;
  color: var(--gap);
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
.jb__warn span { flex: 1; }
.jb__summary {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 18px;
  margin-bottom: 14px;
  scroll-margin-top: calc(var(--topbar-h) + 16px);
  font-size: var(--fs-14);
  color: var(--text-2);
}
.jb__summary b {
  font-size: var(--fs-20);
  color: var(--text-1);
}
.jb__summary-sub {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.jb__legend {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
  font-size: 11px;
  color: var(--text-3);
}
.jb__legend i {
  width: 14px;
  height: 6px;
  margin-left: 8px;
  border-radius: 3px;
}
.jb__legend i.is-have { background: var(--ok); }
.jb__legend i.is-req { background: var(--gap); }
.jb__legend i.is-pref { background: repeating-linear-gradient(135deg, var(--gap) 0 3px, transparent 3px 5px); }
.jb__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  transition: opacity var(--dur-2) var(--ease);
}
.jb__grid.is-busy { opacity: 0.6; }
@media (max-width: 1100px) {
  .jb__grid { grid-template-columns: 1fr; }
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
