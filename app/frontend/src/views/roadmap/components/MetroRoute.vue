<script setup lang="ts">
/**
 * 地铁线路图（自研 SVG）：站点 = 技能（颜色 = 技能大类），每个阶段一段线路（线色取该阶段首站的大类色），
 * 阶段起点上方挂阶段牌；已完成的站点实心带勾；前置依赖（同在路线内的）用细虚线连。
 * 布局：按容器宽度蛇形折行（偶数行左→右、奇数行右→左，行尾半圆转弯）。
 * 动效：首次逐站点亮、线路逐段画出；参数变化重排时站点从旧位置平滑移到新位置（「减少动态效果」时直接跳到终态）。
 * Props：plan；activeStage 高亮的阶段序号（与右侧曲线、阶段卡联动）
 * 事件：hoverStage(index | null)、pickStage(index)
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { useElementSize } from '@vueuse/core';
import type { LearningPlan } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { cssVar } from '@/theme/cssVar';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(defineProps<{ plan: LearningPlan; activeStage?: number | null }>(), { activeStage: null });
const emit = defineEmits<{ hoverStage: [index: number | null]; pickStage: [index: number] }>();

const box = ref<HTMLElement | null>(null);
const { width } = useElementSize(box);

interface Node {
  key: string;
  kind: 'start' | 'station' | 'end';
  stage: number;
  name: string;
  color: string;
  hours?: number;
  done?: boolean;
  /** 阶段首站（挂阶段牌） */
  stageHead?: { index: number; weeks: string };
  /** 阶段末站：学完后的可投岗位 */
  stageTail?: number;
  prereqs?: string[];
}

const rowH = 142;
const padTop = 54;
const padBottom = 74;
const minGap = 118;
const maxGap = 210;

const nodes = computed<Node[]>(() => {
  const p = props.plan;
  const list: Node[] = [{ key: '__start', kind: 'start', stage: p.stages[0]?.index ?? 1, name: '现在', color: cssVar('--brand') }];
  for (const s of p.stages) {
    s.items.forEach((it, i) => {
      list.push({
        key: it.skillId,
        kind: 'station',
        stage: s.index,
        name: it.skillName,
        color: colorOfL1(it.categoryL1),
        hours: it.hours,
        done: it.done,
        prereqs: it.prereqs,
        stageHead: i === 0 ? { index: s.index, weeks: s.weekFrom === s.weekTo ? `第 ${s.weekTo} 周` : `第 ${s.weekFrom}–${s.weekTo} 周` } : undefined,
        stageTail: i === s.items.length - 1 ? s.eligibleAfter : undefined,
      });
    });
  }
  const last = p.stages[p.stages.length - 1];
  list.push({ key: '__end', kind: 'end', stage: last?.index ?? 1, name: `第 ${p.weeks} 周`, color: cssVar('--ok') });
  return list;
});

/** 目标布局 */
const layout = computed(() => {
  const W = Math.max(width.value, 300);
  const pad = W < 520 ? 40 : 60;
  const n = nodes.value.length;
  const perRow = Math.max(2, Math.min(n, Math.floor((W - pad * 2) / minGap) + 1));
  const gap = Math.min(maxGap, (W - pad * 2) / (perRow - 1));
  const offset = (W - gap * (perRow - 1)) / 2;
  const rows = Math.ceil(n / perRow);
  const pos = new Map<string, { x: number; y: number; row: number }>();
  nodes.value.forEach((node, i) => {
    const row = Math.floor(i / perRow);
    const col = i % perRow;
    const c = row % 2 === 0 ? col : perRow - 1 - col;
    pos.set(node.key, { x: offset + c * gap, y: padTop + row * rowH, row });
  });
  return { W, H: padTop + (rows - 1) * rowH + padBottom, pos, perRow, gap };
});

