<script setup lang="ts">
/**
 * 指针跟随的发光描边卡片（移植自旧项目，配色改用令牌）。
 * Props：
 * - tone        'brand' 青靛 | 'violet' 靛紫 | 'gap' 琥珀
 * - active      是否响应指针（默认 true）
 * - spotlight   是否在卡面内显示跟随光斑（默认 true）
 * - glowRadius  外发光半径 px（默认 16）
 * - resting     未悬停时也保持高辨识度静息流光描边（默认 false，适合主舞台/登录主卡）
 */
import { computed, ref } from 'vue';
import { isObsidian } from '@/theme/mode';

const props = withDefaults(
  defineProps<{
    tone?: 'brand' | 'violet' | 'gap';
    active?: boolean;
    spotlight?: boolean;
    glowRadius?: number;
    resting?: boolean;
  }>(),
  { tone: 'brand', active: true, spotlight: true, glowRadius: 16, resting: false },
);

const card = ref<HTMLElement | null>(null);
const hovering = ref(false);
const angle = ref(140);
const pointer = ref({ x: 50, y: 50 });

const palette = computed(() => {
  if (props.tone === 'gap') return ['var(--gap)', 'var(--risk)', 'var(--brand-2)'];
  if (props.tone === 'violet') return ['var(--brand-2)', 'var(--l1-ai_ml)', 'var(--brand)'];
  return ['var(--brand)', 'var(--brand-2)', 'var(--l1-ai_ml)'];
});

function onMove(e: PointerEvent) {
  if (isObsidian.value || !card.value || !props.active) return;
  const r = card.value.getBoundingClientRect();
  const x = e.clientX - r.left;
  const y = e.clientY - r.top;
  pointer.value = { x: (x / r.width) * 100, y: (y / r.height) * 100 };
  angle.value = (Math.atan2(y - r.height / 2, x - r.width / 2) * 180) / Math.PI + 90;
  hovering.value = true;
}
</script>

<template>
  <div
    ref="card"
    class="glow-card"
    :data-on="active && hovering"
    :data-resting="resting"
    :data-spotlight="spotlight"
    :style="{
      '--glow-angle': `${angle}deg`,
      '--glow-radius': `${glowRadius}px`,
      '--glow-a': palette[0],
      '--glow-b': palette[1],
      '--glow-c': palette[2],
      '--spot-x': `${pointer.x}%`,
      '--spot-y': `${pointer.y}%`,
    }"
    @pointermove="onMove"
    @pointerleave="hovering = false"
  >
    <span v-if="!isObsidian" class="glow-card__edge" aria-hidden="true" />
    <span v-if="!isObsidian" class="glow-card__fill" aria-hidden="true" />
    <span v-if="!isObsidian" class="glow-card__outer" aria-hidden="true" />
    <div class="glow-card__content"><slot /></div>
  </div>
</template>

<style scoped>
.glow-card {
  position: relative;
  min-width: 0;
  border-radius: var(--radius-card);
  isolation: isolate;
}
.glow-card__edge,
.glow-card__fill,
.glow-card__outer {
  position: absolute;
  border-radius: inherit;
  pointer-events: none;
}
.glow-card__edge {
  inset: -1px;
  z-index: -1;
  border: 1px solid transparent;
  opacity: 0.35;
  background:
    linear-gradient(var(--surface-strong), var(--surface-strong)) padding-box,
    conic-gradient(from var(--glow-angle), transparent 0 8%, var(--glow-a), var(--glow-b), var(--glow-c), transparent 58% 100%) border-box;
  transition: opacity var(--dur-2) var(--ease);
}
.glow-card__fill {
  inset: 0;
  z-index: 0;
  opacity: 0;
  background: radial-gradient(circle at var(--spot-x) var(--spot-y), color-mix(in srgb, var(--glow-a) 22%, transparent), transparent 40%);
  transition: opacity var(--dur-2) var(--ease);
}
.glow-card__outer {
  inset: calc(var(--glow-radius) * -1);
  z-index: -2;
  opacity: 0;
  background: conic-gradient(from var(--glow-angle), transparent, color-mix(in srgb, var(--glow-a) 30%, transparent), transparent 48%);
  filter: blur(var(--glow-radius));
  transition: opacity var(--dur-2) var(--ease);
}
.glow-card__content {
  position: relative;
  z-index: 1;
  display: flex;
  height: 100%;
  min-width: 0;
  flex-direction: column;
}
.glow-card[data-resting='true'] .glow-card__edge {
  opacity: 0.65;
}
.glow-card[data-resting='true'] .glow-card__outer {
  opacity: 0.36;
}
.glow-card[data-on='true'] .glow-card__edge {
  opacity: 1;
}
.glow-card[data-on='true'][data-spotlight='true'] .glow-card__fill,
.glow-card[data-on='true'] .glow-card__outer {
  opacity: 1;
}

/* ========== Round 4: Obsidian GlowBorderCard Overrides ========== */
html[data-theme='obsidian'] .glow-card {
  background: var(--surface-1);
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-pop);
}
html[data-theme='obsidian'] .glow-card__edge,
html[data-theme='obsidian'] .glow-card__fill,
html[data-theme='obsidian'] .glow-card__outer {
  display: none;
}
</style>
