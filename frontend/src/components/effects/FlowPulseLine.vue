<script setup lang="ts">
import type { PipelineStage } from '@/types';

defineProps<{
  stages: PipelineStage[];
}>();
</script>

<template>
  <div class="flow-pulse-line" :style="{ '--stage-count': stages.length }" aria-label="数据链路流动状态">
    <div class="flow-track"></div>
    <div class="flow-progress"></div>
    <div v-for="stage in stages" :key="stage.key" class="flow-node" :data-status="stage.status">
      <span class="flow-dot"></span>
      <span class="flow-label">{{ stage.name }}</span>
    </div>
  </div>
</template>

<style scoped>
.flow-pulse-line {
  position: relative;
  display: grid;
  grid-template-columns: repeat(var(--stage-count, 6), minmax(0, 1fr));
  gap: 10px;
  min-height: 76px;
  padding: 18px 10px 0;
}

.flow-track,
.flow-progress {
  position: absolute;
  top: 27px;
  right: 42px;
  left: 42px;
  height: 2px;
  border-radius: 999px;
}

.flow-track {
  background: rgba(148, 163, 184, 0.18);
}

.flow-progress {
  overflow: hidden;
  background: linear-gradient(90deg, rgba(167, 243, 208, 0.1), rgba(167, 243, 208, 0.62), rgba(216, 180, 106, 0.48));
  box-shadow: 0 0 24px rgba(125, 211, 198, 0.16);
}

.flow-progress::after {
  position: absolute;
  inset: 0;
  content: '';
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.9), transparent);
  animation: flow-sweep 2.8s ease-in-out infinite;
}

.flow-node {
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 0;
  text-align: center;
}

.flow-dot {
  width: 20px;
  height: 20px;
  border: 3px solid var(--panel-strong);
  border-radius: 999px;
  background: var(--flow-dot);
  box-shadow: 0 0 0 1px rgba(167, 243, 208, 0.24), 0 0 18px var(--flow-glow);
  animation: pulse-node 2.6s ease-in-out infinite;
}

.flow-node[data-status='success'] {
  --flow-dot: #a7f3d0;
  --flow-glow: rgba(167, 243, 208, 0.42);
}

.flow-node[data-status='running'] {
  --flow-dot: #d8b46a;
  --flow-glow: rgba(216, 180, 106, 0.48);
}

.flow-node[data-status='failed'] {
  --flow-dot: #fb7185;
  --flow-glow: rgba(251, 113, 133, 0.46);
}

.flow-node[data-status='pending'] {
  --flow-dot: #94a3b8;
  --flow-glow: rgba(148, 163, 184, 0.3);
}

.flow-node[data-status='warning'],
.flow-node[data-status='missing'] {
  --flow-dot: #fbbf24;
  --flow-glow: rgba(251, 191, 36, 0.36);
}

.flow-label {
  display: block;
  max-width: 100%;
  margin-top: 12px;
  overflow: hidden;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 18px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@keyframes flow-sweep {
  from {
    transform: translateX(-100%);
  }
  to {
    transform: translateX(100%);
  }
}

@keyframes pulse-node {
  0%,
  100% {
    transform: scale(1);
  }
  50% {
    transform: scale(1.18);
  }
}

@media (prefers-reduced-motion: reduce) {
  .flow-progress::after,
  .flow-dot {
    animation: none;
  }
}
</style>
