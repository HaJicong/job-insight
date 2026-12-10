<script setup lang="ts">
/**
 * S7 标签治理中心（/app/governance，仅管理员）：
 * 校验工作台 · 候选技能 · 别名规则 · 模型竞技场 · 调度与质量。当前 tab 写入 URL（?tab=），刷新与分享都能回到同一页。
 * 各 tab 首次打开时才加载（show:lazy），切换后保留状态。
 */
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NTabPane, NTabs } from 'naive-ui';
import { ClipboardCheck, GitBranch, Sparkles, Swords, Workflow } from 'lucide-vue-next';
import PageHeader from '@/components/common/PageHeader.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import ReviewBench from './components/ReviewBench.vue';
import CandidatePanel from './components/CandidatePanel.vue';
import AliasPanel from './components/AliasPanel.vue';
import ModelArena from './components/ModelArena.vue';
import PipelinePanel from './components/PipelinePanel.vue';

const tabs = [
  { key: 'review', label: '校验工作台', icon: ClipboardCheck },
  { key: 'candidates', label: '候选技能', icon: Sparkles },
  { key: 'alias', label: '别名规则', icon: GitBranch },
  { key: 'arena', label: '模型竞技场', icon: Swords },
  { key: 'pipeline', label: '调度与质量', icon: Workflow },
] as const;
type TabKey = (typeof tabs)[number]['key'];

const route = useRoute();
const router = useRouter();
const tab = computed<TabKey>({
  get: () => (tabs.some((t) => t.key === route.query.tab) ? (route.query.tab as TabKey) : 'review'),
  set: (v) => void router.replace({ query: { ...route.query, tab: v } }),
});
</script>

<template>
  <div class="gov">
    <PageHeader
      eyebrow="S7 · Label Governance"
      title="标签治理中心"
      description="人工抽样校验大模型抽取、审批候选技能与别名规则、对比参赛模型，并盯住 Azkaban 调度与数据质量。审批结果回流 Hive，只重跑归一，不再调用大模型。"
    >
      <template #meta>
        <span class="gov__badge">管理员</span>
        <DataModeBadge size="sm" />
      </template>
    </PageHeader>

    <n-tabs v-model:value="tab" type="line" size="large" animated class="gov__tabs">
      <n-tab-pane v-for="t in tabs" :key="t.key" :name="t.key" display-directive="show:lazy">
        <template #tab>
          <span class="gov__tab"><component :is="t.icon" :size="16" />{{ t.label }}</span>
        </template>
        <ReviewBench v-if="t.key === 'review'" />
        <CandidatePanel v-else-if="t.key === 'candidates'" />
        <AliasPanel v-else-if="t.key === 'alias'" />
        <ModelArena v-else-if="t.key === 'arena'" />
        <PipelinePanel v-else />
      </n-tab-pane>
    </n-tabs>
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
.gov__tab {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.gov__tabs :deep(.n-tabs-nav) {
  margin-bottom: 20px;
}
.gov__tabs :deep(.n-tabs-tab--active .gov__tab svg) {
  color: var(--brand);
  filter: drop-shadow(0 0 6px var(--brand));
}
</style>
