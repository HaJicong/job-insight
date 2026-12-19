<script setup lang="ts">
/**
 * 五步求职导航：一条发光航线，进入视口后航线描出，五个站点依次点亮。
 * 宽屏为横向波浪航线（路径按容器实际像素计算，不做非等比缩放）；窄屏改为纵向航线。
 * 事件：lit(n) 已点亮站点数（Landing 用来同步罗盘上的航站点）
 */
import { computed, onBeforeUnmount, onMounted, ref, type Component } from 'vue';
import { useElementSize } from '@vueuse/core';
import { ArrowRight } from 'lucide-vue-next';
import { prefersReducedMotion } from '@/utils/motion';

export interface VoyageStep {
  no: string;
  title: string;
  service: string;
  desc: string;
  to: string;
  icon: Component;
}

const props = defineProps<{ steps: VoyageStep[] }>();
const emit = defineEmits<{ lit: [n: number] }>();

const root = ref<HTMLElement | null>(null);
const { width } = useElementSize(root);
const H = 150;
const lit = ref(0);
const drawn = ref(false);

/** 站点像素坐标：x 均分，y 高低交替 */
const nodes = computed(() => {
  const n = props.steps.length;
  return props.steps.map((_, i) => ({ x: (width.value * (i + 0.5)) / n, y: i % 2 === 0 ? H * 0.66 : H * 0.3 }));
});

/** 波浪路径：起点与终点延伸到容器边缘，站点之间用三次贝塞尔连接 */
const path = computed(() => {
  const pts = nodes.value;
  if (!pts.length || !width.value) return { d: '', lengths: [] as number[], total: 1 };
  const all = [{ x: 0, y: pts[0].y + 18 }, ...pts, { x: width.value, y: pts[pts.length - 1].y - 18 }];
  let d = `M${all[0].x},${all[0].y}`;
  const lengths: number[] = [];
  let acc = 0;
  for (let i = 1; i < all.length; i++) {
    const a = all[i - 1];
    const b = all[i];
    const dx = (b.x - a.x) / 2;
    const c1 = { x: a.x + dx, y: a.y };
    const c2 = { x: b.x - dx, y: b.y };
    d += ` C${c1.x},${c1.y} ${c2.x},${c2.y} ${b.x},${b.y}`;
    acc += bezierLength(a, c1, c2, b);
    if (i <= pts.length) lengths.push(acc);
  }
  return { d, lengths, total: acc };
});

function bezierLength(p0: Pt, p1: Pt, p2: Pt, p3: Pt) {
  let len = 0;
  let prev = p0;
  for (let k = 1; k <= 24; k++) {
    const t = k / 24;
    const u = 1 - t;
    const pt = {
      x: u * u * u * p0.x + 3 * u * u * t * p1.x + 3 * u * t * t * p2.x + t * t * t * p3.x,
      y: u * u * u * p0.y + 3 * u * u * t * p1.y + 3 * u * t * t * p2.y + t * t * t * p3.y,
    };
    len += Math.hypot(pt.x - prev.x, pt.y - prev.y);
    prev = pt;
  }
  return len;
}
type Pt = { x: number; y: number };

/** 已点亮部分的路径长度（点亮到第 lit 个站点） */
const litOffset = computed(() => {
  const { lengths, total } = path.value;
  if (!drawn.value || !lit.value) return total;
  const reach = lit.value >= props.steps.length ? total : lengths[lit.value - 1];
  return total - reach;
});

let timers: number[] = [];
let io: IntersectionObserver | null = null;

function play() {
  drawn.value = true;
  if (prefersReducedMotion()) {
    lit.value = props.steps.length;
    emit('lit', lit.value);
    return;
  }
  props.steps.forEach((_, i) => {
    timers.push(
      window.setTimeout(() => {
        lit.value = i + 1;
        emit('lit', lit.value);
      }, 500 + i * 520),
    );
  });
}

