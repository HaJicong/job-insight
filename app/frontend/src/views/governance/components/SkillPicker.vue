<script setup lang="ts">
/**
 * 技能搜索选择器：从技能字典（stores/dims 缓存的 /api/skills/all）按名称本地远程过滤（上限 60 项），选项前按技能大类着色。
 * Props：value（skillId；allowCreate 时也可能是自由文本）、placeholder、allowCreate（允许输入字典外的新写法，用于「补漏」）
 * 事件：update:value
 */
import { computed, h, onMounted, ref, watch } from 'vue';
import { NSelect, type SelectOption } from 'naive-ui';
import type { SkillLite } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { colorOfL1 } from '@/theme/skillColors';

const MAX_OPTIONS = 60;

const props = withDefaults(
  defineProps<{ value?: string | null; placeholder?: string; allowCreate?: boolean; size?: 'small' | 'medium'; autofocus?: boolean }>(),
  { value: null, placeholder: '搜索技能…', allowCreate: false, size: 'medium', autofocus: false },
);
defineEmits<{ 'update:value': [value: string | null] }>();

const dims = useDimsStore();
const query = ref('');

onMounted(() => {
  void dims.loadSkills().catch(() => undefined);
});

watch(
  () => props.value,
  () => {
    query.value = '';
  },
);

function toOption(s: SkillLite): SelectOption {
  return { label: s.skillName, value: s.skillId, l1: s.categoryL1, l1Cn: s.categoryL1Cn };
}

const options = computed<SelectOption[]>(() => {
  const raw = query.value.trim();
  const needle = raw.toLowerCase();
  const list: SelectOption[] = [];
  let hasSelected = !props.value;

  for (const s of dims.skills) {
    if (!needle || s.skillName.toLowerCase().includes(needle)) {
      list.push(toOption(s));
      if (s.skillId === props.value) hasSelected = true;
      if (list.length >= MAX_OPTIONS) break;
    }
  }

  if (!needle && props.value && !hasSelected) {
    const selected = dims.skillById.get(props.value);
    const opt = selected ? toOption(selected) : props.allowCreate ? { label: props.value, value: props.value } : null;
    if (opt) {
      if (list.length >= MAX_OPTIONS) list.pop();
      list.unshift(opt);
    }
  }

  if (props.allowCreate && raw && !dims.skillById.has(raw) && !dims.skillByName.has(raw)) {
    list.unshift({ label: raw, value: raw });
  }

  return list;
});

function renderLabel(o: SelectOption) {
  const known = typeof o.value === 'string' && dims.skillById.has(o.value);
  return h('span', { style: 'display:inline-flex;align-items:center;gap:8px' }, [
    h('i', {
      style: `width:7px;height:7px;border-radius:50%;flex-shrink:0;background:${colorOfL1(known ? (o.l1 as string) : null)};box-shadow:0 0 6px ${colorOfL1(known ? (o.l1 as string) : null)}`,
    }),
    h('span', String(o.label)),
    h('small', { style: 'color:var(--text-3)' }, known ? String(o.l1Cn ?? '') : '字典外新写法'),
  ]);
}
</script>

<template>
  <n-select
    :value="props.value"
    :options="options"
    :placeholder="placeholder"
    :render-label="renderLabel"
    :size="size"
    :loading="!dims.skills.length"
    :autofocus="autofocus"
    filterable
    remote
    clearable
    @search="(q: string) => (query = q)"
    @update:show="(open: boolean) => { if (!open) query = ''; }"
    @update:value="(v: string | null) => $emit('update:value', v)"
  />
</template>
