<script setup lang="ts">
import { computed, ref } from 'vue';

const props = withDefaults(
  defineProps<{
    active?: boolean;
    tone?: 'emerald' | 'amber' | 'slate';
    spotlight?: boolean;
    glowRadius?: number;
    glowIntensity?: number;
  }>(),
  {
    active: true,
    tone: 'emerald',
    spotlight: true,
    glowRadius: 16,
    glowIntensity: 0.72,
  },
);

const cardRef = ref<HTMLElement | null>(null);
const isVisible = ref(false);
const angle = ref(140);
const pointer = ref({ x: 50, y: 50 });

const glowColor = computed(() => {
  if (props.tone === 'amber') return '42deg 92% 72%';
  if (props.tone === 'slate') return '220deg 92% 78%';
  return '174deg 84% 68%';
});

const palette = computed(() => {
  if (props.tone === 'amber') return ['hsl(42 92% 72% / 72%)', 'hsl(328 92% 68% / 48%)', 'hsl(214 92% 74% / 38%)'];
  if (props.tone === 'slate') return ['hsl(220 92% 80% / 58%)', 'hsl(194 88% 72% / 40%)', 'hsl(268 86% 76% / 34%)'];
  return ['hsl(174 84% 68% / 64%)', 'hsl(214 92% 74% / 48%)', 'hsl(328 92% 68% / 34%)'];
});

function handlePointerMove(event: PointerEvent) {
  const element = cardRef.value;
  if (!element || !props.active) return;
  const rect = element.getBoundingClientRect();
  const x = event.clientX - rect.left;
  const y = event.clientY - rect.top;
  pointer.value = {
    x: (x / rect.width) * 100,
    y: (y / rect.height) * 100,
  };
  angle.value = (Math.atan2(y - rect.height / 2, x - rect.width / 2) * 180) / Math.PI + 90;
  isVisible.value = true;
}

function handlePointerLeave() {
  isVisible.value = false;
}
</script>

<template>
  <div
    ref="cardRef"
    class="glow-border-card"
    :data-active="active"
    :data-visible="isVisible"
    :data-spotlight="spotlight"
    :style="{
      '--glow-angle': `${angle}deg`,
      '--glow-radius': `${glowRadius}px`,
      '--glow-intensity': glowIntensity,
      '--glow-color': glowColor,
      '--spotlight-x': `${pointer.x}%`,
      '--spotlight-y': `${pointer.y}%`,
      '--glow-a': palette[0],
      '--glow-b': palette[1],
      '--glow-c': palette[2],
    }"
    @pointermove="handlePointerMove"
    @pointerleave="handlePointerLeave"
  >
    <span class="glow-border-card__edge" aria-hidden="true"></span>
    <span class="glow-border-card__fill" aria-hidden="true"></span>
    <span class="glow-border-card__outer" aria-hidden="true"></span>
    <div class="glow-border-card__content">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.glow-border-card {
  position: relative;
  min-width: 0;
  border-radius: 8px;
  isolation: isolate;
}

.glow-border-card__edge,
.glow-border-card__fill,
.glow-border-card__outer {
  position: absolute;
  border-radius: inherit;
  pointer-events: none;
}

.glow-border-card__edge {
  inset: -1px;
  z-index: -1;
  opacity: 0.28;
  border: 1px solid transparent;
  background:
    linear-gradient(var(--panel-bg), var(--panel-bg)) padding-box,
    conic-gradient(from var(--glow-angle), transparent 0 8%, var(--glow-a), var(--glow-b), var(--glow-c), transparent 58% 100%) border-box;
  filter: saturate(1.1);
  transition: opacity 220ms ease, filter 220ms ease;
}

.glow-border-card__fill {
  inset: 0;
  z-index: 0;
  opacity: 0;
  background:
    radial-gradient(circle at var(--spotlight-x) var(--spotlight-y), var(--glow-a), transparent 26%),
    conic-gradient(from var(--glow-angle), transparent, var(--glow-b), transparent 48%);
  mix-blend-mode: soft-light;
  transition: opacity 220ms ease;
}

.glow-border-card__outer {
  inset: calc(var(--glow-radius) * -1);
  z-index: -2;
  opacity: 0;
  background: conic-gradient(from var(--glow-angle), transparent, hsl(var(--glow-color) / calc(var(--glow-intensity) * 0.34)), transparent 48%);
  filter: blur(var(--glow-radius));
  transition: opacity 220ms ease;
}

.glow-border-card__content {
  position: relative;
  z-index: 1;
  display: flex;
  height: 100%;
  min-width: 0;
  flex-direction: column;
}

.glow-border-card[data-active='true'][data-visible='true'] .glow-border-card__edge {
  opacity: 1;
  filter: saturate(1.32);
}

.glow-border-card[data-active='true'][data-visible='true'][data-spotlight='true'] .glow-border-card__fill {
  opacity: 0.58;
}

.glow-border-card[data-active='true'][data-visible='true'] .glow-border-card__outer {
  opacity: 1;
}

@media (prefers-reduced-motion: reduce) {
  .glow-border-card__edge,
  .glow-border-card__fill,
  .glow-border-card__outer {
    transition: none;
  }
}
</style>
