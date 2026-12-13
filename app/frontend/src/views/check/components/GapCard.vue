<script setup lang="ts">
/**
 * 缺口卡片（全息领奖台 + 琥珀对比条）：
 * 「X% 的目标岗位要求 · 薪资 +Y% · 可解锁 Z 个岗位」+ ROI 学时效率胶囊 + 一键「+ 并入档案试算」+ 可投岗位对比条。
 * Props：gap、rank 名次、eligible 当前可投、scaleMax 对比条满格对应的岗位数、total 目标群岗位数、added/busy 试算态
 */
import { computed } from 'vue';
import { Check, Crown, Plus, Zap } from 'lucide-vue-next';
import type { Gap } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSignedPercent } from '@/utils/format';

const props = withDefaults(
  defineProps<{
    gap: Gap;
    rank: number;
    eligible: number;
    scaleMax: number;
    total: number;
    added?: boolean;
    busy?: boolean;
  }>(),
  { added: false, busy: false },
);

const emit = defineEmits<{ tryAdd: [gap: Gap] }>();

const color = computed(() => colorOfL1(props.gap.categoryL1));
const base = computed(() => (props.scaleMax > 0 ? (props.eligible / props.scaleMax) * 100 : 0));
const plus = computed(() => (props.scaleMax > 0 ? (props.gap.unlock / props.scaleMax) * 100 : 0));
const premText = computed(() => (props.gap.prem == null ? '薪资溢价样本不足' : `薪资 ${formatSignedPercent(props.gap.prem, 0)}`));
const cost = computed(() => Math.max(0, Math.min(5, Math.round(props.gap.learnCost))));

const podiumLabel = computed(() => {
  if (props.rank === 1) return 'TOP 1 首要突破';
  if (props.rank === 2) return 'TOP 2 核心增益';
  if (props.rank === 3) return 'TOP 3 高效补齐';
  return '';
});

const hours = computed(() => Math.max(10, Math.round(props.gap.learnCost * 15)));
const roiText = computed(() => {
  if (props.gap.unlock <= 0) return `约 ${hours.value}h · 巩固权重`;
  const per10h = Math.max(1, Math.round((props.gap.unlock / hours.value) * 10));
  return `约 ${hours.value}h · 每10h解锁 +${per10h} 岗`;
});
</script>

<template>
  <article
    class="gap"
    :class="{
      'is-top-1': rank === 1,
      'is-top-2': rank === 2,
      'is-top-3': rank === 3,
      'is-added': added,
    }"
    :style="{ '--c': color, '--i': rank - 1 }"
  >
    <span v-if="rank <= 3" class="gap__specular" aria-hidden="true" />

    <header class="gap__head">
      <span v-if="podiumLabel" class="gap__podium num">
        <Crown v-if="rank === 1" :size="12" />
        {{ podiumLabel }}
      </span>
      <span v-else class="gap__rank num">#{{ rank }}</span>

      <h4 class="gap__name" :title="gap.skillName">{{ gap.skillName }}</h4>
      <span class="gap__l1"><i />{{ gap.categoryL1Cn }}</span>
      <span class="gap__cost" :title="`学习成本 ${gap.learnCost} / 5（约 ${hours} 学时）`">
        <i v-for="n in 5" :key="n" :class="{ on: n <= cost }" />
      </span>
    </header>

    <div class="gap__subrow">
      <p class="gap__facts">
        <b class="num">{{ formatPercent(gap.pen, 1) }}</b> 的目标岗位要求
        <span class="sep">·</span>
        <span :class="{ 'is-up': (gap.prem ?? 0) > 0.005, 'is-down': (gap.prem ?? 0) < -0.005 }">{{ premText }}</span>
        <span class="sep">·</span>
        可解锁 <b class="gap__unlock num">{{ formatNumber(gap.unlock) }}</b> 个岗位
      </p>
      <span class="gap__roi num" :title="`预计投入 ${hours} 学时，综合市场权重与可解锁岗位计算的投入产出效率`">
        <Zap :size="11" />{{ roiText }}
      </span>
    </div>

    <div class="gap__bar" :aria-label="`可投岗位 ${eligible} → ${eligible + gap.unlock}`">
      <i class="gap__bar-base" :style="{ width: `${base}%` }" />
      <i class="gap__bar-plus" :style="{ width: `${plus}%` }" />
    </div>

    <div class="gap__foot num">
      <div class="gap__foot-stats">
        <span>可投 {{ formatNumber(eligible) }} → <b>{{ formatNumber(eligible + gap.unlock) }}</b></span>
        <span class="gap__foot-pct">占目标群 +{{ formatPercent(gap.unlockPct, 1) }}</span>
      </div>
      <button
        type="button"
        class="gap__try"
        :class="{ 'is-added': added }"
        :disabled="added || busy"
        :aria-label="added ? `${gap.skillName} 已在档案` : `将 ${gap.skillName} 并入档案试算`"
        @click="emit('tryAdd', gap)"
      >
        <Check v-if="added" :size="12" :stroke-width="2.8" />
        <Plus v-else :size="12" :stroke-width="2.6" />
        {{ added ? '已在档案' : '并入档案试算' }}
      </button>
    </div>
  </article>
</template>

