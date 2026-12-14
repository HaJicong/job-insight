<script setup lang="ts">
/**
 * S6 市场洞察中心（/app/insight）：六个 tab 对应六个分析维度（plan §7），tab 写入 URL ?tab= 可直接分享。
 * 钻取链：图形元素 → 岗位列表抽屉（searchJobs）→ 岗位详情抽屉（原文证据高亮与来源链）。
 * 技能画像：任意技能（词云、星图、排行、顶栏全局搜索 ?skill=SKxxxx）打开右侧技能画像抽屉。
 */
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, provide, ref, shallowRef, watch, type Component } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useMessage } from 'naive-ui';
import { ArrowUpRight, BrainCircuit, Building2, MapPinned, MonitorPlay, PieChart, Sparkles, Wallet } from 'lucide-vue-next';
import PageHeader from '@/components/common/PageHeader.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import KpiTile from '@/components/common/KpiTile.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import { getOverview } from '@/api/market';
import type { Overview } from '@/api/types';
import { formatDateTime, formatPercent, formatSalary } from '@/utils/format';
import CategoryTab from './components/CategoryTab.vue';
import { drillKey, type DrillApi, type JobFilter, type TabKey } from './shared';

function memoLoader<T>(loader: () => Promise<T>): () => Promise<T> {
  let cached: Promise<T> | null = null;
  return () =>
    (cached ??= loader().catch((err) => {
      cached = null;
      throw err;
    }));
}

// 非默认分析维度与抽屉均按需分包，首屏只下载解析 CategoryTab；hover/focus 及首屏稳定后温和预热其余维度
const loadSalaryTab = memoLoader(() => import('./components/SalaryTab.vue'));
const loadSkillTab = memoLoader(() => import('./components/SkillTab.vue'));
const loadCityTab = memoLoader(() => import('./components/CityTab.vue'));
const loadIndustryTab = memoLoader(() => import('./components/IndustryTab.vue'));
const loadEmergingTab = memoLoader(() => import('./components/EmergingTab.vue'));
const loadJobListDrawer = memoLoader(() => import('./components/JobListDrawer.vue'));
const loadSkillProfileDrawer = memoLoader(() => import('./components/SkillProfileDrawer.vue'));
const loadJobDetailDrawer = memoLoader(() => import('@/components/job/JobDetailDrawer.vue'));

const SalaryTab = defineAsyncComponent(loadSalaryTab);
const SkillTab = defineAsyncComponent(loadSkillTab);
const CityTab = defineAsyncComponent(loadCityTab);
const IndustryTab = defineAsyncComponent(loadIndustryTab);
const EmergingTab = defineAsyncComponent(loadEmergingTab);
const JobListDrawer = defineAsyncComponent(loadJobListDrawer);
const SkillProfileDrawer = defineAsyncComponent(loadSkillProfileDrawer);
const JobDetailDrawer = defineAsyncComponent(loadJobDetailDrawer);

const route = useRoute();
const router = useRouter();
const message = useMessage();

const tabs: { key: TabKey; code: string; label: string; icon: Component; desc: string }[] = [
  { key: 'category', code: 'D1', label: '职位分布', icon: PieChart, desc: '类别占比、城市档与学历构成' },
  { key: 'salary', code: 'D2', label: '薪资', icon: Wallet, desc: '学历、经验、城市档、类别、规模、行业的薪资分布' },
  { key: 'skill', code: 'D3', label: '技能', icon: Sparkles, desc: '技能热度、共现星图与技能栈' },
  { key: 'city', code: 'D4', label: '城市', icon: MapPinned, desc: '城市岗位、薪资与机会指数' },
  { key: 'industry', code: 'D5', label: '行业', icon: Building2, desc: '行业规模、薪资与技能构成' },
  { key: 'emerging', code: 'D6', label: 'AI 新兴技能', icon: BrainCircuit, desc: 'AI 工具与大模型技能的渗透与薪资' },
];
const tabComponents: Record<TabKey, Component> = {
  category: CategoryTab,
  salary: SalaryTab,
  skill: SkillTab,
  city: CityTab,
  industry: IndustryTab,
  emerging: EmergingTab,
};
const tabPrefetchers: Partial<Record<TabKey, () => Promise<unknown>>> = {
  salary: loadSalaryTab,
  skill: loadSkillTab,
  city: loadCityTab,
  industry: loadIndustryTab,
  emerging: loadEmergingTab,
};
function prefetchTab(key: TabKey) {
  const load = tabPrefetchers[key];
  if (load) void load().catch(() => undefined);
}

