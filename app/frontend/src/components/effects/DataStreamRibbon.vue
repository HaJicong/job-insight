<script setup lang="ts">
/**
 * 数据流滚动条（无缝跑马灯），大屏底部 ticker、首页动态等使用。
 * 悬停暂停；「减少动态效果」时改为可横向滚动的静态条。
 * Props：
 * - items   { key?, label?, text, tone? }[]；tone: brand | violet | ok | gap | risk
 * - speed   像素/秒，默认 48
 * - pauseOnHover 默认 true
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

export interface StreamItem {
  key?: string | number;
  label?: string;
  text: string;
  tone?: 'brand' | 'violet' | 'ok' | 'gap' | 'risk';
}

const props = withDefaults(defineProps<{ items: StreamItem[]; speed?: number; pauseOnHover?: boolean }>(), {
  speed: 48,
  pauseOnHover: true,
});

const track = ref<HTMLElement | null>(null);
const width = ref(0);
const reduced = ref(false);
let ro: ResizeObserver | null = null;

const duration = computed(() => `${Math.max(width.value / 2 / props.speed, 8)}s`);
const loop = computed(() => (reduced.value ? props.items : [...props.items, ...props.items]));

onMounted(() => {
  reduced.value = prefersReducedMotion();
  if (!track.value) return;
  ro = new ResizeObserver(() => (width.value = track.value?.scrollWidth ?? 0));
  ro.observe(track.value);
});
onBeforeUnmount(() => ro?.disconnect());
</script>

<template>
  <div v-if="items.length" class="ribbon" :class="{ 'is-static': reduced, 'can-pause': pauseOnHover }" role="marquee">
    <div ref="track" class="ribbon__track" :style="{ animationDuration: duration }">
      <span v-for="(item, i) in loop" :key="`${item.key ?? item.text}-${i}`" class="ribbon__item" :data-tone="item.tone ?? 'brand'" :aria-hidden="i >= items.length">
        <i class="ribbon__dot" />
        <b v-if="item.label" class="ribbon__label">{{ item.label }}</b>
        <span class="ribbon__text">{{ item.text }}</span>
      </span>
    </div>
  </div>
</template>

<style scoped>
.ribbon {
  position: relative;
  overflow: hidden;
  contain: layout paint;
  -webkit-mask-image: linear-gradient(90deg, transparent, #000 6%, #000 94%, transparent);
  mask-image: linear-gradient(90deg, transparent, #000 6%, #000 94%, transparent);
}
.ribbon__track {
  display: inline-flex;
  gap: 40px;
  padding: 0 20px;
  white-space: nowrap;
  will-change: transform;
  animation: ribbon-scroll linear infinite;
}
.ribbon.can-pause:hover .ribbon__track {
  animation-play-state: paused;
}
.ribbon.is-static {
  overflow-x: auto;
}
.ribbon.is-static .ribbon__track {
  animation: none;
}
.ribbon__item {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-14);
  color: var(--text-2);
}
.ribbon__item[data-tone='brand'] { --tone: var(--brand); }
.ribbon__item[data-tone='violet'] { --tone: var(--brand-2); }
.ribbon__item[data-tone='ok'] { --tone: var(--ok); }
.ribbon__item[data-tone='gap'] { --tone: var(--gap); }
.ribbon__item[data-tone='risk'] { --tone: var(--risk); }
.ribbon__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--tone);
  box-shadow: 0 0 10px var(--tone);
}
.ribbon__label {
  font-weight: 600;
  color: var(--tone);
}
@keyframes ribbon-scroll {
  from { transform: translateX(0); }
  to { transform: translateX(-50%); }
}
html[data-theme='obsidian'] .ribbon__dot {
  width: 5px;
  height: 5px;
  box-shadow: none;
}
</style>
