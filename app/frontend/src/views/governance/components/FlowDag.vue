<script setup lang="ts">
/**
 * 主 Flow 调度 DAG（全息数仓七泳道双语流光版）：
 * 节点与依赖来自 azkaban/jobinsight_main.flow，同时展示中文业务说明与底层节点 ID；
 * 7 大数仓分层泳道配专属顶栏色带，已完成/运行中链路叠加动态数据流粒子。
 */
import { computed, ref } from 'vue';
import { Layers, Workflow } from 'lucide-vue-next';
import { flowColumns, flowLaneTones, mainFlow, stateText, type FlowNode, type NodeRun, type NodeState } from '../flow';
import { isObsidian } from '@/theme/mode';
import { formatDateTime } from '@/utils/format';

const props = defineProps<{ nodes: Map<string, NodeRun> }>();

const W = 148;
const H = 54;
const colGap = 166;
const rowGap = 68;
const padX = 8;
const padTop = 42;
const maxCol = Math.max(...mainFlow.map((n) => n.col));
const maxRow = Math.max(...mainFlow.map((n) => n.row));
const VW = padX * 2 + maxCol * colGap + W;
const VH = padTop + maxRow * rowGap + H + 10;

const pos = (n: FlowNode) => ({ x: padX + n.col * colGap, y: padTop + n.row * rowGap });
const byName = new Map(mainFlow.map((n) => [n.name, n]));
const stateOf = (name: string): NodeState => props.nodes.get(name)?.state ?? 'idle';

const doneCount = computed(() =>
  mainFlow.filter((n) => {
    const st = stateOf(n.name);
    return st === 'done' || st === 'skip';
  }).length,
);

const edges = computed(() =>
  mainFlow.flatMap((dst, idx) =>
    dst.deps.map((dep) => {
      const src = byName.get(dep)!;
      const a = pos(src);
      const b = pos(dst);
      let d: string;
      if (src.col === dst.col) {
        const x = a.x + W / 2;
        d = src.row < dst.row ? `M${x} ${a.y + H} L${x} ${b.y}` : `M${x} ${a.y} L${x} ${b.y + H}`;
      } else {
        const x0 = a.x + W;
        const y0 = a.y + H / 2;
        const x1 = b.x;
        const y1 = b.y + H / 2;
        const dx = Math.min((x1 - x0) / 2, 60);
        d = `M${x0} ${y0} C${x0 + dx} ${y0}, ${x1 - dx} ${y1}, ${x1} ${y1}`;
      }
      const s = stateOf(dep);
      const t = stateOf(dst.name);
      const sOk = s === 'done' || s === 'skip';
      const state = sOk && t === 'running' ? 'flow' : sOk && t !== 'idle' ? 'done' : t === 'fail' && sOk ? 'fail' : 'idle';
      return { key: `${dep}->${dst.name}`, d, state, delay: `${(idx % 7) * 0.45}s` };
    }),
  ),
);

const durText = (r?: NodeRun) => {
  if (!r?.start) return '';
  const end = r.end ?? Date.now();
  const s = Math.max(0, Math.round((end - r.start) / 1000));
  return s >= 60 ? `${Math.floor(s / 60)}m${String(s % 60).padStart(2, '0')}s` : `${s}s`;
};

const durPillWidth = (text: string) => {
  let w = 12;
  for (const ch of text) w += ch.charCodeAt(0) > 127 ? 12 : 6.6;
  return Math.max(36, Math.min(84, Math.ceil(w)));
};

const nodeViews = computed(() =>
  mainFlow.map((n) => {
    const state = stateOf(n.name);
    const dur = durText(props.nodes.get(n.name)) || stateText[state];
    return { ...n, state, dur, pillW: durPillWidth(dur), pos: pos(n) };
  }),
);

const hover = ref<string | null>(null);
const tip = computed(() => {
  if (!hover.value) return null;
  const n = byName.get(hover.value)!;
  const p = pos(n);
  const r = props.nodes.get(n.name);
  const align = n.col === 0 ? 'left' : n.col === maxCol ? 'right' : 'center';
  const anchorX = align === 'left' ? p.x : align === 'right' ? p.x + W : p.x + W / 2;
  return {
    name: n.name,
    titleCn: n.titleCn,
    deps: n.deps,
    state: stateOf(n.name),
    run: r,
    align,
    left: `${(anchorX / VW) * 100}%`,
    top: `${((p.y + H + 6) / VH) * 100}%`,
    flip: p.y > VH * 0.55,
    bottom: `${100 - (p.y / VH) * 100 + 1}%`,
  };
});
</script>

