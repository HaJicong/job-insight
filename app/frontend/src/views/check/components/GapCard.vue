<script setup lang="ts">
/**
 * 缺口卡片（琥珀）：「X% 的目标岗位要求 · 薪资 +Y% · 可解锁 Z 个岗位」+ 可投岗位对比条（当前 → 学完后）。
 * Props：gap、rank 名次、eligible 当前可投、scaleMax 对比条满格对应的岗位数（同一组卡片共用，便于横向比较）、total 目标群岗位数
 */
import { computed } from 'vue';
import type { Gap } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSignedPercent } from '@/utils/format';

const props = defineProps<{ gap: Gap; rank: number; eligible: number; scaleMax: number; total: number }>();

const color = computed(() => colorOfL1(props.gap.categoryL1));
const base = computed(() => (props.scaleMax > 0 ? (props.eligible / props.scaleMax) * 100 : 0));
const plus = computed(() => (props.scaleMax > 0 ? (props.gap.unlock / props.scaleMax) * 100 : 0));
const premText = computed(() => (props.gap.prem == null ? '薪资溢价样本不足' : `薪资 ${formatSignedPercent(props.gap.prem, 0)}`));
const cost = computed(() => Math.max(0, Math.min(5, Math.round(props.gap.learnCost))));
</script>

<template>
  <article class="gap" :style="{ '--c': color, '--i': rank - 1 }">
    <header class="gap__head">
      <span class="gap__rank num">#{{ rank }}</span>
      <h4 class="gap__name">{{ gap.skillName }}</h4>
      <span class="gap__l1"><i />{{ gap.categoryL1Cn }}</span>
      <span class="gap__cost" :title="`学习成本 ${gap.learnCost} / 5（约 ${gap.learnCost * 15} 学时）`">
        <i v-for="n in 5" :key="n" :class="{ on: n <= cost }" />
      </span>
    </header>
    <p class="gap__facts">
      <b class="num">{{ formatPercent(gap.pen, 1) }}</b> 的目标岗位要求
      <span class="sep">·</span>
      <span :class="{ 'is-up': (gap.prem ?? 0) > 0.005, 'is-down': (gap.prem ?? 0) < -0.005 }">{{ premText }}</span>
      <span class="sep">·</span>
      可解锁 <b class="gap__unlock num">{{ formatNumber(gap.unlock) }}</b> 个岗位
    </p>
    <div class="gap__bar" :aria-label="`可投岗位 ${eligible} → ${eligible + gap.unlock}`">
      <i class="gap__bar-base" :style="{ width: `${base}%` }" />
      <i class="gap__bar-plus" :style="{ width: `${plus}%` }" />
    </div>
    <div class="gap__foot num">
      <span>可投 {{ formatNumber(eligible) }} → <b>{{ formatNumber(eligible + gap.unlock) }}</b></span>
      <span>占目标群 +{{ formatPercent(gap.unlockPct, 1) }}</span>
    </div>
  </article>
</template>

<style scoped>
.gap {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 14px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background:
    linear-gradient(135deg, color-mix(in srgb, var(--gap) 10%, transparent), transparent 55%),
    rgba(17, 26, 46, 0.6);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.04);
  animation: gap-in 520ms var(--ease) both;
  animation-delay: calc(var(--i) * 60ms);
  transition:
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.gap:hover {
  border-color: var(--gap);
  box-shadow: var(--glow-gap);
}
.gap__head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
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
.gap__cost i.on { background: var(--gap); }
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
.gap__bar {
  display: flex;
  height: 8px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.08);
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
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  color: var(--text-3);
}
.gap__foot b { color: var(--gap); }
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
