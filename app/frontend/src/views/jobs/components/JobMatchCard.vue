<script setup lang="ts">
/**
 * 岗位匹配卡（全息追光 + 三阶能量分环 + 分格能量条）：
 * 匹配分环（<θ 琥珀 / ≥θ 青绿 / ≥80% 且学历达标 双光晕优选）、标题公司城市、薪资与同城同类分位、
 * 标识（高匹配优选 / 可投 / 应届友好 / 经验门槛偏高 / 学历不达标）、分格技能能量条与技能芯片。
 * Props：job（契约 JobMatch）、theta；事件：open
 */
import { computed, ref } from 'vue';
import { AlertTriangle, Award, Check, GraduationCap, Sparkles } from 'lucide-vue-next';
import type { JobMatch } from '@/api/types';
import SkillChip from '@/components/common/SkillChip.vue';
import SalaryPercentileBar from '@/components/job/SalaryPercentileBar.vue';
import { useDimsStore } from '@/stores/dims';
import { prefersReducedMotion } from '@/utils/motion';

const props = defineProps<{ job: JobMatch; theta: number }>();
defineEmits<{ open: [] }>();

const dims = useDimsStore();
const uid = `jmr-${Math.random().toString(36).slice(2, 8)}`;

const score = computed(() => Math.round(props.job.matchScore * 100));
const over = computed(() => props.job.matchScore >= props.theta);
const eligible = computed(() => over.value && props.job.eduOk);
const isHigh = computed(() => score.value >= 80 && props.job.eduOk);
const expLabel = computed(() => dims.dims?.buckets.find((b) => b.type === 'exp' && b.code === props.job.expBucket)?.label ?? '');

const r = 22;
const circ = 2 * Math.PI * r;

/** 指针追光聚光 */
const spotOn = ref(false);
const spot = ref({ x: 50, y: 0 });
function onPointerMove(e: PointerEvent) {
  if (prefersReducedMotion()) return;
  const el = e.currentTarget as HTMLElement | null;
  if (!el) return;
  const rect = el.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  spot.value = {
    x: Math.round(((e.clientX - rect.left) / rect.width) * 1000) / 10,
    y: Math.round(((e.clientY - rect.top) / rect.height) * 1000) / 10,
  };
  spotOn.value = true;
}
function onPointerLeave() {
  spotOn.value = false;
}

/** 技能条：已具备在前、缺失必备、缺失加分；每个技能一格 */
const segments = computed(() => [
  ...props.job.have.map((name) => ({ name, kind: 'have' as const })),
  ...props.job.missing.filter((m) => m.required).map((m) => ({ name: m.skillName, kind: 'miss-req' as const })),
  ...props.job.missing.filter((m) => !m.required).map((m) => ({ name: m.skillName, kind: 'miss-pref' as const })),
]);
const l1ByName = computed(() => new Map(dims.skills.map((s) => [s.skillName, s.categoryL1 ?? null])));
const l1Of = (name: string) => l1ByName.value.get(name) ?? null;
</script>