<template>
  <div class="dag dag-flow">
    <!-- 数仓规模遥测条 -->
    <div class="dag__meta">
      <span><Workflow :size="14" />Azkaban 主生产调度拓扑 · <b class="num">7</b> 大数仓泳道 · <b class="num">22</b> 个核心节点</span>
      <span><Layers :size="14" />Hive 6 库 <b class="num">97</b> 张外部表联动 · 已完成 <b class="num is-ok">{{ doneCount }} / {{ mainFlow.length }}</b></span>
    </div>

    <div class="dag__canvas">
      <svg :viewBox="`0 0 ${VW} ${VH}`" class="dag__svg" role="img" aria-label="Azkaban 主 Flow 调度 DAG">
        <defs>
          <marker v-for="m in ['idle', 'done', 'flow', 'fail']" :id="`dag-arr-${m}`" :key="m" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
            <path d="M0 0 L8 4 L0 8 z" :class="`dag__arr is-${m}`" />
          </marker>
          <linearGradient id="dag-run" x1="0" y1="0" x2="1" y2="0">
            <stop offset="0" :style="{ stopColor: 'var(--brand)' }" />
            <stop offset="1" :style="{ stopColor: 'var(--brand-2)' }" />
          </linearGradient>
          <clipPath v-for="(n, idx) in nodeViews" :id="`dag-clip-${idx}`" :key="`clip-${n.name}`">
            <rect x="8" y="0" :width="W - 14" :height="H" />
          </clipPath>
        </defs>

        <!-- 七大数仓分层泳道 -->
        <g class="dag__cols">
          <g v-for="(c, i) in flowColumns" :key="c" :style="{ '--lane': flowLaneTones[i] }">
            <rect :x="padX + i * colGap - 6" y="0" :width="W + 12" :height="VH" rx="10" class="dag__lane" />
            <rect :x="padX + i * colGap + 8" y="0" :width="W - 16" height="3" rx="1.5" class="dag__lane-cap" />
            <text :x="padX + i * colGap + W / 2" y="22" text-anchor="middle" class="dag__lane-title">{{ c }}</text>
          </g>
        </g>

        <!-- 连线 + 数据粒子脉冲 -->
        <g class="dag__edges">
          <template v-for="e in edges" :key="e.key">
            <path :d="e.d" :class="`dag__edge is-${e.state}`" :marker-end="`url(#dag-arr-${e.state})`" />
            <path
              v-if="e.state === 'flow' || (!isObsidian && e.state === 'done')"
              :d="e.d"
              pathLength="100"
              class="dag__comet"
              :class="`is-${e.state}`"
              :style="{ animationDelay: e.delay }"
            />
          </template>
        </g>

        <!-- 双语节点卡 -->
        <g
          v-for="(n, idx) in nodeViews"
          :key="n.name"
          class="dag__node"
          :class="`is-${n.state}`"
          :transform="`translate(${n.pos.x} ${n.pos.y})`"
          tabindex="0"
          @mouseenter="hover = n.name"
          @mouseleave="hover = null"
          @focus="hover = n.name"
          @blur="hover = null"
        >
          <rect :width="W" :height="H" rx="8" class="dag__box" />
          <rect v-if="n.state === 'running'" :width="W" :height="H" rx="8" class="dag__run" />
          <rect x="0" y="8" width="3.5" :height="H - 16" rx="1.75" class="dag__accent" />
          <g :clip-path="`url(#dag-clip-${idx})`">
            <text x="11" y="14" dominant-baseline="middle" class="dag__cn">{{ n.titleCn }}</text>
            <text x="11" y="28.5" dominant-baseline="middle" class="dag__label">{{ n.name }}</text>
          </g>
          <rect :x="W - 7 - n.pillW" y="36" :width="n.pillW" height="15" rx="7.5" class="dag__dur-pill" />
          <text :x="W - 7 - n.pillW / 2" y="44" text-anchor="middle" dominant-baseline="middle" class="dag__dur">
            {{ n.dur }}
          </text>
        </g>
      </svg>

      <div
        v-if="tip"
        class="dag__tip"
        :class="[{ 'is-flip': tip.flip }, `is-${tip.align}`]"
        :style="tip.flip ? { left: tip.left, bottom: tip.bottom } : { left: tip.left, top: tip.top }"
        role="tooltip"
      >
        <div class="dag__tip-head">
          <strong>{{ tip.titleCn }}</strong>
          <span class="dag__tip-state" :data-state="tip.state">{{ stateText[tip.state] }}</span>
        </div>
        <b>{{ tip.name }}</b>
        <span v-if="tip.run?.start">开始 {{ formatDateTime(new Date(tip.run.start).toISOString()) }}</span>
        <span v-if="tip.run?.end">结束 {{ formatDateTime(new Date(tip.run.end).toISOString()) }} · 耗时 {{ durText(tip.run) }}</span>
        <span v-if="tip.run?.detail" class="dag__tip-detail">{{ tip.run.detail }}</span>
        <span class="dag__tip-deps">上游依赖：{{ tip.deps.length ? tip.deps.join('、') : '无（首节点）' }}</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.dag {
  width: 100%;
}
.dag__canvas {
  position: relative;
  width: 100%;
}
.dag__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
  padding: 8px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 12px;
  color: var(--text-2);
}
.dag__meta span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.dag__meta svg {
  color: var(--brand);
}
.dag__meta b {
  color: var(--text-1);
}
.dag__meta b.is-ok {
  color: var(--ok);
}

