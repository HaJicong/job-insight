<script setup lang="ts">
/**
 * 大屏面板边框：SVG 四角折线角标 + 细描边 + 沿边流动的光（DataV 风格，自绘）。
 * Props：
 * - title   面板标题（左上，带斜切标签）
 * - corner  角标边长 px，默认 18
 * - flow    描边流光，默认 true
 * - tone    brand | violet
 * - padding 内边距，默认 '16px 18px'
 * 插槽：默认、#extra（标题行右侧）
 */
import { computed, ref } from 'vue';
import { useElementSize } from '@vueuse/core';

const props = withDefaults(defineProps<{ title?: string; corner?: number; flow?: boolean; tone?: 'brand' | 'violet'; padding?: string }>(), {
  title: '',
  corner: 18,
  flow: true,
  tone: 'brand',
  padding: '16px 18px',
});

const el = ref<HTMLElement | null>(null);
const { width, height } = useElementSize(el, undefined, { box: 'border-box' });

const w = computed(() => Math.max(width.value, 1));
const h = computed(() => Math.max(height.value, 1));
const perimeter = computed(() => 2 * (w.value + h.value));
const corners = computed(() => {
  const c = props.corner;
  const W = w.value - 1;
  const H = h.value - 1;
  return [`1,${c} 1,1 ${c},1`, `${W - c},1 ${W},1 ${W},${c}`, `${W},${H - c} ${W},${H} ${W - c},${H}`, `${c},${H} 1,${H} 1,${H - c}`];
});
</script>

<template>
  <section ref="el" class="frame" :data-tone="tone" :style="{ padding }">
    <svg class="frame__svg" :viewBox="`0 0 ${w} ${h}`" :width="w" :height="h" aria-hidden="true">
      <rect x="0.5" y="0.5" :width="w - 1" :height="h - 1" class="frame__line" />
      <rect
        v-if="flow"
        x="0.5"
        y="0.5"
        :width="w - 1"
        :height="h - 1"
        class="frame__flow"
        :stroke-dasharray="`${Math.min(perimeter * 0.12, 220)} ${perimeter}`"
        :style="{ '--perimeter': perimeter }"
      />
      <polyline v-for="(p, i) in corners" :key="i" :points="p" class="frame__corner" />
    </svg>
    <header v-if="title || $slots.extra" class="frame__head">
      <h3 v-if="title" class="frame__title">{{ title }}</h3>
      <slot name="extra" />
    </header>
    <div class="frame__body"><slot /></div>
  </section>
</template>

<style scoped>
.frame {
  --tone: var(--brand);
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: linear-gradient(180deg, rgba(17, 26, 46, 0.55), rgba(11, 18, 34, 0.35));
}
.frame[data-tone='violet'] { --tone: var(--brand-2); }
.frame__svg {
  position: absolute;
  inset: 0;
  overflow: visible;
  pointer-events: none;
}
.frame__line {
  fill: none;
  stroke: var(--line);
}
.frame__flow {
  fill: none;
  stroke: var(--tone);
  stroke-width: 1.5;
  filter: drop-shadow(0 0 4px var(--tone));
  animation: frame-flow 7s linear infinite;
}
.frame__corner {
  fill: none;
  stroke: var(--tone);
  stroke-width: 2;
  filter: drop-shadow(0 0 3px var(--tone));
}
.frame__head {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}
.frame__title {
  position: relative;
  margin: 0;
  padding-left: 12px;
  font-size: var(--fs-16);
  font-weight: 600;
  letter-spacing: 0.08em;
  color: var(--text-1);
}
.frame__title::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 4px;
  height: 14px;
  transform: translateY(-50%) skewY(-20deg);
  background: var(--tone);
  box-shadow: 0 0 8px var(--tone);
}
.frame__body {
  position: relative;
  flex: 1;
  min-height: 0;
}
@keyframes frame-flow {
  from { stroke-dashoffset: 0; }
  to { stroke-dashoffset: calc(var(--perimeter) * -1); }
}
</style>
