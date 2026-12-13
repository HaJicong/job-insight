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
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  overflow: hidden;
  animation: gap-in 420ms var(--ease) both;
  animation-delay: calc(var(--i) * 50ms);
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.gap:hover {
  transform: translateY(-1px);
  border-color: color-mix(in srgb, var(--podium) 72%, var(--line-strong));
  background: var(--surface-2, var(--bg-2));
}
/* Top 1 / 2 / 3 领奖台层次（无静息霓虹光晕） */
.gap.is-top-1 {
  --podium: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 50%, var(--line));
}
.gap.is-top-2 {
  --podium: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 46%, var(--line));
}
.gap.is-top-3 {
  --podium: var(--l1-embedded);
  border-color: color-mix(in srgb, var(--l1-embedded) 46%, var(--line));
}
.gap__specular {
  position: absolute;
  top: 0;
  left: 10%;
  right: 10%;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, var(--podium), transparent);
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
  border: 1px solid color-mix(in srgb, var(--podium) 54%, transparent);
  background: color-mix(in srgb, var(--podium) 14%, var(--surface-sunken));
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
  background: var(--line-strong);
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
}
.gap__roi {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 21px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-sunken));
  font-size: 11px;
  color: var(--brand);
  white-space: nowrap;
}
.gap__bar {
  display: flex;
  height: 8px;
  border-radius: 999px;
  background: var(--surface-sunken);
  box-shadow: inset 0 0 0 1px var(--line);
  overflow: hidden;
}
.gap__bar i {
  display: block;
  height: 100%;
  transform-origin: left;
  animation: bar-grow 820ms var(--ease-out-expo) both;
  animation-delay: calc(var(--i) * 50ms + 160ms);
}
.gap__bar-base {
  background: var(--brand);
}
.gap__bar-plus {
  background: repeating-linear-gradient(135deg, var(--gap) 0 6px, color-mix(in srgb, var(--gap) 68%, transparent) 6px 10px);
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
  border: 1px solid color-mix(in srgb, var(--brand) 52%, var(--line));
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-2, var(--bg-2)));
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
    color var(--dur-1) var(--ease);
}
.gap__try:hover:not(:disabled) {
  transform: translateY(-1px);
  border-color: var(--brand);
  background: var(--brand);
  color: var(--text-on-brand);
}
.gap__try.is-added {
  border-color: color-mix(in srgb, var(--ok) 48%, var(--line));
  background: color-mix(in srgb, var(--ok) 12%, var(--surface-sunken));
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
