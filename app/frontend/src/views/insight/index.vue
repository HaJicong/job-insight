<script setup lang="ts">
/**
 * S6 市场洞察中心（/app/insight）：六个 tab 对应六个分析维度（plan §7），tab 写入 URL ?tab= 可直接分享。
 * 钻取链：图形元素 → 岗位列表抽屉（searchJobs）→ 岗位详情抽屉（原文证据高亮与来源链）。
 * 技能画像：任意技能（词云、星图、排行、顶栏全局搜索 ?skill=SKxxxx）打开右侧技能画像抽屉。
 */
import { computed, defineAsyncComponent, onMounted, provide, ref, shallowRef, type Component } from 'vue';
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
import SalaryTab from './components/SalaryTab.vue';
import SkillTab from './components/SkillTab.vue';
import CityTab from './components/CityTab.vue';
import IndustryTab from './components/IndustryTab.vue';
import EmergingTab from './components/EmergingTab.vue';
import JobListDrawer from './components/JobListDrawer.vue';
import SkillProfileDrawer from './components/SkillProfileDrawer.vue';
import { drillKey, type DrillApi, type JobFilter, type TabKey } from './shared';

// 岗位详情抽屉是岗位模块的共享组件，点到具体岗位时才加载
const JobDetailDrawer = defineAsyncComponent(() => import('@/components/job/JobDetailDrawer.vue'));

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
onMounted(async () => {
  try {
    overview.value = await getOverview();
  } catch {
    overview.value = null;
  } finally {
    kpiLoading.value = false;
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
const detail = ref({ show: false, jobId: null as string | null });

// ---------------- 技能画像（?skill= 可分享，顶栏搜索也跳这里） ----------------
const skillId = computed(() => firstQuery(route.query.skill) || null);
const skillShow = computed({
  get: () => Boolean(skillId.value),
  set: (v: boolean) => {
    if (!v) void router.replace({ query: { ...route.query, skill: undefined } });
  },
});

const drill: DrillApi = {
  openJobs: (filter, title) => {
    jobList.value = { show: true, filter: { ...filter }, title };
  },
  openSkill: (id) => {
    void router.replace({ query: { ...route.query, skill: id } });
  },
  goTab: (tab, extra) => {
    jobList.value.show = false;
    setTab(tab, extra);
  },
  notDrillable: (what) => {
    message.info(`岗位检索接口暂不支持按「${what}」筛选，这里只展示分布`);
  },
};
provide(drillKey, drill);

function openJob(jobId: string) {
  detail.value = { show: true, jobId };
}
</script>

<template>
  <div class="insight">
    <PageHeader eyebrow="S6 · Market Insight" title="市场洞察中心" :description="`六个维度看清就业市场：${activeMeta.desc}`">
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

    <nav class="dim-deck" aria-label="市场洞察六维切换舱">
      <div class="dim-deck__grid" role="tablist" aria-label="六个市场分析维度">
        <button
          v-for="(t, idx) in tabs"
          :key="t.key"
          :id="`insight-tab-${t.key}`"
          type="button"
          role="tab"
          class="dim-card"
          :class="{ 'is-active': activeTab === t.key }"
          :aria-selected="activeTab === t.key"
          :aria-controls="`insight-panel-${t.key}`"
          :tabindex="activeTab === t.key ? 0 : -1"
          :title="`${t.code} ${t.label}：${t.desc}`"
          @click="setTab(t.key)"
          @keydown="onTabKeydown($event, idx)"
        >
          <span class="dim-card__specular" aria-hidden="true" />
          <span class="dim-card__top">
            <span class="dim-card__code num">{{ t.code }}</span>
            <span class="dim-card__icon" aria-hidden="true">
              <component :is="t.icon" :size="17" :stroke-width="1.9" />
            </span>
          </span>
          <span class="dim-card__title">{{ t.label }}</span>
          <span class="dim-card__desc">{{ t.desc }}</span>
          <span class="dim-card__beam" aria-hidden="true" />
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
      v-model:show="jobList.show"
      :filter="jobList.filter"
      :title="jobList.title"
      @open-job="openJob"
      @go-skill-scope="(c: string) => drill.goTab('skill', { scope: c })"
    />
    <SkillProfileDrawer
      v-model:show="skillShow"
      :skill-id="skillId"
      @open-skill="drill.openSkill"
      @open-jobs="(id: string, name: string) => drill.openJobs({ skillId: id }, `要求「${name}」的岗位`)"
    />
    <JobDetailDrawer v-model:show="detail.show" :job-id="detail.jobId" />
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
  border: 1px solid rgba(45, 212, 230, 0.48);
  background:
    radial-gradient(120% 140% at 0% 0%, rgba(45, 212, 230, 0.28), transparent 62%),
    linear-gradient(135deg, rgba(16, 36, 62, 0.92) 0%, rgba(28, 35, 76, 0.9) 100%);
  color: var(--text-1);
  font-size: var(--fs-14);
  font-weight: 600;
  letter-spacing: 0.02em;
  text-decoration: none;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.2),
    0 0 22px rgba(45, 212, 230, 0.24),
    0 8px 24px -10px rgba(0, 0, 0, 0.65);
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease);
}
.screen-cta:hover {
  transform: translateY(-1.5px);
  border-color: rgba(45, 212, 230, 0.85);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.28),
    var(--glow-brand-strong);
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
  background: rgba(45, 212, 230, 0.16);
  box-shadow: inset 0 0 0 1px rgba(45, 212, 230, 0.36);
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
  background: var(--grad-brand);
  box-shadow: 0 0 12px rgba(45, 212, 230, 0.45);
}
.screen-cta__live i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--text-on-brand);
  animation: live-pulse 2s ease-in-out infinite;
}
.screen-cta__arrow {
  color: var(--brand);
  transition: transform var(--dur-1) var(--ease);
}
.screen-cta:hover .screen-cta__arrow {
  transform: translate(1.5px, -1.5px);
}
@keyframes live-pulse {
  0%,
  100% {
    opacity: 1;
    transform: scale(1);
  }
  50% {
    opacity: 0.42;
    transform: scale(0.82);
  }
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

/* ---------- 六维全息切换舱 (6-Dimension Holographic Switcher Deck) ---------- */
.dim-deck {
  position: sticky;
  top: var(--topbar-h);
  z-index: 6;
  margin: -4px 0 0;
  padding: 6px 0 4px;
  background: linear-gradient(180deg, rgba(6, 10, 20, 0.92) 72%, transparent);
  -webkit-backdrop-filter: blur(8px);
  backdrop-filter: blur(8px);
}
.dim-deck__grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 1200px) {
  .dim-deck {
    position: relative;
    top: auto;
    margin: 0;
    padding: 0;
    background: none;
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }
  .dim-deck__grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 680px) {
  .dim-deck__grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
}

