<script setup lang="ts">
/**
 * 主 Flow 调度 DAG（SVG）：节点与依赖来自 azkaban/jobinsight_main.flow（见 ../flow.ts），
 * 按所选 dt 的 pipeline_run_log 着色：完成绿 / 失败红 / 跳过灰 / 运行中流光 / 未运行暗。悬停显示起止时间与日志。
 * Props：nodes（节点名 → NodeRun，当前 dt）
 */
import { computed, ref } from 'vue';
import { flowColumns, mainFlow, stateText, type FlowNode, type NodeRun, type NodeState } from '../flow';
import { formatDateTime } from '@/utils/format';

const props = defineProps<{ nodes: Map<string, NodeRun> }>();

const W = 140;
const H = 40;
const colGap = 158;
const rowGap = 54;
const padX = 4;
const padTop = 34;
const maxCol = Math.max(...mainFlow.map((n) => n.col));
const maxRow = Math.max(...mainFlow.map((n) => n.row));
const VW = padX * 2 + maxCol * colGap + W;
const VH = padTop + maxRow * rowGap + H + 6;

const pos = (n: FlowNode) => ({ x: padX + n.col * colGap, y: padTop + n.row * rowGap });
const byName = new Map(mainFlow.map((n) => [n.name, n]));
const stateOf = (name: string): NodeState => props.nodes.get(name)?.state ?? 'idle';

