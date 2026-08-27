<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';

const props = withDefaults(
  defineProps<{
    value: number | string;
    duration?: number;
    decimals?: number;
    suffix?: string;
  }>(),
  {
    duration: 900,
    decimals: 0,
    suffix: '',
  },
);

const display = ref(String(props.value));

const numericValue = computed(() => {
  if (typeof props.value === 'number') return props.value;
  const normalized = props.value.replace(/,/g, '');
  const parsed = Number(normalized);
  return Number.isFinite(parsed) ? parsed : null;
});

function formatValue(value: number) {
  return value.toLocaleString('zh-CN', {
    maximumFractionDigits: props.decimals,
    minimumFractionDigits: props.decimals,
  });
}

function shouldReduceMotion() {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

function animate() {
  const target = numericValue.value;
  if (target === null || shouldReduceMotion()) {
    display.value = `${props.value}${props.suffix}`;
    return;
  }

  const endValue = target;
  const startedAt = performance.now();
  const start = 0;

  function step(now: number) {
    const progress = Math.min((now - startedAt) / props.duration, 1);
    const eased = 1 - Math.pow(1 - progress, 3);
    display.value = `${formatValue(start + (endValue - start) * eased)}${props.suffix}`;
    if (progress < 1) {
      requestAnimationFrame(step);
    }
  }

  requestAnimationFrame(step);
}

onMounted(animate);
watch(() => props.value, animate);
</script>

<template>
  <span>{{ display }}</span>
</template>
