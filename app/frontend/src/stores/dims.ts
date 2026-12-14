/** 维度与技能字典缓存：/api/market/dims 与 /api/skills/all 各拉一次，多页共享。 */
import { defineStore } from 'pinia';
import { computed, ref, shallowRef } from 'vue';
import { getDims } from '@/api/market';
import { listSkills } from '@/api/jobs';
import type { Dims, SkillLite } from '@/api/types';
import { colorOfL1, nameOfL1 } from '@/theme/skillColors';

export const useDimsStore = defineStore('dims', () => {
  const dims = shallowRef<Dims | null>(null);
  const skills = shallowRef<SkillLite[]>([]);
  const error = ref<string | null>(null);
  let dimsPending: Promise<Dims> | null = null;
  let skillsPending: Promise<SkillLite[]> | null = null;

  /** 加载维度（并发调用共享同一请求；失败后可重试） */
  function loadDims(): Promise<Dims> {
    if (dims.value) return Promise.resolve(dims.value);
    dimsPending ??= getDims()
      .then((d) => (dims.value = d))
      .catch((e: Error) => {
        error.value = e.message;
        dimsPending = null;
        throw e;
      });
    return dimsPending;
  }

  /** 加载全部技能（约数百到上千条，前端缓存用） */
  function loadSkills(): Promise<SkillLite[]> {
    if (skills.value.length) return Promise.resolve(skills.value);
    skillsPending ??= listSkills()
      .then((list) => (skills.value = list))
      .catch((e: Error) => {
        error.value = e.message;
        skillsPending = null;
        throw e;
      });
    return skillsPending;
  }

  const skillById = computed(() => new Map(skills.value.map((s) => [s.skillId, s])));
  const skillByName = computed(() => new Map(skills.value.map((s) => [s.skillName, s])));
  const categoryMap = computed(() => new Map((dims.value?.categories ?? []).map((c) => [c.code, c.cn])));
  const l1Map = computed(() => new Map((dims.value?.skillL1 ?? []).map((x) => [x.code, x])));

  /** 岗位类别编码 → 中文名 */
  const categoryName = (code?: string | null) => (code ? (categoryMap.value.get(code) ?? code) : '');
  /** 技能大类编码 → 中文名（后端优先，静态表兜底） */
  const l1Name = (code?: string | null) => (code && l1Map.value.get(code)?.cn) || nameOfL1(code);
  /** 技能大类编码 → 颜色（统一用 tokens.css，与后端色板同值） */
  const l1Color = (code?: string | null) => colorOfL1(code);

  return { dims, skills, error, loadDims, loadSkills, skillById, skillByName, categoryName, l1Name, l1Color };
});
