<script setup lang="ts">
/**
 * 扫描线：一道发光横线自上而下掠过父容器（父元素需 position: relative），带拖尾光幕。
 * JD 透镜「解析」时使用：active 变 true 开始扫，扫完发出 done（loop 时一直扫直到 active=false）。
 * Props：active、duration（毫秒，默认 1600）、loop、color（默认品牌青）
 */
import { ref, watch } from 'vue';

const props = withDefaults(defineProps<{ active?: boolean; duration?: number; loop?: boolean; color?: string }>(), {
  active: false,
  duration: 1600,
  loop: false,
  color: 'var(--brand)',
});
const emit = defineEmits<{ done: [] }>();

const run = ref(0);
const running = ref(false);

watch(
  () => props.active,
  (on) => {
    running.value = on;
    if (on) run.value += 1;
  },
  { immediate: true },
);

function onEnd() {
  if (props.loop && props.active) return;
  running.value = false;
  emit('done');
}
</script>

<template>
  <div v-if="running" :key="run" class="scan" aria-hidden="true">
    <div
      class="scan__rail"
      :style="{ animationDuration: `${duration}ms`, animationIterationCount: loop ? 'infinite' : 1, '--scan-color': color }"
      @animationend="onEnd"
    >
      <div class="scan__beam" />
    </div>
  </div>
</template>

<style scoped>
.scan {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
  border-radius: inherit;
  z-index: 5;
}
.scan__rail {
  position: absolute;
  inset: 0;
  transform: translateY(0);
  animation-name: scan-move;
  animation-timing-function: cubic-bezier(0.45, 0, 0.25, 1);
  animation-fill-mode: forwards;
}
.scan__beam {
  position: absolute;
  left: 0;
  right: 0;
  top: -120px;
  height: 120px;
  background: linear-gradient(180deg, transparent 0%, color-mix(in srgb, var(--scan-color) 14%, transparent) 70%, color-mix(in srgb, var(--scan-color) 35%, transparent) 100%);
}
.scan__beam::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 2px;
  background: var(--scan-color);
  box-shadow: 0 0 12px var(--scan-color), 0 0 28px var(--scan-color);
}
@keyframes scan-move {
  from { transform: translateY(0); }
  to { transform: translateY(calc(100% + 120px)); }
}
</style>
