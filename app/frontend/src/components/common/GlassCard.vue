<script setup lang="ts">
/**
 * 全息追光玻璃卡片 + 渐变描边 + 顶部镜面高光，业务页的基本容器。
 * Props：
 * - title / subtitle 标题与副标题（也可用 #title 插槽）
 * - tone      描边与追光色调：default | brand | violet | gap | ok | risk
 * - padding   none | sm | md | lg（默认 md = 20px 24px）
 * - glow      外发光（只给关键卡片用）
 * - hoverable 悬停上浮
 * - spotlight 指针跟随微聚光（默认 true，不增加包裹层，自动遵守减少动态效果）
 * - as        根标签，默认 section
 * 插槽：#title、#extra（右上角）、默认、#footer
 */
import { computed, onBeforeUnmount, ref, useSlots } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';
import { isObsidian } from '@/theme/mode';

const props = withDefaults(
  defineProps<{
    title?: string;
    subtitle?: string;
    tone?: 'default' | 'brand' | 'violet' | 'gap' | 'ok' | 'risk';
    padding?: 'none' | 'sm' | 'md' | 'lg';
    glow?: boolean;
    hoverable?: boolean;
    spotlight?: boolean;
    as?: string;
  }>(),
  { title: '', subtitle: '', tone: 'default', padding: 'md', glow: false, hoverable: false, spotlight: true, as: 'section' },
);

const slots = useSlots();
const hasHeader = computed(() => Boolean(props.title || props.subtitle || slots.title || slots.extra));

const spotOn = ref(false);
let cachedRect: DOMRect | null = null;
let pendingEl: HTMLElement | null = null;
let pendingX = 0;
let pendingY = 0;
let raf = 0;

function isSpotlightActive(): boolean {
  if (isObsidian.value && !props.glow && props.tone === 'default') return false;
  return props.spotlight && !prefersReducedMotion();
}

function onPointerEnter(e: PointerEvent) {
  if (!isSpotlightActive()) return;
  const el = e.currentTarget as HTMLElement | null;
  if (!el) return;
  cachedRect = el.getBoundingClientRect();
}

function flushSpot() {
  raf = 0;
  const el = pendingEl;
  const r = cachedRect;
  if (!el || !r || !r.width || !r.height) return;
  const x = Math.round(((pendingX - r.left) / r.width) * 1000) / 10;
  const y = Math.round(((pendingY - r.top) / r.height) * 1000) / 10;
  el.style.setProperty('--spot-x', `${x}%`);
  el.style.setProperty('--spot-y', `${y}%`);
  if (!spotOn.value) spotOn.value = true;
}

function onPointerMove(e: PointerEvent) {
  if (!isSpotlightActive()) return;
  const el = e.currentTarget as HTMLElement | null;
  if (!el) return;
  if (!cachedRect) cachedRect = el.getBoundingClientRect();
  pendingEl = el;
  pendingX = e.clientX;
  pendingY = e.clientY;
  if (!raf) raf = requestAnimationFrame(flushSpot);
}

function onPointerLeave() {
  cachedRect = null;
  pendingEl = null;
  if (raf) {
    cancelAnimationFrame(raf);
    raf = 0;
  }
  if (spotOn.value) spotOn.value = false;
}

onBeforeUnmount(() => {
  if (raf) cancelAnimationFrame(raf);
  raf = 0;
  cachedRect = null;
  pendingEl = null;
});
</script>

<template>
  <component
    :is="as"
    class="glass-card grad-border"
    :data-tone="tone"
    :data-pad="padding"
    :data-spot="spotOn"
    :class="{ 'is-glow': glow, 'is-hoverable': hoverable }"
    @pointerenter="onPointerEnter"
    @pointermove="onPointerMove"
    @pointerleave="onPointerLeave"
  >
    <span class="glass-card__specular" aria-hidden="true" />
    <span v-if="spotlight" class="glass-card__spot" aria-hidden="true" />
    <header v-if="hasHeader" class="glass-card__head">
      <div class="min-w-0">
        <slot name="title">
          <h3 v-if="title" class="glass-card__title">{{ title }}</h3>
        </slot>
        <p v-if="subtitle" class="glass-card__subtitle">{{ subtitle }}</p>
      </div>
      <div v-if="$slots.extra" class="glass-card__extra"><slot name="extra" /></div>
    </header>
    <div class="glass-card__body"><slot /></div>
    <footer v-if="$slots.footer" class="glass-card__foot"><slot name="footer" /></footer>
  </component>
</template>