<template>
  <article
    class="jm-card"
    :class="{ 'is-edu-no': !job.eduOk, 'is-eligible': eligible, 'is-high': isHigh }"
    :data-spot="spotOn"
    :style="{ '--spot-x': `${spot.x}%`, '--spot-y': `${spot.y}%` }"
    tabindex="0"
    role="button"
    @pointermove="onPointerMove"
    @pointerleave="onPointerLeave"
    @click="$emit('open')"
    @keydown.enter="$emit('open')"
  >
    <span class="jm-card__specular" aria-hidden="true" />
    <span class="jm-card__spot" aria-hidden="true" />

    <div class="jm-card__top">
      <!-- 三阶匹配分环 -->
      <div
        class="jm-ring"
        :class="{ 'is-over': over, 'is-high': isHigh }"
        :title="`岗位匹配度 ${score}%（必备 1、加分 0.5 加权），阈值 θ = ${theta}`"
      >
        <svg viewBox="0 0 56 56" width="56" height="56" aria-hidden="true">
          <defs>
            <linearGradient :id="uid" x1="0" y1="1" x2="1" y2="0">
              <stop offset="0%" stop-color="var(--brand)" />
              <stop offset="100%" stop-color="var(--ok)" />
            </linearGradient>
          </defs>
          <circle cx="28" cy="28" :r="r" class="jm-ring__track" />
          <circle
            cx="28"
            cy="28"
            :r="r"
            class="jm-ring__bar"
            :style="isHigh ? { stroke: `url(#${uid})` } : undefined"
            :stroke-dasharray="`${(circ * score) / 100} ${circ}`"
            transform="rotate(-90 28 28)"
          />
        </svg>
        <span class="jm-ring__num num">{{ score }}<small>%</small></span>
      </div>

      <div class="jm-card__main">
        <h4 class="jm-card__title" :title="job.jobTitle">{{ job.jobTitle }}</h4>
        <p class="jm-card__sub">
          {{ job.companyName }} · {{ job.city }}<template v-if="job.educationLevel"> · {{ job.educationLevel }}</template><template v-if="expLabel"> · {{ expLabel }}</template>
        </p>
      </div>

      <div class="jm-card__salary">
        <b class="num">{{ job.salaryText || '面议' }}</b>
        <SalaryPercentileBar :pct="job.salaryPct ?? null" compact />
      </div>
    </div>

    <div class="jm-card__flags">
      <span v-if="isHigh" class="flag is-high"><Award :size="12" />高匹配优选</span>
      <span v-if="eligible" class="flag is-ok"><Check :size="12" :stroke-width="3" />可投</span>
      <span v-if="job.isFreshFriendly" class="flag is-brand"><Sparkles :size="12" />应届友好</span>
      <span v-if="job.expWarn" class="flag is-gap"><AlertTriangle :size="12" />经验门槛偏高</span>
      <span v-if="!job.eduOk" class="flag is-risk"><GraduationCap :size="12" />学历不达标（要求{{ job.educationLevel }}）</span>
      <span class="flag is-muted">{{ job.categoryCn }}</span>
    </div>

    <!-- 分格能量技能条 -->
    <div class="jm-card__skills">
      <div class="jm-bar" :class="{ 'is-empty': !segments.length }" :aria-label="`已具备 ${job.have.length} 项，缺失 ${job.missing.length} 项`">
        <i
          v-for="(s, i) in segments"
          :key="`${s.name}-${i}`"
          :class="`is-${s.kind}`"
          :title="`${s.name} · ${s.kind === 'have' ? '已具备' : s.kind === 'miss-req' ? '缺失（必备）' : '缺失（加分）'}`"
        />
      </div>
      <div class="jm-card__legend num">
        <span class="is-have">已具备 {{ job.have.length }}</span>
        <span class="is-miss">缺失 {{ job.missing.length }}</span>
      </div>
      <div class="jm-card__chips">
        <SkillChip v-for="n in job.have" :key="`h-${n}`" :name="n" :l1="l1Of(n)" status="have" size="sm" />
        <SkillChip v-for="m in job.missing" :key="`m-${m.skillId}`" :name="m.skillName" status="missing" size="sm" :level="m.required ? 'required' : undefined" />
      </div>
    </div>
  </article>
</template>