const firstQuery = (v: unknown) => (Array.isArray(v) ? v[0] : v) as string | null | undefined;
const activeTab = computed<TabKey>(() => {
  const t = firstQuery(route.query.tab);
  return tabs.some((x) => x.key === t) ? (t as TabKey) : 'category';
});
const activeMeta = computed(() => tabs.find((t) => t.key === activeTab.value)!);

function setTab(key: TabKey, extra: Record<string, string> = {}) {
  void router.replace({ query: { ...route.query, ...extra, tab: key } });
}

function onTabKeydown(e: KeyboardEvent, idx: number) {
  let nextIdx = -1;
  if (e.key === 'ArrowRight') nextIdx = (idx + 1) % tabs.length;
  else if (e.key === 'ArrowLeft') nextIdx = (idx - 1 + tabs.length) % tabs.length;
  else if (e.key === 'Home') nextIdx = 0;
  else if (e.key === 'End') nextIdx = tabs.length - 1;
  if (nextIdx < 0) return;
  e.preventDefault();
  const target = tabs[nextIdx];
  if (!target) return;
  setTab(target.key);
  const buttons = (e.currentTarget as HTMLElement | null)?.parentElement?.querySelectorAll<HTMLButtonElement>('[role="tab"]');
  buttons?.[nextIdx]?.focus();
}

// ---------------- 顶部 KPI ----------------
const overview = shallowRef<Overview | null>(null);
const kpiLoading = ref(true);

const idlePrefetchOrder: Exclude<TabKey, 'category'>[] = ['salary', 'skill', 'city', 'industry', 'emerging'];
let idleDisposed = false;
let idleTimer: number | null = null;
let idleHandle: number | null = null;

function scheduleIdlePrefetch() {
  const queue = idlePrefetchOrder.filter((k) => k !== activeTab.value);
  const w = window as Window & {
    requestIdleCallback?: (cb: () => void, opts?: { timeout?: number }) => number;
    cancelIdleCallback?: (id: number) => void;
  };

  const pump = () => {
    idleTimer = null;
    idleHandle = null;
    if (idleDisposed) return;
    const next = queue.shift();
    if (!next) return;
    prefetchTab(next);
    if (!queue.length) return;
    idleTimer = window.setTimeout(enqueue, 300);
  };

  const enqueue = () => {
    idleTimer = null;
    if (idleDisposed || !queue.length) return;
    if (typeof w.requestIdleCallback === 'function') {
      idleHandle = w.requestIdleCallback(pump, { timeout: 2500 });
    } else {
      idleTimer = window.setTimeout(pump, 200);
    }
  };

  idleTimer = window.setTimeout(enqueue, 800);
}

onMounted(async () => {
  try {
    overview.value = await getOverview();
  } catch {
    overview.value = null;
  } finally {
    kpiLoading.value = false;
    if (!idleDisposed) scheduleIdlePrefetch();
  }
});