onMounted(() => {
  // 减弱动效时不需要等进入视口，直接全部点亮
  if (prefersReducedMotion()) return play();
  if (!root.value) return;
  io = new IntersectionObserver(
    ([e]) => {
      if (e.isIntersecting) {
        io?.disconnect();
        play();
      }
    },
    { threshold: 0.3 },
  );
  io.observe(root.value);
});
onBeforeUnmount(() => {
  io?.disconnect();
  timers.forEach(clearTimeout);
  timers = [];
});
</script>

<template>
  <div ref="root" class="voyage" :class="{ 'is-drawn': drawn }" :style="{ '--n': steps.length }">
    <!-- 宽屏：横向航线 -->
    <svg class="voyage__svg" :width="width" :height="H" :viewBox="`0 0 ${width || 1} ${H}`" aria-hidden="true">
      <defs>
        <linearGradient id="voyage-grad" x1="0" y1="0" x2="1" y2="0">
          <stop offset="0" style="stop-color: var(--brand)" />
          <stop offset="1" style="stop-color: var(--brand-2)" />
        </linearGradient>
      </defs>
      <path :d="path.d" class="voyage__base" />
      <path :d="path.d" class="voyage__lit" :stroke-dasharray="path.total" :stroke-dashoffset="litOffset" />
    </svg>
    <div class="voyage__nodes" aria-hidden="true">
      <span
        v-for="(n, i) in nodes"
        :key="i"
        class="voyage__node"
        :class="{ 'is-lit': i < lit }"
        :style="{ left: `${n.x}px`, top: `${n.y}px`, '--drop': `${H - n.y + 26}px` }"
      >
        <component :is="steps[i].icon" :size="20" :stroke-width="1.8" />
      </span>
    </div>

    <ol class="voyage__cards">
      <li v-for="(s, i) in steps" :key="s.no" class="voyage__card" :class="{ 'is-lit': i < lit }" :style="{ '--i': i }">
        <span class="voyage__rail-node" aria-hidden="true"><component :is="s.icon" :size="16" :stroke-width="1.8" /></span>
        <div class="voyage__no num-cond">{{ s.no }}</div>
        <h3 class="voyage__title">{{ s.title }}</h3>
        <div class="voyage__service">{{ s.service }}</div>
        <p class="voyage__desc">{{ s.desc }}</p>
        <RouterLink :to="s.to" class="voyage__link">进入<ArrowRight :size="14" /></RouterLink>
      </li>
    </ol>
  </div>
</template>

