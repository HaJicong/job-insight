<script setup lang="ts">
/**
 * 发光罗盘（SVG），Landing 主视觉，登录页可复用。
 * 外圈刻度缓慢旋转、中圈五个航站点依次点亮（对应五步求职导航）、雷达扫描、星座连线、指针轻摆。
 * Props：
 * - lit   已点亮的航站数（0–5）
 * - focus 当前悬停聚焦的航站序号（1–5，可选），聚焦时放大光环并触发脉冲
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';
import { isObsidian } from '@/theme/mode';

const props = withDefaults(defineProps<{ lit?: number; focus?: number | null }>(), { lit: 0, focus: null });
const uid = `dial-${Math.random().toString(36).slice(2, 8)}`;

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
  [228, 196, 2.4],
  [262, 150, 1.8],
  [330, 168, 2.8],
  [388, 214, 2.0],
  [404, 300, 2.2],
  [372, 382, 1.8],
  [214, 392, 2.6],
  [184, 318, 1.8],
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
const rose = [...[0, 90, 180, 270].map((d) => ({ ...point(d, 114, 16), major: true })), ...[45, 135, 225, 315].map((d) => ({ ...point(d, 72, 11), major: false }))];

// 视差倾斜：直接写 DOM style.transform（零响应式 diff）并在离屏时卸载 mousemove
const rootRef = ref<HTMLElement | null>(null);
const dialRef = ref<HTMLElement | null>(null);
let curX = 0;
let curY = 0;
let targetX = 0;
let targetY = 0;
let raf = 0;
let listening = false;
let observer: IntersectionObserver | null = null;

function onMove(e: MouseEvent) {
  targetX = (e.clientY / window.innerHeight - 0.5) * -10;
  targetY = (e.clientX / window.innerWidth - 0.5) * 12;
  if (!raf) raf = requestAnimationFrame(tick);
}

function tick() {
  curX += (targetX - curX) * 0.08;
  curY += (targetY - curY) * 0.08;
  if (dialRef.value) {
    dialRef.value.style.transform = `perspective(1200px) rotateX(${curX}deg) rotateY(${curY}deg)`;
  }
  raf = Math.abs(targetX - curX) + Math.abs(targetY - curY) > 0.05 ? requestAnimationFrame(tick) : 0;
}

function setListening(active: boolean) {
  if (active === listening) return;
  listening = active;
  if (active) {
    window.addEventListener('mousemove', onMove, { passive: true });
  } else {
    window.removeEventListener('mousemove', onMove);
    if (raf) {
      cancelAnimationFrame(raf);
      raf = 0;
    }
  }
}

onMounted(() => {
  if (prefersReducedMotion()) return;
  if (typeof IntersectionObserver !== 'undefined' && rootRef.value) {
    observer = new IntersectionObserver(
      (entries) => {
        setListening(Boolean(entries[0]?.isIntersecting));
      },
      { threshold: 0 },
    );
    observer.observe(rootRef.value);
  } else {
    setListening(true);
  }
});

onBeforeUnmount(() => {
  observer?.disconnect();
  observer = null;
  setListening(false);
});
</script>

<template>
  <div ref="rootRef" class="dial" aria-hidden="true">
    <div ref="dialRef" class="dial__tilt">
      <div v-if="!isObsidian" class="dial__halo" />
      <div v-if="!isObsidian" class="dial__sweep" />
      <svg viewBox="0 0 600 600" class="dial__svg">
        <defs>
          <linearGradient :id="`${uid}-brand`" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" style="stop-color: var(--brand)" />
            <stop offset="1" style="stop-color: var(--brand-2)" />
          </linearGradient>
          <linearGradient :id="`${uid}-needle`" x1="0" y1="1" x2="0" y2="0">
            <stop offset="0" style="stop-color: var(--brand); stop-opacity: 0.2" />
            <stop offset="1" style="stop-color: #ffffff" />
          </linearGradient>
          <radialGradient :id="`${uid}-core`">
            <stop offset="0" style="stop-color: var(--brand); stop-opacity: 0.24" />
            <stop offset="1" style="stop-color: var(--brand); stop-opacity: 0" />
          </radialGradient>
          <filter :id="`${uid}-glow`" x="-50%" y="-50%" width="200%" height="200%">
            <feGaussianBlur stdDeviation="4.5" result="b" />
            <feMerge><feMergeNode in="b" /><feMergeNode in="SourceGraphic" /></feMerge>
          </filter>
        </defs>

        <!-- 外圈 -->
        <circle :cx="C" :cy="C" r="282" class="dial__ring dial__ring--outer" :stroke="isObsidian ? undefined : `url(#${uid}-brand)`" pathLength="1" />
        <g class="dial__spin-slow">
          <line v-for="(t, i) in ticks" :key="i" v-bind="t" :class="t.major ? 'dial__tick dial__tick--major' : 'dial__tick'" />
          <text v-for="l in tickLabels" :key="l.deg" :x="l.x" :y="l.y" class="dial__deg" :transform="`rotate(${l.deg} ${l.x} ${l.y})`">{{ l.text }}</text>
        </g>
        <text v-for="c in cardinals" :key="c.t" :x="c.x" :y="c.y" class="dial__cardinal" :class="{ 'is-hot': c.hot }">{{ c.t }}</text>

        <!-- 中圈航站 -->
        <g class="dial__spin-rev">
          <circle :cx="C" :cy="C" r="186" class="dial__ring dial__ring--dash" />
          <g
            v-for="(s, i) in stations"
            :key="s.no"
            class="dial__station"
            :class="{ 'is-lit': i < props.lit, 'is-focus': props.focus === s.no }"
          >
            <circle v-if="props.focus === s.no" :cx="s.x" :cy="s.y" r="22" class="dial__station-focus" />
            <circle :cx="s.x" :cy="s.y" r="12" class="dial__station-halo" />
            <circle :cx="s.x" :cy="s.y" r="5.5" class="dial__station-dot" />
          </g>
        </g>

        <!-- 内圈与星座 -->
        <circle :cx="C" :cy="C" r="150" class="dial__ring" />
        <circle :cx="C" :cy="C" r="128" class="dial__ring dial__ring--dot" />
        <circle v-if="!isObsidian" :cx="C" :cy="C" r="150" :fill="`url(#${uid}-core)`" />
        <g class="dial__constellation">
          <line v-for="([a, b], i) in links" :key="i" :x1="stars[a][0]" :y1="stars[a][1]" :x2="stars[b][0]" :y2="stars[b][1]" />
          <circle v-for="(s, i) in stars" :key="i" :cx="s[0]" :cy="s[1]" :r="s[2]" :style="{ animationDelay: `${i * 0.6}s` }" />
        </g>

        <!-- 罗盘玫瑰 -->
        <g :filter="isObsidian ? undefined : `url(#${uid}-glow)`">
          <g v-for="(p, i) in rose" :key="i" :class="p.major ? 'dial__rose' : 'dial__rose dial__rose--minor'">
            <path :d="p.light" class="dial__rose-light" :fill="!isObsidian && p.major ? `url(#${uid}-brand)` : undefined" />
            <path :d="p.dark" class="dial__rose-dark" />
          </g>
        </g>

        <!-- 指针 -->
        <g class="dial__needle">
          <path
            :d="`M${C},${C - 180} L${C + 7.5},${C} L${C},${C + 62} L${C - 7.5},${C} Z`"
            class="dial__needle-body"
            :fill="isObsidian ? undefined : `url(#${uid}-needle)`"
            :filter="isObsidian ? undefined : `url(#${uid}-glow)`"
          />
          <circle :cx="C" :cy="C - 180" r="4" class="dial__needle-tip" />
        </g>
        <circle :cx="C" :cy="C" r="14" class="dial__hub" :stroke="isObsidian ? undefined : `url(#${uid}-brand)`" />
        <circle :cx="C" :cy="C" r="5.5" class="dial__hub-core" />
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
  inset: 2%;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(45, 212, 230, 0.22) 0%, rgba(124, 140, 255, 0.12) 45%, transparent 72%);
  filter: blur(14px);
}
.dial__sweep {
  position: absolute;
  inset: 18.5%;
  border-radius: 50%;
  background: conic-gradient(from 0deg, transparent 0deg, rgba(45, 212, 230, 0) 295deg, rgba(45, 212, 230, 0.34) 356deg, rgba(45, 212, 230, 0.65) 360deg);
  -webkit-mask-image: radial-gradient(circle, transparent 12%, #000 14%, #000 70%, transparent 71%);
  mask-image: radial-gradient(circle, transparent 12%, #000 14%, #000 70%, transparent 71%);
  animation: spin 6.5s linear infinite;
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
  stroke-width: 1.1;
}
.dial__ring--outer {
  stroke-width: 1.8;
  stroke-dasharray: 1;
  stroke-dashoffset: 1;
  filter: drop-shadow(0 0 8px rgba(45, 212, 230, 0.6));
  animation: draw 2s var(--ease) 0.2s forwards;
}
.dial__ring--dash {
  stroke: rgba(124, 140, 255, 0.48);
  stroke-dasharray: 3 6;
}
.dial__ring--dot {
  stroke: rgba(130, 175, 255, 0.3);
  stroke-dasharray: 1.5 4;
}
.dial__tick {
  stroke: rgba(130, 175, 255, 0.34);
  stroke-width: 1;
}
.dial__tick--major {
  stroke: rgba(45, 212, 230, 0.8);
  stroke-width: 1.6;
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
  font-weight: 700;
  text-anchor: middle;
  dominant-baseline: middle;
}
.dial__cardinal.is-hot {
  fill: var(--brand);
  filter: drop-shadow(0 0 8px var(--brand));
}
.dial__spin-slow {
  transform-origin: 300px 300px;
  animation: spin 150s linear infinite;
}
.dial__spin-rev {
  transform-origin: 300px 300px;
  animation: spin 85s linear infinite reverse;
}
.dial__station-halo {
  fill: rgba(124, 140, 255, 0.1);
  stroke: rgba(124, 140, 255, 0.42);
  transition: all var(--dur-3) var(--ease);
}
.dial__station-dot {
  fill: var(--text-3);
  transition: all var(--dur-3) var(--ease);
}
.dial__station.is-lit .dial__station-halo {
  fill: rgba(45, 212, 230, 0.24);
  stroke: var(--brand);
  stroke-width: 1.6;
  filter: drop-shadow(0 0 10px var(--brand));
}
.dial__station.is-lit .dial__station-dot {
  fill: #fff;
  filter: drop-shadow(0 0 6px #fff);
}
.dial__station.is-focus .dial__station-halo {
  fill: rgba(45, 212, 230, 0.36);
  stroke: #fff;
  stroke-width: 2;
}
.dial__station-focus {
  fill: none;
  stroke: var(--brand);
  stroke-width: 1.5;
  stroke-dasharray: 4 4;
  filter: drop-shadow(0 0 10px var(--brand));
  animation: station-pulse 1.5s ease-in-out infinite;
}
.dial__constellation line {
  stroke: rgba(124, 140, 255, 0.44);
  stroke-width: 0.9;
}
.dial__constellation circle {
  fill: #eef8ff;
  filter: drop-shadow(0 0 5px var(--brand));
  animation: star-twinkle 4s ease-in-out infinite;
}
.dial__rose-dark {
  fill: rgba(16, 26, 48, 0.94);
  stroke: rgba(45, 212, 230, 0.55);
  stroke-width: 0.9;
}
.dial__rose--minor .dial__rose-light {
  fill: rgba(124, 140, 255, 0.78);
}
.dial__needle {
  transform-origin: 300px 300px;
  transform: rotate(38deg);
  animation: needle-swing 6s ease-in-out infinite alternate;
}
.dial__needle-tip {
  fill: #fff;
  filter: drop-shadow(0 0 7px #fff) drop-shadow(0 0 14px var(--brand));
}
.dial__hub {
  fill: var(--bg-1);
  stroke-width: 2.2;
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
@keyframes station-pulse {
  50% { opacity: 0.45; stroke-width: 2.4; }
}
@keyframes dial-in {
  from { opacity: 0; transform: scale(0.86) rotate(-12deg); }
}

/* ========== Round 4: Obsidian Precision Instrument Dial ========== */
html[data-theme='obsidian'] .dial__halo,
html[data-theme='obsidian'] .dial__sweep {
  display: none;
}
html[data-theme='obsidian'] .dial__spin-slow,
html[data-theme='obsidian'] .dial__spin-rev,
html[data-theme='obsidian'] .dial__station-focus,
html[data-theme='obsidian'] .dial__constellation circle,
html[data-theme='obsidian'] .dial__needle {
  animation: none;
  will-change: auto;
}
html[data-theme='obsidian'] .dial__ring {
  stroke: rgba(255, 255, 255, 0.12);
  stroke-width: 1;
}
html[data-theme='obsidian'] .dial__ring--outer {
  stroke: rgba(255, 255, 255, 0.22);
  stroke-width: 1.25;
  filter: none;
}
html[data-theme='obsidian'] .dial__ring--dash {
  stroke: rgba(255, 255, 255, 0.14);
  stroke-dasharray: 2 6;
}
html[data-theme='obsidian'] .dial__ring--dot {
  stroke: rgba(255, 255, 255, 0.1);
  stroke-dasharray: 1 5;
}
html[data-theme='obsidian'] .dial__tick {
  stroke: rgba(255, 255, 255, 0.12);
  stroke-width: 0.9;
}
html[data-theme='obsidian'] .dial__tick--major {
  stroke: rgba(255, 255, 255, 0.34);
  stroke-width: 1.25;
}
html[data-theme='obsidian'] .dial__deg {
  fill: var(--text-3);
  font-family: var(--font-mono);
  font-size: 10.5px;
}
html[data-theme='obsidian'] .dial__cardinal {
  fill: var(--text-2);
  font-family: var(--font-mono);
  font-size: 16px;
  font-weight: 600;
}
html[data-theme='obsidian'] .dial__cardinal.is-hot {
  fill: var(--brand);
  filter: none;
}
html[data-theme='obsidian'] .dial__station-halo {
  fill: #14161b;
  stroke: rgba(255, 255, 255, 0.18);
  stroke-width: 1;
}
html[data-theme='obsidian'] .dial__station-dot {
  fill: rgba(255, 255, 255, 0.32);
}
html[data-theme='obsidian'] .dial__station.is-lit .dial__station-halo {
  fill: rgba(45, 212, 230, 0.12);
  stroke: var(--brand);
  stroke-width: 1.25;
  filter: none;
}
html[data-theme='obsidian'] .dial__station.is-lit .dial__station-dot {
  fill: var(--brand);
  filter: none;
}
html[data-theme='obsidian'] .dial__station.is-focus .dial__station-halo {
  fill: rgba(45, 212, 230, 0.22);
  stroke: var(--brand);
  stroke-width: 1.5;
}
html[data-theme='obsidian'] .dial__station.is-focus .dial__station-dot {
  fill: #f2f4f7;
}
html[data-theme='obsidian'] .dial__station-focus {
  stroke: var(--brand);
  stroke-width: 1;
  stroke-dasharray: 3 4;
  filter: none;
}
html[data-theme='obsidian'] .dial__constellation line {
  stroke: rgba(255, 255, 255, 0.1);
  stroke-width: 0.75;
}
html[data-theme='obsidian'] .dial__constellation circle {
  fill: rgba(255, 255, 255, 0.42);
  filter: none;
}
html[data-theme='obsidian'] .dial__rose-light {
  fill: #1c1f26;
  stroke: rgba(255, 255, 255, 0.16);
  stroke-width: 0.75;
}
html[data-theme='obsidian'] .dial__rose-dark {
  fill: #14161b;
  stroke: rgba(255, 255, 255, 0.1);
  stroke-width: 0.75;
}
html[data-theme='obsidian'] .dial__rose--minor .dial__rose-light {
  fill: #1c1f26;
  stroke: rgba(255, 255, 255, 0.12);
  stroke-width: 0.65;
}
html[data-theme='obsidian'] .dial__rose--minor .dial__rose-dark {
  fill: #14161b;
  stroke: rgba(255, 255, 255, 0.08);
  stroke-width: 0.65;
}
html[data-theme='obsidian'] .dial__needle-body {
  fill: rgba(242, 244, 247, 0.86);
  stroke: rgba(255, 255, 255, 0.22);
  stroke-width: 0.5;
}
html[data-theme='obsidian'] .dial__needle-tip {
  fill: var(--brand);
  filter: none;
}
html[data-theme='obsidian'] .dial__hub {
  fill: #14161b;
  stroke: rgba(255, 255, 255, 0.22);
  stroke-width: 1.5;
}
html[data-theme='obsidian'] .dial__hub-core {
  fill: var(--text-1);
}
</style>
