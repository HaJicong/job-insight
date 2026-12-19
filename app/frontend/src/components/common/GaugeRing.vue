<script setup lang="ts">
/**
 * 环形匹配度仪表（SVG，270° 弧 + 罗盘刻度），中心数字滚动。
 * Props：
 * - value      0–1（null 显示 —）
 * - size       直径 px，默认 200
 * - thickness  弧线粗细，默认 12
 * - label      数字下方说明（如「群体匹配度」）
 * - sublabel   第二行小字（如「θ = 0.6 · 可投 312 个」）
 * - threshold  0–1，在弧上标一个琥珀色阈值刻度（如 θ）
 * - decimals   百分比小数位，默认 0
 * - colors     [起色, 终色]，默认品牌青 → 靛
 */
import { computed, onMounted, ref } from 'vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import { isObsidian } from '@/theme/mode';

const props = withDefaults(
  defineProps<{
    value?: number | null;
    size?: number;
    thickness?: number;
    label?: string;
    sublabel?: string;
    threshold?: number | null;
    decimals?: number;
    colors?: [string, string];
  }>(),
  { value: null, size: 200, thickness: 12, label: '', sublabel: '', threshold: null, decimals: 0, colors: undefined },
);

const arcColors = computed<[string, string]>(() => {
  if (props.colors) return props.colors;
  return isObsidian.value ? ['#22b8cf', '#2dd4e6'] : ['var(--brand)', 'var(--brand-2)'];
});

const uid = `gauge-${Math.random().toString(36).slice(2, 8)}`;
const r = computed(() => 100 - props.thickness / 2 - 12);
const circ = computed(() => 2 * Math.PI * r.value);
const arc = computed(() => circ.value * 0.75);
const clamp = (v: number) => Math.min(Math.max(v, 0), 1);

// 挂载后再给目标值，触发 stroke-dashoffset 过渡
const mounted = ref(false);
onMounted(() => requestAnimationFrame(() => (mounted.value = true)));
const offset = computed(() => arc.value * (1 - (mounted.value && props.value != null ? clamp(props.value) : 0)));

/** 刻度：270° 内 31 根，每 5 根一根长刻度 */
const ticks = computed(() =>
  Array.from({ length: 31 }, (_, i) => {
    const a = ((135 + i * 9) * Math.PI) / 180;
    const major = i % 5 === 0;
    const r1 = 96;
    const r2 = major ? 89 : 92;
    return { x1: 100 + r1 * Math.cos(a), y1: 100 + r1 * Math.sin(a), x2: 100 + r2 * Math.cos(a), y2: 100 + r2 * Math.sin(a), major };
  }),
);

const thresholdPos = computed(() => {
  if (props.threshold == null) return null;
  const a = ((135 + clamp(props.threshold) * 270) * Math.PI) / 180;
  const ro = r.value + props.thickness / 2 + 2;
  const ri = r.value - props.thickness / 2 - 2;
  return { x1: 100 + ro * Math.cos(a), y1: 100 + ro * Math.sin(a), x2: 100 + ri * Math.cos(a), y2: 100 + ri * Math.sin(a) };
});
</script>

<template>
  <div class="gauge" :style="{ width: `${size}px`, height: `${size}px` }">
    <svg viewBox="0 0 200 200" class="gauge__svg" role="img" :aria-label="`${label} ${value == null ? '无数据' : Math.round(value * 100) + '%'}`">
      <defs>
        <linearGradient :id="uid" x1="0" y1="1" x2="1" y2="0">
          <stop offset="0" :style="{ stopColor: arcColors[0] }" />
          <stop offset="1" :style="{ stopColor: arcColors[1] }" />
        </linearGradient>
        <filter :id="`${uid}-glow`" x="-30%" y="-30%" width="160%" height="160%">
          <feGaussianBlur stdDeviation="3.5" result="b" />
          <feMerge><feMergeNode in="b" /><feMergeNode in="SourceGraphic" /></feMerge>
        </filter>
      </defs>
      <g class="gauge__ticks">
        <line v-for="(t, i) in ticks" :key="i" :x1="t.x1" :y1="t.y1" :x2="t.x2" :y2="t.y2" :class="{ 'is-major': t.major }" />
      </g>
      <circle
        cx="100"
        cy="100"
        :r="r"
        class="gauge__track"
        :stroke-width="thickness"
        :stroke-dasharray="`${arc} ${circ}`"
        transform="rotate(135 100 100)"
      />
      <circle
        cx="100"
        cy="100"
        :r="r"
        class="gauge__bar"
        :stroke="`url(#${uid})`"
        :stroke-width="thickness"
        :stroke-dasharray="`${arc} ${circ}`"
        :stroke-dashoffset="offset"
        :filter="isObsidian ? undefined : `url(#${uid}-glow)`"
        transform="rotate(135 100 100)"
      />
      <line v-if="thresholdPos" v-bind="thresholdPos" class="gauge__threshold" />
    </svg>
    <div class="gauge__center">
      <div class="gauge__value">
        <CountUpNumber :value="value == null ? null : value * 100" :decimals="decimals" />
        <span v-if="value != null" class="gauge__pct">%</span>
      </div>
      <div v-if="label" class="gauge__label">{{ label }}</div>
      <div v-if="sublabel" class="gauge__sublabel">{{ sublabel }}</div>
    </div>
  </div>
</template>

<style scoped>
.gauge {
  position: relative;
  flex-shrink: 0;
}
.gauge__svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}
.gauge__ticks line {
  stroke: var(--line-strong);
  stroke-width: 1;
}
.gauge__ticks line.is-major {
  stroke: var(--text-3);
  stroke-width: 1.5;
}
.gauge__track {
  fill: none;
  stroke: rgba(120, 160, 255, 0.1);
  stroke-linecap: round;
}
.gauge__bar {
  fill: none;
  stroke-linecap: round;
  transition: stroke-dashoffset 1.2s var(--ease-out-expo);
}
.gauge__threshold {
  stroke: var(--gap);
  stroke-width: 2.5;
  stroke-linecap: round;
  filter: drop-shadow(0 0 4px var(--gap));
}
.gauge__center {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  pointer-events: none;
}
.gauge__value {
  display: flex;
  align-items: baseline;
  font-family: var(--font-num-cond);
  font-size: calc(var(--fs-40) * 1.1);
  font-weight: 600;
  line-height: 1;
  color: var(--text-1);
  text-shadow: var(--text-glow);
}
.gauge__pct {
  margin-left: 2px;
  font-size: var(--fs-20);
  color: var(--text-2);
}
.gauge__label {
  margin-top: 6px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.gauge__sublabel {
  font-size: var(--fs-12);
  color: var(--text-3);
}

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .gauge__bar {
  filter: none;
}
html[data-theme='obsidian'] .gauge__ticks line {
  stroke: rgba(255, 255, 255, 0.11);
}
html[data-theme='obsidian'] .gauge__ticks line.is-major {
  stroke: rgba(255, 255, 255, 0.3);
}
html[data-theme='obsidian'] .gauge__track {
  stroke: rgba(255, 255, 255, 0.08);
}
html[data-theme='obsidian'] .gauge__threshold {
  stroke-width: 2;
  filter: none;
}
html[data-theme='obsidian'] .gauge__value {
  text-shadow: none;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
</style>
