<script setup lang="ts">
/**
 * 技能档案编辑：目标（岗位类别、地区档、学历）+ 技能芯片（自动补全添加，点熟练度切换「熟练 / 了解」，× 删除）。
 * v-model:skills、v-model:target；保存由页面负责。
 */
import { computed, h, ref } from 'vue';
import { NRadioButton, NRadioGroup, NSelect, type SelectOption } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import { Search, X } from 'lucide-vue-next';
import { suggestSkills } from '@/api/jobs';
import type { ProfileTarget, Proficiency } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { useDimsStore } from '@/stores/dims';
import { educationOptions, regionOptions } from '@/components/job/labels';

export interface EditSkill {
  skillId: string;
  skillName: string;
  level: Proficiency;
  categoryL1?: string | null;
  categoryL1Cn?: string | null;
}

const skills = defineModel<EditSkill[]>('skills', { required: true });
const target = defineModel<ProfileTarget>('target', { required: true });

const dims = useDimsStore();
const categoryOptions = computed(() =>
  [...(dims.dims?.categories ?? [])].sort((a, b) => a.sortNo - b.sortNo).map((c) => ({ label: c.cn, value: c.code })),
);
const eduOptions = computed(() => educationOptions(dims.dims?.educations));

// ---------- 技能自动补全 ----------
const options = ref<SelectOption[]>([]);
const searching = ref(false);
let seq = 0;
const owned = computed(() => new Set(skills.value.map((s) => s.skillId)));

const search = useDebounceFn(async (q: string) => {
  const query = q.trim();
  if (!query) {
    options.value = [];
    return;
  }
  const id = ++seq;
  searching.value = true;
  try {
    const list = await suggestSkills(query, 12);
    if (id !== seq) return;
    options.value = list.map((s) => ({
      label: s.skillName,
      value: s.skillId,
      disabled: owned.value.has(s.skillId),
      l1: s.categoryL1,
      l1Cn: s.categoryL1Cn,
    }));
  } catch {
    if (id === seq) options.value = [];
  } finally {
    if (id === seq) searching.value = false;
  }
}, 200);

function renderLabel(option: SelectOption) {
  return h('span', { class: 'pe-opt' }, [
    h('i', { class: 'pe-opt__dot', style: { background: colorOfL1(option.l1 as string) } }),
    h('span', { class: 'pe-opt__name' }, option.label as string),
    h('span', { class: 'pe-opt__l1' }, option.disabled ? '已在档案' : ((option.l1Cn as string) ?? '')),
  ]);
}

function add(skillId: string | null) {
  if (!skillId || owned.value.has(skillId)) return;
  const o = options.value.find((x) => x.value === skillId);
  if (!o) return;
  skills.value = [
    ...skills.value,
    { skillId, skillName: o.label as string, level: 'familiar', categoryL1: (o.l1 as string) ?? null, categoryL1Cn: (o.l1Cn as string) ?? null },
  ];
  options.value = [];
}

function toggleLevel(i: number) {
  skills.value = skills.value.map((s, j) => (j === i ? { ...s, level: s.level === 'proficient' ? 'familiar' : 'proficient' } : s));
}
function remove(i: number) {
  skills.value = skills.value.filter((_, j) => j !== i);
}

const proficientCnt = computed(() => skills.value.filter((s) => s.level === 'proficient').length);
</script>