// ---------- 位置补间：重排时站点从旧位置滑到新位置 ----------
const shown = ref(new Map<string, { x: number; y: number; row: number }>());
let raf = 0;
watch(
  () => layout.value.pos,
  (next) => {
    cancelAnimationFrame(raf);
    const from = shown.value;
    if (!from.size || prefersReducedMotion()) {
      shown.value = next;
      return;
    }
    const t0 = performance.now();
    const dur = 560;
    const step = (now: number) => {
      const p = Math.min(1, (now - t0) / dur);
      const e = 1 - Math.pow(1 - p, 3);
      const m = new Map<string, { x: number; y: number; row: number }>();
      for (const [k, v] of next) {
        const f = from.get(k) ?? v;
        m.set(k, { x: f.x + (v.x - f.x) * e, y: f.y + (v.y - f.y) * e, row: v.row });
      }
      shown.value = m;
      if (p < 1) raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
  },
  { immediate: true },
);
onBeforeUnmount(() => cancelAnimationFrame(raf));

const at = (key: string) => shown.value.get(key) ?? layout.value.pos.get(key) ?? { x: 0, y: 0, row: 0 };

/** 线段：进入第 i 个节点的那一段，归属该节点的阶段；跨行时画半圆转弯 */
const segments = computed(() => {
  const list = nodes.value;
  const out: { key: string; d: string; color: string; stage: number; i: number }[] = [];
  for (let i = 1; i < list.length; i++) {
    const a = at(list[i - 1].key);
    const b = at(list[i].key);
    const target = list[i].kind === 'end' ? list[i - 1] : list[i];
    let d: string;
    if (Math.abs(a.y - b.y) < 1) d = `M${a.x},${a.y} L${b.x},${b.y}`;
    else {
      const side = a.row % 2 === 0 ? 1 : -1;
      const k = (Math.abs(b.y - a.y) / 2) * 1.33 * side;
      d = `M${a.x},${a.y} C${a.x + k},${a.y} ${b.x + k},${b.y} ${b.x},${b.y}`;
    }
    out.push({ key: `${list[i - 1].key}>${list[i].key}`, d, color: stageColor.value.get(target.stage) ?? target.color, stage: target.stage, i });
  }
  return out;
});

/** 阶段线色：该阶段首站的技能大类色 */
const stageColor = computed(() => {
  const m = new Map<number, string>();
  for (const s of props.plan.stages) m.set(s.index, colorOfL1(s.items[0]?.categoryL1));
  return m;
});

/** 前置依赖虚线：只连路线内的技能 */
const prereqLinks = computed(() => {
  const byName = new Map(nodes.value.filter((n) => n.kind === 'station').map((n) => [n.name, n]));
  const out: { key: string; d: string; stage: number }[] = [];
  for (const n of nodes.value) {
    for (const pre of n.prereqs ?? []) {
      const src = byName.get(pre);
      if (!src) continue;
      const a = at(src.key);
      const b = at(n.key);
      const lift = Math.abs(a.y - b.y) < 1 ? 46 + Math.min(Math.abs(b.x - a.x) * 0.12, 30) : 0;
      const mx = (a.x + b.x) / 2;
      const my = Math.min(a.y, b.y) - lift;
      out.push({ key: `${src.key}~${n.key}`, d: lift ? `M${a.x},${a.y - 12} Q${mx},${my - lift * 0.4} ${b.x},${b.y - 12}` : `M${a.x},${a.y} Q${mx + 40},${(a.y + b.y) / 2} ${b.x},${b.y}`, stage: n.stage });
    }
  }
  return out;
});

const dim = (stage: number) => props.activeStage != null && props.activeStage !== stage;
const stationIndex = (key: string) => nodes.value.findIndex((n) => n.key === key);
</script>

<template>
  <div ref="box" class="metro" :class="{ 'has-focus': activeStage != null }">
    <svg :viewBox="`0 0 ${layout.W} ${layout.H}`" :width="layout.W" :height="layout.H" class="metro__svg" role="img" aria-label="学习路线地铁图">
      <defs>
        <filter id="metro-glow" x="-50%" y="-50%" width="200%" height="200%">
          <feGaussianBlur stdDeviation="3" result="b" />
          <feMerge><feMergeNode in="b" /><feMergeNode in="SourceGraphic" /></feMerge>
        </filter>
      </defs>

      <!-- 线路底光 + 线路 + 沿轨能量脉冲列车 -->
      <g class="metro__lines">
        <path v-for="s in segments" :key="`${s.key}-halo`" :d="s.d" class="metro__halo" :style="{ stroke: s.color }" :class="{ 'is-dim': dim(s.stage) }" />
        <path
          v-for="s in segments"
          :key="s.key"
          :d="s.d"
          pathLength="1"
          class="metro__line"
          :class="{ 'is-dim': dim(s.stage) }"
          :style="{ stroke: s.color, color: s.color, animationDelay: `${s.i * 110}ms` }"
        />
        <path
          v-for="s in segments"
          :key="`${s.key}-comet`"
          :d="s.d"
          pathLength="100"
          class="metro__comet"
          :class="{ 'is-dim': dim(s.stage) }"
          :style="{ animationDelay: `${s.i * 220}ms` }"
        />
      </g>

      <!-- 前置依赖 -->
      <g class="metro__prereqs">
        <path v-for="l in prereqLinks" :key="l.key" :d="l.d" class="metro__prereq" :class="{ 'is-dim': dim(l.stage) }" />
      </g>

      <!-- 站点 -->
      <g
        v-for="n in nodes"
        :key="n.key"
        class="metro__node"
        :class="[`is-${n.kind}`, { 'is-done': n.done, 'is-dim': dim(n.stage), 'is-active': activeStage === n.stage && n.kind === 'station' }]"
        :transform="`translate(${at(n.key).x}, ${at(n.key).y})`"
        :style="{ '--c': n.color, '--d': `${stationIndex(n.key) * 110 + 80}ms` }"
        @mouseenter="emit('hoverStage', n.kind === 'station' ? n.stage : null)"
        @mouseleave="emit('hoverStage', null)"
        @click="n.kind === 'station' && emit('pickStage', n.stage)"
      >
        <title v-if="n.kind === 'station'">{{ n.name }} · {{ n.hours }} 学时{{ n.prereqs?.length ? ` · 前置：${n.prereqs.join('、')}` : '' }}{{ n.done ? ' · 已完成' : '' }}</title>
        <g class="metro__pop">
          <!-- 阶段牌 -->
          <g v-if="n.stageHead" class="metro__stage" transform="translate(0, -38)">
            <rect x="-58" y="-11" width="116" height="22" rx="11" :style="{ stroke: stageColor.get(n.stageHead.index) }" />
            <text y="4" text-anchor="middle">阶段 {{ n.stageHead.index }} · {{ n.stageHead.weeks }}</text>
          </g>

          <template v-if="n.kind === 'station'">
            <circle r="19" class="metro__ring" />
            <circle r="11.5" class="metro__dot" />
            <circle v-if="!n.done" r="4" class="metro__core" />
            <path v-if="n.done" d="M-4.5,0.5 L-1.2,3.8 L5,-3.2" class="metro__check" />
            <text y="36" text-anchor="middle" class="metro__name">{{ n.name }}</text>
            <text y="52" text-anchor="middle" class="metro__sub">{{ n.hours }} 学时</text>
            <g v-if="n.stageTail != null" transform="translate(0, 66)">
              <rect x="-34" y="-10" width="68" height="18" rx="9" class="metro__tail-pill" />
              <text y="3" text-anchor="middle" class="metro__tail">可投 {{ n.stageTail }}</text>
            </g>
          </template>
          <template v-else>
            <rect x="-14" y="-14" width="28" height="28" rx="9" class="metro__terminal" />
            <circle r="5" class="metro__terminal-core" />
            <text y="34" text-anchor="middle" class="metro__name">{{ n.name }}</text>
            <text y="50" text-anchor="middle" class="metro__sub" :class="{ 'is-ok': n.kind === 'end' }">
              {{ n.kind === 'start' ? `可投 ${plan.baseline}` : `可投 ${plan.stages.length ? plan.stages[plan.stages.length - 1].eligibleAfter : plan.baseline}` }}
            </text>
          </template>
        </g>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.metro {
  width: 100%;
  min-width: 0;
}
.metro__svg {
  display: block;
  overflow: visible;
}
.metro__halo {
  fill: none;
  stroke-width: 15;
  stroke-linecap: round;
  opacity: 0.18;
  transition: opacity var(--dur-2) var(--ease);
}
.metro__line {
  fill: none;
  stroke-width: 5.5;
  stroke-linecap: round;
  stroke-dasharray: 1;
  stroke-dashoffset: 0;
  filter: drop-shadow(0 0 6px currentColor);
  animation: metro-draw 520ms var(--ease) both;
  transition: opacity var(--dur-2) var(--ease);
}
.metro__comet {
  fill: none;
  stroke: #ffffff;
  stroke-width: 3;
  stroke-linecap: round;
  stroke-dasharray: 10 90;
  filter: drop-shadow(0 0 5px #fff) drop-shadow(0 0 10px var(--brand));
  opacity: 0.85;
  animation: metro-comet 2.8s linear infinite;
}
@keyframes metro-comet {
  from { stroke-dashoffset: 100; }
  to { stroke-dashoffset: 0; }
}
.metro__prereq {
  fill: none;
  stroke: var(--text-3);
  stroke-width: 1.2;
  stroke-dasharray: 3 4;
  opacity: 0.7;
  transition: opacity var(--dur-2) var(--ease);
}
.is-dim {
  opacity: 0.22;
}
.metro__halo.is-dim { opacity: 0.04; }
.metro__node {
  cursor: default;
  transition: opacity var(--dur-2) var(--ease);
}
.metro__node.is-station { cursor: pointer; }
.metro__pop {
  animation: metro-pop 460ms var(--ease-out-expo) both;
  animation-delay: var(--d);
}
.metro__ring {
  fill: color-mix(in srgb, var(--c) 14%, transparent);
  stroke: color-mix(in srgb, var(--c) 32%, transparent);
  stroke-width: 1;
  transition: all var(--dur-2) var(--ease);
}
.metro__dot {
  fill: var(--bg-0);
  stroke: var(--c);
  stroke-width: 3.5;
  transition:
    fill var(--dur-3) var(--ease),
    filter var(--dur-2) var(--ease);
}
.metro__core {
  fill: var(--c);
  opacity: 0.85;
}
.metro__node.is-done .metro__dot {
  fill: var(--c);
  filter: drop-shadow(0 0 6px var(--c));
}
.metro__node.is-active .metro__ring,
.metro__node.is-station:hover .metro__ring {
  fill: color-mix(in srgb, var(--c) 28%, transparent);
}
.metro__node.is-active .metro__dot,
.metro__node.is-station:hover .metro__dot {
  filter: drop-shadow(0 0 8px var(--c));
}
.metro__check {
  fill: none;
  stroke: var(--bg-0);
  stroke-width: 2.4;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.metro__name {
  fill: var(--text-1);
  font-size: 13px;
  font-weight: 600;
}
.metro__sub {
  fill: var(--text-3);
  font-family: var(--font-num);
  font-size: 11px;
}
.metro__sub.is-ok { fill: var(--ok); }
.metro__tail-pill {
  fill: rgba(61, 220, 151, 0.14);
  stroke: rgba(61, 220, 151, 0.48);
  stroke-width: 1;
}
.metro__tail {
  fill: var(--ok);
  font-family: var(--font-num-cond);
  font-size: 11px;
  font-weight: 700;
}
.metro__stage rect {
  fill: rgba(11, 18, 34, 0.92);
  stroke-width: 1;
}
.metro__stage text {
  fill: var(--text-2);
  font-size: 11px;
}
.metro__terminal {
  fill: var(--bg-1);
  stroke: var(--c);
  stroke-width: 2.5;
  filter: drop-shadow(0 0 8px var(--c));
}
.metro__terminal-core {
  fill: var(--c);
}
@keyframes metro-draw {
  from { stroke-dashoffset: 1; }
}
@keyframes metro-pop {
  from {
    opacity: 0;
    transform: scale(0.4);
  }
}
</style>
