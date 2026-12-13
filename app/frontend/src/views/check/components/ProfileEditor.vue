<script lang="ts">
import type { Proficiency } from '@/api/types';

export interface EditSkill {
  skillId: string;
  skillName: string;
  level: Proficiency;
  categoryL1?: string | null;
  categoryL1Cn?: string | null;
}

export type PresetKey = 'bigdata' | 'llm' | 'backend' | 'analyst';

export const PRESET_LABELS: Record<PresetKey, string> = {
  bigdata: '大数据开发应届生',
  llm: 'AI 大模型应用工程师',
  backend: 'Java 后端开发应届生',
  analyst: '商业数据分析师',
};

export const PRESET_KEYS = Object.keys(PRESET_LABELS) as PresetKey[];

export function isPresetKey(v: unknown): v is PresetKey {
  return typeof v === 'string' && v in PRESET_LABELS;
}
</script>

<script setup lang="ts">
/**
 * 技能档案编辑：目标（岗位类别、地区档、学历）+ 技能芯片（自动补全添加，点熟练度切换「熟练 / 了解」，× 删除）。
 * v-model:skills、v-model:target；保存由页面负责。
 */
import { computed, h, nextTick, ref, type Component } from 'vue';
import { NRadioButton, NRadioGroup, NSelect, useMessage, type SelectOption } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import { BarChart3, Check, Database, Search, Server, Sparkles, X, Zap } from 'lucide-vue-next';
import { suggestSkills } from '@/api/jobs';
import type { ProfileTarget, SkillLite } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { useDimsStore } from '@/stores/dims';
import { educationOptions, regionOptions } from '@/components/job/labels';
import { prefersReducedMotion } from '@/utils/motion';

interface PersonaPreset {
  key: PresetKey;
  label: string;
  tagline: string;
  accent: string;
  icon: Component;
  categoryHints: string[];
  proficient: string[];
  familiar: string[];
}

const PRESETS: PersonaPreset[] = [
  {
    key: 'bigdata',
    label: '大数据开发应届生',
    tagline: 'SQL · Spark · Hive · Flink',
    accent: 'var(--l1-bigdata)',
    icon: Database,
    categoryHints: ['bigdata', 'big_data', 'data_eng', '大数据', '数据开发', '数据'],
    proficient: ['SQL', 'Spark', 'Hive', 'Hadoop', 'Python', 'Linux'],
    familiar: ['Kafka', 'Flink', 'Shell', 'Git', 'MySQL'],
  },
  {
    key: 'llm',
    label: 'AI 大模型应用工程师',
    tagline: 'Python · PyTorch · LangChain · RAG',
    accent: 'var(--l1-llm)',
    icon: Sparkles,
    categoryHints: ['llm', 'aigc', 'ai', '大模型', '算法', '人工智能'],
    proficient: ['Python', 'PyTorch', 'LangChain', 'RAG', 'Prompt Engineering', 'Prompt'],
    familiar: ['FastAPI', 'Docker', 'Git', 'Transformer', 'vLLM', 'Linux'],
  },
  {
    key: 'backend',
    label: 'Java 后端开发应届生',
    tagline: 'Java · Spring Boot · MySQL · Redis',
    accent: 'var(--l1-backend)',
    icon: Server,
    categoryHints: ['backend', 'java', '后端', '服务端', '软件开发'],
    proficient: ['Java', 'Spring Boot', 'MySQL', 'Redis', 'MyBatis'],
    familiar: ['Spring Cloud', 'Docker', 'Linux', 'Git', 'Kafka', 'RabbitMQ'],
  },
  {
    key: 'analyst',
    label: '商业数据分析师',
    tagline: 'SQL · Python · Tableau · Pandas',
    accent: 'var(--l1-analysis)',
    icon: BarChart3,
    categoryHints: ['analyst', 'bi', 'data_analysis', '数据分析', '商业分析', '数据'],
    proficient: ['SQL', 'Python', 'Excel', 'Tableau', 'Pandas'],
    familiar: ['Power BI', '统计学', 'R', 'AB测试', 'A/B测试', 'Hive'],
  },
];

const props = withDefaults(defineProps<{ busy?: boolean }>(), { busy: false });
const skills = defineModel<EditSkill[]>('skills', { required: true });
const target = defineModel<ProfileTarget>('target', { required: true });
const emit = defineEmits<{ applyPreset: [label: string] }>();

const dims = useDimsStore();
const message = useMessage();
const presetsEl = ref<HTMLElement | null>(null);
const activePresetKey = ref<PresetKey | null>(null);
const highlightedPresetKey = ref<PresetKey | null>(null);
const loadingPresetKey = ref<PresetKey | null>(null);

function clearPresetMark() {
  activePresetKey.value = null;
  highlightedPresetKey.value = null;
}

function highlightPreset(key: string | null) {
  if (!key || !isPresetKey(key)) {
    highlightedPresetKey.value = null;
    return;
  }
  highlightedPresetKey.value = key;
  void nextTick(() => {
    const btn = presetsEl.value?.querySelector<HTMLElement>(`[data-preset-key="${key}"]`);
    btn?.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'nearest' });
  });
}