<style scoped>
.glass-card {
  --pad: 20px 24px;
  --spot-c: var(--brand);
  --grad-border: linear-gradient(135deg, rgba(140, 185, 255, 0.4), rgba(120, 160, 255, 0.1) 42%, rgba(124, 140, 255, 0.28));
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  border-radius: var(--radius-card);
  background:
    radial-gradient(120% 90% at 0% 0%, color-mix(in srgb, var(--spot-c) 6%, transparent), transparent 55%),
    var(--surface);
  box-shadow: var(--shadow-card);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  transition:
    transform var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.glass-card[data-tone='brand'] {
  --spot-c: var(--brand);
  --grad-border: linear-gradient(135deg, rgba(45, 212, 230, 0.72), rgba(124, 140, 255, 0.16) 45%, rgba(124, 140, 255, 0.56));
}
.glass-card[data-tone='violet'] {
  --spot-c: var(--brand-2);
  --grad-border: linear-gradient(135deg, rgba(124, 140, 255, 0.72), rgba(192, 132, 252, 0.16) 45%, rgba(192, 132, 252, 0.5));
}
.glass-card[data-tone='gap'] {
  --spot-c: var(--gap);
  --grad-border: linear-gradient(135deg, rgba(255, 181, 71, 0.78), rgba(255, 181, 71, 0.15) 45%, rgba(255, 181, 71, 0.5));
}
.glass-card[data-tone='ok'] {
  --spot-c: var(--ok);
  --grad-border: linear-gradient(135deg, rgba(61, 220, 151, 0.72), rgba(61, 220, 151, 0.14) 45%, rgba(61, 220, 151, 0.48));
}
.glass-card[data-tone='risk'] {
  --spot-c: var(--risk);
  --grad-border: linear-gradient(135deg, rgba(255, 93, 115, 0.76), rgba(255, 93, 115, 0.14) 45%, rgba(255, 93, 115, 0.48));
}
.glass-card[data-pad='none'] { --pad: 0; }
.glass-card[data-pad='sm'] { --pad: 14px 16px; }
.glass-card[data-pad='lg'] { --pad: 28px 32px; }

/* 顶部镜面高光反射线：在投影仪上清晰勾勒卡片上沿 */
.glass-card__specular {
  position: absolute;
  top: 0;
  left: 14%;
  right: 14%;
  height: 1px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, var(--spot-c) 55%, rgba(255, 255, 255, 0.65)), transparent);
  opacity: 0.65;
  pointer-events: none;
}

/* 指针追光聚光层 */
.glass-card__spot {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: radial-gradient(380px circle at var(--spot-x, 50%) var(--spot-y, 0%), color-mix(in srgb, var(--spot-c) 13%, transparent), transparent 70%);
  opacity: 0;
  transition: opacity var(--dur-2) var(--ease);
  pointer-events: none;
}
.glass-card[data-spot='true'] .glass-card__spot {
  opacity: 1;
}

.glass-card.is-glow {
  box-shadow: var(--shadow-card), 0 0 46px -8px color-mix(in srgb, var(--spot-c) 42%, transparent);
}
.glass-card.is-hoverable:hover {
  transform: translateY(-3px);
  box-shadow: var(--shadow-pop), 0 0 34px -10px color-mix(in srgb, var(--spot-c) 38%, transparent);
}
.glass-card__head {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: var(--pad);
  padding-bottom: 0;
}
.glass-card[data-pad='none'] .glass-card__head { padding: 16px 20px 0; }
.glass-card__title {
  position: relative;
  margin: 0;
  padding-left: 11px;
  font-size: var(--fs-16);
  font-weight: 600;
  line-height: 24px;
  color: var(--text-1);
}
.glass-card__title::before {
  content: '';
  position: absolute;
  left: 0;
  top: 5px;
  bottom: 5px;
  width: 3px;
  border-radius: 999px;
  background: var(--spot-c);
  box-shadow: 0 0 10px var(--spot-c);
}
.glass-card__subtitle {
  margin: 3px 0 0;
  padding-left: 11px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.glass-card__extra {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 8px;
}
.glass-card__body {
  position: relative;
  z-index: 1;
  flex: 1;
  min-height: 0;
  padding: var(--pad);
}
.glass-card__head + .glass-card__body { padding-top: 14px; }
.glass-card__foot {
  position: relative;
  z-index: 1;
  padding: 12px 24px;
  border-top: 1px solid var(--line);
}

/* ========== Round 4: Obsidian GlassCard Overrides ========== */
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow) {
  background: var(--surface-1);
  border: 1px solid var(--line);
  box-shadow: var(--shadow-card);
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
}
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow)::before,
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow) > .glass-card__specular,
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow) > .glass-card__spot,
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow) > .glass-card__head .glass-card__title::before {
  display: none;
}
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow) > .glass-card__head .glass-card__title {
  padding-left: 0;
  letter-spacing: -0.01em;
}
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow) > .glass-card__head .glass-card__subtitle {
  padding-left: 0;
}
html[data-theme='obsidian'] .glass-card[data-tone='default']:not(.is-glow).is-hoverable:hover {
  transform: translateY(-2px);
  border-color: var(--line-strong);
  background: var(--surface-2);
  box-shadow: var(--shadow-pop);
}
html[data-theme='obsidian'] .glass-card:not([data-tone='default']),
html[data-theme='obsidian'] .glass-card.is-glow {
  background:
    radial-gradient(110% 80% at 0% 0%, color-mix(in srgb, var(--spot-c) 5%, transparent), transparent 55%),
    var(--surface-1);
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
html[data-theme='obsidian'] .glass-card:not([data-tone='default']) > .glass-card__specular,
html[data-theme='obsidian'] .glass-card.is-glow > .glass-card__specular {
  opacity: 0.4;
}
html[data-theme='obsidian'] .glass-card:not([data-tone='default']) > .glass-card__head .glass-card__title::before,
html[data-theme='obsidian'] .glass-card.is-glow > .glass-card__head .glass-card__title::before {
  box-shadow: none;
}
html[data-theme='obsidian'] .glass-card.is-glow {
  box-shadow: var(--shadow-card), 0 0 32px -12px color-mix(in srgb, var(--spot-c) 28%, transparent);
}
</style>
