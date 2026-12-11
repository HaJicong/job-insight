<script setup lang="ts">
/**
 * 发光罗盘（SVG），Landing 主视觉，登录页与大屏可复用（同页只放一个，渐变 id 全局）。
 * 外圈刻度缓慢旋转、中圈五个航站点依次点亮（对应五步求职导航）、雷达扫描、星座连线、指针轻摆。
 * 指针视差：随鼠标轻微倾斜（「减少动态效果」时关闭）。
 * Props：lit 已点亮的航站数（0–5，和下方航线同步）
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(defineProps<{ lit?: number }>(), { lit: 0 });

const C = 300;
const polar = (r: number, deg: number) => {
  const a = ((deg - 90) * Math.PI) / 180;
  return { x: C + r * Math.cos(a), y: C + r * Math.sin(a) };
};

/** 外圈刻度：每 2° 一根，10° 长刻度，30° 标数字 */
const ticks = Array.from({ length: 180 }, (_, i) => {
  const deg = i * 2;
  const major = deg % 10 === 0;
  const p1 = polar(270, deg);
  const p2 = polar(major ? 254 : 262, deg);
  return { x1: p1.x, y1: p1.y, x2: p2.x, y2: p2.y, major };
});
const tickLabels = Array.from({ length: 12 }, (_, i) => {
  const deg = i * 30;
  const p = polar(238, deg);
  return { ...p, deg, text: String(deg).padStart(3, '0') };
});
const cardinals = [
  { t: 'N', ...polar(212, 0), hot: true },
  { t: 'E', ...polar(212, 90), hot: false },
  { t: 'S', ...polar(212, 180), hot: false },
  { t: 'W', ...polar(212, 270), hot: false },
];

/** 五个航站点，均匀分布在中圈 */
const stations = Array.from({ length: 5 }, (_, i) => ({ ...polar(186, -54 + i * 72), no: i + 1 }));

/** 罗盘内的「技能星座」 */
const stars = [
  [228, 196, 2.2],
  [262, 150, 1.6],
  [330, 168, 2.6],
  [388, 214, 1.8],
  [404, 300, 2],
  [372, 382, 1.6],
  [214, 392, 2.4],
  [184, 318, 1.6],
] as const;
const links = [
  [0, 1],
  [1, 2],
  [2, 3],
  [3, 4],
  [4, 5],
  [6, 7],
  [7, 0],
] as const;

/** 罗盘玫瑰：4 个长尖 + 4 个短尖，每个尖分明暗两半 */
function point(deg: number, len: number, w: number) {
  const tip = polar(len, deg);
  const l = polar(w, deg - 90);
  const r = polar(w, deg + 90);
  return { light: `M${C},${C} L${l.x},${l.y} L${tip.x},${tip.y} Z`, dark: `M${C},${C} L${r.x},${r.y} L${tip.x},${tip.y} Z` };
}
const rose = [...[0, 90, 180, 270].map((d) => ({ ...point(d, 112, 16), major: true })), ...[45, 135, 225, 315].map((d) => ({ ...point(d, 70, 11), major: false }))];

// 视差倾斜
const tilt = ref({ x: 0, y: 0 });
let raf = 0;
let target = { x: 0, y: 0 };
function onMove(e: MouseEvent) {
  target = { x: (e.clientY / window.innerHeight - 0.5) * -10, y: (e.clientX / window.innerWidth - 0.5) * 12 };
  if (!raf) raf = requestAnimationFrame(tick);
}
function tick() {
  tilt.value = { x: tilt.value.x + (target.x - tilt.value.x) * 0.08, y: tilt.value.y + (target.y - tilt.value.y) * 0.08 };
  raf = Math.abs(target.x - tilt.value.x) + Math.abs(target.y - tilt.value.y) > 0.05 ? requestAnimationFrame(tick) : 0;
}
onMounted(() => {
  if (!prefersReducedMotion()) window.addEventListener('mousemove', onMove, { passive: true });
});
onBeforeUnmount(() => {
  window.removeEventListener('mousemove', onMove);
  cancelAnimationFrame(raf);
});

const tiltStyle = computed(() => ({ transform: `perspective(1200px) rotateX(${tilt.value.x}deg) rotateY(${tilt.value.y}deg)` }));
</script>

