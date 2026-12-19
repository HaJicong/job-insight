<script setup lang="ts">
/**
 * 证据高亮：在原文上按字符区间给技能证据着色，悬停显示技能名；入场可逐段点亮。
 * 适配契约里的 LensSkill.spans（JD 透镜）与 JobSkill.spans（岗位详情、治理中心校验台）。
 *
 * Props：
 * - text      原文（JD 透镜用 JdParseResult.text，岗位详情用 descCleaned）
 * - marks     { id, label, spans: [start, end)[], l1?, color?, level?, note? }[]
 *             颜色优先 color，否则按技能大类 l1 取色；同一技能可有多段
 * - reveal    入场逐段点亮（默认 true；marks 变化时重新播放）
 * - stagger   相邻两段点亮间隔 ms（默认 70）
 * - activeId  聚焦某个技能：其余段淡化（与右侧技能卡联动）
 * 事件：hover(id | null)、select(id)
 *
 * 重叠区间按起点先后裁剪，保证每个字只属于一段。
 */
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import { colorOfL1 } from '@/theme/skillColors';

export interface EvidenceMark {
  id: string;
  label: string;
  spans: [number, number][];
  l1?: string | null;
  color?: string;
  level?: 'required' | 'preferred';
  /** 悬停提示第二行（如大类中文名、渗透率） */
  note?: string;
}

const props = withDefaults(
  defineProps<{ text: string; marks: EvidenceMark[]; reveal?: boolean; stagger?: number; activeId?: string | null }>(),
  { reveal: true, stagger: 70, activeId: null },
);
const emit = defineEmits<{ hover: [id: string | null]; select: [id: string] }>();

interface Piece {
  text: string;
  mark?: EvidenceMark;
  color?: string;
  order?: number;
}

const pieces = computed<Piece[]>(() => {
  const len = props.text.length;
  const spans = props.marks
    .flatMap((m) => m.spans.map(([s, e]) => ({ s: Math.max(0, s), e: Math.min(len, e), m })))
    .filter((x) => x.e > x.s)
    .sort((a, b) => a.s - b.s || b.e - a.e);
  const out: Piece[] = [];
  let cursor = 0;
  let order = 0;
  for (const { s, e, m } of spans) {
    const start = Math.max(s, cursor);
    if (start >= e) continue;
    if (start > cursor) out.push({ text: props.text.slice(cursor, start) });
    out.push({ text: props.text.slice(start, e), mark: m, color: m.color || colorOfL1(m.l1), order: order++ });
    cursor = e;
  }
  if (cursor < len) out.push({ text: props.text.slice(cursor) });
  return out;
});

/** marks 变化时换 key 重新播放入场 */
const playKey = computed(() => props.marks.map((m) => m.id).join('|'));

const tipEl = ref<HTMLElement | null>(null);
const tip = ref<{ x: number; y: number; below: boolean; mark: EvidenceMark; color: string } | null>(null);

function onEnter(e: Event, p: Piece) {
  if (!p.mark) return;
  const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
  const vw = window.innerWidth;
  const pad = Math.min(120, Math.floor(vw / 2));
  const x = Math.min(Math.max(r.left + r.width / 2, pad), vw - pad);
  const below = r.top < 88;
  const y = below ? r.bottom + 8 : r.top;
  tip.value = { x, y, below, mark: p.mark, color: p.color! };
  void nextTick(() => {
    const el = tipEl.value;
    if (!el || !tip.value) return;
    const tr = el.getBoundingClientRect();
    const margin = 8;
    let nextX = tip.value.x;
    if (tr.left < margin) nextX += margin - tr.left;
    else if (tr.right > vw - margin) nextX -= tr.right - (vw - margin);
    if (!tip.value.below && tr.top < margin && r.bottom + 8 + tr.height <= window.innerHeight - margin) {
      tip.value = { ...tip.value, x: nextX, y: r.bottom + 8, below: true };
      return;
    }
    if (nextX !== tip.value.x) tip.value = { ...tip.value, x: nextX };
  });
  emit('hover', p.mark.id);
}
function dismissTip() {
  if (!tip.value) return;
  tip.value = null;
  emit('hover', null);
}

function onScrollOrResize() {
  dismissTip();
}

function addViewportListeners() {
  window.addEventListener('scroll', onScrollOrResize, { capture: true, passive: true });
  window.addEventListener('resize', onScrollOrResize, { passive: true });
}

function removeViewportListeners() {
  window.removeEventListener('scroll', onScrollOrResize, { capture: true });
  window.removeEventListener('resize', onScrollOrResize);
}

