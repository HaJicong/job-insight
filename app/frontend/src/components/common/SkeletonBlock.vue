<script setup lang="ts">
/**
 * 骨架屏闪光块。
 * Props：width（默认 100%）、height（数字为 px，默认 16）、radius、lines（>1 时渲染多行，末行 60% 宽）、circle（圆形）
 */
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{ width?: string | number; height?: string | number; radius?: string; lines?: number; circle?: boolean }>(),
  { width: '100%', height: 16, radius: 'var(--radius-sm)', lines: 1, circle: false },
);

const px = (v: string | number) => (typeof v === 'number' ? `${v}px` : v);
const style = computed(() => ({
  width: props.circle ? px(props.height) : px(props.width),
  height: px(props.height),
  borderRadius: props.circle ? '50%' : props.radius,
}));
</script>

<template>
  <div v-if="lines > 1" class="flex flex-col gap-2" aria-busy="true" :style="{ width: px(width) }">
    <span v-for="i in lines" :key="i" class="skeleton" :style="{ ...style, width: i === lines ? '60%' : '100%' }" />
  </div>
  <span v-else class="skeleton" aria-busy="true" :style="style" />
</template>

<style scoped>
.skeleton {
  display: block;
  background:
    linear-gradient(100deg, transparent 30%, rgba(120, 160, 255, 0.12) 50%, transparent 70%) 0 0 / 200% 100%,
    rgba(120, 160, 255, 0.06);
  animation: shimmer 1.6s ease-in-out infinite;
}
@keyframes shimmer {
  from { background-position: 150% 0, 0 0; }
  to { background-position: -50% 0, 0 0; }
}
</style>
