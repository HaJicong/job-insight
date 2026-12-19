<script setup lang="ts">
/**
 * 大屏指挥舱面板边框：SVG 四角折线角标 + 高光铆点 + 细描边 + 沿边流光 + 标题斜切能量底栏。
 * Props：
 * - title   面板标题（左上，带斜切发光标）
 * - corner  角标边长 px，默认 18
 * - flow    描边流光，默认 true
 * - tone    brand | violet
 * - padding 内边距，默认 '14px 18px 16px'
 * 插槽：默认、#extra（标题行右侧）
 */
import { computed, ref } from 'vue';
import { useElementSize } from '@vueuse/core';
import { isObsidian } from '@/theme/mode';

const props = withDefaults(defineProps<{ title?: string; corner?: number; flow?: boolean; tone?: 'brand' | 'violet'; padding?: string }>(), {
  title: '',
  corner: 18,
  flow: true,
  tone: 'brand',
  padding: '14px 18px 16px',
});

const el = ref<HTMLElement | null>(null);
const { width, height } = useElementSize(el, undefined, { box: 'border-box' });

const w = computed(() => Math.max(width.value, 1));
const h = computed(() => Math.max(height.value, 1));
const perimeter = computed(() => 2 * (w.value + h.value));
const corners = computed(() => {
  const c = isObsidian.value ? Math.min(props.corner, 12) : props.corner;
  const W = w.value - 1;
  const H = h.value - 1;
  return [`1,${c} 1,1 ${c},1`, `${W - c},1 ${W},1 ${W},${c}`, `${W},${H - c} ${W},${H} ${W - c},${H}`, `${c},${H} 1,${H} 1,${H - c}`];
});
const pins = computed(() => {
  const W = w.value - 1;
  const H = h.value - 1;
  return [
    [1.5, 1.5],
    [W - 0.5, 1.5],
    [W - 0.5, H - 0.5],
    [1.5, H - 0.5],
  ];
});
</script>

<template>
  <section ref="el" class="frame" :data-tone="tone" :style="{ padding }">
    <svg class="frame__svg" :viewBox="`0 0 ${w} ${h}`" :width="w" :height="h" aria-hidden="true">
      <rect x="0.5" y="0.5" :width="w - 1" :height="h - 1" class="frame__line" />
      <rect
        v-if="flow && !isObsidian"
        x="0.5"
        y="0.5"
        :width="w - 1"
        :height="h - 1"
        class="frame__flow"
        :stroke-dasharray="`${Math.min(perimeter * 0.14, 240)} ${perimeter}`"
        :style="{ '--perimeter': perimeter }"
      />
      <polyline v-for="(p, i) in corners" :key="i" :points="p" class="frame__corner" />
      <template v-if="!isObsidian">
        <circle v-for="([cx, cy], i) in pins" :key="`p${i}`" :cx="cx" :cy="cy" r="2" class="frame__pin" />
      </template>
    </svg>
    <header v-if="title || $slots.extra" class="frame__head">
      <h3 v-if="title" class="frame__title">{{ title }}</h3>
      <div v-if="$slots.extra" class="frame__extra"><slot name="extra" /></div>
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
  background:
    radial-gradient(90% 60% at 0% 0%, color-mix(in srgb, var(--tone) 9%, transparent), transparent 65%),
    linear-gradient(180deg, rgba(16, 26, 48, 0.68), rgba(10, 17, 33, 0.48));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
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
  stroke-width: 1.6;
  filter: drop-shadow(0 0 5px var(--tone));
  animation: frame-flow 7s linear infinite;
}
.frame__corner {
  fill: none;
  stroke: var(--tone);
  stroke-width: 2.2;
  filter: drop-shadow(0 0 4px var(--tone));
}
.frame__pin {
  fill: #ffffff;
  filter: drop-shadow(0 0 5px var(--tone));
}
.frame__head {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 7px;
  margin-bottom: 9px;
  border-bottom: 1px solid color-mix(in srgb, var(--tone) 22%, transparent);
}
.frame__head::after {
  content: '';
  position: absolute;
  left: 0;
  bottom: -1px;
  width: 72px;
  height: 2px;
  background: linear-gradient(90deg, var(--tone), transparent);
  box-shadow: 0 0 8px var(--tone);
}
.frame__title {
  position: relative;
  margin: 0;
  padding-left: 13px;
  font-size: var(--fs-16);
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--text-1);
  text-shadow: 0 0 14px color-mix(in srgb, var(--tone) 32%, transparent);
}
.frame__title::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 4px;
  height: 15px;
  transform: translateY(-50%) skewY(-20deg);
  background: var(--tone);
  box-shadow: 0 0 10px var(--tone);
}
.frame__extra {
  display: flex;
  align-items: center;
  gap: 6px;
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

/* ---------- Round 4 Obsidian Pilot ---------- */
html[data-theme='obsidian'] .frame {
  background: rgba(20, 22, 27, 0.88);
  box-shadow: var(--specular-top), 0 8px 24px -10px rgba(0, 0, 0, 0.55);
}
html[data-theme='obsidian'] .frame__line {
  stroke: rgba(255, 255, 255, 0.08);
  stroke-width: 1;
}
html[data-theme='obsidian'] .frame__flow {
  display: none;
  animation: none;
  filter: none;
}
html[data-theme='obsidian'] .frame__pin {
  display: none;
  filter: none;
}
html[data-theme='obsidian'] .frame__corner {
  stroke: color-mix(in srgb, var(--tone) 42%, rgba(255, 255, 255, 0.24));
  stroke-width: 1;
  filter: none;
}
html[data-theme='obsidian'] .frame__head {
  padding-bottom: 7px;
  margin-bottom: 8px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}
html[data-theme='obsidian'] .frame__head::after {
  display: none;
}
html[data-theme='obsidian'] .frame__title {
  padding-left: 0;
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--text-1);
  text-shadow: none;
}
html[data-theme='obsidian'] .frame__title::before {
  display: none;
}
</style>