<style scoped>
.voyage {
  position: relative;
}
.voyage__svg {
  display: block;
  overflow: visible;
}
.voyage__base {
  fill: none;
  stroke: var(--line-strong);
  stroke-width: 1.5;
  stroke-dasharray: 4 6;
}
.voyage__lit {
  fill: none;
  stroke: url(#voyage-grad);
  stroke-width: 2.5;
  stroke-linecap: round;
  transition: stroke-dashoffset 520ms var(--ease);
}
.voyage__nodes {
  position: absolute;
  inset: 0 0 auto 0;
  height: 150px;
}
.voyage__node {
  position: absolute;
  display: grid;
  place-items: center;
  width: 48px;
  height: 48px;
  border-radius: 50%;
  transform: translate(-50%, -50%) scale(0.9);
  color: var(--text-3);
  background: var(--bg-1);
  border: 1px solid var(--line-strong);
  transition: all var(--dur-3) var(--ease);
}
/* 站点到卡片的连接虚线 */
.voyage__node::after {
  content: '';
  position: absolute;
  top: 100%;
  left: 50%;
  height: calc(var(--drop) - 24px);
  border-left: 1px dashed var(--line-strong);
  transition: border-color var(--dur-3) var(--ease);
}
.voyage__node.is-lit {
  color: var(--text-on-brand);
  background: var(--brand);
  border-color: transparent;
  transform: translate(-50%, -50%) scale(1);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--brand) 16%, transparent);
}
.voyage__node.is-lit::after {
  border-color: color-mix(in srgb, var(--brand) 45%, transparent);
}
.voyage__cards {
  display: grid;
  grid-template-columns: repeat(var(--n), minmax(0, 1fr));
  gap: var(--gutter);
  margin: 28px 0 0;
  padding: 0;
  list-style: none;
}
.voyage__card {
  position: relative;
  display: flex;
  flex-direction: column;
  padding: 18px 18px 16px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  opacity: 0.55;
  transform: translateY(10px);
  transition:
    opacity var(--dur-3) var(--ease),
    transform var(--dur-3) var(--ease),
    border-color var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
html[data-theme='obsidian'] .voyage__card {
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
.voyage__card.is-lit {
  opacity: 1;
  transform: none;
  border-color: var(--line);
  box-shadow: var(--shadow-card);
}
.voyage__card.is-lit:hover {
  border-color: var(--line-strong);
  background: var(--surface-2, var(--surface-hover));
}
.voyage__rail-node { display: none; }
.voyage__no {
  font-size: var(--fs-28);
  font-weight: 600;
  line-height: 1;
  color: transparent;
  -webkit-text-stroke: 1px var(--line-strong);
  transition: all var(--dur-3) var(--ease);
}
.voyage__card.is-lit .voyage__no {
  color: var(--brand);
  -webkit-text-stroke: 0;
}
.voyage__title {
  margin: 10px 0 2px;
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--text-1);
}
.voyage__service {
  font-size: var(--fs-12);
  letter-spacing: 0.06em;
  color: var(--brand-2);
}
.voyage__desc {
  flex: 1;
  margin: 8px 0 12px;
  font-size: var(--fs-14);
  line-height: 1.7;
  color: var(--text-2);
}
.voyage__link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  align-self: flex-start;
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--brand);
  text-decoration: none;
}
.voyage__link:hover { gap: 8px; }

/* 窄屏：纵向航线 */
@media (max-width: 960px) {
  .voyage__svg,
  .voyage__nodes { display: none; }
  .voyage__cards {
    grid-template-columns: 1fr;
    gap: 14px;
    margin: 0;
    padding-left: 44px;
    position: relative;
  }
  .voyage__cards::before {
    content: '';
    position: absolute;
    left: 15px;
    top: 18px;
    bottom: 18px;
    width: 2px;
    border-radius: 2px;
    background: linear-gradient(var(--brand), var(--brand-2));
    transform-origin: top;
    transform: scaleY(0);
    transition: transform 2.6s var(--ease);
  }
  .voyage.is-drawn .voyage__cards::before { transform: scaleY(1); }
  .voyage__rail-node {
    position: absolute;
    left: -44px;
    top: 16px;
    display: grid;
    place-items: center;
    width: 32px;
    height: 32px;
    border-radius: 50%;
    color: var(--text-3);
    background: var(--bg-1);
    border: 1px solid var(--line-strong);
    transition: all var(--dur-3) var(--ease);
  }
  .voyage__card.is-lit .voyage__rail-node {
    color: var(--text-on-brand);
    background: var(--brand);
    border-color: transparent;
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--brand) 16%, transparent);
  }
  .voyage__no { position: absolute; right: 16px; top: 14px; font-size: var(--fs-20); }
  .voyage__title { margin-top: 0; }
}

/* ========== Round 4: Obsidian VoyageRoute Overrides ========== */
html[data-theme='obsidian'] .voyage__base {
  stroke: var(--line);
  stroke-width: 1.25;
}
html[data-theme='obsidian'] .voyage__lit {
  stroke: var(--brand);
  stroke-width: 2;
}
html[data-theme='obsidian'] .voyage__service {
  color: var(--text-2);
}
html[data-theme='obsidian'] .voyage__card.is-lit .voyage__service {
  color: var(--brand);
}
@media (max-width: 960px) {
  html[data-theme='obsidian'] .voyage__cards::before {
    background: var(--brand);
  }
}
</style>
