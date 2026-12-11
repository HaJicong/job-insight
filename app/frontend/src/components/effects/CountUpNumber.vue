<script setup lang="ts">
/**
 * 数字滚动。首次进入视口时从 0 滚到目标值，之后数值变化从当前值滚到新值（大屏 60 秒刷新用）。
 * Props：
 * - value     目标值；null/undefined 显示 placeholder
 * - duration  毫秒，默认 1200
 * - decimals  小数位，默认 0
 * - prefix / suffix 前后缀（如 ¥、%、+）
 * - format    自定义格式化函数（优先于 decimals 与千分位）
 * - placeholder 空值占位，默认 —
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(
  defineProps<{
    value?: number | null;
    duration?: number;
    decimals?: number;
    prefix?: string;
    suffix?: string;
    format?: (v: number) => string;
    placeholder?: string;
  }>(),
  { value: null, duration: 1200, decimals: 0, prefix: '', suffix: '', format: undefined, placeholder: '—' },
);

const el = ref<HTMLElement | null>(null);
const shown = ref<number | null>(null);
let raf = 0;
let started = false;
let io: IntersectionObserver | null = null;

function fmt(v: number) {
  if (props.format) return props.format(v);
  return v.toLocaleString('zh-CN', { minimumFractionDigits: props.decimals, maximumFractionDigits: props.decimals });
}

function animateTo(target: number) {
  cancelAnimationFrame(raf);
  const from = shown.value ?? 0;
  if (prefersReducedMotion() || from === target) {
    shown.value = target;
    return;
  }
  const t0 = performance.now();
  const step = (now: number) => {
    const p = Math.min((now - t0) / props.duration, 1);
    const eased = p === 1 ? 1 : 1 - Math.pow(2, -10 * p); // easeOutExpo
    shown.value = from + (target - from) * eased;
    if (p < 1) raf = requestAnimationFrame(step);
  };
  raf = requestAnimationFrame(step);
}

function start() {
  started = true;
  if (typeof props.value === 'number' && Number.isFinite(props.value)) animateTo(props.value);
}

onMounted(() => {
  if (!el.value || !('IntersectionObserver' in window)) return start();
  io = new IntersectionObserver(([entry]) => {
    if (entry.isIntersecting) {
      io?.disconnect();
      start();
    }
  });
  io.observe(el.value);
});

watch(
  () => props.value,
  (v) => {
    if (!started) return;
    if (typeof v === 'number' && Number.isFinite(v)) animateTo(v);
    else shown.value = null;
  },
);

onBeforeUnmount(() => {
  cancelAnimationFrame(raf);
  io?.disconnect();
});
</script>

<template>
  <span ref="el" class="count-up num" :aria-label="value == null ? placeholder : `${prefix}${fmt(value)}${suffix}`">
    <template v-if="value == null">{{ placeholder }}</template>
    <template v-else>{{ prefix }}{{ fmt(shown ?? 0) }}{{ suffix }}</template>
  </span>
</template>

<style scoped>
.count-up {
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
</style>
