<script setup lang="ts">
/**
 * 校验进度与实时精度：进度条、精度（数字滚动）、Wilson 95% 置信区间标尺（含 0.90 验收线）、召回估计。
 * 口径（契约 §2.7 / plan §5.4）：精度 = ✓ ÷ (✓ + ✗ + ✎)；召回 ≈ ✓ ÷ (✓ + 补漏)。
 * Props：done / total 岗位进度；precision、ciLow、ciHigh、recall（0–1，可空）；pulse 每次提交后递增，触发高亮
 */
import { computed } from 'vue';
import { NTooltip } from 'naive-ui';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import { formatPercent } from '@/utils/format';

const props = withDefaults(
  defineProps<{
    done: number;
    total: number;
    precision?: number | null;
    ciLow?: number | null;
    ciHigh?: number | null;
    recall?: number | null;
    pulse?: number;
  }>(),
  { precision: null, ciLow: null, ciHigh: null, recall: null, pulse: 0 },
);

const target = 0.9;
const ratio = computed(() => (props.total ? Math.min(props.done / props.total, 1) : 0));
/** 区间都在 0.5 以上时标尺从 50% 起，便于看清区间宽度 */
const lo = computed(() => (props.ciLow != null && props.ciLow < 0.5 ? 0 : 0.5));
const pos = (v: number) => `${((Math.min(Math.max(v, lo.value), 1) - lo.value) / (1 - lo.value)) * 100}%`;
const ticks = computed(() => (lo.value === 0 ? [0, 0.25, 0.5, 0.75, 1] : [0.5, 0.6, 0.7, 0.8, 0.9, 1]));
const passed = computed(() => props.precision != null && props.precision >= target);
</script>

<template>
  <div class="meter">
    <div class="meter__block">
      <span class="meter__label">校验进度</span>
      <div class="meter__big num-cond">
        <CountUpNumber :value="done" :duration="600" />
        <small>/ {{ total }} 岗位</small>
      </div>
      <div class="meter__bar" role="progressbar" :aria-valuenow="done" :aria-valuemin="0" :aria-valuemax="total">
        <i :style="{ transform: `scaleX(${ratio})` }" />
      </div>
    </div>

    <div class="meter__block">
      <span class="meter__label">
        实时精度
        <n-tooltip placement="top" :style="{ maxWidth: '280px' }">
          <template #trigger><b class="meter__hint" tabindex="0">口径</b></template>
          精度 = 正确 ÷（正确 + 错误 + 改名），95% 置信区间用 Wilson 法；验收线 0.90（plan §5.4）。
        </n-tooltip>
      </span>
      <div class="meter__big num-cond is-precision" :class="{ 'is-pass': passed }">
        <span v-if="pulse > 0" :key="pulse" class="meter__flash" aria-hidden="true" />
        <CountUpNumber :value="precision == null ? null : precision * 100" :decimals="1" :duration="900" />
        <small v-if="precision != null">%</small>
      </div>
      <span class="meter__ci num">
        <template v-if="ciLow != null && ciHigh != null">Wilson 95% CI {{ formatPercent(ciLow) }} – {{ formatPercent(ciHigh) }}</template>
        <template v-else>提交第一条后开始估计</template>
      </span>
    </div>

    <div class="meter__block is-wide">
      <span class="meter__label">置信区间</span>
      <div class="scale" aria-hidden="true">
        <div class="scale__track">
          <span v-if="ciLow != null && ciHigh != null" class="scale__band" :style="{ left: pos(ciLow), width: `calc(${pos(ciHigh)} - ${pos(ciLow)})` }" />
          <span class="scale__target" :style="{ left: pos(target) }"><em>验收 0.90</em></span>
          <span v-if="precision != null" class="scale__dot" :class="{ 'is-pass': passed }" :style="{ left: pos(precision) }" />
        </div>
        <div class="scale__ticks num">
          <span v-for="t in ticks" :key="t" :style="{ left: pos(t) }">{{ Math.round(t * 100) }}</span>
        </div>
      </div>
    </div>

    <div class="meter__block">
      <span class="meter__label">召回估计</span>
      <div class="meter__big num-cond is-recall">
        <CountUpNumber :value="recall == null ? null : recall * 100" :decimals="1" :duration="900" />
        <small v-if="recall != null">%</small>
      </div>
      <span class="meter__ci">≈ 正确 ÷（正确 + 补漏）</span>
    </div>
  </div>
