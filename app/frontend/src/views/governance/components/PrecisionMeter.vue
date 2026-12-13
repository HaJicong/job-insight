<script setup lang="ts">
/**
 * 校验进度与实时精度：进度条、精度（数字滚动）、Wilson 95% 置信区间荧光激光标尺（含 0.90 验收线）、召回估计。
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
const gapPt = computed(() => (props.precision != null && !passed.value ? ((target - props.precision) * 100).toFixed(1) : '0.0'));
</script>

<template>
  <div class="meter">
    <div class="meter__block">
      <span class="meter__label">
        <span>校验进度</span>
        <span class="meter__sub-tag num">{{ Math.round(ratio * 100) }}%</span>
      </span>
      <div class="meter__big num-cond">
        <CountUpNumber :value="done" :duration="600" />
        <small>/ {{ total }} 岗位</small>
      </div>
      <div class="meter__bar" role="progressbar" :aria-valuenow="done" :aria-valuemin="0" :aria-valuemax="total">
        <i :style="{ transform: `scaleX(${ratio})` }" />
      </div>
    </div>

    <div class="meter__block" :class="{ 'is-pass-card': passed, 'is-gap-card': precision != null && !passed }">
      <span class="meter__label">
        <span>实时精度</span>
        <n-tooltip placement="top" :style="{ maxWidth: '280px' }">
          <template #trigger><b class="meter__hint" tabindex="0">口径</b></template>
          精度 = 正确 ÷（正确 + 错误 + 改名），95% 置信区间用 Wilson 法；验收线 0.90（plan §5.4）。
        </n-tooltip>
        <span v-if="passed" class="meter__pill is-pass">✓ ≥90% 验收达标</span>
        <span v-else-if="precision != null" class="meter__pill is-gap num">距验收线 {{ gapPt }}pt</span>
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
      <span class="meter__label">
        <span>置信区间</span>
        <span class="meter__sub-tag num">WILSON 95% · {{ Math.round(lo * 100) }}–100%</span>
      </span>
      <div class="scale" aria-hidden="true">
        <div class="scale__track">
          <i v-for="t in ticks" :key="`g-${t}`" class="scale__gridline" :style="{ left: pos(t) }" />
          <span
            v-if="ciLow != null && ciHigh != null"
            class="scale__band"
            :class="{ 'is-pass': passed }"
            :style="{ left: pos(ciLow), width: `calc(${pos(ciHigh)} - ${pos(ciLow)})` }"
          />
          <span class="scale__target" :class="{ 'is-edge': lo === 0 }" :style="{ left: pos(target) }"><em>验收 0.90</em></span>
          <span v-if="precision != null" class="scale__dot" :class="{ 'is-pass': passed }" :style="{ left: pos(precision) }" />
        </div>
        <div class="scale__ticks num">
          <span v-for="t in ticks" :key="t" :class="{ 'is-target': t === target }" :style="{ left: pos(t) }">{{ Math.round(t * 100) }}</span>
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
  grid-template-columns: minmax(150px, 0.88fr) minmax(205px, 1.12fr) minmax(250px, 1.6fr) minmax(136px, 0.8fr);
  gap: 14px;
  align-items: stretch;
}
@media (max-width: 1150px) {
  .meter {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 640px) {
  .meter {
    grid-template-columns: 1fr;
  }
}
.meter__block {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
  padding: 12px 15px;
  border: 1px solid color-mix(in srgb, var(--line-strong) 72%, transparent);
  border-radius: var(--radius-ctl);
  background:
    radial-gradient(120% 100% at 0% 0%, rgba(45, 212, 230, 0.05), transparent 60%),
    linear-gradient(180deg, rgba(16, 28, 54, 0.62), rgba(5, 10, 22, 0.68));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  transition: border-color var(--dur-2) var(--ease), box-shadow var(--dur-2) var(--ease);
}
.meter__block.is-pass-card {
  border-color: color-mix(in srgb, var(--ok) 48%, transparent);
  background:
    radial-gradient(120% 100% at 100% 0%, color-mix(in srgb, var(--ok) 11%, transparent), transparent 65%),
    linear-gradient(180deg, rgba(16, 28, 54, 0.62), rgba(5, 10, 22, 0.68));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1), 0 0 24px -10px color-mix(in srgb, var(--ok) 45%, transparent);
}
.meter__block.is-gap-card {
  border-color: color-mix(in srgb, var(--gap) 42%, transparent);
  background:
    radial-gradient(120% 100% at 100% 0%, color-mix(in srgb, var(--gap) 9%, transparent), transparent 65%),
    linear-gradient(180deg, rgba(16, 28, 54, 0.62), rgba(5, 10, 22, 0.68));
}
.meter__label {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  letter-spacing: 0.05em;
  color: var(--text-3);
}
.meter__sub-tag {
  margin-left: auto;
  font-family: var(--font-mono);
  font-size: 10.5px;
  letter-spacing: 0.04em;
  color: var(--text-3);
}
.meter__hint {
  padding: 0 6px;
  border: 1px solid var(--line);
  border-radius: 999px;
  font-weight: 400;
  cursor: help;
}
.meter__pill {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.02em;
  white-space: nowrap;
}
.meter__pill.is-pass {
  border: 1px solid color-mix(in srgb, var(--ok) 60%, transparent);
  background: color-mix(in srgb, var(--ok) 15%, transparent);
  color: var(--ok);
  box-shadow: 0 0 14px -2px color-mix(in srgb, var(--ok) 55%, transparent);
}
.meter__pill.is-gap {
  border: 1px solid color-mix(in srgb, var(--gap) 55%, transparent);
  background: color-mix(in srgb, var(--gap) 14%, transparent);
  color: var(--gap);
  box-shadow: 0 0 12px -3px color-mix(in srgb, var(--gap) 45%, transparent);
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
.meter__big.is-precision {
  position: relative;
  color: var(--gap);
  text-shadow: var(--glow-gap);
}
.meter__big.is-precision.is-pass {
  color: var(--ok);
  text-shadow: 0 0 20px color-mix(in srgb, var(--ok) 55%, transparent);
}
.meter__big.is-recall {
  color: var(--brand-2);
  text-shadow: 0 0 18px color-mix(in srgb, var(--brand-2) 38%, transparent);
}
/* 每次提交后在数字背后闪一下 */
.meter__flash {
  position: absolute;
  inset: -6px -12px;
  border-radius: var(--radius-ctl);
  background: radial-gradient(closest-side, color-mix(in srgb, currentColor 32%, transparent), transparent);
  opacity: 0;
  animation: flash 900ms var(--ease);
  pointer-events: none;
}
@keyframes flash {
  25% {
    opacity: 1;
  }
}
.meter__ci {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.meter__bar {
  height: 7px;
  margin-top: 4px;
  border-radius: 999px;
  border: 1px solid rgba(130, 175, 255, 0.14);
  background: rgba(8, 15, 32, 0.72);
  overflow: hidden;
}
.meter__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--grad-brand);
  box-shadow: 0 0 12px var(--brand);
  transform-origin: left;
  transition: transform var(--dur-3) var(--ease-out-expo);
}

