<script setup lang="ts">
/**
 * KPI 指标块：标签 + 滚动数字 + 单位，口径说明悬停显示（plan §9.4「所有数字悬停显示口径」）。
 * Props：
 * - label      指标名
 * - value      数值（null 显示 —）
 * - unit       单位（如「个」「元/月」）
 * - decimals   小数位
 * - format     自定义格式化（如 formatSalary），优先于 decimals
 * - hint       口径说明，悬停 ⓘ 显示（如「样本 n = 1,234，中位数」）
 * - icon       lucide 图标组件
 * - tone       brand | violet | ok | gap | risk（图标与数字高光色）
 * - size       md 28px | lg 40px | xl 56px（大屏）
 * - delta      变化量（0–1 比率，正绿负红，带 ±）
 * - deltaLabel 变化说明（如「较上批」）
 * - loading    骨架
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
      <SkeletonBlock v-if="loading" :width="120" :height="size === 'xl' ? 48 : size === 'lg' ? 36 : 26" />
      <template v-else>
        <CountUpNumber :value="value" :decimals="decimals" :format="format" class="kpi__num" />
        <span v-if="unit && value != null" class="kpi__unit">{{ unit }}</span>
      </template>
    </div>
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
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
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
  background: color-mix(in srgb, var(--tone) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--tone) 30%, transparent);
}
.kpi__label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  letter-spacing: 0.04em;
}
.kpi__hint {
  display: inline-grid;
  place-items: center;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-3);
  cursor: help;
}
.kpi__hint:hover { color: var(--text-1); }
.kpi__value {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-height: 36px;
}
.kpi__num {
  font-size: var(--fs-28);
  font-weight: 600;
  line-height: 1.15;
  color: var(--text-1);
  text-shadow: 0 0 18px color-mix(in srgb, var(--tone) 35%, transparent);
}
.kpi[data-size='lg'] .kpi__num { font-size: var(--fs-40); }
.kpi[data-size='xl'] .kpi__num { font-size: var(--fs-56); font-family: var(--font-num-cond); }
.kpi__unit {
  font-size: var(--fs-12);
  color: var(--text-3);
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
</style>