</template>

<style scoped>
.meter {
  display: grid;
  grid-template-columns: minmax(150px, 0.9fr) minmax(170px, 1fr) minmax(240px, 1.6fr) minmax(130px, 0.8fr);
  gap: 28px;
  align-items: center;
}
@media (max-width: 1100px) {
  .meter { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
.meter__block {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.meter__label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  letter-spacing: 0.06em;
  color: var(--text-3);
}
.meter__hint {
  padding: 0 6px;
  border: 1px solid var(--line);
  border-radius: 999px;
  font-weight: 400;
  cursor: help;
}
.meter__big {
  display: flex;
  align-items: baseline;
  gap: 4px;
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 1.05;
  color: var(--text-1);
}
.meter__big small {
  font-family: var(--font-sans);
  font-size: var(--fs-12);
  font-weight: 400;
  color: var(--text-3);
}
.meter__big.is-precision { color: var(--gap); text-shadow: var(--glow-gap); }
.meter__big.is-precision.is-pass { color: var(--ok); text-shadow: 0 0 18px color-mix(in srgb, var(--ok) 50%, transparent); }
.meter__big.is-recall { color: var(--brand-2); }
.meter__big.is-precision { position: relative; }
/* 每次提交后在数字背后闪一下 */
.meter__flash {
  position: absolute;
  inset: -6px -12px;
  border-radius: var(--radius-ctl);
  background: radial-gradient(closest-side, color-mix(in srgb, currentColor 30%, transparent), transparent);
  opacity: 0;
  animation: flash 900ms var(--ease);
  pointer-events: none;
}
@keyframes flash {
  25% { opacity: 1; }
}
.meter__ci {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.meter__bar {
  height: 6px;
  margin-top: 6px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.1);
  overflow: hidden;
}
.meter__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--grad-brand);
  box-shadow: 0 0 10px var(--brand);
  transform-origin: left;
  transition: transform var(--dur-3) var(--ease-out-expo);
}
/* 区间标尺 */
.scale {
  position: relative;
  padding-top: 22px;
}
.scale__track {
  position: relative;
  height: 10px;
  border-radius: 999px;
  background: linear-gradient(90deg, color-mix(in srgb, var(--risk) 22%, transparent), color-mix(in srgb, var(--gap) 22%, transparent) 60%, color-mix(in srgb, var(--ok) 26%, transparent));
}
.scale__band {
  position: absolute;
  top: -3px;
  bottom: -3px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 70%, transparent);
  background: color-mix(in srgb, var(--brand) 22%, transparent);
  box-shadow: 0 0 14px color-mix(in srgb, var(--brand) 40%, transparent);
  transition: left var(--dur-3) var(--ease-out-expo), width var(--dur-3) var(--ease-out-expo);
}
.scale__target {
  position: absolute;
  top: -8px;
  bottom: -8px;
  width: 0;
  border-left: 2px dashed var(--ok);
}
.scale__target em {
  position: absolute;
  top: -20px;
  left: 0;
  transform: translateX(-50%);
  font-size: 11px;
  font-style: normal;
  white-space: nowrap;
  color: var(--ok);
}
.scale__dot {
  position: absolute;
  top: 50%;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  border: 3px solid var(--bg-0);
  background: var(--gap);
  box-shadow: 0 0 0 1px var(--gap), 0 0 14px var(--gap);
  transform: translate(-50%, -50%);
  transition: left var(--dur-3) var(--ease-out-expo);
}
.scale__dot.is-pass { background: var(--ok); box-shadow: 0 0 0 1px var(--ok), 0 0 14px var(--ok); }
.scale__ticks {
  position: relative;
  height: 16px;
  margin-top: 6px;
  font-size: 11px;
  color: var(--text-3);
}
.scale__ticks span {
  position: absolute;
  transform: translateX(-50%);
}
</style>