.dag__svg {
  display: block;
  width: 100%;
  height: auto;
  overflow: visible;
}
.dag__lane {
  fill: color-mix(in srgb, var(--lane) 4%, var(--surface-sunken));
  stroke: var(--line);
  stroke-dasharray: 3 5;
}
.dag__lane-cap {
  fill: var(--lane);
}
.dag__lane-title {
  fill: var(--text-1);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.1em;
}
.dag__edge {
  fill: none;
  stroke: var(--line-strong);
  stroke-width: 1.5;
}
.dag__edge.is-done { stroke: color-mix(in srgb, var(--ok) 62%, transparent); }
.dag__edge.is-fail { stroke: color-mix(in srgb, var(--risk) 75%, transparent); }
.dag__edge.is-flow {
  stroke: var(--brand);
  stroke-width: 2;
  stroke-dasharray: 6 6;
  animation: dash 0.9s linear infinite;
  filter: drop-shadow(0 0 5px var(--brand));
}
.dag__comet {
  fill: none;
  stroke: #ffffff;
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-dasharray: 6 94;
  filter: drop-shadow(0 0 4px #fff) drop-shadow(0 0 8px var(--ok));
  opacity: 0.78;
  animation: dag-flow 3.2s linear infinite;
}
@keyframes dash {
  to { stroke-dashoffset: -12; }
}
@keyframes dag-flow {
  from { stroke-dashoffset: 100; }
  to { stroke-dashoffset: 0; }
}
.dag__arr { fill: var(--line-strong); }
.dag__arr.is-done { fill: color-mix(in srgb, var(--ok) 75%, transparent); }
.dag__arr.is-flow { fill: var(--brand); }
.dag__arr.is-fail { fill: var(--risk); }

.dag__node {
  --c: var(--text-3);
  cursor: pointer;
  outline: none;
}
.dag__node.is-done { --c: var(--ok); }
.dag__node.is-fail { --c: var(--risk); }
.dag__node.is-skip { --c: var(--text-3); }
.dag__node.is-running { --c: var(--brand); }
.dag__box {
  fill: var(--surface-1, var(--bg-1));
  stroke: color-mix(in srgb, var(--c) 48%, transparent);
  stroke-width: 1.1;
  transition: stroke var(--dur-1) var(--ease), stroke-width var(--dur-1) var(--ease);
}
.dag__node.is-done .dag__box { fill: color-mix(in srgb, var(--ok) 10%, var(--surface-1, var(--bg-1))); }
.dag__node.is-fail .dag__box {
  fill: color-mix(in srgb, var(--risk) 15%, var(--surface-1, var(--bg-1)));
}
.dag__node.is-skip .dag__box { stroke-dasharray: 4 3; }
.dag__node.is-idle .dag__box { fill: color-mix(in srgb, var(--surface-1, var(--bg-1)) 80%, transparent); }
.dag__node:hover .dag__box,
.dag__node:focus-visible .dag__box {
  stroke: var(--c);
  stroke-width: 1.8;
}
.dag__run {
  fill: none;
  stroke: url(#dag-run);
  stroke-width: 2;
  stroke-dasharray: 45 140;
  animation: run 1.4s linear infinite;
  filter: drop-shadow(0 0 6px var(--brand));
}
@keyframes run {
  to { stroke-dashoffset: -185; }
}
.dag__accent { fill: var(--c); }
.dag__node.is-idle .dag__accent { fill: var(--line-strong); }
.dag__cn {
  fill: var(--text-1);
  font-size: 11.5px;
  font-weight: 600;
}
.dag__label {
  fill: var(--text-2);
  font-family: var(--font-mono);
  font-size: 10px;
}
.dag__node.is-idle .dag__cn,
.dag__node.is-skip .dag__cn { fill: var(--text-2); }
.dag__node.is-idle .dag__label,
.dag__node.is-skip .dag__label { fill: var(--text-2); opacity: 0.85; }
.dag__dur-pill {
  fill: color-mix(in srgb, var(--ok) 14%, var(--bg-0));
  stroke: color-mix(in srgb, var(--ok) 40%, transparent);
  stroke-width: 0.8;
}
.dag__node.is-idle .dag__dur-pill,
.dag__node.is-skip .dag__dur-pill {
  fill: var(--surface-2, var(--bg-2));
  stroke: var(--line);
}
.dag__node.is-running .dag__dur-pill {
  fill: color-mix(in srgb, var(--brand) 16%, var(--bg-0));
  stroke: color-mix(in srgb, var(--brand) 48%, transparent);
}
.dag__node.is-fail .dag__dur-pill {
  fill: color-mix(in srgb, var(--risk) 18%, var(--bg-0));
  stroke: color-mix(in srgb, var(--risk) 50%, transparent);
}
.dag__dur {
  fill: var(--ok);
  font-family: var(--font-num-cond);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.02em;
}
.dag__node.is-idle .dag__dur,
.dag__node.is-skip .dag__dur { fill: var(--text-2); }
.dag__node.is-running .dag__dur { fill: var(--brand); }
.dag__node.is-fail .dag__dur { fill: var(--risk); }

@media (prefers-reduced-motion: reduce) {
  .dag__comet {
    display: none;
  }
  .dag__run {
    animation: none;
    stroke-dasharray: none;
  }
}

.dag__tip {
  position: absolute;
  z-index: 5;
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 230px;
  max-width: 340px;
  padding: 10px 13px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-ctl);
  background: color-mix(in srgb, var(--bg-2) 95%, transparent);
  box-shadow: var(--shadow-pop);
  font-size: var(--fs-12);
  color: var(--text-2);
  transform: translateX(-50%);
  pointer-events: none;
}
.dag__tip-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.dag__tip-head strong {
  color: var(--text-1);
  font-size: 13px;
}
.dag__tip b {
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--brand);
}
.dag__tip-state {
  --c: var(--text-3);
  padding: 0 8px;
  border-radius: 999px;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 14%, transparent);
  font-weight: 600;
}
.dag__tip-state[data-state='done'] { --c: var(--ok); }
.dag__tip-state[data-state='fail'] { --c: var(--risk); }
.dag__tip-state[data-state='running'] { --c: var(--brand); }
.dag__tip-detail {
  font-family: var(--font-mono);
  color: var(--text-1);
  word-break: break-all;
}
.dag__tip-deps { color: var(--text-3); }
.dag__tip.is-left { transform: translateX(0); }
.dag__tip.is-right { transform: translateX(-100%); }

/* ========== Round 4: Obsidian DAG Overrides ========== */
html[data-theme='obsidian'] .dag__comet:not(.is-flow) {
  animation: none;
  display: none;
}
html[data-theme='obsidian'] .dag__comet.is-flow {
  stroke: var(--brand);
  filter: none;
  opacity: 0.9;
}
html[data-theme='obsidian'] .dag__edge.is-flow,
html[data-theme='obsidian'] .dag__run {
  filter: none;
}
</style>

<style>
/* 增强紧跟在 FlowDag 下方的状态图例在投影仪下的可读性（图例节点由 PipelinePanel 渲染） */
div.dag.dag-flow + div.legend {
  gap: 18px;
  margin-top: 14px;
  font-size: var(--fs-12);
  font-weight: 500;
  color: var(--text-2);
}
div.dag.dag-flow + div.legend > span::before {
  width: 16px;
  height: 9px;
}
</style>