watch([() => props.text, playKey], () => {
  dismissTip();
});

watch(
  () => Boolean(tip.value),
  (open) => {
    if (open) addViewportListeners();
    else removeViewportListeners();
  },
);

onBeforeUnmount(() => {
  removeViewportListeners();
});

function onLeave() {
  tip.value = null;
  emit('hover', null);
}
</script>

<template>
  <div class="evidence" :class="{ 'has-focus': activeId }">
    <template v-for="(p, i) in pieces" :key="`${playKey}-${i}`">
      <mark
        v-if="p.mark"
        class="evidence__mark"
        :class="{ 'is-reveal': reveal, 'is-active': activeId === p.mark.id, 'is-required': p.mark.level === 'required' }"
        :style="{ '--c': p.color, animationDelay: `${(p.order ?? 0) * stagger}ms` }"
        tabindex="0"
        @mouseenter="onEnter($event, p)"
        @mouseleave="onLeave"
        @focus="onEnter($event, p)"
        @blur="onLeave"
        @click="emit('select', p.mark.id)"
        >{{ p.text }}</mark
      >
      <template v-else>{{ p.text }}</template>
    </template>
    <Teleport to="body">
      <div
        v-if="tip"
        ref="tipEl"
        class="evidence-tip"
        :class="{ 'is-below': tip.below }"
        :style="{ left: `${tip.x}px`, top: `${tip.y}px`, '--c': tip.color }"
        role="tooltip"
      >
        <b>{{ tip.mark.label }}</b>
        <span v-if="tip.mark.level" class="evidence-tip__level">{{ tip.mark.level === 'required' ? '必备' : '加分' }}</span>
        <span v-if="tip.mark.note" class="evidence-tip__note">{{ tip.mark.note }}</span>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.evidence {
  white-space: pre-wrap;
  word-break: break-word;
  font-size: var(--fs-14);
  line-height: 1.9;
  color: var(--text-2);
}
.evidence__mark {
  padding: 1px 2px;
  border-radius: 4px;
  color: var(--text-1);
  background: linear-gradient(color-mix(in srgb, var(--c) 26%, transparent), color-mix(in srgb, var(--c) 26%, transparent)) no-repeat 0 0 / 100% 100%;
  box-shadow: inset 0 -2px 0 var(--c);
  cursor: pointer;
  outline: none;
  transition:
    opacity var(--dur-2) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.evidence__mark.is-required {
  box-shadow: inset 0 -2px 0 var(--c), 0 0 0 1px color-mix(in srgb, var(--c) 35%, transparent);
}
.evidence__mark:hover,
.evidence__mark:focus-visible,
.evidence__mark.is-active {
  box-shadow: inset 0 -2px 0 var(--c), 0 0 14px color-mix(in srgb, var(--c) 55%, transparent);
}
.evidence.has-focus .evidence__mark:not(.is-active) {
  opacity: 0.35;
}
/* 入场：从左到右扫亮 */
.evidence__mark.is-reveal {
  animation: mark-in 520ms var(--ease) both;
}
@keyframes mark-in {
  from {
    color: var(--text-2);
    background-size: 0% 100%;
    box-shadow: inset 0 0 0 transparent;
  }
}

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .evidence__mark:hover,
html[data-theme='obsidian'] .evidence__mark:focus-visible,
html[data-theme='obsidian'] .evidence__mark.is-active {
  box-shadow: inset 0 -2px 0 var(--c), 0 0 0 1px color-mix(in srgb, var(--c) 48%, transparent);
}
</style>

<style>
/* 提示框挂在 body 上，不能 scoped */
.evidence-tip {
  position: fixed;
  z-index: 3000;
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-width: min(320px, calc(100vw - 16px));
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line-strong);
  background: var(--bg-2);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  box-shadow: var(--shadow-pop);
  font-size: var(--fs-12);
  color: var(--text-1);
  pointer-events: none;
  transform: translate(-50%, calc(-100% - 8px));
  white-space: nowrap;
}
.evidence-tip.is-below {
  transform: translate(-50%, 0);
}
.evidence-tip b {
  font-size: var(--fs-14);
  color: var(--c);
}
.evidence-tip__level,
.evidence-tip__note {
  color: var(--text-2);
}
.evidence-tip__note {
  white-space: normal;
  line-height: 1.5;
  word-break: break-word;
}
html[data-theme='obsidian'] .evidence-tip {
  background: var(--bg-2);
  border-color: var(--line-strong);
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
  box-shadow: var(--shadow-pop);
}
</style>