.dim-card {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
  min-width: 0;
  padding: 12px 14px 13px;
  border-radius: 14px;
  border: 1px solid rgba(130, 175, 255, 0.18);
  background:
    radial-gradient(120% 100% at 0% 0%, rgba(45, 212, 230, 0.05), transparent 60%),
    rgba(13, 22, 42, 0.74);
  color: var(--text-2);
  text-align: left;
  cursor: pointer;
  overflow: hidden;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.07),
    0 12px 28px -18px rgba(0, 0, 0, 0.65);
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    color var(--dur-1) var(--ease);
}
.dim-card:hover {
  transform: translateY(-2px);
  border-color: rgba(45, 212, 230, 0.42);
  background:
    radial-gradient(120% 100% at 0% 0%, rgba(45, 212, 230, 0.11), transparent 62%),
    rgba(20, 33, 62, 0.84);
  color: var(--text-1);
}
.dim-card:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.dim-card.is-active {
  border-color: rgba(45, 212, 230, 0.62);
  background:
    radial-gradient(130% 110% at 0% 0%, rgba(45, 212, 230, 0.2), transparent 58%),
    radial-gradient(110% 100% at 100% 100%, rgba(124, 140, 255, 0.2), transparent 62%),
    rgba(18, 31, 58, 0.92);
  color: var(--text-1);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.22),
    0 16px 36px -14px rgba(0, 0, 0, 0.72),
    0 0 26px -6px rgba(45, 212, 230, 0.34);
}

.dim-card__specular {
  position: absolute;
  top: 0;
  left: 12%;
  right: 12%;
  height: 1px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.35), transparent);
  opacity: 0.45;
  pointer-events: none;
  transition: opacity var(--dur-2) var(--ease);
}
.dim-card.is-active .dim-card__specular {
  left: 8%;
  right: 8%;
  background: linear-gradient(90deg, transparent, rgba(45, 212, 230, 0.85), rgba(255, 255, 255, 0.9), rgba(124, 140, 255, 0.75), transparent);
  opacity: 0.95;
}

.dim-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.dim-card__code {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--text-3);
  background: rgba(5, 9, 19, 0.55);
  border: 1px solid rgba(130, 175, 255, 0.18);
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.dim-card:hover .dim-card__code {
  color: var(--brand);
  border-color: rgba(45, 212, 230, 0.36);
}
.dim-card.is-active .dim-card__code {
  color: var(--brand);
  background: rgba(45, 212, 230, 0.14);
  border-color: rgba(45, 212, 230, 0.48);
  box-shadow: 0 0 10px rgba(45, 212, 230, 0.22);
}

.dim-card__icon {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 9px;
  color: var(--text-2);
  background: rgba(130, 175, 255, 0.08);
  box-shadow: inset 0 0 0 1px rgba(130, 175, 255, 0.18);
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    transform var(--dur-1) var(--ease);
}
.dim-card:hover .dim-card__icon {
  color: var(--brand);
  background: rgba(45, 212, 230, 0.13);
  box-shadow: inset 0 0 0 1px rgba(45, 212, 230, 0.36);
}
.dim-card.is-active .dim-card__icon {
  color: var(--brand);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.24), rgba(124, 140, 255, 0.22));
  box-shadow:
    inset 0 0 0 1px rgba(45, 212, 230, 0.52),
    0 0 16px rgba(45, 212, 230, 0.42);
}

.dim-card__title {
  margin-top: 2px;
  font-size: var(--fs-16);
  font-weight: 700;
  line-height: 22px;
  letter-spacing: 0.01em;
  color: var(--text-1);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dim-card.is-active .dim-card__title {
  text-shadow: 0 0 18px rgba(45, 212, 230, 0.35);
}

.dim-card__desc {
  font-size: var(--fs-12);
  line-height: 17px;
  color: var(--text-3);
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dim-card.is-active .dim-card__desc {
  color: var(--text-2);
}

.dim-card__beam {
  position: absolute;
  left: 10px;
  right: 10px;
  bottom: 0;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, var(--brand) 25%, #a5f3fc 50%, var(--brand-2) 78%, transparent);
  box-shadow: 0 0 12px var(--brand);
  opacity: 0;
  transform: scaleX(0.45);
  transition:
    opacity var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
  pointer-events: none;
}
.dim-card:hover .dim-card__beam {
  opacity: 0.42;
  transform: scaleX(0.75);
}
.dim-card.is-active .dim-card__beam {
  opacity: 1;
  transform: scaleX(1);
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
