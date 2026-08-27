<script setup lang="ts">
withDefaults(
  defineProps<{
    labels?: string[];
    compact?: boolean;
  }>(),
  {
    labels: () => ['AI', 'LLM', 'Spark', 'DataX'],
    compact: false,
  },
);
</script>

<template>
  <div class="insight-orbit" :class="{ 'insight-orbit--compact': compact }" aria-hidden="true">
    <div class="orbit-ring orbit-ring-a"></div>
    <div class="orbit-ring orbit-ring-b"></div>
    <div class="orbit-ring orbit-ring-c"></div>
    <div class="orbit-core"></div>
    <div
      v-for="(label, index) in labels.slice(0, 6)"
      :key="label"
      class="orbit-node"
      :style="{ '--node-index': index, '--node-total': Math.min(labels.length, 6) }"
    ></div>
  </div>
</template>

<style scoped>
.insight-orbit {
  position: relative;
  width: min(42vw, 520px);
  aspect-ratio: 1;
  opacity: 0.88;
  pointer-events: none;
}

.insight-orbit--compact {
  width: 160px;
  opacity: 0.62;
}

.orbit-ring,
.orbit-core,
.orbit-node {
  position: absolute;
  border-radius: 999px;
}

.orbit-ring {
  inset: var(--orbit-inset);
  border: 1px solid rgba(167, 243, 208, 0.18);
  background:
    conic-gradient(from 90deg, transparent, rgba(167, 243, 208, 0.22), transparent 34%, rgba(216, 180, 106, 0.18), transparent 68%),
    radial-gradient(circle, transparent 58%, rgba(255, 255, 255, 0.04));
  mask-image: radial-gradient(circle, transparent 58%, black 59%);
  animation: orbit-spin var(--orbit-speed) linear infinite;
}

.orbit-ring-a {
  --orbit-inset: 2%;
  --orbit-speed: 18s;
}

.orbit-ring-b {
  --orbit-inset: 15%;
  --orbit-speed: 24s;
  animation-direction: reverse;
}

.orbit-ring-c {
  --orbit-inset: 29%;
  --orbit-speed: 15s;
  border-color: rgba(216, 180, 106, 0.16);
}

.orbit-core {
  inset: 38%;
  display: grid;
  place-items: center;
  border: 1px solid rgba(255, 255, 255, 0.13);
  color: rgba(229, 255, 245, 0.84);
  font-size: 12px;
  letter-spacing: 0;
  background:
    linear-gradient(145deg, rgba(255, 255, 255, 0.12), transparent),
    rgba(255, 255, 255, 0.06);
  box-shadow: 0 0 34px rgba(125, 211, 198, 0.18), inset 0 1px 0 rgba(255, 255, 255, 0.13);
  backdrop-filter: blur(16px);
}

.orbit-node {
  top: 50%;
  left: 50%;
  display: grid;
  width: 14px;
  height: 14px;
  place-items: center;
  border: 1px solid rgba(167, 243, 208, 0.2);
  color: rgba(229, 255, 245, 0.88);
  font-size: 0;
  background: rgba(10, 16, 23, 0.58);
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.18), 0 0 20px rgba(125, 211, 198, 0.12);
  backdrop-filter: blur(14px);
  transform:
    translate(-50%, -50%)
    rotate(calc(360deg / var(--node-total) * var(--node-index)))
    translateY(calc(-1 * min(19vw, 226px)))
    rotate(calc(-360deg / var(--node-total) * var(--node-index)));
}


.insight-orbit--compact .orbit-node {
  display: none;
}

@keyframes orbit-spin {
  to {
    transform: rotate(360deg);
  }
}

:global(:root[data-theme='light']) .orbit-ring {
  border-color: rgba(15, 118, 110, 0.18);
}

:global(:root[data-theme='light']) .orbit-core,
:global(:root[data-theme='light']) .orbit-node {
  color: rgba(15, 23, 42, 0.72);
  background: rgba(255, 255, 255, 0.58);
}

@media (prefers-reduced-motion: reduce) {
  .orbit-ring {
    animation: none;
  }
}
</style>
