<script setup lang="ts">
/**
 * S7 标签治理中心（/app/governance，仅管理员）：
 * G1 校验工作台 · G2 候选技能 · G3 别名规则 · G4 模型竞技场 · G5 调度与质量。
 * 当前工位写入 URL（?tab=），刷新与分享都能回到同一页；visited 集合保持首次打开才挂载（lazy keep-alive 语义）。
 */
import { computed, defineAsyncComponent, reactive, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ClipboardCheck, GitBranch, Sparkles, Swords, Workflow } from 'lucide-vue-next';
import PageHeader from '@/components/common/PageHeader.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import SegmentedRail, { type SegmentedTabItem } from '@/components/common/SegmentedRail.vue';
import ReviewBench from './components/ReviewBench.vue';

function memoLoader<T>(loader: () => Promise<T>): () => Promise<T> {
  let cached: Promise<T> | null = null;
  return () =>
    (cached ??= loader().catch((err) => {
      cached = null;
      throw err;
    }));
}

// 非默认治理工位按需分包，首屏只加载默认 G1 校验工作台；hover/focus 提前预热目标分包
const loadCandidatePanel = memoLoader(() => import('./components/CandidatePanel.vue'));
const loadAliasPanel = memoLoader(() => import('./components/AliasPanel.vue'));
const loadModelArena = memoLoader(() => import('./components/ModelArena.vue'));
const loadPipelinePanel = memoLoader(() => import('./components/PipelinePanel.vue'));

const CandidatePanel = defineAsyncComponent(loadCandidatePanel);
const AliasPanel = defineAsyncComponent(loadAliasPanel);
const ModelArena = defineAsyncComponent(loadModelArena);
const PipelinePanel = defineAsyncComponent(loadPipelinePanel);

const tabs = [
  { key: 'review', code: 'G1', label: '校验工作台', desc: '抽样核验与 Wilson 精度估计', icon: ClipboardCheck },
  { key: 'candidates', code: 'G2', label: '候选技能', desc: '新词审批入库与词典扩充', icon: Sparkles },
  { key: 'alias', code: 'G3', label: '别名规则', desc: '同义词归一映射与冲突治理', icon: GitBranch },
  { key: 'arena', code: 'G4', label: '模型竞技场', desc: '多大模型 F1 与定位率擂台', icon: Swords },
  { key: 'pipeline', code: 'G5', label: '调度与质量', desc: 'Azkaban 22 节点 DAG 与 DQ', icon: Workflow },
] as const;
type TabKey = (typeof tabs)[number]['key'];
const segTabs: SegmentedTabItem[] = tabs.map((t) => ({
  key: t.key,
  code: t.code,
  label: t.label,
  icon: t.icon,
  title: `${t.code} ${t.label}：${t.desc}`,
}));

const route = useRoute();
const router = useRouter();
const tab = computed<TabKey>({
  get: () => (tabs.some((t) => t.key === route.query.tab) ? (route.query.tab as TabKey) : 'review'),
  set: (v) => void router.replace({ query: { ...route.query, tab: v } }),
});
const activeMeta = computed(() => tabs.find((t) => t.key === tab.value) ?? tabs[0]);

const visited = reactive(new Set<TabKey>([tab.value]));
watch(
  tab,
  (v) => {
    visited.add(v);
  },
  { immediate: true },
);

const panelPrefetchers: Partial<Record<TabKey, () => Promise<unknown>>> = {
  candidates: loadCandidatePanel,
  alias: loadAliasPanel,
  arena: loadModelArena,
  pipeline: loadPipelinePanel,
};

function prefetchPanel(key: TabKey) {
  const load = panelPrefetchers[key];
  if (load) void load().catch(() => undefined);
}
</script>

<template>
  <div class="gov">
    <PageHeader
      eyebrow="S7 · Label Governance"
      title="标签治理中心"
      :description="`${activeMeta.code} ${activeMeta.label} · ${activeMeta.desc} — 审批回流 Hive 仅重跑归一，不重调大模型。`"
    >
      <template #meta>
        <span class="gov__badge">管理员</span>
        <DataModeBadge size="sm" />
      </template>
    </PageHeader>

    <!-- 五工位紧凑分段控制条 -->
    <SegmentedRail
      class="gov__rail"
      :model-value="tab"
      :items="segTabs"
      sticky
      id-prefix="gov-tab"
      panel-prefix="gov-panel"
      aria-label="标签治理五工位切换栏"
      @update:model-value="(k) => (tab = k as TabKey)"
      @prefetch="(k) => prefetchPanel(k as TabKey)"
    />

    <!-- 懒挂载工作区：首次进入工位才实例化，切换后保持现场 -->
    <div class="gov__stage">
      <template v-for="t in tabs" :key="t.key">
        <section
          v-if="visited.has(t.key)"
          v-show="tab === t.key"
          :id="`gov-panel-${t.key}`"
          role="tabpanel"
          :aria-labelledby="`gov-tab-${t.key}`"
          class="gov__pane"
        >
          <ReviewBench v-if="t.key === 'review'" />
          <CandidatePanel v-else-if="t.key === 'candidates'" />
          <AliasPanel v-else-if="t.key === 'alias'" />
          <ModelArena v-else-if="t.key === 'arena'" />
          <PipelinePanel v-else />
        </section>
      </template>
    </div>
  </div>
</template>

<style scoped>
.gov__badge {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand-2) 45%, transparent);
  background: color-mix(in srgb, var(--brand-2) 12%, transparent);
  color: var(--brand-2);
  font-size: var(--fs-12);
  font-weight: 600;
}

.gov .gov__rail.sr-deck {
  margin-bottom: var(--gutter);
}

.gov__stage {
  scroll-margin-top: calc(var(--topbar-h) + 64px);
}

.gov__pane {
  animation: pane-in var(--dur-2) var(--ease) both;
}
@keyframes pane-in {
  from {
    opacity: 0;
    transform: translateY(4px);
  }
}
</style>