async function applyPreset(preset: PersonaPreset): Promise<boolean> {
  if (loadingPresetKey.value || props.busy) return false;
  loadingPresetKey.value = preset.key;
  try {
    await Promise.all([dims.loadSkills(), dims.loadDims()]);
  } catch {
    // 若字典请求部分失败，仍用已有缓存尽力匹配
  } finally {
    loadingPresetKey.value = null;
  }

  const dict = dims.skills;
  const exactMap = new Map<string, SkillLite>();
  for (const s of dict) {
    const k = s.skillName.trim().toLowerCase();
    if (k && !exactMap.has(k)) exactMap.set(k, s);
  }

  const wanted: { name: string; level: Proficiency }[] = [
    ...preset.proficient.map((name) => ({ name, level: 'proficient' as const })),
    ...preset.familiar.map((name) => ({ name, level: 'familiar' as const })),
  ];

  const seen = new Set<string>();
  const matched: EditSkill[] = [];
  const unmatched: { name: string; level: Proficiency }[] = [];

  for (const w of wanted) {
    const hit = exactMap.get(w.name.trim().toLowerCase());
    if (hit && !seen.has(hit.skillId)) {
      seen.add(hit.skillId);
      matched.push({
        skillId: hit.skillId,
        skillName: hit.skillName,
        level: w.level,
        categoryL1: hit.categoryL1 ?? null,
        categoryL1Cn: hit.categoryL1Cn ?? null,
      });
    } else if (!hit) {
      unmatched.push(w);
    }
  }

  // 精确命中不足 4 项时启用安全子串兜底（跳过长度 < 3 的短词如 'R'，避免误伤）
  if (matched.length < 4 && dict.length) {
    for (const w of unmatched) {
      const q = w.name.trim().toLowerCase();
      if (q.length < 3) continue;
      const sub = dict.find((s) => {
        if (seen.has(s.skillId)) return false;
        const sn = s.skillName.trim().toLowerCase();
        return sn.includes(q) || (sn.length >= 3 && q.includes(sn));
      });
      if (sub) {
        seen.add(sub.skillId);
        matched.push({
          skillId: sub.skillId,
          skillName: sub.skillName,
          level: w.level,
          categoryL1: sub.categoryL1 ?? null,
          categoryL1Cn: sub.categoryL1Cn ?? null,
        });
      }
    }
  }

  if (!matched.length) {
    message.warning('技能字典暂未就绪或未匹配到对应技能，请稍后重试');
    return false;
  }

  // 匹配目标岗位类别：按 hints 优先级匹配 code / cn，兜底首类
  const cats = [...(dims.dims?.categories ?? [])].sort((a, b) => a.sortNo - b.sortNo);
  let matchedCat = '';
  for (const hint of preset.categoryHints) {
    const h = hint.toLowerCase();
    const exact = cats.find((c) => c.code.toLowerCase() === h || c.cn.toLowerCase() === h);
    if (exact) {
      matchedCat = exact.code;
      break;
    }
    const sub = cats.find((c) => c.code.toLowerCase().includes(h) || c.cn.toLowerCase().includes(h));
    if (sub) {
      matchedCat = sub.code;
      break;
    }
  }
  if (!matchedCat && cats.length) {
    matchedCat = cats[0].code;
  }

  if (matchedCat) target.value.category = matchedCat;
  target.value.educationLevel = target.value.educationLevel || '本科';
  target.value.regionScope = target.value.regionScope || 'ALL';
  skills.value = matched;
  highlightedPresetKey.value = null;
  activePresetKey.value = preset.key;
  emit('applyPreset', preset.label);
  return true;
}

async function applyPresetByKey(key: string): Promise<boolean> {
  const preset = PRESETS.find((p) => p.key === key);
  if (!preset) return false;
  return applyPreset(preset);
}

defineExpose({ applyPresetByKey, highlightPreset });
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
  clearPresetMark();
  skills.value = [
    ...skills.value,
    { skillId, skillName: o.label as string, level: 'familiar', categoryL1: (o.l1 as string) ?? null, categoryL1Cn: (o.l1Cn as string) ?? null },
  ];
  options.value = [];
}

function toggleLevel(i: number) {
  clearPresetMark();
  skills.value = skills.value.map((s, j) => (j === i ? { ...s, level: s.level === 'proficient' ? 'familiar' : 'proficient' } : s));
}
function remove(i: number) {
  clearPresetMark();
  skills.value = skills.value.filter((_, j) => j !== i);
}

const proficientCnt = computed(() => skills.value.filter((s) => s.level === 'proficient').length);
</script>