<template>
  <div class="dial" aria-hidden="true">
    <div class="dial__tilt" :style="tiltStyle">
      <div class="dial__halo" />
      <div class="dial__sweep" />
      <svg viewBox="0 0 600 600" class="dial__svg">
        <defs>
          <linearGradient id="dial-brand" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" style="stop-color: var(--brand)" />
            <stop offset="1" style="stop-color: var(--brand-2)" />
          </linearGradient>
          <linearGradient id="dial-needle" x1="0" y1="1" x2="0" y2="0">
            <stop offset="0" style="stop-color: var(--brand); stop-opacity: 0.2" />
            <stop offset="1" style="stop-color: #ffffff" />
          </linearGradient>
          <radialGradient id="dial-core">
            <stop offset="0" style="stop-color: var(--brand); stop-opacity: 0.18" />
            <stop offset="1" style="stop-color: var(--brand); stop-opacity: 0" />
          </radialGradient>
          <filter id="dial-glow" x="-50%" y="-50%" width="200%" height="200%">
            <feGaussianBlur stdDeviation="4" result="b" />
            <feMerge><feMergeNode in="b" /><feMergeNode in="SourceGraphic" /></feMerge>
          </filter>
        </defs>

        <!-- 外圈 -->
        <circle :cx="C" :cy="C" r="282" class="dial__ring dial__ring--outer" pathLength="1" />
        <g class="dial__spin-slow">
          <line v-for="(t, i) in ticks" :key="i" v-bind="t" :class="t.major ? 'dial__tick dial__tick--major' : 'dial__tick'" />
          <text v-for="l in tickLabels" :key="l.deg" :x="l.x" :y="l.y" class="dial__deg" :transform="`rotate(${l.deg} ${l.x} ${l.y})`">{{ l.text }}</text>
        </g>
        <text v-for="c in cardinals" :key="c.t" :x="c.x" :y="c.y" class="dial__cardinal" :class="{ 'is-hot': c.hot }">{{ c.t }}</text>

        <!-- 中圈航站 -->
        <g class="dial__spin-rev">
          <circle :cx="C" :cy="C" r="186" class="dial__ring dial__ring--dash" />
          <g v-for="(s, i) in stations" :key="s.no" class="dial__station" :class="{ 'is-lit': i < props.lit }">
            <circle :cx="s.x" :cy="s.y" r="11" class="dial__station-halo" />
            <circle :cx="s.x" :cy="s.y" r="5" class="dial__station-dot" />
          </g>
        </g>

        <!-- 内圈与星座 -->
        <circle :cx="C" :cy="C" r="150" class="dial__ring" />
        <circle :cx="C" :cy="C" r="128" class="dial__ring dial__ring--dot" />
        <circle :cx="C" :cy="C" r="150" fill="url(#dial-core)" />
        <g class="dial__constellation">
          <line v-for="([a, b], i) in links" :key="i" :x1="stars[a][0]" :y1="stars[a][1]" :x2="stars[b][0]" :y2="stars[b][1]" />
          <circle v-for="(s, i) in stars" :key="i" :cx="s[0]" :cy="s[1]" :r="s[2]" :style="{ animationDelay: `${i * 0.6}s` }" />
        </g>

        <!-- 罗盘玫瑰 -->
        <g filter="url(#dial-glow)">
          <g v-for="(p, i) in rose" :key="i" :class="p.major ? 'dial__rose' : 'dial__rose dial__rose--minor'">
            <path :d="p.light" class="dial__rose-light" />
            <path :d="p.dark" class="dial__rose-dark" />
          </g>
        </g>

        <!-- 指针 -->
        <g class="dial__needle">
          <path :d="`M${C},${C - 176} L${C + 7},${C} L${C},${C + 60} L${C - 7},${C} Z`" fill="url(#dial-needle)" filter="url(#dial-glow)" />
          <circle :cx="C" :cy="C - 176" r="3.5" class="dial__needle-tip" />
        </g>
        <circle :cx="C" :cy="C" r="13" class="dial__hub" />
        <circle :cx="C" :cy="C" r="5" class="dial__hub-core" />
      </svg>
    </div>
  </div>
</template>

