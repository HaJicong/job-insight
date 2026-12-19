<script setup lang="ts">
/**
 * KPI 指标块：标签 + 滚动数字 + 单位 + 底部能量细线，口径说明悬停显示（plan §9.4「所有数字悬停显示口径」）。
 */
import type { Component } from 'vue';
import { NTooltip } from 'naive-ui';
import { Info } from 'lucide-vue-next';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import SkeletonBlock from './SkeletonBlock.vue';
import { formatSignedPercent } from '@/utils/format';

withDefaults(
  defineProps<{
    label: string;
    value?: number | null;
    unit?: string;
    decimals?: number;
    format?: (v: number) => string;
    hint?: string;
    icon?: Component;
    tone?: 'brand' | 'violet' | 'ok' | 'gap' | 'risk';
    size?: 'md' | 'lg' | 'xl';
    delta?: number | null;
    deltaLabel?: string;
    loading?: boolean;
  }>(),
  {
    value: null,
    unit: '',
    decimals: 0,
    format: undefined,
    hint: '',
    icon: undefined,
    tone: 'brand',
    size: 'md',
    delta: null,
    deltaLabel: '',
    loading: false,
  },
);
</script>

<template>
  <div class="kpi" :data-tone="tone" :data-size="size">
    <div class="kpi__head">
      <span v-if="icon" class="kpi__icon"><component :is="icon" :size="16" :stroke-width="1.8" /></span>
      <span class="kpi__label">{{ label }}</span>
      <n-tooltip v-if="hint" placement="top" :style="{ maxWidth: '280px' }">
        <template #trigger>
          <button type="button" class="kpi__hint" :aria-label="`${label}口径说明`"><Info :size="13" /></button>
        </template>
        {{ hint }}
      </n-tooltip>
    </div>
    <div class="kpi__value">
      <SkeletonBlock v-if="loading" :width="120" :height="size === 'xl' ? 48 : size === 'lg' ? 36 : 28" />
      <template v-else>
        <CountUpNumber :value="value" :decimals="decimals" :format="format" class="kpi__num" />
        <span v-if="unit && value != null" class="kpi__unit">{{ unit }}</span>
      </template>
    </div>
    <div class="kpi__bar" aria-hidden="true"><i /></div>
    <div v-if="delta != null || $slots.footer" class="kpi__foot">
      <span v-if="delta != null" class="kpi__delta num" :class="delta >= 0 ? 'is-up' : 'is-down'">{{ formatSignedPercent(delta, 1) }}</span>
      <span v-if="deltaLabel" class="kpi__delta-label">{{ deltaLabel }}</span>
      <slot name="footer" />
    </div>
  </div>
</template>

<style scoped>
.kpi {
  --tone: var(--brand);
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  transition: transform var(--dur-1) var(--ease);
}
.kpi:hover {
  transform: translateY(-1px);
}
.kpi[data-tone='violet'] { --tone: var(--brand-2); }
.kpi[data-tone='ok'] { --tone: var(--ok); }
.kpi[data-tone='gap'] { --tone: var(--gap); }
.kpi[data-tone='risk'] { --tone: var(--risk); }
.kpi__head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  color: var(--text-2);
  font-size: var(--fs-12);
}
.kpi__icon {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 8px;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 16%, transparent);
  box-shadow:
    inset 0 0 0 1px color-mix(in srgb, var(--tone) 36%, transparent),
    0 0 12px color-mix(in srgb, var(--tone) 22%, transparent);
}
.kpi__label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  letter-spacing: 0.05em;
  font-weight: 500;
}
.kpi__hint {
  display: inline-grid;
  place-items: center;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-3);
  cursor: help;
  transition: color var(--dur-1) var(--ease);
}
.kpi__hint:hover { color: var(--brand); }
.kpi__value {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-height: 36px;
}
.kpi__num {
  font-family: var(--font-num-cond);
  font-size: 32px;
  font-weight: 700;
  letter-spacing: 0.02em;
  line-height: 1.1;
  color: var(--text-1);
  text-shadow: 0 0 22px color-mix(in srgb, var(--tone) 42%, transparent);
}
.kpi[data-size='lg'] .kpi__num { font-size: var(--fs-40); }
.kpi[data-size='xl'] .kpi__num { font-size: var(--fs-56); }
.kpi__unit {
  font-size: var(--fs-12);
  font-weight: 500;
  color: var(--text-3);
}
.kpi__bar {
  height: 2px;
  width: 100%;
  max-width: 96px;
  border-radius: 999px;
  background: rgba(130, 175, 255, 0.14);
  overflow: hidden;
}
.kpi__bar i {
  display: block;
  width: 56%;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--tone), transparent);
  transition: width var(--dur-2) var(--ease);
}
.kpi:hover .kpi__bar i {
  width: 92%;
}
.kpi__foot {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.kpi__delta.is-up { color: var(--ok); }
.kpi__delta.is-down { color: var(--risk); }

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .kpi:hover {
  transform: none;
}
html[data-theme='obsidian'] .kpi__icon {
  width: 24px;
  height: 24px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.04);
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.09);
}
html[data-theme='obsidian'] .kpi__num {
  font-size: 36px;
  font-weight: 700;
  letter-spacing: -0.01em;
  font-variant-numeric: tabular-nums;
  text-shadow: none;
  color: var(--text-1);
}
html[data-theme='obsidian'] .kpi[data-size='lg'] .kpi__num {
  font-size: var(--fs-40);
}
html[data-theme='obsidian'] .kpi[data-size='xl'] .kpi__num {
  font-size: var(--fs-56);
}
html[data-theme='obsidian'] .kpi__bar {
  width: 18px;
  max-width: 18px;
  height: 2px;
  border-radius: 999px;
  background: transparent;
  overflow: visible;
}
html[data-theme='obsidian'] .kpi__bar i {
  width: 18px;
  height: 2px;
  border-radius: 999px;
  background: var(--tone);
  opacity: 0.58;
  transition: opacity var(--dur-1) var(--ease);
}
html[data-theme='obsidian'] .kpi:hover .kpi__bar i {
  width: 18px;
  opacity: 0.9;
}
</style>
