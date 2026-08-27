<script setup lang="ts">
import type { Component } from 'vue';
import { ArrowUpRight } from 'lucide-vue-next';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import GlowBorderCard from '@/components/effects/GlowBorderCard.vue';

withDefaults(
  defineProps<{
    title: string;
    value: string | number;
    suffix?: string;
    caption: string;
    trend?: string;
    tone?: 'cyan' | 'violet' | 'green' | 'amber' | 'rose';
    icon: Component;
  }>(),
  {
    suffix: '',
    trend: '',
    tone: 'cyan',
  },
);
</script>

<template>
  <GlowBorderCard :tone="tone === 'amber' ? 'amber' : tone === 'violet' ? 'slate' : 'emerald'">
    <section
      v-motion
      :initial="{ opacity: 0, y: 18 }"
      :enter="{ opacity: 1, y: 0 }"
      class="stat-card glass-panel card-hover group min-w-0 rounded-lg p-5"
      :data-tone="tone"
    >
      <div class="flex items-start justify-between gap-4">
        <div class="min-w-0">
          <p class="truncate text-sm font-medium text-muted">{{ title }}</p>
          <div class="mt-3 flex min-w-0 items-end gap-1">
            <strong class="min-w-0 text-4xl font-semibold leading-none text-primary">
              <CountUpNumber :value="value" />
            </strong>
            <span v-if="suffix" class="pb-1 text-sm text-muted">{{ suffix }}</span>
          </div>
        </div>
        <div class="stat-card__icon transition group-hover:scale-105" aria-hidden="true">
          <component :is="icon" :size="21" />
        </div>
      </div>
      <div class="premium-divider my-5"></div>
      <div class="flex items-center justify-between gap-3">
        <p class="min-w-0 break-words text-xs text-muted">{{ caption }}</p>
        <span v-if="trend" class="inline-flex items-center gap-1 text-xs font-medium text-emerald-300">
          <ArrowUpRight :size="14" />
          {{ trend }}
        </span>
      </div>
    </section>
  </GlowBorderCard>
</template>

<style scoped>
.stat-card {
  position: relative;
  overflow: hidden;
  min-height: 164px;
  isolation: isolate;
}

.stat-card > * {
  position: relative;
  z-index: 1;
}

.stat-card::before {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  content: '';
  opacity: 0;
  background:
    radial-gradient(circle at 84% 22%, rgba(59, 130, 246, 0.5), transparent 26%),
    radial-gradient(circle at 18% 88%, rgba(96, 165, 250, 0.38), transparent 32%),
    linear-gradient(135deg, rgba(191, 219, 254, 0.2), transparent 42%, rgba(37, 99, 235, 0.22));
  transition: opacity 180ms ease, filter 180ms ease;
}

.stat-card::after {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  content: '';
  opacity: 0;
  border: 1px solid transparent;
  border-radius: inherit;
  background:
    linear-gradient(var(--panel-bg), var(--panel-bg)) padding-box,
    conic-gradient(
      from 135deg,
      rgba(96, 165, 250, 0.96),
      rgba(191, 219, 254, 0.94),
      rgba(37, 99, 235, 0.72),
      rgba(125, 211, 252, 0.84),
      rgba(96, 165, 250, 0.92)
    ) border-box;
  mask: linear-gradient(#000 0 0) padding-box, linear-gradient(#000 0 0);
  mask-composite: exclude;
  transition: opacity 180ms ease;
}

.stat-card__icon {
  display: grid;
  flex: 0 0 46px;
  width: 46px;
  height: 46px;
  place-items: center;
  color: var(--stat-accent);
  border: 1px solid color-mix(in srgb, var(--stat-accent) 34%, transparent);
  border-radius: 8px;
  background:
    radial-gradient(circle at 28% 18%, rgba(255, 255, 255, 0.48), transparent 34%),
    linear-gradient(145deg, color-mix(in srgb, var(--stat-accent) 16%, transparent), rgba(255, 255, 255, 0.18));
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.54),
    0 10px 22px color-mix(in srgb, var(--stat-accent) 14%, transparent);
}

.stat-card__icon svg {
  stroke-width: 2.1;
}

.stat-card[data-tone='cyan'] {
  --stat-accent: #047857;
}

.stat-card[data-tone='green'] {
  --stat-accent: #0f766e;
}

.stat-card[data-tone='violet'] {
  --stat-accent: #667cf0;
}

.stat-card[data-tone='amber'] {
  --stat-accent: #b45309;
}

.stat-card[data-tone='rose'] {
  --stat-accent: #e11d48;
}

:global(:root[data-theme='dark']) .stat-card[data-tone='cyan'] {
  --stat-accent: #94e2d5;
}

:global(:root[data-theme='dark']) .stat-card[data-tone='green'] {
  --stat-accent: #a6e3a1;
}

:global(:root[data-theme='dark']) .stat-card[data-tone='violet'] {
  --stat-accent: #b4befe;
}

:global(:root[data-theme='dark']) .stat-card[data-tone='amber'] {
  --stat-accent: #fab387;
}

:global(:root[data-theme='dark']) .stat-card[data-tone='rose'] {
  --stat-accent: #f38ba8;
}

:global(:root[data-theme='dark']) .stat-card__icon {
  background:
    radial-gradient(circle at 28% 18%, rgba(255, 255, 255, 0.14), transparent 34%),
    linear-gradient(145deg, color-mix(in srgb, var(--stat-accent) 18%, transparent), rgba(17, 17, 27, 0.28));
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.14),
    0 10px 22px color-mix(in srgb, var(--stat-accent) 12%, transparent);
}

:global(:root[data-theme='light']) .stat-card::before,
:global(:root[data-theme='light']) .stat-card::after {
  filter: saturate(1.15);
}

:global(:root[data-theme='light']) .stat-card:hover {
  border-color: rgba(96, 165, 250, 0.56);
  box-shadow:
    0 0 0 1px rgba(37, 99, 235, 0.3),
    0 0 0 4px rgba(147, 197, 253, 0.18),
    0 20px 48px rgba(59, 130, 246, 0.22),
    0 14px 36px rgba(125, 211, 252, 0.18),
    -8px -8px 20px rgba(255, 255, 255, 0.76);
}

:global(:root[data-theme='light']) .stat-card:hover::before {
  opacity: 1;
  filter: saturate(1.45) brightness(1.04);
}

:global(:root[data-theme='light']) .stat-card:hover::after {
  opacity: 1;
}

:global(:root[data-theme='light']) .stat-card:hover .stat-card__icon {
  border-color: rgba(96, 165, 250, 0.62);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.86),
    0 0 0 1px rgba(37, 99, 235, 0.24),
    0 0 24px rgba(96, 165, 250, 0.34),
    0 14px 30px rgba(59, 130, 246, 0.22);
}
</style>