const edges = computed(() =>
  mainFlow.flatMap((dst) =>
    dst.deps.map((dep) => {
      const src = byName.get(dep)!;
      const a = pos(src);
      const b = pos(dst);
      let d: string;
      if (src.col === dst.col) {
        // 同列：上下直连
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
      const state = s === 'done' && t === 'running' ? 'flow' : s === 'done' && t !== 'idle' ? 'done' : t === 'fail' && s === 'done' ? 'fail' : 'idle';
      return { key: `${dep}->${dst.name}`, d, state };
    }),
  ),
);

const durText = (r?: NodeRun) => {
  if (!r?.start) return '';
  const end = r.end ?? Date.now();
  const s = Math.max(0, Math.round((end - r.start) / 1000));
  return s >= 60 ? `${Math.floor(s / 60)}m${String(s % 60).padStart(2, '0')}s` : `${s}s`;
};

const hover = ref<string | null>(null);
const tip = computed(() => {
  if (!hover.value) return null;
  const n = byName.get(hover.value)!;
  const p = pos(n);
  const r = props.nodes.get(n.name);
  return {
    name: n.name,
    deps: n.deps,
    state: stateOf(n.name),
    run: r,
    left: `${((p.x + W / 2) / VW) * 100}%`,
    top: `${((p.y + H + 6) / VH) * 100}%`,
    flip: p.y > VH * 0.55,
    bottom: `${100 - (p.y / VH) * 100 + 1}%`,
  };
});
</script>

<template>
  <div class="dag">
    <svg :viewBox="`0 0 ${VW} ${VH}`" class="dag__svg" role="img" aria-label="Azkaban 主 Flow 调度 DAG">
      <defs>
        <marker v-for="m in ['idle', 'done', 'flow', 'fail']" :id="`dag-arr-${m}`" :key="m" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
          <path d="M0 0 L8 4 L0 8 z" :class="`dag__arr is-${m}`" />
        </marker>
        <linearGradient id="dag-run" x1="0" x2="1">
          <stop offset="0" :style="{ stopColor: 'var(--brand)' }" />
          <stop offset="1" :style="{ stopColor: 'var(--brand-2)' }" />
        </linearGradient>
      </defs>

      <!-- 分层列标题 -->
      <g class="dag__cols">
        <g v-for="(c, i) in flowColumns" :key="c">
          <rect :x="padX + i * colGap - 6" y="0" :width="W + 12" :height="VH" rx="10" class="dag__lane" />
          <text :x="padX + i * colGap + W / 2" y="18" text-anchor="middle">{{ c }}</text>
        </g>
      </g>

      <!-- 连线 -->
      <g class="dag__edges">
        <path v-for="e in edges" :key="e.key" :d="e.d" :class="`dag__edge is-${e.state}`" :marker-end="`url(#dag-arr-${e.state})`" />
      </g>

      <!-- 节点 -->
      <g
        v-for="n in mainFlow"
        :key="n.name"
        class="dag__node"
        :class="`is-${stateOf(n.name)}`"
        :transform="`translate(${pos(n).x} ${pos(n).y})`"
        tabindex="0"
        @mouseenter="hover = n.name"
        @mouseleave="hover = null"
        @focus="hover = n.name"
        @blur="hover = null"
      >
        <rect :width="W" :height="H" rx="8" class="dag__box" />
        <rect v-if="stateOf(n.name) === 'running'" :width="W" :height="H" rx="8" class="dag__run" />
        <rect x="0" y="6" width="3" :height="H - 12" rx="1.5" class="dag__accent" />
        <text x="12" y="16" dominant-baseline="middle" class="dag__label">{{ n.name }}</text>
        <text x="12" y="30" dominant-baseline="middle" class="dag__dur">{{ durText(nodes.get(n.name)) || stateText[stateOf(n.name)] }}</text>
      </g>
    </svg>

    <div v-if="tip" class="dag__tip" :class="{ 'is-flip': tip.flip }" :style="tip.flip ? { left: tip.left, bottom: tip.bottom } : { left: tip.left, top: tip.top }" role="tooltip">
      <b>{{ tip.name }}</b>
      <span class="dag__tip-state" :data-state="tip.state">{{ stateText[tip.state] }}</span>
      <span v-if="tip.run?.start">开始 {{ formatDateTime(new Date(tip.run.start).toISOString()) }}</span>
      <span v-if="tip.run?.end">结束 {{ formatDateTime(new Date(tip.run.end).toISOString()) }} · 耗时 {{ durText(tip.run) }}</span>
      <span v-if="tip.run?.detail" class="dag__tip-detail">{{ tip.run.detail }}</span>
      <span class="dag__tip-deps">依赖：{{ tip.deps.length ? tip.deps.join('、') : '无（入口）' }}</span>
    </div>
  </div>
</template>

<style scoped>
.dag {
  position: relative;
  width: 100%;
}
.dag__svg {
  display: block;
  width: 100%;
  height: auto;
  overflow: visible;
}
.dag__lane {
  fill: rgba(120, 160, 255, 0.025);
  stroke: var(--line);
  stroke-dasharray: 3 5;
}
.dag__cols text {
  fill: var(--text-3);
  font-size: 11px;
  letter-spacing: 0.12em;
}
.dag__edge {
  fill: none;
  stroke: var(--line-strong);
  stroke-width: 1.4;
}
.dag__edge.is-done { stroke: color-mix(in srgb, var(--ok) 55%, transparent); }
.dag__edge.is-fail { stroke: color-mix(in srgb, var(--risk) 70%, transparent); }
.dag__edge.is-flow {
  stroke: var(--brand);
  stroke-width: 2;
  stroke-dasharray: 6 6;
  animation: dash 0.9s linear infinite;
  filter: drop-shadow(0 0 4px var(--brand));
}
@keyframes dash {
  to { stroke-dashoffset: -12; }
}
.dag__arr { fill: var(--line-strong); }
.dag__arr.is-done { fill: color-mix(in srgb, var(--ok) 70%, transparent); }
.dag__arr.is-flow { fill: var(--brand); }
.dag__arr.is-fail { fill: var(--risk); }
.dag__node {
  --c: var(--text-3);
  cursor: default;
  outline: none;
}
.dag__node.is-done { --c: var(--ok); }
.dag__node.is-fail { --c: var(--risk); }
.dag__node.is-skip { --c: var(--text-3); }
.dag__node.is-running { --c: var(--brand); }
.dag__box {
  fill: var(--bg-1);
  stroke: color-mix(in srgb, var(--c) 45%, transparent);
  stroke-width: 1;
  transition: stroke var(--dur-1) var(--ease);
}
.dag__node.is-done .dag__box { fill: color-mix(in srgb, var(--ok) 9%, var(--bg-1)); }
.dag__node.is-fail .dag__box {
  fill: color-mix(in srgb, var(--risk) 14%, var(--bg-1));
  filter: drop-shadow(0 0 8px color-mix(in srgb, var(--risk) 60%, transparent));
}
.dag__node.is-skip .dag__box { stroke-dasharray: 4 3; }
.dag__node.is-idle .dag__box { fill: color-mix(in srgb, var(--bg-1) 70%, transparent); }
.dag__node:hover .dag__box,
.dag__node:focus-visible .dag__box {
  stroke: var(--c);
  stroke-width: 1.6;
}
.dag__run {
  fill: none;
  stroke: url(#dag-run);
  stroke-width: 2;
  stroke-dasharray: 40 120;
  animation: run 1.4s linear infinite;
  filter: drop-shadow(0 0 6px var(--brand));
}
@keyframes run {
  to { stroke-dashoffset: -160; }
}
.dag__accent { fill: var(--c); }
.dag__node.is-idle .dag__accent { fill: var(--line-strong); }
.dag__label {
  fill: var(--text-1);
  font-family: var(--font-mono);
  font-size: 10.5px;
}
.dag__node.is-idle .dag__label,
.dag__node.is-skip .dag__label { fill: var(--text-3); }
.dag__dur {
  fill: var(--text-3);
  font-family: var(--font-num);
  font-size: 9.5px;
}
.dag__node.is-running .dag__dur { fill: var(--brand); }
.dag__tip {
  position: absolute;
  z-index: 5;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 220px;
  max-width: 320px;
  padding: 10px 12px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-ctl);
  background: color-mix(in srgb, var(--bg-2) 94%, transparent);
  box-shadow: var(--shadow-pop);
  font-size: var(--fs-12);
  color: var(--text-2);
  transform: translateX(-50%);
  pointer-events: none;
}
.dag__tip b {
  font-family: var(--font-mono);
  font-size: var(--fs-14);
  color: var(--text-1);
}
.dag__tip-state {
  --c: var(--text-3);
  align-self: flex-start;
  padding: 0 8px;
  border-radius: 999px;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 14%, transparent);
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
</style>