onBeforeUnmount(() => {
  idleDisposed = true;
  if (idleTimer !== null) window.clearTimeout(idleTimer);
  const w = window as Window & { cancelIdleCallback?: (id: number) => void };
  if (idleHandle !== null && typeof w.cancelIdleCallback === 'function') {
    w.cancelIdleCallback(idleHandle);
  }
});
const kpi = (key: string) => overview.value?.kpis.find((k) => k.key === key);
const kpis = computed(() => [
  { label: '岗位总数', value: kpi('job_cnt')?.value, unit: '个', hint: `去重后、不含境外的岗位数；原始 ${kpi('raw_rows')?.value?.toLocaleString('zh-CN') ?? '—'} 行` },
  { label: '覆盖城市', value: kpi('city_cnt')?.value, unit: '个', hint: '有岗位的城市数' },
  { label: '招聘企业', value: kpi('company_cnt')?.value, unit: '家', hint: '去重后的企业数' },
  { label: '技能标签', value: kpi('skill_cnt')?.value, unit: '个', hint: '字典中在本批岗位里出现过的标准技能数' },
  { label: '薪资中位数', value: kpi('salary_median')?.value, format: (v: number) => formatSalary(v), hint: `有薪资岗位的月薪中位数；薪资覆盖率 ${formatPercent(kpi('salary_coverage')?.value)}` },
  { label: '应届友好率', value: kpi('fresh_ratio')?.value, format: (v: number) => formatPercent(v), hint: '标注应届可投的岗位占比' },
]);
const batchText = computed(() => {
  const b = overview.value?.batch;
  if (!b) return '';
  return [b.batchId && `批次 ${b.batchId}`, b.syncedAt && `回流 ${formatDateTime(b.syncedAt)}`, kpi('posted_range')?.text && `发布 ${kpi('posted_range')?.text}`]
    .filter(Boolean)
    .join(' · ');
});

// ---------------- 钻取：岗位列表 → 岗位详情 ----------------
const jobList = ref({ show: false, filter: null as JobFilter | null, title: '' });
const jobListMounted = ref(false);
let jobListSeq = 0;

const detail = ref({ show: false, jobId: null as string | null });
const detailMounted = ref(false);
let detailSeq = 0;

// ---------------- 技能画像（?skill= 可分享，顶栏搜索也跳这里） ----------------
const skillId = computed(() => firstQuery(route.query.skill) || null);
const skillMounted = ref(Boolean(skillId.value));
const skillVisible = ref(Boolean(skillId.value));
let skillSeq = 0;

watch(skillId, (id) => {
  const seq = ++skillSeq;
  if (!id) {
    skillVisible.value = false;
    return;
  }
  if (skillMounted.value) {
    skillVisible.value = true;
    return;
  }
  void loadSkillProfileDrawer()
    .then(async () => {
      if (seq !== skillSeq || !skillId.value) return;
      skillMounted.value = true;
      await nextTick();
      await nextTick();
      if (seq === skillSeq && skillId.value) skillVisible.value = true;
    })
    .catch(() => undefined);
});

const skillShow = computed({
  get: () => skillVisible.value,
  set: (v: boolean) => {
    skillVisible.value = v;
    if (!v) void router.replace({ query: { ...route.query, skill: undefined } });
  },
});

const drill: DrillApi = {
  openJobs: (filter, title) => {
    const seq = ++jobListSeq;
    const nextFilter = { ...filter };
    if (jobListMounted.value) {
      jobList.value = { show: true, filter: nextFilter, title };
      return;
    }
    jobList.value = { show: false, filter: nextFilter, title };
    void loadJobListDrawer()
      .then(async () => {
        if (seq !== jobListSeq) return;
        jobListMounted.value = true;
        await nextTick();
        await nextTick();
        if (seq === jobListSeq) jobList.value.show = true;
      })
      .catch(() => undefined);
  },
  openSkill: (id) => {
    void router.replace({ query: { ...route.query, skill: id } });
  },
  goTab: (tab, extra) => {
    jobListSeq++;
    jobList.value.show = false;
    setTab(tab, extra);
  },
  notDrillable: (what) => {
    message.info(`岗位检索接口暂不支持按「${what}」筛选，这里只展示分布`);
  },
};
provide(drillKey, drill);

function openJob(jobId: string) {
  const seq = ++detailSeq;
  if (detailMounted.value) {
    detail.value = { show: true, jobId };
    return;
  }
  detail.value = { show: false, jobId };
  void loadJobDetailDrawer()
    .then(async () => {
      if (seq !== detailSeq) return;
      detailMounted.value = true;
      await nextTick();
      await nextTick();
      if (seq === detailSeq) detail.value.show = true;
    })
    .catch(() => undefined);
}
</script>

