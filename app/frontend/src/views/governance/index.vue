<script setup lang="ts">
/**
 * S7 标签治理中心（/app/governance，仅管理员）：
 * G1 校验工作台 · G2 候选技能 · G3 别名规则 · G4 模型竞技场 · G5 调度与质量。
 * 当前工位写入 URL（?tab=），刷新与分享都能回到同一页；visited 集合保持首次打开才挂载（lazy keep-alive 语义）。
 */
import { computed, nextTick, reactive, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ClipboardCheck, GitBranch, Sparkles, Swords, Workflow } from 'lucide-vue-next';
import PageHeader from '@/components/common/PageHeader.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import ReviewBench from './components/ReviewBench.vue';
import CandidatePanel from './components/CandidatePanel.vue';
import AliasPanel from './components/AliasPanel.vue';
import ModelArena from './components/ModelArena.vue';
import PipelinePanel from './components/PipelinePanel.vue';

const tabs = [
  { key: 'review', code: 'G1', label: '校验工作台', desc: '抽样核验与 Wilson 精度估计', icon: ClipboardCheck },
  { key: 'candidates', code: 'G2', label: '候选技能', desc: '新词审批入库与词典扩充', icon: Sparkles },
  { key: 'alias', code: 'G3', label: '别名规则', desc: '同义词归一映射与冲突治理', icon: GitBranch },
  { key: 'arena', code: 'G4', label: '模型竞技场', desc: '多大模型 F1 与定位率擂台', icon: Swords },
  { key: 'pipeline', code: 'G5', label: '调度与质量', desc: 'Azkaban 22 节点 DAG 与 DQ', icon: Workflow },
] as const;
type TabKey = (typeof tabs)[number]['key'];

const route = useRoute();
const router = useRouter();
const tab = computed<TabKey>({
  get: () => (tabs.some((t) => t.key === route.query.tab) ? (route.query.tab as TabKey) : 'review'),
  set: (v) => void router.replace({ query: { ...route.query, tab: v } }),
});

const visited = reactive(new Set<TabKey>([tab.value]));
watch(
  tab,
  (v) => {
    visited.add(v);
  },
  { immediate: true },
);

function focusTab(idx: number) {
  const next = tabs[(idx + tabs.length) % tabs.length];
  if (!next) return;
  tab.value = next.key;
  void nextTick(() => {
    document.getElementById(`gov-tab-${next.key}`)?.focus();
  });
}

function stepTab(i: number, delta: number) {
  focusTab(i + delta);
}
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

    <!-- 全息五工位切换舱 -->
    <div class="gov__deck" role="tablist" aria-label="标签治理工作站">
      <button
        v-for="(t, i) in tabs"
        :id="`gov-tab-${t.key}`"
        :key="t.key"
        type="button"
        role="tab"
        class="station"
        :class="{ 'is-active': tab === t.key }"
        :aria-selected="tab === t.key"
        :aria-controls="`gov-panel-${t.key}`"
        :tabindex="tab === t.key ? 0 : -1"
        @click="tab = t.key"
        @keydown.left.prevent="stepTab(i, -1)"
        @keydown.right.prevent="stepTab(i, 1)"
        @keydown.home.prevent="focusTab(0)"
        @keydown.end.prevent="focusTab(tabs.length - 1)"
      >
        <span class="station__specular" aria-hidden="true" />
        <span class="station__icon" aria-hidden="true">
          <component :is="t.icon" :size="17" :stroke-width="1.9" />
        </span>
        <span class="station__body">
          <span class="station__head">
            <span class="station__code num-cond">{{ t.code }}</span>
            <span class="station__label">{{ t.label }}</span>
            <i class="station__dot" aria-hidden="true" />
          </span>
          <span class="station__desc">{{ t.desc }}</span>
        </span>
        <span class="station__laser" aria-hidden="true" />
      </button>
    </div>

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

/* 五工位全息甲板 */
.gov__deck {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 20px;
}
@media (max-width: 1180px) {
  .gov__deck {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
@media (max-width: 720px) {
  .gov__deck {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.station {
  position: relative;
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-card);
  background:
    radial-gradient(120% 100% at 0% 0%, rgba(45, 212, 230, 0.05), transparent 60%),
    var(--surface);
  color: var(--text-2);
  text-align: left;
  cursor: pointer;
  overflow: hidden;
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  transition:
    border-color var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.station:hover {
  border-color: color-mix(in srgb, var(--brand) 48%, transparent);
  background: var(--surface-hover);
  color: var(--text-1);
  transform: translateY(-1px);
}
.station:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.station.is-active {
  border-color: color-mix(in srgb, var(--brand) 68%, transparent);
  background:
    radial-gradient(130% 110% at 0% 0%, color-mix(in srgb, var(--brand) 20%, transparent), transparent 62%),
    linear-gradient(145deg, color-mix(in srgb, var(--brand) 10%, var(--surface-strong)), color-mix(in srgb, var(--brand-2) 10%, var(--surface)));
  color: var(--text-1);
  box-shadow:
    0 16px 38px -14px rgba(0, 0, 0, 0.62),
    0 0 28px -8px color-mix(in srgb, var(--brand) 55%, transparent),
    inset 0 1px 0 rgba(255, 255, 255, 0.2);
}

.station__specular {
  position: absolute;
  top: 0;
  left: 12%;
  right: 12%;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.35), transparent);
  opacity: 0.45;
  pointer-events: none;
}
.station.is-active .station__specular {
  background: linear-gradient(90deg, transparent, var(--brand), rgba(255, 255, 255, 0.75), transparent);
  opacity: 0.9;
}

.station__icon {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  transition:
    color var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.station:hover .station__icon {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 42%, transparent);
}
.station.is-active .station__icon {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 65%, transparent);
  background: color-mix(in srgb, var(--brand) 16%, var(--surface-sunken));
  box-shadow: 0 0 16px -2px color-mix(in srgb, var(--brand) 55%, transparent);
}
.station.is-active .station__icon svg {
  filter: drop-shadow(0 0 6px color-mix(in srgb, var(--brand) 70%, transparent));
}

.station__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.station__head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.station__code {
  flex-shrink: 0;
  padding: 0 6px;
  height: 18px;
  line-height: 16px;
  border-radius: 5px;
  border: 1px solid var(--line-strong);
  background: rgba(8, 14, 28, 0.55);
  color: var(--text-3);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.06em;
}
.station.is-active .station__code {
  border-color: color-mix(in srgb, var(--brand) 65%, transparent);
  background: color-mix(in srgb, var(--brand) 18%, transparent);
  color: var(--brand);
}
.station__label {
  overflow: hidden;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.station__dot {
  flex-shrink: 0;
  margin-left: auto;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
  opacity: 0;
  transform: scale(0.5);
  transition: opacity var(--dur-2) var(--ease), transform var(--dur-2) var(--ease);
}
.station.is-active .station__dot {
  opacity: 1;
  transform: scale(1);
}
.station__desc {
  overflow: hidden;
  font-size: 11.5px;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.station.is-active .station__desc {
  color: var(--text-2);
}

.station__laser {
  position: absolute;
  left: 16px;
  right: 16px;
  bottom: 0;
  height: 2px;
  border-radius: 999px;
  background: var(--grad-brand);
  box-shadow: 0 0 12px var(--brand);
  opacity: 0;
  transform: scaleX(0.35);
  transition: opacity var(--dur-2) var(--ease), transform var(--dur-2) var(--ease-out-expo);
}
.station.is-active .station__laser {
  opacity: 1;
  transform: scaleX(1);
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