<template>
  <div class="pe">
    <!-- 目标 -->
    <div class="pe__target">
      <p class="pe__label">求职目标</p>
      <label class="pe__field">
        <span>岗位类别</span>
        <n-select v-model:value="target.category" :options="categoryOptions" placeholder="选择目标方向" filterable />
      </label>
      <label class="pe__field">
        <span>学历</span>
        <n-select v-model:value="target.educationLevel" :options="eduOptions" placeholder="选择学历" />
      </label>
      <div class="pe__field">
        <span>地区档</span>
        <n-radio-group v-model:value="target.regionScope" size="small" class="pe__region">
          <n-radio-button v-for="r in regionOptions" :key="r.value" :value="r.value" :label="r.label" />
        </n-radio-group>
      </div>
    </div>

    <!-- 技能 -->
    <div class="pe__skills">
      <div class="pe__skills-head">
        <p class="pe__label">我的技能 <b class="num">{{ skills.length }}</b></p>
        <span class="pe__legend">熟练 <b class="num">{{ proficientCnt }}</b> · 了解 <b class="num">{{ skills.length - proficientCnt }}</b> · 点熟练度可切换（了解按 0.5 计）</span>
      </div>
      <div class="pe__search">
      <n-select
        :value="null"
        :options="options"
        :loading="searching"
        :render-label="renderLabel"
        filterable
        remote
        clearable
        placeholder="搜索并添加技能，如 Spark、Vue、PyTorch……"
        :theme-overrides="{ peers: { InternalSelection: { paddingSingle: '0 12px 0 34px' } } }"
        @search="search"
        @update:value="add"
      >
        <template #arrow><span /></template>
      </n-select>
      <Search class="pe__search-icon" :size="15" />
      </div>

      <TransitionGroup v-if="skills.length" name="chip" tag="ul" class="pe__chips">
        <li v-for="(s, i) in skills" :key="s.skillId" class="pe-chip" :class="`is-${s.level}`" :style="{ '--c': colorOfL1(s.categoryL1) }">
          <i class="pe-chip__dot" />
          <span class="pe-chip__name" :title="s.categoryL1Cn || ''">{{ s.skillName }}</span>
          <button type="button" class="pe-chip__level" :aria-label="`切换 ${s.skillName} 熟练度`" @click="toggleLevel(i)">
            {{ s.level === 'proficient' ? '熟练' : '了解' }}
          </button>
          <button type="button" class="pe-chip__del" :aria-label="`删除 ${s.skillName}`" @click="remove(i)"><X :size="12" /></button>
        </li>
      </TransitionGroup>
      <p v-else class="pe__empty">档案里还没有技能：用上方搜索添加，或点「从简历/课程文本识别」。</p>
    </div>
  </div>
</template>

<style scoped>
.pe {
  display: grid;
  grid-template-columns: minmax(260px, 340px) minmax(0, 1fr);
  gap: 20px 32px;
}
@media (max-width: 900px) {
  .pe { grid-template-columns: 1fr; }
}
.pe__label {
  margin: 0 0 4px;
  font-size: var(--fs-12);
  font-weight: 600;
  letter-spacing: 0.08em;
  color: var(--text-2);
}
.pe__label b {
  margin-left: 4px;
  color: var(--brand);
}
.pe__target {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-right: 32px;
  border-right: 1px solid var(--line);
}
@media (max-width: 900px) {
  .pe__target { padding-right: 0; border-right: 0; }
}
.pe__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.pe__region {
  display: flex;
}
.pe__region :deep(.n-radio-button) {
  flex: 1;
  text-align: center;
}
.pe__skills {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.pe__skills-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 12px;
}
.pe__legend {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.pe__legend b { color: var(--text-2); }
.pe__search {
  position: relative;
}
.pe__search-icon {
  position: absolute;
  top: 50%;
  left: 12px;
  transform: translateY(-50%);
  color: var(--text-3);
  pointer-events: none;
}
.pe__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.pe-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 4px 0 12px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--c) 45%, transparent);
  background: color-mix(in srgb, var(--c) 10%, transparent);
  font-size: var(--fs-12);
  color: var(--text-1);
}
.pe-chip.is-proficient {
  border-color: color-mix(in srgb, var(--c) 70%, transparent);
  background: color-mix(in srgb, var(--c) 22%, transparent);
}
.pe-chip__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 8px var(--c);
}
.pe-chip.is-familiar .pe-chip__dot {
  background: transparent;
  box-shadow: inset 0 0 0 1.5px var(--c);
}
.pe-chip__name { white-space: nowrap; }
.pe-chip__level {
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 0;
  font-size: 11px;
  cursor: pointer;
  color: var(--text-on-brand);
  background: var(--c);
  transition: filter var(--dur-1) var(--ease);
}
.is-familiar .pe-chip__level {
  color: var(--text-2);
  background: rgba(120, 160, 255, 0.12);
}
.pe-chip__level:hover { filter: brightness(1.15); }
.pe-chip__del {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: 0;
  background: none;
  color: var(--text-3);
  cursor: pointer;
}
.pe-chip__del:hover { color: var(--risk); background: color-mix(in srgb, var(--risk) 12%, transparent); }
.pe__empty {
  margin: 0;
  padding: 14px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line-strong);
  font-size: var(--fs-12);
  color: var(--text-3);
}
.chip-enter-active,
.chip-leave-active {
  transition:
    opacity var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
}
.chip-enter-from,
.chip-leave-to {
  opacity: 0;
  transform: scale(0.8);
}
.chip-move {
  transition: transform var(--dur-2) var(--ease);
}
</style>

<style>
/* 下拉选项挂在 body 上 */
.pe-opt {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}
.pe-opt__dot {
  width: 8px;
  height: 8px;
  flex-shrink: 0;
  border-radius: 50%;
}
.pe-opt__name {
  color: var(--text-1);
}
.pe-opt__l1 {
  margin-left: auto;
  font-size: 11px;
  color: var(--text-3);
}
</style>
