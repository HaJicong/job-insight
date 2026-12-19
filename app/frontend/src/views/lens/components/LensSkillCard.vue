<script setup lang="ts">
/**
 * JD 透镜技能卡：技能名（大类色）、类型、必备/加分、全市场渗透率、薪资溢价（附样本量）、常一起出现的 3 个技能、原文证据。
 * 字典外技能（known=false）显示为灰色「新技能 · 已进入治理候选队列」。
 * Props：skill；active 与原文联动高亮；penMax 本次结果中最大渗透率（渗透率条按它归一，数字仍是真实值）
 * 事件：hover(true/false)
 */
import { computed } from 'vue';
import { NTooltip } from 'naive-ui';
import { Check, Info, Plus, Sparkles } from 'lucide-vue-next';
import type { LensSkill } from '@/api/types';
import SkillChip from '@/components/common/SkillChip.vue';
import { colorOfL1 } from '@/theme/skillColors';
import { useDimsStore } from '@/stores/dims';
import { formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';
import { skillTypeLabel } from '@/components/job/labels';

const props = withDefaults(
  defineProps<{
    skill: LensSkill;
    active?: boolean;
    penMax?: number;
    hasProfile?: boolean;
    addingId?: string | null;
  }>(),
  { active: false, penMax: 0, hasProfile: false, addingId: null },
);
defineEmits<{
  hover: [on: boolean];
  addSkill: [skill: LensSkill];
}>();

const dims = useDimsStore();
const color = computed(() => (props.skill.known ? colorOfL1(props.skill.categoryL1) : colorOfL1(null)));
const m = computed(() => props.skill.market ?? null);
const penWidth = computed(() => (m.value && props.penMax > 0 ? Math.max(4, (m.value.pen / props.penMax) * 100) : 0));
const premTone = computed(() => {
  const p = m.value?.prem;
  if (p == null) return 'muted';
  return p > 0.005 ? 'ok' : p < -0.005 ? 'risk' : 'flat';
});
const cooccur = computed(() =>
  (m.value?.topCooccur ?? []).slice(0, 3).map((c) => ({ ...c, l1: dims.skillById.get(c.skillId)?.categoryL1 ?? null })),
);
const fitState = computed<'proficient' | 'familiar' | 'missing' | null>(() => {
  if (props.skill.userLevel === 'proficient') return 'proficient';
  if (props.skill.userLevel === 'familiar') return 'familiar';
  if (props.hasProfile && !props.skill.userLevel && props.skill.skillId) return 'missing';
  return null;
});
const isAdding = computed(() => Boolean(props.skill.skillId && props.addingId === props.skill.skillId));
</script>

<template>
  <article
    class="lsc"
    :class="{ 'is-active': active, 'is-new': !skill.known }"
    :style="{ '--c': color }"
    tabindex="0"
    @mouseenter="$emit('hover', true)"
    @mouseleave="$emit('hover', false)"
    @focus="$emit('hover', true)"
    @blur="$emit('hover', false)"
  >
    <header class="lsc__head">
      <i class="lsc__dot" />
      <h4 class="lsc__name" :title="skill.raw && skill.raw !== skill.name ? `原文写作「${skill.raw}」` : skill.name">{{ skill.name }}</h4>
      <span v-if="skill.type" class="lsc__type">{{ skillTypeLabel(skill.type) }}</span>
      <span class="lsc__l1">{{ skill.known ? skill.categoryL1Cn || '未分类' : '字典未收录' }}</span>
    </header>

    <div v-if="fitState" class="lsc__fit">
      <span v-if="fitState === 'proficient'" class="lsc__status" data-tone="ok">
        <Check :size="11" :stroke-width="2.6" />已熟练
      </span>
      <span v-else-if="fitState === 'familiar'" class="lsc__status" data-tone="brand">
        <Check :size="11" :stroke-width="2.6" />了解
      </span>
      <template v-else>
        <span class="lsc__status" data-tone="gap">缺口</span>
        <button
          type="button"
          class="lsc__add"
          :disabled="isAdding"
          @click.stop="$emit('addSkill', skill)"
        >
          <Plus :size="11" :stroke-width="2.5" />{{ isAdding ? '并入中…' : '并入档案' }}
        </button>
      </template>
    </div>

    <!-- 新技能 -->
    <div v-if="!skill.known" class="lsc__new">
      <Sparkles :size="14" />
      <span>新技能 · 已进入治理候选队列</span>
    </div>

    <!-- 市场画像 -->
    <div v-else-if="m" class="lsc__market">
      <div class="lsc__metric">
        <span class="lsc__k">全市场渗透率</span>
        <b class="lsc__v num">{{ formatPercent(m.pen, 1) }}</b>
        <span class="lsc__bar"><i :style="{ width: `${penWidth}%` }" /></span>
      </div>
      <div class="lsc__metric">
        <span class="lsc__k">
          薪资溢价
          <n-tooltip placement="top" :style="{ maxWidth: '280px' }">
            <template #trigger><Info :size="12" class="lsc__info" /></template>
            要求该技能的岗位月薪中位数 ÷ 不要求该技能的岗位月薪中位数 − 1；两侧有效薪资样本都 ≥ 30 才计算，否则记为样本不足。
          </n-tooltip>
        </span>
        <b class="lsc__v num" :data-tone="premTone">{{ m.prem == null ? '样本不足' : formatSignedPercent(m.prem, 0) }}</b>
        <span class="lsc__sub num">
          样本 {{ formatNumber(m.jobCnt) }} 岗<template v-if="m.salaryMedianWith"> · 中位 {{ formatSalary(m.salaryMedianWith) }}</template>
        </span>
      </div>
      <div class="lsc__metric is-wide">
        <span class="lsc__k">常一起出现</span>
        <div class="lsc__co">
          <SkillChip v-for="c in cooccur" :key="c.skillId" :name="c.skillName" :l1="c.l1" size="sm" />
          <span v-if="!cooccur.length" class="lsc__sub">暂无共现数据</span>
        </div>
      </div>
    </div>
    <p v-else class="lsc__sub">该技能暂无市场画像（全市场样本过少）。</p>

    <p v-if="skill.evidence" class="lsc__evidence" :title="skill.evidence">「{{ skill.evidence }}」</p>
  </article>
</template>

<style scoped>
.lsc {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 14px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--c) 24%, var(--line));
  background:
    radial-gradient(110% 70% at 0% 0%, color-mix(in srgb, var(--c) 6%, transparent), transparent 55%),
    var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  outline: none;
  transition:
    border-color var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
}
/* 左侧色条 */
.lsc::before {
  content: '';
  position: absolute;
  left: 0;
  top: 14px;
  bottom: 14px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--c);
}
.lsc:hover,
.lsc:focus-visible,
.lsc.is-active {
  border-color: color-mix(in srgb, var(--c) 68%, var(--line-strong));
  background:
    radial-gradient(110% 70% at 0% 0%, color-mix(in srgb, var(--c) 9%, transparent), transparent 55%),
    var(--surface-2, var(--bg-2));
  box-shadow:
    var(--shadow-pop),
    0 0 0 1px color-mix(in srgb, var(--c) 40%, transparent);
  transform: translateY(-2px);
}
.lsc.is-new {
  border-style: dashed;
  background: var(--surface-sunken);
}
.lsc__head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.lsc__dot {
  width: 8px;
  height: 8px;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--c);
}
.lsc__name {
  margin: 0;
  overflow: hidden;
  font-size: var(--fs-16);
  font-weight: 700;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.is-new .lsc__name { color: var(--text-2); }
.lsc__type {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 4px;
  border: 1px solid var(--line);
  font-size: 11px;
  color: var(--text-2);
  background: var(--surface-sunken);
}
.lsc__l1 {
  margin-left: auto;
  flex-shrink: 0;
  font-size: 11px;
  color: color-mix(in srgb, var(--c) 80%, var(--text-1));
}
.is-new .lsc__l1 { color: var(--text-3); }
.lsc__fit {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: -4px;
}
.lsc__status {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  padding: 0 6px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
}
.lsc__status[data-tone='ok'] {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 36%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, transparent);
}
.lsc__status[data-tone='brand'] {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
.lsc__status[data-tone='gap'] {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 38%, var(--line));
  background: color-mix(in srgb, var(--gap) 10%, transparent);
}
.lsc__add {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  margin-left: auto;
  padding: 0 8px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line-strong);
  background: var(--surface-sunken);
  font-size: 11px;
  font-weight: 500;
  color: var(--text-2);
  cursor: pointer;
  white-space: nowrap;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.lsc__add:hover:not(:disabled) {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 55%, var(--line-strong));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-sunken));
}
.lsc__add:disabled {
  opacity: 0.55;
  cursor: wait;
}
.lsc__new {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px dashed var(--line-strong);
  font-size: var(--fs-12);
  color: var(--text-2);
}
.lsc__market {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 10px 16px;
}
.lsc__metric {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.lsc__metric.is-wide { grid-column: 1 / -1; }
.lsc__k {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: var(--text-3);
}
.lsc__info { cursor: help; }
.lsc__v {
  font-size: var(--fs-20);
  font-weight: 600;
  line-height: 26px;
  color: var(--text-1);
}
.lsc__v[data-tone='ok'] { color: var(--ok); }
.lsc__v[data-tone='risk'] { color: var(--risk); }
.lsc__v[data-tone='muted'] { font-size: var(--fs-14); color: var(--text-3); }
.lsc__bar {
  height: 4px;
  margin-top: 4px;
  border-radius: 999px;
  background: var(--line);
  overflow: hidden;
}
.lsc__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, color-mix(in srgb, var(--c) 40%, transparent), var(--c));
  transition: width var(--dur-3) var(--ease);
}
.lsc__sub {
  margin: 0;
  font-size: 11px;
  color: var(--text-3);
}
.lsc__co {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 2px;
}
.lsc__evidence {
  margin: 0;
  overflow: hidden;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
  font-size: var(--fs-12);
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ========== Obsidian Lens Skill Card Overrides ========== */
html[data-theme='obsidian'] .lsc {
  background: var(--surface-1);
}
html[data-theme='obsidian'] .lsc.is-new {
  background: var(--surface-sunken);
}
html[data-theme='obsidian'] .lsc:hover,
html[data-theme='obsidian'] .lsc:focus-visible,
html[data-theme='obsidian'] .lsc.is-active {
  background: var(--surface-hover);
}
html[data-theme='obsidian'] .lsc__bar i {
  background: var(--c);
}
</style>