<template>
  <div class="insight">
    <PageHeader eyebrow="S6 · Market Insight" title="市场洞察中心" :description="`${activeMeta.code} ${activeMeta.label} · ${activeMeta.desc}`">
      <template #meta>
        <DataModeBadge :mode="overview?.batch.dataMode" size="sm" />
        <span v-if="batchText" class="batch num">{{ batchText }}</span>
      </template>
      <template #actions>
        <a href="/screen" target="_blank" rel="noopener" class="screen-cta">
          <span class="screen-cta__icon" aria-hidden="true"><MonitorPlay :size="16" :stroke-width="2.1" /></span>
          <span class="screen-cta__text">3D 数据大屏</span>
          <span class="screen-cta__live num"><i aria-hidden="true" />LIVE</span>
          <ArrowUpRight :size="15" class="screen-cta__arrow" aria-hidden="true" />
        </a>
      </template>
    </PageHeader>

    <GlassCard padding="sm" class="kpis">
      <div class="kpis__grid">
        <KpiTile
          v-for="k in kpis"
          :key="k.label"
          :label="k.label"
          :value="k.value ?? null"
          :unit="k.unit"
          :format="k.format"
          :hint="k.hint"
          :loading="kpiLoading"
        />
      </div>
    </GlassCard>

    <nav class="seg-deck" aria-label="市场洞察六维切换栏">
      <div class="seg-rail" role="tablist" aria-label="六个市场分析维度">
        <button
          v-for="(t, idx) in tabs"
          :key="t.key"
          :id="`insight-tab-${t.key}`"
          type="button"
          role="tab"
          class="seg-tab"
          :class="{ 'is-active': activeTab === t.key }"
          :aria-selected="activeTab === t.key"
          :aria-controls="`insight-panel-${t.key}`"
          :tabindex="activeTab === t.key ? 0 : -1"
          :title="`${t.code} ${t.label}：${t.desc}`"
          @click="setTab(t.key)"
          @pointerenter="prefetchTab(t.key)"
          @focus="prefetchTab(t.key)"
          @keydown="onTabKeydown($event, idx)"
        >
          <span class="seg-tab__code num">{{ t.code }}</span>
          <component :is="t.icon" :size="15" :stroke-width="1.9" class="seg-tab__icon" aria-hidden="true" />
          <span class="seg-tab__label">{{ t.label }}</span>
        </button>
      </div>
    </nav>

    <div :id="`insight-panel-${activeTab}`" role="tabpanel" :aria-labelledby="`insight-tab-${activeTab}`">
      <Transition name="tab" mode="out-in">
        <KeepAlive>
          <component :is="tabComponents[activeTab]" :key="activeTab" />
        </KeepAlive>
      </Transition>
    </div>

    <JobListDrawer
      v-if="jobListMounted"
      v-model:show="jobList.show"
      :filter="jobList.filter"
      :title="jobList.title"
      @open-job="openJob"
      @go-skill-scope="(c: string) => drill.goTab('skill', { scope: c })"
    />
    <SkillProfileDrawer
      v-if="skillMounted"
      v-model:show="skillShow"
      :skill-id="skillId"
      @open-skill="drill.openSkill"
      @open-jobs="(id: string, name: string) => drill.openJobs({ skillId: id }, `要求「${name}」的岗位`)"
    />
    <JobDetailDrawer v-if="detailMounted" v-model:show="detail.show" :job-id="detail.jobId" />
  </div>
</template>

