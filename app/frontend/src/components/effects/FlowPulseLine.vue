<script setup lang="ts">
/**
 * 流程脉冲线：一排站点由轨道串起，已完成段发光，光点沿轨道流动（调度链路、处理步骤等）。
 * Props：
 * - stages      { key, label, hint?, status? }[]；status: done | active | pending | error
 * - activeIndex 未给 status 时按序号推断：之前 done、当前 active、之后 pending
 * - vertical    纵向排列（窄屏或侧栏使用）
 */
import { computed } from 'vue';

export interface FlowStage {
  key: string;
  label: string;
  hint?: string;
  status?: 'done' | 'active' | 'pending' | 'error';
}

const props = withDefaults(defineProps<{ stages: FlowStage[]; activeIndex?: number; vertical?: boolean }>(), {
  activeIndex: -1,
  vertical: false,
});

const resolved = computed(() =>
  props.stages.map((s, i) => ({
    ...s,
    status: s.status ?? (props.activeIndex < 0 ? 'pending' : i < props.activeIndex ? 'done' : i === props.activeIndex ? 'active' : 'pending'),
  })),
);

/** 已点亮的进度比例（到最后一个 done/active 站点） */
const progress = computed(() => {
  const n = resolved.value.length;
  if (n < 2) return 0;
  const last = resolved.value.reduce((acc, s, i) => (s.status === 'done' || s.status === 'active' ? i : acc), -1);
  return Math.max(last, 0) / (n - 1);
});
</script>

<template>
  <div class="flow" :class="{ 'is-vertical': vertical }" :style="{ '--n': stages.length, '--p': progress }" role="list">
    <div class="flow__rail" aria-hidden="true"><div class="flow__fill" /></div>
    <div v-for="s in resolved" :key="s.key" class="flow__node" :data-status="s.status" role="listitem">
      <span class="flow__dot" />
      <span class="flow__label">{{ s.label }}</span>
      <span v-if="s.hint" class="flow__hint">{{ s.hint }}</span>
    </div>
  </div>
</template>

<style scoped>
.flow {
  --dot: 14px;
  position: relative;
  display: grid;
  grid-template-columns: repeat(var(--n), minmax(0, 1fr));
  padding-top: 4px;
}
.flow__rail {
  position: absolute;
  top: calc(4px + var(--dot) / 2 - 1px);
  left: calc(100% / var(--n) / 2);
  right: calc(100% / var(--n) / 2);
  height: 2px;
  border-radius: 2px;
  background: var(--line-strong);
  overflow: hidden;
}
.flow__fill {
  position: absolute;
  inset: 0;
  transform-origin: left;
  transform: scaleX(var(--p));
  background: var(--grad-brand);
  box-shadow: 0 0 12px var(--brand);
  transition: transform var(--dur-3) var(--ease);
}
.flow__fill::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.85), transparent);
  width: 30%;
  animation: flow-sweep 2.4s var(--ease) infinite;
}
.flow__node {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 0;
  text-align: center;
  gap: 6px;
}
.flow__dot {
  width: var(--dot);
  height: var(--dot);
  border-radius: 50%;
  border: 2px solid var(--bg-0);
  background: var(--c, var(--text-3));
  box-shadow: 0 0 0 1px var(--c, var(--line-strong)), 0 0 14px color-mix(in srgb, var(--c, transparent) 70%, transparent);
}
.flow__node[data-status='done'] { --c: var(--brand); }
.flow__node[data-status='active'] { --c: var(--brand-2); }
.flow__node[data-status='error'] { --c: var(--risk); }
.flow__node[data-status='active'] .flow__dot {
  animation: flow-pulse 1.6s ease-in-out infinite;
}
.flow__label {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.flow__node[data-status='pending'] .flow__label { color: var(--text-3); }
.flow__hint {
  font-size: var(--fs-12);
  color: var(--text-3);
}
/* 纵向 */
.flow.is-vertical {
  grid-template-columns: 1fr;
  grid-template-rows: repeat(var(--n), auto);
  gap: 18px;
  padding: 0;
}
.flow.is-vertical .flow__rail {
  top: calc(var(--dot) / 2);
  bottom: calc(var(--dot) / 2);
  left: calc(var(--dot) / 2 - 1px);
  right: auto;
  width: 2px;
  height: auto;
}
.flow.is-vertical .flow__fill {
  transform-origin: top;
  transform: scaleY(var(--p));
}
.flow.is-vertical .flow__node {
  flex-direction: row;
  align-items: center;
  text-align: left;
  gap: 12px;
}
@keyframes flow-sweep {
  from { transform: translateX(-100%); }
  to { transform: translateX(340%); }
}
@keyframes flow-pulse {
  50% { transform: scale(1.25); }
}

/* ========== Round 4: Obsidian FlowPulseLine Overrides ========== */
html[data-theme='obsidian'] .flow {
  --dot: 10px;
}
html[data-theme='obsidian'] .flow__rail {
  top: calc(4px + var(--dot) / 2 - 0.5px);
  height: 1px;
  border-radius: 0;
  background: var(--line-strong);
}
html[data-theme='obsidian'] .flow.is-vertical .flow__rail {
  left: calc(var(--dot) / 2 - 0.5px);
  width: 1px;
  height: auto;
}
html[data-theme='obsidian'] .flow__fill {
  background: var(--brand);
  box-shadow: none;
}
html[data-theme='obsidian'] .flow__fill::after {
  display: none;
  animation: none;
}
html[data-theme='obsidian'] .flow__dot {
  border: 2px solid var(--bg-0);
  background: var(--c, var(--text-3));
  box-shadow: none;
}
html[data-theme='obsidian'] .flow__node[data-status='done'],
html[data-theme='obsidian'] .flow__node[data-status='active'] {
  --c: var(--brand);
}
html[data-theme='obsidian'] .flow__node[data-status='pending'] .flow__dot {
  background: var(--surface-2);
  box-shadow: inset 0 0 0 1px var(--line-strong);
}
html[data-theme='obsidian'] .flow__node[data-status='active'] .flow__dot {
  animation: none;
  box-shadow: 0 0 0 2px rgba(45, 212, 230, 0.24);
}
</style>