<style scoped>
.jm-card {
  --spot-c: var(--brand);
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  box-shadow: var(--shadow-card);
  overflow: hidden;
  cursor: pointer;
  outline: none;
  transition:
    transform var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    opacity var(--dur-2) var(--ease);
}
.jm-card__specular {
  position: absolute;
  top: 0;
  left: 12%;
  right: 12%;
  height: 1px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, var(--spot-c) 55%, rgba(255, 255, 255, 0.7)), transparent);
  opacity: 0.7;
  pointer-events: none;
}
.jm-card__spot {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: radial-gradient(320px circle at var(--spot-x, 50%) var(--spot-y, 0%), color-mix(in srgb, var(--spot-c) 14%, transparent), transparent 72%);
  opacity: 0;
  transition: opacity var(--dur-2) var(--ease);
  pointer-events: none;
}
.jm-card[data-spot='true'] .jm-card__spot {
  opacity: 1;
}
.jm-card:hover,
.jm-card:focus-visible {
  transform: translateY(-2px);
  border-color: color-mix(in srgb, var(--spot-c) 52%, transparent);
  box-shadow: var(--shadow-pop);
}
.jm-card.is-eligible {
  --spot-c: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 30%, var(--line));
}
.jm-card.is-high {
  --spot-c: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 44%, color-mix(in srgb, var(--ok) 35%, transparent));
  box-shadow:
    var(--shadow-card),
    0 0 32px -12px rgba(45, 212, 230, 0.34);
}
/* 学历不达标：整卡置灰 */
.jm-card.is-edu-no {
  opacity: 0.55;
  filter: grayscale(0.7);
}
.jm-card.is-edu-no:hover { opacity: 0.85; }
.jm-card__top,
.jm-card__flags,
.jm-card__skills {
  position: relative;
  z-index: 1;
}
.jm-card__top {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
}
/* 三阶匹配分环：<θ 琥珀，≥θ 青绿，isHigh 青翠双光晕 */
.jm-ring {
  position: relative;
  flex-shrink: 0;
  width: 56px;
  height: 56px;
  border-radius: 50%;
  --tone: var(--gap);
}
.jm-ring.is-over {
  --tone: var(--brand);
}
.jm-ring.is-high {
  --tone: var(--ok);
  background: radial-gradient(circle, rgba(45, 212, 230, 0.14) 0%, rgba(61, 220, 151, 0.08) 55%, transparent 74%);
  box-shadow:
    0 0 18px -2px rgba(45, 212, 230, 0.42),
    0 0 26px -4px rgba(61, 220, 151, 0.34);
}
.jm-ring__track {
  fill: none;
  stroke: rgba(120, 160, 255, 0.14);
  stroke-width: 5;
}
.jm-ring__bar {
  fill: none;
  stroke: var(--tone);
  stroke-width: 5;
  stroke-linecap: round;
  filter: drop-shadow(0 0 5px var(--tone));
  transition: stroke-dasharray var(--dur-3) var(--ease);
}
.jm-ring.is-high .jm-ring__bar {
  stroke-width: 5.5;
  filter: drop-shadow(0 0 7px rgba(45, 212, 230, 0.72));
}
.jm-ring__num {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-family: var(--font-num-cond);
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.jm-ring.is-high .jm-ring__num {
  color: #eef4fc;
  text-shadow: 0 0 12px rgba(45, 212, 230, 0.65);
}
.jm-ring__num small {
  font-size: 10px;
  color: var(--text-3);
}
.jm-card__main {
  min-width: 0;
  flex: 1;
}
.jm-card__title {
  margin: 0;
  overflow: hidden;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jm-card__sub {
  margin: 2px 0 0;
  overflow: hidden;
  font-size: var(--fs-12);
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jm-card__salary {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  flex-shrink: 0;
  width: 120px;
}
.jm-card__salary b {
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.jm-card__salary :deep(.spb) {
  width: 100%;
}
.jm-card__flags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.flag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  font-size: 11px;
  color: var(--text-2);
}
.flag.is-high {
  position: relative;
  overflow: hidden;
  font-weight: 600;
  color: #e6fff9;
  border-color: rgba(45, 212, 230, 0.62);
  background: linear-gradient(120deg, rgba(45, 212, 230, 0.24) 0%, rgba(61, 220, 151, 0.28) 50%, rgba(124, 140, 255, 0.22) 100%);
  box-shadow: 0 0 14px -3px rgba(45, 212, 230, 0.5);
}
.flag.is-high::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(110deg, transparent 25%, rgba(255, 255, 255, 0.28) 50%, transparent 75%);
  background-size: 220% 100%;
  animation: flag-sheen 3.6s ease-in-out infinite;
  pointer-events: none;
}
.flag.is-ok { color: var(--ok); border-color: color-mix(in srgb, var(--ok) 45%, transparent); background: color-mix(in srgb, var(--ok) 10%, transparent); }
.flag.is-brand { color: var(--brand); border-color: color-mix(in srgb, var(--brand) 40%, transparent); background: color-mix(in srgb, var(--brand) 8%, transparent); }
.flag.is-gap { color: var(--gap); border-color: color-mix(in srgb, var(--gap) 45%, transparent); background: color-mix(in srgb, var(--gap) 8%, transparent); }
.flag.is-risk { color: var(--risk); border-color: color-mix(in srgb, var(--risk) 45%, transparent); background: color-mix(in srgb, var(--risk) 8%, transparent); }
.flag.is-muted { color: var(--text-3); }
.jm-card__skills {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px 12px;
}
/* 分格能量电池条 */
.jm-bar {
  display: flex;
  gap: 3px;
  height: 9px;
  border-radius: 4px;
}
.jm-bar.is-empty {
  background: rgba(120, 160, 255, 0.08);
}
.jm-bar i {
  flex: 1;
  min-width: 4px;
  border-radius: 3px;
}
.jm-bar i.is-have {
  background: linear-gradient(180deg, color-mix(in srgb, #fff 20%, var(--ok)), var(--ok));
  box-shadow: 0 0 9px color-mix(in srgb, var(--ok) 52%, transparent);
}
.jm-bar i.is-miss-req {
  background: linear-gradient(180deg, color-mix(in srgb, #fff 14%, var(--gap)), var(--gap));
  box-shadow: 0 0 6px color-mix(in srgb, var(--gap) 32%, transparent);
}
.jm-bar i.is-miss-pref {
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: repeating-linear-gradient(
    135deg,
    color-mix(in srgb, var(--gap) 78%, transparent) 0 3px,
    color-mix(in srgb, var(--gap) 16%, transparent) 3px 6px
  );
}
.jm-card__legend {
  display: flex;
  gap: 10px;
  font-size: 11px;
  white-space: nowrap;
}
.jm-card__legend .is-have { color: var(--ok); }
.jm-card__legend .is-miss { color: var(--gap); }
.jm-card__chips {
  grid-column: 1 / -1;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
@media (max-width: 560px) {
  .jm-card__top { flex-wrap: wrap; }
  .jm-card__salary {
    width: 100%;
    flex-direction: row;
    align-items: center;
    justify-content: space-between;
  }
  .jm-card__salary :deep(.spb) { width: 50%; }
}
@media (prefers-reduced-motion: reduce) {
  .flag.is-high::after { display: none; }
}
@keyframes flag-sheen {
  0%, 30% { background-position: 150% 0; }
  100% { background-position: -80% 0; }
}
</style>