<style scoped>
.insight {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.batch {
  font-size: var(--fs-12);
  color: var(--text-3);
}

/* ---------- 3D 数据大屏 LIVE 胶囊 CTA ---------- */
.screen-cta {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  padding: 0 14px 0 10px;
  border-radius: var(--radius-pill);
  border: 1px solid color-mix(in srgb, var(--brand) 52%, transparent);
  background: var(--surface-2, var(--bg-2));
  color: var(--text-1);
  font-size: var(--fs-14);
  font-weight: 600;
  letter-spacing: 0.02em;
  text-decoration: none;
  box-shadow: var(--specular-top);
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.screen-cta:hover {
  transform: translateY(-1px);
  border-color: var(--brand);
  background: var(--surface-hover);
  box-shadow:
    var(--specular-top),
    0 6px 20px -8px color-mix(in srgb, var(--brand) 36%, transparent);
}
.screen-cta:active {
  transform: translateY(0) scale(0.985);
}
.screen-cta:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.screen-cta__icon {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 999px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 30%, transparent);
}
.screen-cta__text {
  white-space: nowrap;
}
.screen-cta__live {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--text-on-brand);
  background: var(--brand);
}
.screen-cta__live i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--text-on-brand);
}
.screen-cta__arrow {
  color: var(--brand);
  transition: transform var(--dur-1) var(--ease);
}
.screen-cta:hover .screen-cta__arrow {
  transform: translate(1.5px, -1.5px);
}

/* ---------- 顶部 KPI 条 ---------- */
.kpis__grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 16px;
}
.kpis__grid > * + * {
  padding-left: 16px;
  border-left: 1px solid var(--line);
}
@media (max-width: 1100px) {
  .kpis__grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .kpis__grid > :nth-child(3n + 1) {
    padding-left: 0;
    border-left: 0;
  }
}
@media (max-width: 680px) {
  .kpis__grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .kpis__grid > * + * {
    padding-left: 12px;
    border-left: 1px solid var(--line);
  }
  .kpis__grid > :nth-child(2n + 1) {
    padding-left: 0;
    border-left: 0;
  }
}

/* ---------- 六维紧凑分段控制条 (46px Obsidian Segmented Control Bar) ---------- */
.seg-deck {
  position: sticky;
  top: var(--topbar-h);
  z-index: 6;
  margin: -4px 0 0;
  padding: 4px 0 6px;
  background: linear-gradient(180deg, color-mix(in srgb, var(--bg-0) 94%, transparent) 78%, transparent);
  -webkit-backdrop-filter: blur(8px);
  backdrop-filter: blur(8px);
}
html[data-theme='obsidian'] .seg-deck {
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
.seg-rail {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 4px;
  padding: 4px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.seg-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  min-width: 0;
  height: 36px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--text-2);
  font-size: var(--fs-14);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.seg-tab::after {
  content: '';
  position: absolute;
  left: 14px;
  right: 14px;
  bottom: 0;
  height: 2px;
  border-radius: 999px;
  background: var(--brand);
  opacity: 0;
  transform: scaleX(0.45);
  transition:
    opacity var(--dur-1) var(--ease),
    transform var(--dur-2) var(--ease);
  pointer-events: none;
}
.seg-tab:hover {
  color: var(--text-1);
  background: color-mix(in srgb, var(--surface-2, var(--bg-2)) 55%, transparent);
}
.seg-tab:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: -2px;
}
.seg-tab.is-active {
  background: var(--surface-2, var(--bg-2));
  border-color: var(--line);
  color: var(--text-1);
  font-weight: 600;
  box-shadow: var(--specular-top);
}
.seg-tab.is-active::after {
  opacity: 1;
  transform: scaleX(1);
}
.seg-tab__code {
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.seg-tab:hover .seg-tab__code,
.seg-tab.is-active .seg-tab__code {
  color: var(--brand);
}
.seg-tab__icon {
  flex-shrink: 0;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.seg-tab:hover .seg-tab__icon,
.seg-tab.is-active .seg-tab__icon {
  color: var(--brand);
}
.seg-tab__label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (max-width: 1024px) {
  .seg-deck {
    position: relative;
    top: auto;
    margin: 0;
    padding: 0;
    background: none;
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }
  .seg-rail {
    display: flex;
    overflow-x: auto;
    scrollbar-width: none;
  }
  .seg-rail::-webkit-scrollbar {
    display: none;
  }
  .seg-tab {
    flex: 0 0 auto;
    padding: 0 14px;
  }
}

.tab-enter-active,
.tab-leave-active {
  transition:
    opacity var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
}
.tab-enter-from {
  opacity: 0;
  transform: translateY(var(--page-shift));
}
.tab-leave-to {
  opacity: 0;
}
</style>