<template>
  <div class="pe">
    <!-- 典型应届画像预设（零冷启动一键载入） -->
    <div ref="presetsEl" class="pe__presets" role="region" aria-label="典型应届画像预设">
      <div class="pe__presets-head">
        <span class="pe__presets-title"><Zap :size="13" />快速体验 · 典型应届画像预设</span>
        <span class="pe__presets-hint">一键载入目标方向与核心技能栈并即时体检</span>
      </div>
      <div class="pe__preset-list">
        <button
          v-for="p in PRESETS"
          :key="p.key"
          :data-preset-key="p.key"
          type="button"
          class="pe-preset"
          :class="{ 'is-active': activePresetKey === p.key, 'is-highlighted': highlightedPresetKey === p.key, 'is-loading': loadingPresetKey === p.key }"
          :style="{ '--p-c': p.accent }"
          :disabled="Boolean(loadingPresetKey) || props.busy"
          @click="applyPreset(p)"
        >
          <span class="pe-preset__icon"><component :is="p.icon" :size="15" /></span>
          <span class="pe-preset__body">
            <span class="pe-preset__name">
              {{ p.label }}
              <Check v-if="activePresetKey === p.key" :size="12" :stroke-width="3" class="pe-preset__check" />
            </span>
            <span class="pe-preset__tags">{{ p.tagline }}</span>
          </span>
        </button>
      </div>
    </div>

    <!-- 目标 -->
    <div class="pe__target">
      <p class="pe__label">求职目标</p>
      <label class="pe__field">
        <span>岗位类别</span>
        <n-select v-model:value="target.category" :options="categoryOptions" placeholder="选择目标方向" filterable @update:value="clearPresetMark" />
      </label>
      <label class="pe__field">
        <span>学历</span>
        <n-select v-model:value="target.educationLevel" :options="eduOptions" placeholder="选择学历" @update:value="clearPresetMark" />
      </label>
      <div class="pe__field">
        <span>地区档</span>
        <n-radio-group v-model:value="target.regionScope" size="small" class="pe__region" @update:value="clearPresetMark">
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
      <p v-else class="pe__empty">档案里还没有技能：点上方「典型应届画像预设」一键体验，或用搜索添加、从简历文本识别。</p>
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
/* 零冷启动画像预设顶栏 */
.pe__presets {
  grid-column: 1 / -1;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 26%, var(--line));
  background:
    radial-gradient(90% 140% at 0% 0%, rgba(45, 212, 230, 0.09), transparent 60%),
    radial-gradient(80% 140% at 100% 0%, rgba(124, 140, 255, 0.09), transparent 60%),
    var(--surface-sunken);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
}
.pe__presets-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 12px;
}
.pe__presets-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--brand);
  text-shadow: 0 0 14px rgba(45, 212, 230, 0.35);
}
.pe__presets-hint {
  font-size: 12px;
  color: var(--text-2);
}
.pe__preset-list {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}
@media (max-width: 1140px) {
  .pe__preset-list { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 560px) {
  .pe__preset-list { grid-template-columns: 1fr; }
}
.pe-preset {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 9px 12px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--p-c) 34%, var(--line));
  background:
    linear-gradient(135deg, color-mix(in srgb, var(--p-c) 14%, transparent), rgba(16, 26, 48, 0.7) 70%);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1);
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease);
}
.pe-preset:hover:not(:disabled) {
  transform: translateY(-1.5px);
  border-color: color-mix(in srgb, var(--p-c) 75%, #fff);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.18),
    0 0 22px -4px color-mix(in srgb, var(--p-c) 55%, transparent);
}
.pe-preset.is-active {
  border-color: var(--p-c);
  background:
    linear-gradient(135deg, color-mix(in srgb, var(--p-c) 26%, transparent), rgba(18, 29, 53, 0.88) 78%);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.22),
    0 0 0 1px color-mix(in srgb, var(--p-c) 35%, transparent),
    0 0 26px -4px color-mix(in srgb, var(--p-c) 62%, transparent);
}
.pe-preset.is-highlighted {
  border-color: color-mix(in srgb, var(--p-c) 88%, #fff);
  background:
    linear-gradient(135deg, color-mix(in srgb, var(--p-c) 24%, transparent), rgba(18, 29, 53, 0.9) 76%);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.24),
    0 0 0 2px color-mix(in srgb, var(--p-c) 55%, transparent),
    0 0 28px -2px color-mix(in srgb, var(--p-c) 68%, transparent);
}
.pe-preset:disabled {
  opacity: 0.7;
  cursor: wait;
}
.pe-preset__icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  color: var(--p-c);
  background: color-mix(in srgb, var(--p-c) 16%, var(--bg-1));
  box-shadow:
    inset 0 0 0 1px color-mix(in srgb, var(--p-c) 48%, transparent),
    0 0 12px color-mix(in srgb, var(--p-c) 35%, transparent);
}
.pe-preset__body {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
}
.pe-preset__name {
  display: flex;
  align-items: center;
  gap: 5px;
  overflow: hidden;
  font-size: var(--fs-12);
  font-weight: 600;
  line-height: 17px;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pe-preset__check {
  flex-shrink: 0;
  color: var(--ok);
}
.pe-preset__tags {
  overflow: hidden;
  font-size: 12px;
  line-height: 16px;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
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
  color: var(--text-2);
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
  color: var(--text-2);
}
.pe__legend b { color: var(--text-1); }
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
  font-size: 12px;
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
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--text-2);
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
  font-size: 12px;
  color: var(--text-2);
}
</style>