<style scoped>
.gap {
  --podium: var(--gap);
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 14px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 42%, transparent);
  background:
    linear-gradient(135deg, color-mix(in srgb, var(--gap) 9%, transparent), transparent 55%),
    rgba(17, 26, 46, 0.64);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.05);
  overflow: hidden;
  animation: gap-in 520ms var(--ease) both;
  animation-delay: calc(var(--i) * 60ms);
  transition:
    transform var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.gap:hover {
  transform: translateY(-1.5px);
  border-color: var(--podium);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.14),
    0 0 24px -4px color-mix(in srgb, var(--podium) 46%, transparent);
}
/* 领奖台 Top 1 / 2 / 3 全息高光 */
.gap.is-top-1 {
  --podium: #ffd166;
  border-color: rgba(255, 209, 102, 0.62);
  background:
    radial-gradient(95% 90% at 15% 0%, rgba(255, 209, 102, 0.17), transparent 62%),
    linear-gradient(135deg, rgba(255, 181, 71, 0.12), rgba(17, 26, 46, 0.78) 65%);
  box-shadow:
    inset 0 1px 0 rgba(255, 236, 179, 0.24),
    0 0 28px -8px rgba(255, 209, 102, 0.36);
}
.gap.is-top-2 {
  --podium: #38e8f8;
  border-color: rgba(56, 232, 248, 0.54);
  background:
    radial-gradient(95% 90% at 15% 0%, rgba(56, 232, 248, 0.14), transparent 62%),
    linear-gradient(135deg, rgba(45, 212, 230, 0.1), rgba(17, 26, 46, 0.76) 65%);
  box-shadow:
    inset 0 1px 0 rgba(186, 248, 255, 0.2),
    0 0 24px -8px rgba(45, 212, 230, 0.32);
}
.gap.is-top-3 {
  --podium: #fb923c;
  border-color: rgba(251, 146, 60, 0.54);
  background:
    radial-gradient(95% 90% at 15% 0%, rgba(251, 146, 60, 0.15), transparent 62%),
    linear-gradient(135deg, rgba(251, 146, 60, 0.1), rgba(17, 26, 46, 0.76) 65%);
  box-shadow:
    inset 0 1px 0 rgba(254, 215, 170, 0.18),
    0 0 24px -8px rgba(251, 146, 60, 0.3);
}
.gap__specular {
  position: absolute;
  top: 0;
  left: 10%;
  right: 10%;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, var(--podium), transparent);
  box-shadow: 0 0 12px var(--podium);
  pointer-events: none;
}
.gap__head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.gap__podium {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  height: 21px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--podium) 65%, transparent);
  background: color-mix(in srgb, var(--podium) 18%, rgba(8, 14, 28, 0.75));
  box-shadow: 0 0 12px color-mix(in srgb, var(--podium) 28%, transparent);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.03em;
  color: var(--podium);
  white-space: nowrap;
}
.gap__rank {
  font-family: var(--font-num-cond);
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--gap);
}
.gap__name {
  margin: 0;
  overflow: hidden;
  font-size: var(--fs-16);
  font-weight: 700;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.gap__l1 {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
  font-size: 11px;
  color: var(--text-3);
}
.gap__l1 i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 6px var(--c);
}
.gap__cost {
  display: inline-flex;
  gap: 3px;
  margin-left: auto;
  flex-shrink: 0;
  cursor: help;
}
.gap__cost i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: rgba(120, 160, 255, 0.18);
}
.gap__cost i.on { background: var(--podium); }
.gap__subrow {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
}
.gap__facts {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 20px;
  color: var(--text-2);
}
.gap__facts b {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.gap__facts .sep {
  margin: 0 4px;
  color: var(--text-3);
}
.gap__facts .is-up { color: var(--ok); }
.gap__facts .is-down { color: var(--text-3); }
.gap__facts .gap__unlock {
  color: var(--gap);
  text-shadow: 0 0 10px color-mix(in srgb, var(--gap) 50%, transparent);
}
.gap__roi {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 21px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, rgba(10, 18, 34, 0.7));
  font-size: 11px;
  color: var(--brand);
  white-space: nowrap;
}
.gap__bar {
  display: flex;
  height: 8px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.1);
  overflow: hidden;
}
.gap__bar i {
  display: block;
  height: 100%;
  transform-origin: left;
  animation: bar-grow 900ms var(--ease-out-expo) both;
  animation-delay: calc(var(--i) * 60ms + 200ms);
}
.gap__bar-base {
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 45%, transparent), var(--brand));
}
.gap__bar-plus {
  background: repeating-linear-gradient(135deg, var(--gap) 0 6px, color-mix(in srgb, var(--gap) 70%, transparent) 6px 10px);
  box-shadow: 0 0 10px color-mix(in srgb, var(--gap) 60%, transparent);
}
.gap__foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  color: var(--text-3);
}
.gap__foot-stats {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px 12px;
}
.gap__foot b { color: var(--gap); }
.gap__foot-pct { color: var(--text-3); }
.gap__try {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 48%, transparent);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.16), rgba(124, 140, 255, 0.14));
  font-family: var(--font-sans);
  font-size: 11px;
  font-weight: 600;
  color: var(--brand);
  cursor: pointer;
  white-space: nowrap;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.gap__try:hover:not(:disabled) {
  transform: translateY(-1px);
  border-color: var(--brand);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.28), rgba(124, 140, 255, 0.22));
  box-shadow: 0 0 16px rgba(45, 212, 230, 0.35);
  color: var(--text-1);
}
.gap__try.is-added {
  border-color: color-mix(in srgb, var(--ok) 45%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
  color: var(--ok);
  cursor: default;
}
.gap__try:disabled:not(.is-added) {
  opacity: 0.55;
  cursor: wait;
}
@keyframes gap-in {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
}
@keyframes bar-grow {
  from { transform: scaleX(0); }
}
</style>
