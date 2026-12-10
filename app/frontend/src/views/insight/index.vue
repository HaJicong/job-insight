<script setup lang="ts">
/**
 * S6 市场洞察中心（/app/insight）：六个 tab 对应六个分析维度（plan §7），tab 写入 URL ?tab= 可直接分享。
 * 钻取链：图形元素 → 岗位列表抽屉（searchJobs）→ 岗位详情抽屉（原文证据高亮与来源链）。
 * 技能画像：任意技能（词云、星图、排行、顶栏全局搜索 ?skill=SKxxxx）打开右侧技能画像抽屉。
 */
import { computed, defineAsyncComponent, onMounted, provide, ref, shallowRef, type Component } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NTab, NTabs, useMessage } from 'naive-ui';
import { BrainCircuit, Building2, MapPinned, MonitorPlay, PieChart, Sparkles, Wallet } from 'lucide-vue-next';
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

const tabs: { key: TabKey; label: string; icon: Component; desc: string }[] = [
  { key: 'category', label: '职位分布', icon: PieChart, desc: '类别占比、城市档与学历构成' },
  { key: 'salary', label: '薪资', icon: Wallet, desc: '学历、经验、城市档、类别、规模、行业的薪资分布' },
  { key: 'skill', label: '技能', icon: Sparkles, desc: '技能热度、共现星图与技能栈' },
  { key: 'city', label: '城市', icon: MapPinned, desc: '城市岗位、薪资与机会指数' },
  { key: 'industry', label: '行业', icon: Building2, desc: '行业规模、薪资与技能构成' },
  { key: 'emerging', label: 'AI 新兴技能', icon: BrainCircuit, desc: 'AI 工具与大模型技能的渗透与薪资' },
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
        <n-button secondary tag="a" href="/screen" target="_blank">
          <template #icon><MonitorPlay :size="16" /></template>
          数据大屏
        </n-button>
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

    <nav class="tabs">
      <n-tabs :value="activeTab" type="line" size="large" animated @update:value="(k: TabKey) => setTab(k)">
        <n-tab v-for="t in tabs" :key="t.key" :name="t.key">
          <span class="tabs__label"><component :is="t.icon" :size="16" />{{ t.label }}</span>
        </n-tab>
      </n-tabs>
    </nav>

    <Transition name="tab" mode="out-in">
      <KeepAlive>
        <component :is="tabComponents[activeTab]" :key="activeTab" />
      </KeepAlive>
    </Transition>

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
.tabs {
  position: sticky;
  top: var(--topbar-h);
  z-index: 5;
  margin: -4px -4px -6px;
  padding: 4px 4px 0;
  background: linear-gradient(180deg, var(--bg-0) 70%, transparent);
}
.tabs__label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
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
