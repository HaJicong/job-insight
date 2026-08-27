<script setup lang="ts">
withDefaults(
  defineProps<{
    bars?: number;
    active?: boolean;
  }>(),
  {
    bars: 9,
    active: true,
  },
);
</script>

<template>
  <span class="signal-bars" :data-active="active" aria-hidden="true">
    <span v-for="index in bars" :key="index" :style="{ '--bar-index': index }"></span>
  </span>
</template>

<style scoped>
.signal-bars {
  display: inline-flex;
  align-items: end;
  gap: 3px;
  height: 24px;
}

.signal-bars span {
  width: 3px;
  height: calc(7px + (var(--bar-index) % 5) * 3px);
  border-radius: 999px;
  background: linear-gradient(180deg, #a7f3d0, rgba(216, 180, 106, 0.72));
  opacity: 0.72;
  transform-origin: bottom;
  animation: signal-wave 1.55s ease-in-out infinite;
  animation-delay: calc(var(--bar-index) * 70ms);
}

.signal-bars[data-active='false'] span {
  animation-play-state: paused;
  opacity: 0.42;
}

@keyframes signal-wave {
  0%,
  100% {
    transform: scaleY(0.58);
  }
  50% {
    transform: scaleY(1.12);
  }
}

@media (prefers-reduced-motion: reduce) {
  .signal-bars span {
    animation: none;
  }
}
</style>
