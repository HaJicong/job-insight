<script setup lang="ts">
/**
 * F3B 反事实 What-If 薪资与岗位模拟器（WhatIfSimulator）：
 * 选择 1–5 项待学技能（支持快捷缺口挑选或全字典搜索、切换熟练/了解）与可选地区档/学历假设，
 * 实时对比模拟前后匹配度、可投岗位、中位月薪与 P25–Median–P75 薪资带，并展示新解锁岗位样本。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { NButton, NSelect, NTooltip, useMessage, type SelectOption } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import {
  AlertTriangle,
  ArrowRight,
  Briefcase,
  Check,
  Info,
  MapPin,
  Plus,
  RotateCcw,
  Route,
  SlidersHorizontal,
  X,
  Zap,
} from 'lucide-vue-next';
import { simulateCareer } from '@/api/career';
import { ApiError } from '@/api/http';
import type { Gap, Proficiency, ProfileSkill, RegionScope, SimulateRes, SimState } from '@/api/types';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import { educationOptions, regionLabel, regionOptions } from '@/components/job/labels';
import { useDimsStore } from '@/stores/dims';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';

const MAX_ADD_SKILLS = 5;
const MAX_SKILL_OPTIONS = 60;

const props = defineProps<{
  category: string;
  regionScope: RegionScope;
  educationLevel: string;
  theta: number;
  skills: ProfileSkill[];
  gaps: Gap[];
  ready: boolean;
  presetAddIds?: string[];
}>();

const emit = defineEmits<{
  openJob: [jobId: string];
  goRoadmap: [theta: number, focusSkillIds: string[]];
}>();

const dims = useDimsStore();
const message = useMessage();

const selectedAddIds = ref<string[]>([]);
const addLevels = ref<Record<string, Proficiency>>({});
const defaultLevel = ref<Proficiency>('proficient');
const overrideRegion = ref<RegionScope>(props.regionScope);
const overrideEducation = ref(props.educationLevel);
const skillQuery = ref('');

const loading = ref(false);
const errorMsg = ref('');
const v04Unavailable = ref(false);
const result = ref<SimulateRes | null>(null);

let seq = 0;
let lastSimKey = '';
let inFlightKey = '';

function isV04Unavailable(err: unknown): boolean {
  if (err instanceof ApiError) return err.status === 404 || err.status === 503;
  if (err && typeof err === 'object' && 'status' in err) {
    const st = (err as { status?: unknown }).status;
    return st === 404 || st === 503;
  }
  return false;
}

const ownedSet = computed(() => new Set(props.skills.map((s) => s.skillId)));

const regionSelectOptions = computed<SelectOption[]>(() =>
  regionOptions.map((r) => ({ label: r.label, value: r.value })),
);
const eduSelectOptions = computed<SelectOption[]>(() => educationOptions(dims.dims?.educations));

const quickGaps = computed(() => props.gaps.filter((g) => !ownedSet.value.has(g.skillId)).slice(0, 8));

const skillOptions = computed<SelectOption[]>(() => {
  const owned = ownedSet.value;
  const picked = new Set(selectedAddIds.value);
  const full = selectedAddIds.value.length >= MAX_ADD_SKILLS;
  const q = skillQuery.value.trim().toLowerCase();
  const out: SelectOption[] = [];

  for (const s of dims.skills) {
    if (q && !s.skillName.toLowerCase().includes(q)) continue;
    out.push({
      label: s.skillName,
      value: s.skillId,
      disabled: owned.has(s.skillId) || picked.has(s.skillId) || full,
    });
    if (out.length >= MAX_SKILL_OPTIONS) break;
  }

  return out;
});

const selectedItems = computed(() =>
  selectedAddIds.value.map((id) => {
    const fromDict = dims.skillById.get(id);
    const fromGap = props.gaps.find((g) => g.skillId === id);
    const fromRes = result.value?.delta.addedSkills.find((s) => s.skillId === id);
    return {
      skillId: id,
      skillName: fromDict?.skillName ?? fromGap?.skillName ?? fromRes?.skillName ?? id,
      categoryL1: fromDict?.categoryL1 ?? fromGap?.categoryL1 ?? fromRes?.categoryL1 ?? null,
      level: addLevels.value[id] ?? defaultLevel.value,
      action: fromRes?.action,
    };
  }),
);

const hasRegionOrEduOverride = computed(
  () => overrideRegion.value !== props.regionScope || overrideEducation.value !== props.educationLevel,
);

const hasUpgradeAction = computed(() =>
  Boolean(result.value?.delta.addedSkills.some((s) => s.action === 'upgrade')),
);

const hasOverrides = computed(
  () => selectedAddIds.value.length > 0 || hasRegionOrEduOverride.value,
);

function setSelectedIds(nextIds: string[]) {
  const owned = ownedSet.value;
  const deduped: string[] = [];
  for (const id of nextIds) {
    if (!id || owned.has(id) || deduped.includes(id)) continue;
    deduped.push(id);
    if (deduped.length >= MAX_ADD_SKILLS) break;
  }
  if (nextIds.length > MAX_ADD_SKILLS && deduped.length === MAX_ADD_SKILLS) {
    message.info(`最多同时模拟新增 ${MAX_ADD_SKILLS} 项技能`);
  }
  const nextLevels: Record<string, Proficiency> = {};
  for (const id of deduped) {
    nextLevels[id] = addLevels.value[id] ?? defaultLevel.value;
  }
  addLevels.value = nextLevels;
  selectedAddIds.value = deduped;
}

function onPickSingleSkill(val: string | null) {
  skillQuery.value = '';
  if (!val) return;
  if (ownedSet.value.has(val) || selectedAddIds.value.includes(val)) return;
  if (selectedAddIds.value.length >= MAX_ADD_SKILLS) {
    message.warning(`最多同时模拟新增 ${MAX_ADD_SKILLS} 项技能`);
    return;
  }
  setSelectedIds([...selectedAddIds.value, val]);
}

function toggleQuickGap(skillId: string) {
  if (selectedAddIds.value.includes(skillId)) {
    setSelectedIds(selectedAddIds.value.filter((id) => id !== skillId));
    return;
  }
  if (selectedAddIds.value.length >= MAX_ADD_SKILLS) {
    message.warning(`最多同时模拟新增 ${MAX_ADD_SKILLS} 项技能`);
    return;
  }
  setSelectedIds([...selectedAddIds.value, skillId]);
}

function toggleItemLevel(skillId: string) {
  const cur = addLevels.value[skillId] ?? defaultLevel.value;
  addLevels.value = { ...addLevels.value, [skillId]: cur === 'proficient' ? 'familiar' : 'proficient' };
}

function removeSelected(skillId: string) {
  setSelectedIds(selectedAddIds.value.filter((id) => id !== skillId));
}

function setAllDefaultLevel(level: Proficiency) {
  defaultLevel.value = level;
  if (!selectedAddIds.value.length) return;
  const next: Record<string, Proficiency> = {};
  for (const id of selectedAddIds.value) next[id] = level;
  addLevels.value = next;
}

function resetAll() {
  selectedAddIds.value = [];
  addLevels.value = {};
  overrideRegion.value = props.regionScope;
  overrideEducation.value = props.educationLevel;
}

const simFingerprint = computed(() =>
  JSON.stringify({
    c: props.category,
    r: props.regionScope,
    e: props.educationLevel,
    t: props.theta,
    b: props.skills.map((s) => `${s.skillId}:${s.level}`).sort(),
    a: selectedAddIds.value.map((id) => `${id}:${addLevels.value[id] ?? defaultLevel.value}`),
    or: overrideRegion.value,
    oe: overrideEducation.value,
  }),
);

async function runSimulate(force = false) {
  if (!props.ready) {
    seq += 1;
    loading.value = false;
    result.value = null;
    errorMsg.value = '';
    v04Unavailable.value = false;
    lastSimKey = '';
    inFlightKey = '';
    return;
  }
  const key = simFingerprint.value;
  if (!force && key === inFlightKey) return;
  if (!force && key === lastSimKey && result.value) {
    if (loading.value || (inFlightKey && inFlightKey !== key)) {
      seq += 1;
      loading.value = false;
      inFlightKey = '';
    }
    return;
  }

  const my = ++seq;
  inFlightKey = key;
  loading.value = true;
  errorMsg.value = '';
  v04Unavailable.value = false;

  try {
    const res = await simulateCareer({
      category: props.category,
      regionScope: props.regionScope,
      educationLevel: props.educationLevel,
      theta: props.theta,
      baseSkills: props.skills,
      addSkills: selectedAddIds.value.map((skillId) => ({
        skillId,
        level: addLevels.value[skillId] ?? defaultLevel.value,
      })),
      overrideRegionScope: overrideRegion.value !== props.regionScope ? overrideRegion.value : undefined,
      overrideEducationLevel: overrideEducation.value !== props.educationLevel ? overrideEducation.value : undefined,
    });
    if (my !== seq) return;
    result.value = res;
    lastSimKey = key;
  } catch (err) {
    if (my !== seq) return;
    if (isV04Unavailable(err)) {
      v04Unavailable.value = true;
    } else {
      errorMsg.value = err instanceof Error ? err.message : '模拟计算失败';
    }
  } finally {
    if (my === seq) {
      loading.value = false;
      inFlightKey = '';
    }
  }
}

const debouncedSimulate = useDebounceFn(() => void runSimulate(), 350);

// 保持默认目标同步
watch(
  () => props.regionScope,
  (next, prev) => {
    if (overrideRegion.value === prev || !overrideRegion.value) overrideRegion.value = next;
  },
);
watch(
  () => props.educationLevel,
  (next, prev) => {
    if (overrideEducation.value === prev || !overrideEducation.value) overrideEducation.value = next;
  },
);

// 档案已拥有技能变动时自动剔除重叠模拟项
watch(ownedSet, (owned) => {
  if (selectedAddIds.value.some((id) => owned.has(id))) {
    setSelectedIds(selectedAddIds.value.filter((id) => !owned.has(id)));
  }
});

let initialized = false;

// 接收 F4 黄金技术栈传入的缺失技能并立即触发模拟
watch(
  () => props.presetAddIds,
  (ids) => {
    if (!ids?.length) return;
    setSelectedIds(ids);
    if (initialized && props.ready) void runSimulate();
  },
  { immediate: true },
);

watch([() => props.ready, simFingerprint], ([isReady]) => {
  if (!initialized) return;
  if (!isReady) {
    seq += 1;
    loading.value = false;
    result.value = null;
    lastSimKey = '';
    inFlightKey = '';
    return;
  }
  void debouncedSimulate();
});

onMounted(() => {
  void dims.loadSkills().catch(() => null);
  void dims.loadDims().catch(() => null);
  initialized = true;
  if (props.ready) void runSimulate();
});

// ---------- 展示格式化与薪资区间条 ----------
function formatSignedSalaryDelta(delta: number | null): string {
  if (delta == null || !Number.isFinite(delta)) return '—';
  if (Math.abs(delta) < 1) return '持平';
  const sign = delta > 0 ? '+' : '-';
  const abs = Math.abs(delta);
  if (abs >= 10_000) return `${sign}${(abs / 10_000).toFixed(2).replace(/\.?0+$/, '')}万`;
  if (abs >= 1_000) return `${sign}${(abs / 1_000).toFixed(1).replace(/\.0$/, '')}k`;
  return `${sign}¥${Math.round(abs)}`;
}

function formatSignedInt(v: number): string {
  if (v > 0) return `+${formatNumber(v)}`;
  return formatNumber(v);
}

const salaryScale = computed(() => {
  const res = result.value;
  if (!res) return null;
  const vals = [
    res.before.salaryP25,
    res.before.salaryMedian,
    res.before.salaryP75,
    res.after.salaryP25,
    res.after.salaryMedian,
    res.after.salaryP75,
  ].filter((v): v is number => typeof v === 'number' && Number.isFinite(v) && v > 0);
  if (!vals.length) return null;
  const rawMin = Math.min(...vals);
  const rawMax = Math.max(...vals);
  const pad = Math.max(1000, (rawMax - rawMin) * 0.16);
  const min = Math.max(0, Math.floor((rawMin - pad) / 500) * 500);
  const max = Math.ceil((rawMax + pad) / 500) * 500;
  return { min, max: Math.max(min + 1000, max) };
});

function rangeGeometry(state: SimState) {
  const sc = salaryScale.value;
  if (!sc || state.salaryMedian == null) return null;
  const span = sc.max - sc.min;
  const pct = (v: number) => Math.max(0, Math.min(100, ((v - sc.min) / span) * 100));
  const p25 = state.salaryP25 ?? state.salaryMedian;
  const p75 = state.salaryP75 ?? state.salaryMedian;
  const left = pct(p25);
  const right = pct(p75);
  return {
    left,
    width: Math.max(1.5, right - left),
    median: pct(state.salaryMedian),
  };
}

function formatCompactSalaryDelta(delta: number): string {
  const sign = delta > 0 ? '+' : '-';
  const abs = Math.abs(delta);
  if (abs >= 10_000) return `${sign}¥${(abs / 10_000).toFixed(2).replace(/\.?0+$/, '')}万`;
  if (abs >= 1_000) return `${sign}¥${(abs / 1_000).toFixed(1).replace(/\.0$/, '')}k`;
  return `${sign}¥${Math.round(abs)}`;
}

const beforeGeom = computed(() => (result.value ? rangeGeometry(result.value.before) : null));
const afterGeom = computed(() => (result.value ? rangeGeometry(result.value.after) : null));

const medianBridge = computed(() => {
  const b = beforeGeom.value;
  const a = afterGeom.value;
  const delta = result.value?.delta.salaryMedianDelta;
  if (!b || !a || delta == null || !Number.isFinite(delta) || Math.abs(delta) < 1) return null;
  const left = Math.min(b.median, a.median);
  const right = Math.max(b.median, a.median);
  return {
    left,
    width: Math.max(0.6, right - left),
    mid: Math.max(9, Math.min(91, (left + right) / 2)),
    beforeX: b.median,
    afterX: a.median,
    isUp: delta > 0,
    label: formatCompactSalaryDelta(delta),
  };
});
</script>

<template>
  <div class="sim">
    <GlassCard v-if="!ready" padding="lg">
      <EmptyState
        :icon="SlidersHorizontal"
        title="先建立技能档案再进行反事实模拟"
        description="添加至少 1 项技能并设定目标赛道后，即可试算「多学几项技能 / 切换城市档或学历」带来的岗位与薪资跃升。"
      />
    </GlassCard>

    <GlassCard v-else-if="v04Unavailable" padding="lg">
      <EmptyState :icon="SlidersHorizontal" title="反事实模拟器暂不可用" description="该分析能力需后端 v0.4 接口就绪" />
    </GlassCard>

    <template v-else>
      <!-- 控制面板 -->
      <GlassCard
        class="sim__ctrl"
        title="What-If 反事实假设"
        subtitle="勾选最多 5 项拟学习技能，或临时调整地区档 / 学历条件（仅试算，不修改当前档案）"
      >
        <template #extra>
          <n-button size="small" secondary :disabled="!hasOverrides" @click="resetAll">
            <template #icon><RotateCcw :size="13" /></template>
            重置假设
          </n-button>
        </template>

        <div class="sim__ctrl-body">
          <!-- 快捷缺口挑选 -->
          <div v-if="quickGaps.length" class="sim__quick">
            <span class="sim__label"><Zap :size="12" />高收益缺口快选</span>
            <div class="sim__quick-list">
              <button
                v-for="g in quickGaps"
                :key="g.skillId"
                type="button"
                class="sim-pill"
                :class="{ 'is-on': selectedAddIds.includes(g.skillId) }"
                @click="toggleQuickGap(g.skillId)"
              >
                <Check v-if="selectedAddIds.includes(g.skillId)" :size="11" :stroke-width="2.8" />
                <Plus v-else :size="11" :stroke-width="2.6" />
                <span>{{ g.skillName }}</span>
                <small v-if="g.unlock > 0" class="num">+{{ g.unlock }}</small>
              </button>
            </div>
          </div>

          <!-- 搜索选择 + 假设覆写 -->
          <div class="sim__inputs">
            <div class="sim__field sim__field--skills">
              <div class="sim__field-head">
                <span>新增技能（<b class="num">{{ selectedAddIds.length }}/{{ MAX_ADD_SKILLS }}</b>）</span>
                <span class="sim__level-switch" role="group" aria-label="默认熟练度">
                  <button
                    type="button"
                    :class="{ on: defaultLevel === 'proficient' }"
                    @click="setAllDefaultLevel('proficient')"
                  >
                    默认熟练
                  </button>
                  <button
                    type="button"
                    :class="{ on: defaultLevel === 'familiar' }"
                    @click="setAllDefaultLevel('familiar')"
                  >
                    默认了解
                  </button>
                </span>
              </div>
              <n-select
                :value="null"
                :options="skillOptions"
                filterable
                remote
                clearable
                :disabled="selectedAddIds.length >= MAX_ADD_SKILLS"
                :placeholder="
                  selectedAddIds.length >= MAX_ADD_SKILLS
                    ? `已达上限（最多 ${MAX_ADD_SKILLS} 项）`
                    : '从全量技能字典搜索并添加（最多 5 项）'
                "
                @search="(q: string) => (skillQuery = q)"
                @update:show="(show: boolean) => { if (!show) skillQuery = ''; }"
                @update:value="onPickSingleSkill"
              />
            </div>

            <label class="sim__field">
              <span>假设地区档</span>
              <n-select v-model:value="overrideRegion" :options="regionSelectOptions" />
            </label>

            <label class="sim__field">
              <span>假设学历</span>
              <n-select v-model:value="overrideEducation" :options="eduSelectOptions" />
            </label>
          </div>

          <!-- 已选技能独立熟练度切换 -->
          <div v-if="selectedItems.length" class="sim__selected">
            <span class="sim__label">已加入试算（点击熟练度可单项切换）</span>
            <ul class="sim__chips">
              <li
                v-for="item in selectedItems"
                :key="item.skillId"
                class="sim-chip"
                :style="{ '--c': colorOfL1(item.categoryL1) }"
              >
                <i class="sim-chip__dot" />
                <span class="sim-chip__name">{{ item.skillName }}</span>
                <span v-if="item.action === 'upgrade'" class="sim-chip__tag">升级</span>
                <button
                  type="button"
                  class="sim-chip__lvl"
                  :class="{ 'is-prof': item.level === 'proficient' }"
                  @click="toggleItemLevel(item.skillId)"
                >
                  {{ item.level === 'proficient' ? '熟练' : '了解' }}
                </button>
                <button
                  type="button"
                  class="sim-chip__del"
                  :aria-label="`移除 ${item.skillName}`"
                  @click="removeSelected(item.skillId)"
                >
                  <X :size="12" />
                </button>
              </li>
            </ul>
          </div>
        </div>
      </GlassCard>

      <!-- 错误或骨架 -->
      <GlassCard v-if="errorMsg" padding="lg">
        <EmptyState :icon="AlertTriangle" title="模拟计算失败" :description="errorMsg">
          <n-button size="small" @click="runSimulate(true)">重试</n-button>
        </EmptyState>
      </GlassCard>

      <div v-else-if="loading && !result" class="sim__skeleton">
        <div class="sim__kpis">
          <SkeletonBlock v-for="n in 4" :key="n" :height="108" radius="var(--radius-ctl)" />
        </div>
        <SkeletonBlock :height="160" radius="var(--radius-card)" />
      </div>

      <template v-else-if="result">
        <div class="sim__output" :class="{ 'is-busy': loading }">
          <!-- 4 个 Before -> After 对比 KPI -->
          <div class="sim__kpis">
            <article class="sim-kpi">
              <span class="sim-kpi__k">群体匹配度</span>
              <div class="sim-kpi__flow num-cond">
                <span class="sim-kpi__before">{{ formatPercent(result.before.match, 1) }}</span>
                <ArrowRight :size="14" class="sim-kpi__arrow" />
                <strong class="sim-kpi__after">{{ formatPercent(result.after.match, 1) }}</strong>
              </div>
              <span
                class="sim-kpi__delta num"
                :class="{
                  'is-up': result.delta.matchDelta > 0.0005,
                  'is-down': result.delta.matchDelta < -0.0005,
                }"
              >
                <span>{{ Math.abs(result.delta.matchDelta) < 0.0005 ? '无变化' : formatSignedPercent(result.delta.matchDelta, 1) }}</span>
              </span>
            </article>

            <article class="sim-kpi">
              <span class="sim-kpi__k">可投岗位数</span>
              <div class="sim-kpi__flow num-cond">
                <span class="sim-kpi__before">{{ formatNumber(result.before.eligible) }}</span>
                <ArrowRight :size="14" class="sim-kpi__arrow" />
                <strong class="sim-kpi__after is-ok">{{ formatNumber(result.after.eligible) }}</strong>
              </div>
              <span
                class="sim-kpi__delta num"
                :class="{
                  'is-up': result.delta.eligibleDelta > 0,
                  'is-down': result.delta.eligibleDelta < 0,
                }"
              >
                <span>
                  {{ result.delta.eligibleDelta === 0 ? '无变化' : `${formatSignedInt(result.delta.eligibleDelta)} 岗` }}
                  <template v-if="result.delta.eligibleDeltaPct != null && result.delta.eligibleDelta !== 0">
                    （{{ formatSignedPercent(result.delta.eligibleDeltaPct, 0) }}）
                  </template>
                </span>
              </span>
            </article>

            <article class="sim-kpi">
              <span class="sim-kpi__k">可投中位月薪</span>
              <div class="sim-kpi__flow num-cond">
                <span class="sim-kpi__before">{{ formatSalary(result.before.salaryMedian) }}</span>
                <ArrowRight :size="14" class="sim-kpi__arrow" />
                <strong class="sim-kpi__after">{{ formatSalary(result.after.salaryMedian) }}</strong>
              </div>
              <span
                class="sim-kpi__delta num"
                :class="{
                  'is-up': (result.delta.salaryMedianDelta ?? 0) > 1,
                  'is-down': (result.delta.salaryMedianDelta ?? 0) < -1,
                }"
              >
                <span>
                  <template v-if="result.delta.salaryMedianDelta != null">
                    {{ formatSignedSalaryDelta(result.delta.salaryMedianDelta) }}
                    <template v-if="result.delta.salaryMedianDeltaPct != null && Math.abs(result.delta.salaryMedianDelta) >= 1">
                      （{{ formatSignedPercent(result.delta.salaryMedianDeltaPct, 1) }}）
                    </template>
                  </template>
                  <template v-else>薪资样本不足</template>
                </span>
              </span>
            </article>

            <article class="sim-kpi">
              <span class="sim-kpi__k">学习投入 ROI</span>
              <div class="sim-kpi__flow num-cond">
                <strong class="sim-kpi__after">
                  <template v-if="result.delta.addedHours > 0 && result.delta.unlockPer15h != null">
                    {{ formatNumber(result.delta.addedHours) }}h
                  </template>
                  <template v-else-if="hasRegionOrEduOverride">
                    {{ result.delta.addedHours > 0 ? `${formatNumber(result.delta.addedHours)}h` : '—' }}
                  </template>
                  <template v-else-if="hasUpgradeAction || result.delta.addedHours > 0">
                    {{ formatNumber(result.delta.addedHours) }}h
                  </template>
                  <template v-else>0h</template>
                </strong>
              </div>
              <span
                class="sim-kpi__delta num"
                :class="{ 'is-up': result.delta.addedHours > 0 && (result.delta.unlockPer15h ?? 0) > 0 }"
              >
                <span v-if="result.delta.addedHours > 0 && result.delta.unlockPer15h != null">
                  每 15h 解锁 {{ result.delta.unlockPer15h.toFixed(1) }} 岗
                </span>
                <template v-else-if="hasRegionOrEduOverride">
                  <span>跨条件假设 · 不计学时 ROI</span>
                  <n-tooltip placement="top" :style="{ maxWidth: '260px' }">
                    <template #trigger>
                      <Info :size="12" class="sim-kpi__tip" tabindex="0" />
                    </template>
                    跨地区档或学历假设下，岗位数变化由外部条件与技能共同驱动，不单独折算单技能学时 ROI。
                  </n-tooltip>
                </template>
                <template v-else-if="hasUpgradeAction">
                  <span>含技能升级 · 不计学时 ROI</span>
                  <n-tooltip placement="top" :style="{ maxWidth: '260px' }">
                    <template #trigger>
                      <Info :size="12" class="sim-kpi__tip" tabindex="0" />
                    </template>
                    包含已有技能的熟练度升级项（非纯新增学习成本），不计入纯新增学时 ROI。
                  </n-tooltip>
                </template>
                <span v-else-if="result.delta.addedHours > 0">
                  已计入 {{ result.delta.addedSkills.length }} 项技能学时
                </span>
                <span v-else>添加技能即可测算学时 ROI</span>
              </span>
            </article>
          </div>

          <!-- P25 - Median - P75 横向薪资区间对比条 -->
          <GlassCard
            class="sim__range-card"
            title="可投岗位月薪区间对比（P25 – 中位数 – P75）"
            :subtitle="`Before：${regionLabel(result.before.scopeUsed)} · ${result.before.educationLevel}（有效薪资 n=${formatNumber(result.before.salarySampleN)}）  vs  After：${regionLabel(result.after.scopeUsed)} · ${result.after.educationLevel}（n=${formatNumber(result.after.salarySampleN)}）`"
          >
            <div v-if="salaryScale" class="sim-range">
              <div class="sim-range__axis num">
                <span>{{ formatSalary(salaryScale.min) }}</span>
                <span>{{ formatSalary((salaryScale.min + salaryScale.max) / 2) }}</span>
                <span>{{ formatSalary(salaryScale.max) }}</span>
              </div>

              <div class="sim-range__row">
                <div class="sim-range__meta">
                  <b>当前方案</b>
                  <span class="num">
                    <template v-if="result.before.salaryMedian != null">
                      P25 {{ formatSalary(result.before.salaryP25) }} · 中位 {{ formatSalary(result.before.salaryMedian) }} · P75 {{ formatSalary(result.before.salaryP75) }}
                    </template>
                    <template v-else>薪资样本不足</template>
                  </span>
                </div>
                <div class="sim-range__track">
                  <template v-if="beforeGeom">
                    <span
                      class="sim-range__bar is-before"
                      :style="{ left: `${beforeGeom.left}%`, width: `${beforeGeom.width}%` }"
                    />
                    <span
                      class="sim-range__med is-before"
                      :style="{ left: `${beforeGeom.median}%` }"
                      :title="`当前中位月薪：${formatSalary(result.before.salaryMedian)}`"
                    />
                  </template>
                </div>
              </div>

              <div
                v-if="medianBridge"
                class="sim-range__bridge"
                :class="medianBridge.isUp ? 'is-up' : 'is-down'"
                aria-label="中位月薪变化桥接指示"
              >
                <span
                  class="sim-range__bridge-span"
                  :style="{ left: `${medianBridge.left}%`, width: `${medianBridge.width}%` }"
                />
                <span
                  class="sim-range__bridge-tick is-from"
                  :style="{ left: `${medianBridge.beforeX}%` }"
                />
                <span
                  class="sim-range__bridge-tick is-to"
                  :style="{ left: `${medianBridge.afterX}%` }"
                />
                <span
                  class="sim-range__bridge-badge num-cond"
                  :style="{ left: `${medianBridge.mid}%` }"
                >
                  {{ medianBridge.label }}
                </span>
              </div>

              <div class="sim-range__row">
                <div class="sim-range__meta">
                  <b class="is-after">模拟方案</b>
                  <span class="num">
                    <template v-if="result.after.salaryMedian != null">
                      P25 {{ formatSalary(result.after.salaryP25) }} · 中位 <em>{{ formatSalary(result.after.salaryMedian) }}</em> · P75 {{ formatSalary(result.after.salaryP75) }}
                    </template>
                    <template v-else>薪资样本不足</template>
                  </span>
                </div>
                <div class="sim-range__track">
                  <template v-if="afterGeom">
                    <span
                      v-if="medianBridge"
                      class="sim-range__ref"
                      :style="{ left: `${medianBridge.beforeX}%` }"
                      :title="`原中位月薪参考线：${formatSalary(result.before.salaryMedian)}`"
                    />
                    <span
                      class="sim-range__bar is-after"
                      :style="{ left: `${afterGeom.left}%`, width: `${afterGeom.width}%` }"
                    />
                    <span
                      class="sim-range__med is-after"
                      :style="{ left: `${afterGeom.median}%` }"
                      :title="`模拟中位月薪：${formatSalary(result.after.salaryMedian)}`"
                    />
                  </template>
                </div>
              </div>
            </div>
            <p v-else class="sim-range__empty">当前条件下的可投岗位缺少足够有效薪资样本，可尝试降低阈值 θ 或选择高收益技能。</p>
          </GlassCard>

          <!-- 新解锁岗位样本 + 排期 CTA -->
          <GlassCard
            class="sim__samples-card"
            title="新解锁岗位样本"
            subtitle="在模拟条件下从「未达标」跃升为「可投」的代表岗位（最多展示 5 个，点击打开岗位详情抽屉）"
          >
            <template #extra>
              <n-button type="primary" size="small" @click="emit('goRoadmap', theta, [...selectedAddIds])">
                <template #icon><Route :size="14" /></template>
                去学习路线排期
              </n-button>
            </template>

            <ul v-if="result.newlyUnlockedSamples.length" class="sim-jobs">
              <li v-for="j in result.newlyUnlockedSamples.slice(0, 5)" :key="j.jobId">
                <button type="button" class="sim-job" @click="emit('openJob', j.jobId)">
                  <div class="sim-job__main">
                    <span class="sim-job__title">{{ j.jobTitle }}</span>
                    <span class="sim-job__sub">
                      <span><Briefcase :size="12" />{{ j.companyName }}</span>
                      <span><MapPin :size="12" />{{ j.city }}<template v-if="j.cityTier"> · {{ j.cityTier }}</template></span>
                      <span v-if="j.educationLevel">{{ j.educationLevel }}</span>
                    </span>
                  </div>
                  <div class="sim-job__right">
                    <span class="sim-job__salary num">{{ j.salaryAvg != null ? formatSalary(j.salaryAvg) : '面议' }}</span>
                    <span class="sim-job__score num">
                      {{ formatPercent(j.beforeScore, 0) }}
                      <ArrowRight :size="12" />
                      <b>{{ formatPercent(j.afterScore, 0) }}</b>
                    </span>
                  </div>
                </button>
              </li>
            </ul>
            <div v-else class="sim-jobs__empty">
              <p>
                {{
                  hasOverrides
                    ? '当前假设下未新增跨越阈值 θ 的岗位样本；可尝试组合更多高权重缺口技能或调整地区/学历条件。'
                    : '在上方勾选 1–5 项待学技能或调整地区档/学历假设，即可查看新解锁的典型岗位。'
                }}
              </p>
            </div>
          </GlassCard>
        </div>
      </template>
    </template>
  </div>
</template>

<style scoped>
.sim {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
.sim__ctrl-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.sim__label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-2);
}
.sim__quick {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.sim__quick-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sim-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 12px;
  color: var(--text-2);
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.sim-pill small {
  color: var(--gap);
  font-weight: 600;
}
.sim-pill:hover {
  border-color: var(--line-strong);
  background: var(--surface-2, var(--bg-2));
  color: var(--text-1);
}
.sim-pill.is-on {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-2, var(--bg-2)));
  color: var(--brand);
}
.sim__inputs {
  display: grid;
  grid-template-columns: minmax(0, 2.2fr) minmax(160px, 1fr) minmax(140px, 1fr);
  gap: 12px;
  align-items: end;
}
@media (max-width: 900px) {
  .sim__inputs { grid-template-columns: 1fr 1fr; }
  .sim__field--skills { grid-column: 1 / -1; }
}
@media (max-width: 560px) {
  .sim__inputs { grid-template-columns: 1fr; }
}
.sim__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
  color: var(--text-2);
}
.sim__field-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.sim__field-head b {
  color: var(--brand);
}
.sim__level-switch {
  display: inline-flex;
  padding: 2px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.sim__level-switch button {
  height: 20px;
  padding: 0 8px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  font-size: 11px;
  color: var(--text-3);
  cursor: pointer;
}
.sim__level-switch button.on {
  background: var(--brand);
  color: var(--text-on-brand);
  font-weight: 600;
}
.sim__selected {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
.sim__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sim-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 4px 0 10px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--c) 52%, var(--line));
  background: color-mix(in srgb, var(--c) 12%, var(--surface-sunken));
  font-size: 12px;
  color: var(--text-1);
}
.sim-chip__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--c);
}
.sim-chip__tag {
  display: inline-flex;
  align-items: center;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 44%, var(--line));
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-sunken));
  font-size: 10px;
  font-weight: 600;
  line-height: 1;
  color: var(--brand);
  white-space: nowrap;
}
.sim-chip__lvl {
  height: 20px;
  padding: 0 7px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-2, var(--bg-2));
  font-size: 11px;
  color: var(--text-2);
  cursor: pointer;
}
.sim-chip__lvl.is-prof {
  border-color: transparent;
  background: var(--c);
  color: var(--text-on-brand);
  font-weight: 600;
}
.sim-chip__del {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.sim-chip__del:hover {
  color: var(--risk);
  background: color-mix(in srgb, var(--risk) 12%, transparent);
}
.sim__skeleton,
.sim__output {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
  transition: opacity var(--dur-2) var(--ease);
}
.sim__output.is-busy {
  opacity: 0.72;
}
.sim__kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 1080px) {
  .sim__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 560px) {
  .sim__kpis { grid-template-columns: 1fr; }
}
.sim-kpi {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  overflow: hidden;
  padding: 14px 16px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
}
.sim-kpi__k {
  font-size: 12px;
  color: var(--text-2);
}
.sim-kpi__flow {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  min-height: 31px;
  line-height: 1.1;
}
.sim-kpi__before {
  font-size: var(--fs-20);
  color: var(--text-3);
}
.sim-kpi__arrow {
  align-self: center;
  color: var(--text-3);
}
.sim-kpi__after {
  font-size: var(--fs-28);
  font-weight: 700;
  color: var(--brand);
}
.sim-kpi__after.is-ok {
  color: var(--ok);
}
.sim-kpi__delta {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: auto;
  max-width: 100%;
  min-height: 18px;
  overflow: hidden;
  font-size: 12px;
  line-height: 1.4;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sim-kpi__delta > span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}
.sim-kpi__tip {
  flex-shrink: 0;
  color: var(--text-3);
  cursor: pointer;
  transition: color var(--dur-1) var(--ease);
}
.sim-kpi__tip:hover,
.sim-kpi__tip:focus-visible {
  color: var(--brand);
  outline: none;
}
.sim-kpi__delta.is-up {
  color: var(--ok);
  font-weight: 600;
}
.sim-kpi__delta.is-down {
  color: var(--risk);
  font-weight: 600;
}
/* 薪资 P25-Median-P75 横向对比条 */
.sim-range {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.sim-range__axis {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--text-3);
  padding-bottom: 4px;
  border-bottom: 1px dashed var(--line);
}
.sim-range__row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.sim-range__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px 12px;
  font-size: 12px;
  color: var(--text-2);
}
.sim-range__meta b {
  font-weight: 600;
  color: var(--text-2);
}
.sim-range__meta b.is-after {
  color: var(--brand);
}
.sim-range__meta em {
  font-style: normal;
  font-weight: 700;
  color: var(--text-1);
}
.sim-range__track {
  position: relative;
  height: 14px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.sim-range__bar {
  position: absolute;
  top: 2px;
  bottom: 2px;
  border-radius: 999px;
  transition:
    left var(--dur-2) var(--ease),
    width var(--dur-2) var(--ease);
}
.sim-range__bar.is-before {
  background: color-mix(in srgb, var(--brand-2) 48%, transparent);
}
.sim-range__bar.is-after {
  background: color-mix(in srgb, var(--brand) 68%, transparent);
}
.sim-range__med {
  position: absolute;
  top: -3px;
  bottom: -3px;
  width: 3px;
  border-radius: 2px;
  transform: translateX(-50%);
  transition: left var(--dur-2) var(--ease);
}
.sim-range__med.is-before {
  background: var(--text-2);
}
.sim-range__med.is-after {
  background: var(--ok);
}
.sim-range__bridge {
  --bc: var(--ok);
  position: relative;
  height: 22px;
  margin: -6px 0;
}
.sim-range__bridge.is-down {
  --bc: var(--risk);
}
.sim-range__bridge-span {
  position: absolute;
  top: 4px;
  bottom: 4px;
  border-radius: 4px;
  border-top: 1px dashed color-mix(in srgb, var(--bc) 55%, transparent);
  border-bottom: 1px dashed color-mix(in srgb, var(--bc) 55%, transparent);
  background: color-mix(in srgb, var(--bc) 14%, transparent);
  transition:
    left var(--dur-2) var(--ease),
    width var(--dur-2) var(--ease);
}
.sim-range__bridge-tick {
  position: absolute;
  width: 1.5px;
  border-radius: 1px;
  background: color-mix(in srgb, var(--bc) 65%, transparent);
  transform: translateX(-50%);
  transition: left var(--dur-2) var(--ease);
}
.sim-range__bridge-tick.is-from {
  top: 0;
  height: 11px;
  background: var(--text-3);
}
.sim-range__bridge-tick.is-to {
  bottom: 0;
  height: 11px;
}
.sim-range__bridge-badge {
  position: absolute;
  top: 50%;
  display: inline-flex;
  align-items: center;
  height: 18px;
  padding: 0 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--bc) 52%, var(--line));
  background: var(--surface-1, var(--surface));
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
  color: var(--bc);
  white-space: nowrap;
  transform: translate(-50%, -50%);
  transition: left var(--dur-2) var(--ease);
}
.sim-range__ref {
  position: absolute;
  top: 1px;
  bottom: 1px;
  width: 1px;
  border-left: 1px dashed var(--text-3);
  opacity: 0.7;
  transform: translateX(-50%);
  pointer-events: none;
  transition: left var(--dur-2) var(--ease);
}
.sim-range__empty {
  margin: 0;
  font-size: 12.5px;
  color: var(--text-3);
}
/* 新解锁岗位样本 */
.sim-jobs {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sim-job {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  width: 100%;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.sim-job:hover {
  border-color: var(--brand);
  background: var(--surface-2, var(--bg-2));
}
.sim-job__main {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}
.sim-job__title {
  overflow: hidden;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sim-job__sub {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 12px;
  font-size: 12px;
  color: var(--text-3);
}
.sim-job__sub span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.sim-job__right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  flex-shrink: 0;
  gap: 4px;
}
.sim-job__salary {
  font-size: var(--fs-14);
  font-weight: 700;
  color: var(--text-1);
}
.sim-job__score {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 40%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, var(--surface-1, var(--surface)));
  font-size: 12px;
  color: var(--text-2);
}
.sim-job__score b {
  color: var(--ok);
}
.sim-jobs__empty {
  padding: 16px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line-strong);
  font-size: 12.5px;
  color: var(--text-3);
  text-align: center;
}
.sim-jobs__empty p {
  margin: 0;
}
@media (max-width: 600px) {
  .sim-job {
    flex-direction: column;
    align-items: stretch;
  }
  .sim-job__right {
    flex-direction: row;
    align-items: center;
    justify-content: space-between;
  }
}
</style>