/* 荧光激光置信区间标尺 */
.scale {
  position: relative;
  margin: 0 6px;
  padding-top: 24px;
}
.scale__track {
  position: relative;
  height: 10px;
  border-radius: 999px;
  border: 1px solid rgba(130, 175, 255, 0.24);
  background:
    repeating-linear-gradient(90deg, rgba(255, 255, 255, 0.07) 0 1px, transparent 1px 10%),
    linear-gradient(
      90deg,
      color-mix(in srgb, var(--risk) 26%, rgba(6, 11, 24, 0.85)),
      color-mix(in srgb, var(--gap) 28%, rgba(6, 11, 24, 0.85)) 62%,
      color-mix(in srgb, var(--ok) 34%, rgba(6, 11, 24, 0.85))
    );
  box-shadow: inset 0 1px 3px rgba(0, 0, 0, 0.65);
}
.scale__gridline {
  position: absolute;
  top: 1px;
  bottom: 1px;
  width: 1px;
  background: rgba(190, 215, 255, 0.22);
  transform: translateX(-50%);
  pointer-events: none;
}
.scale__band {
  position: absolute;
  top: -3px;
  bottom: -3px;
  min-width: 6px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 85%, #ffffff);
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 42%, transparent), color-mix(in srgb, var(--ok) 46%, transparent));
  box-shadow:
    0 0 16px color-mix(in srgb, var(--brand) 55%, transparent),
    inset 0 0 8px color-mix(in srgb, var(--ok) 32%, transparent);
  transition:
    left var(--dur-3) var(--ease-out-expo),
    width var(--dur-3) var(--ease-out-expo);
}
.scale__band.is-pass {
  border-color: color-mix(in srgb, var(--ok) 85%, #ffffff);
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 40%, transparent), color-mix(in srgb, var(--ok) 58%, transparent));
  box-shadow:
    0 0 18px color-mix(in srgb, var(--ok) 55%, transparent),
    inset 0 0 8px color-mix(in srgb, var(--ok) 40%, transparent);
}
.scale__target {
  position: absolute;
  top: -8px;
  bottom: -8px;
  width: 2px;
  border-radius: 2px;
  background: var(--ok);
  box-shadow:
    0 0 8px var(--ok),
    0 0 18px color-mix(in srgb, var(--ok) 80%, transparent);
  transform: translateX(-50%);
  z-index: 2;
}
.scale__target em {
  position: absolute;
  top: -22px;
  left: 50%;
  transform: translateX(-50%);
  padding: 1px 6px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 62%, transparent);
  background: color-mix(in srgb, var(--ok) 18%, var(--bg-1));
  box-shadow: 0 0 12px -2px color-mix(in srgb, var(--ok) 50%, transparent);
  font-size: 10px;
  font-weight: 600;
  font-style: normal;
  white-space: nowrap;
  color: var(--ok);
}
.scale__target.is-edge em {
  transform: translateX(-78%);
}
.scale__dot {
  --dot-c: var(--gap);
  position: absolute;
  top: 50%;
  z-index: 3;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  border: 2.5px solid var(--bg-0);
  background: var(--dot-c);
  box-shadow:
    0 0 0 1.5px var(--dot-c),
    0 0 16px var(--dot-c);
  transform: translate(-50%, -50%);
  transition: left var(--dur-3) var(--ease-out-expo);
}
.scale__dot::after {
  content: '';
  position: absolute;
  inset: -6px;
  border-radius: 50%;
  border: 1.5px solid color-mix(in srgb, var(--dot-c) 70%, transparent);
  box-shadow: 0 0 10px color-mix(in srgb, var(--dot-c) 45%, transparent);
}
.scale__dot.is-pass {
  --dot-c: var(--ok);
}
.scale__ticks {
  position: relative;
  height: 16px;
  margin-top: 7px;
  font-size: 11px;
  color: var(--text-3);
}
.scale__ticks span {
  position: absolute;
  transform: translateX(-50%);
}
.scale__ticks span:first-child {
  transform: translateX(0);
}
.scale__ticks span:last-child {
  transform: translateX(-100%);
}
.scale__ticks span.is-target {
  color: var(--ok);
  font-weight: 600;
}
</style>
