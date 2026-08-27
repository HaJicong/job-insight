<script setup lang="ts">
interface SignalNode {
  label: string;
  value: string | number;
  tone?: 'emerald' | 'amber' | 'slate';
}

withDefaults(
  defineProps<{
    nodes: SignalNode[];
    active?: boolean;
  }>(),
  {
    active: true,
  },
);
</script>

<template>
  <div class="signal-constellation" :data-active="active" aria-label="洞察信号星图">
    <div class="constellation-grid"></div>
    <div class="constellation-orbit constellation-orbit-a"></div>
    <div class="constellation-orbit constellation-orbit-b"></div>
    <div class="constellation-core">
      <span>INSIGHT</span>
      <strong>聚合中</strong>
    </div>
    <div
      v-for="(node, index) in nodes.slice(0, 5)"
      :key="node.label"
      class="signal-node"
      :class="`signal-node-${index}`"
      :data-tone="node.tone || 'emerald'"
    >
      <span>{{ node.label }}</span>
      <strong>{{ node.value }}</strong>
    </div>
  </div>
</template>

<style scoped>
.signal-constellation {
  position: relative;
  min-height: 196px;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 8px;
  background:
    radial-gradient(circle at 50% 48%, rgba(167, 243, 208, 0.12), transparent 34%),
    linear-gradient(145deg, rgba(255, 255, 255, 0.09), transparent 42%),
    rgba(255, 255, 255, 0.045);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(18px);
}

.constellation-grid {
  position: absolute;
  inset: 0;
  opacity: 0.42;
  background-image:
    linear-gradient(rgba(255, 255, 255, 0.05) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.045) 1px, transparent 1px);
  background-size: 28px 28px;
  mask-image: radial-gradient(circle at 50% 50%, black, transparent 76%);
}

.constellation-orbit {
  position: absolute;
  inset: 28px 46px;
  border: 1px solid rgba(167, 243, 208, 0.18);
  border-radius: 999px;
}

.constellation-orbit-a {
  transform: rotate(-12deg);
}

.constellation-orbit-b {
  border-color: rgba(216, 180, 106, 0.16);
  transform: rotate(24deg) scale(0.72);
}

.signal-constellation[data-active='true'] .constellation-orbit-a {
  animation: orbit-drift-a 11s linear infinite;
}

.signal-constellation[data-active='true'] .constellation-orbit-b {
  animation: orbit-drift-b 13s linear infinite reverse;
}

.constellation-core {
  position: absolute;
  top: 50%;
  left: 50%;
  display: grid;
  width: 108px;
  height: 108px;
  place-items: center;
  padding: 22px 10px;
  border: 1px solid rgba(167, 243, 208, 0.2);
  border-radius: 999px;
  color: #a7f3d0;
  background:
    radial-gradient(circle, rgba(167, 243, 208, 0.18), rgba(167, 243, 208, 0.035) 62%, transparent 100%),
    rgba(3, 7, 18, 0.34);
  box-shadow: 0 0 32px rgba(125, 211, 198, 0.16), inset 0 0 28px rgba(167, 243, 208, 0.08);
  text-align: center;
  transform: translate(-50%, -50%);
}

.constellation-core span,
.signal-node span {
  color: var(--text-muted);
  font-size: 11px;
  letter-spacing: 0;
}

.constellation-core strong {
  display: block;
  font-size: 18px;
  line-height: 22px;
}

.signal-node {
  position: absolute;
  min-width: 104px;
  padding: 10px 12px;
  border: 1px solid var(--signal-line);
  border-radius: 8px;
  color: var(--signal-color);
  background:
    linear-gradient(145deg, rgba(255, 255, 255, 0.12), transparent),
    var(--signal-bg);
  box-shadow: 0 16px 36px rgba(0, 0, 0, 0.16);
}

.signal-node::before {
  position: absolute;
  top: 50%;
  right: 100%;
  width: 52px;
  height: 1px;
  content: '';
  background: linear-gradient(90deg, transparent, var(--signal-line));
}

.signal-node strong {
  display: block;
  margin-top: 4px;
  overflow: hidden;
  font-size: 15px;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.signal-node[data-tone='emerald'] {
  --signal-color: #a7f3d0;
  --signal-line: rgba(167, 243, 208, 0.25);
  --signal-bg: rgba(167, 243, 208, 0.075);
}

.signal-node[data-tone='amber'] {
  --signal-color: #f4d28a;
  --signal-line: rgba(216, 180, 106, 0.26);
  --signal-bg: rgba(216, 180, 106, 0.075);
}

.signal-node[data-tone='slate'] {
  --signal-color: #d4dbe5;
  --signal-line: rgba(203, 213, 225, 0.2);
  --signal-bg: rgba(203, 213, 225, 0.06);
}

.signal-node-0 {
  top: 18px;
  left: 18px;
}

.signal-node-0::before,
.signal-node-1::before {
  right: auto;
  left: 100%;
  background: linear-gradient(90deg, var(--signal-line), transparent);
}

.signal-node-1 {
  top: 20px;
  right: 18px;
}

.signal-node-2 {
  right: 18px;
  bottom: 18px;
}

.signal-node-3 {
  bottom: 18px;
  left: 18px;
}

.signal-node-3::before {
  right: auto;
  left: 100%;
  background: linear-gradient(90deg, var(--signal-line), transparent);
}

.signal-node-4 {
  top: 50%;
  right: 22px;
  transform: translateY(-50%);
}

@keyframes orbit-drift-a {
  to {
    transform: rotate(348deg);
  }
}

@keyframes orbit-drift-b {
  to {
    transform: rotate(384deg) scale(0.72);
  }
}

:global(:root[data-theme='light']) .constellation-core {
  background: rgba(255, 255, 255, 0.62);
}

:global(:root[data-theme='light']) .signal-node[data-tone='emerald'] {
  --signal-color: #0f766e;
}

:global(:root[data-theme='light']) .signal-node[data-tone='amber'] {
  --signal-color: #a16207;
}

:global(:root[data-theme='light']) .signal-node[data-tone='slate'] {
  --signal-color: #334155;
}

@media (max-width: 900px) {
  .signal-constellation {
    min-height: 240px;
  }

  .signal-node-4 {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .constellation-orbit-a,
  .constellation-orbit-b {
    animation: none !important;
  }
}
</style>