<style scoped>
.dial {
  position: relative;
  width: 100%;
  aspect-ratio: 1;
  animation: dial-in 1.2s var(--ease-out-expo) both;
}
.dial__tilt {
  position: absolute;
  inset: 0;
  will-change: transform;
}
.dial__halo {
  position: absolute;
  inset: 4%;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(45, 212, 230, 0.16) 0%, rgba(124, 140, 255, 0.08) 45%, transparent 70%);
  filter: blur(10px);
}
.dial__sweep {
  position: absolute;
  inset: 18.5%;
  border-radius: 50%;
  background: conic-gradient(from 0deg, transparent 0deg, rgba(45, 212, 230, 0) 300deg, rgba(45, 212, 230, 0.28) 358deg, rgba(45, 212, 230, 0.55) 360deg);
  -webkit-mask-image: radial-gradient(circle, transparent 12%, #000 14%, #000 70%, transparent 71%);
  mask-image: radial-gradient(circle, transparent 12%, #000 14%, #000 70%, transparent 71%);
  animation: spin 7s linear infinite;
}
.dial__svg {
  position: relative;
  width: 100%;
  height: 100%;
  overflow: visible;
}
.dial__ring {
  fill: none;
  stroke: var(--line-strong);
  stroke-width: 1;
}
.dial__ring--outer {
  stroke: url(#dial-brand);
  stroke-width: 1.5;
  stroke-dasharray: 1;
  stroke-dashoffset: 1;
  filter: drop-shadow(0 0 6px rgba(45, 212, 230, 0.5));
  animation: draw 2s var(--ease) 0.2s forwards;
}
.dial__ring--dash {
  stroke: rgba(124, 140, 255, 0.4);
  stroke-dasharray: 2 6;
}
.dial__ring--dot {
  stroke: rgba(120, 160, 255, 0.22);
  stroke-dasharray: 1 4;
}
.dial__tick {
  stroke: rgba(120, 160, 255, 0.28);
  stroke-width: 1;
}
.dial__tick--major {
  stroke: rgba(45, 212, 230, 0.7);
  stroke-width: 1.5;
}
.dial__deg {
  fill: var(--text-3);
  font-family: var(--font-num-cond);
  font-size: 12px;
  letter-spacing: 0.08em;
  text-anchor: middle;
  dominant-baseline: middle;
}
.dial__cardinal {
  fill: var(--text-2);
  font-family: var(--font-num-cond);
  font-size: 20px;
  font-weight: 600;
  text-anchor: middle;
  dominant-baseline: middle;
}
.dial__cardinal.is-hot {
  fill: var(--brand);
  filter: drop-shadow(0 0 6px var(--brand));
}
.dial__spin-slow {
  transform-origin: 300px 300px;
  animation: spin 160s linear infinite;
}
.dial__spin-rev {
  transform-origin: 300px 300px;
  animation: spin 90s linear infinite reverse;
}
.dial__station-halo {
  fill: rgba(124, 140, 255, 0.08);
  stroke: rgba(124, 140, 255, 0.35);
  transition: all var(--dur-3) var(--ease);
}
.dial__station-dot {
  fill: var(--text-3);
  transition: all var(--dur-3) var(--ease);
}
.dial__station.is-lit .dial__station-halo {
  fill: rgba(45, 212, 230, 0.18);
  stroke: var(--brand);
  filter: drop-shadow(0 0 8px var(--brand));
}
.dial__station.is-lit .dial__station-dot {
  fill: #fff;
}
.dial__constellation line {
  stroke: rgba(124, 140, 255, 0.35);
  stroke-width: 0.8;
}
.dial__constellation circle {
  fill: #e6f6ff;
  filter: drop-shadow(0 0 4px var(--brand));
  animation: star-twinkle 4s ease-in-out infinite;
}
.dial__rose-light {
  fill: url(#dial-brand);
}
.dial__rose-dark {
  fill: rgba(17, 26, 46, 0.92);
  stroke: rgba(45, 212, 230, 0.45);
  stroke-width: 0.8;
}
.dial__rose--minor .dial__rose-light {
  fill: rgba(124, 140, 255, 0.7);
}
.dial__needle {
  transform-origin: 300px 300px;
  transform: rotate(38deg);
  animation: needle-swing 6s ease-in-out infinite alternate;
}
.dial__needle-tip {
  fill: #fff;
  filter: drop-shadow(0 0 6px #fff) drop-shadow(0 0 12px var(--brand));
}
.dial__hub {
  fill: var(--bg-1);
  stroke: url(#dial-brand);
  stroke-width: 2;
}
.dial__hub-core {
  fill: var(--text-1);
}
@keyframes spin {
  to { transform: rotate(360deg); }
}
@keyframes draw {
  to { stroke-dashoffset: 0; }
}
@keyframes needle-swing {
  0% { transform: rotate(30deg); }
  100% { transform: rotate(46deg); }
}
@keyframes star-twinkle {
  50% { opacity: 0.35; }
}
@keyframes dial-in {
  from { opacity: 0; transform: scale(0.86) rotate(-12deg); }
}
</style>
