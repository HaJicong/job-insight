<script setup lang="ts">
/**
 * 技能搜索选择器：从技能字典（stores/dims 缓存的 /api/skills/all）按名称过滤，选项前按技能大类着色。
 * Props：value（skillId；allowCreate 时也可能是自由文本）、placeholder、allowCreate（允许输入字典外的新写法，用于「补漏」）
 * 事件：update:value
 */
import { computed, h, onMounted } from 'vue';
import { NSelect, type SelectOption } from 'naive-ui';
import { useDimsStore } from '@/stores/dims';
import { colorOfL1 } from '@/theme/skillColors';

const props = withDefaults(
  defineProps<{ value?: string | null; placeholder?: string; allowCreate?: boolean; size?: 'small' | 'medium'; autofocus?: boolean }>(),
  { value: null, placeholder: '搜索技能…', allowCreate: false, size: 'medium', autofocus: false },
);
defineEmits<{ 'update:value': [value: string | null] }>();

const dims = useDimsStore();
onMounted(() => {
  void dims.loadSkills().catch(() => undefined);
});

const options = computed<SelectOption[]>(() =>
  dims.skills.map((s) => ({ label: s.skillName, value: s.skillId, l1: s.categoryL1, l1Cn: s.categoryL1Cn })),
);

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

const filter = (pattern: string, o: SelectOption) => String(o.label).toLowerCase().includes(pattern.trim().toLowerCase());
</script>

<template>
  <n-select
    :value="props.value"
    :options="options"
    :placeholder="placeholder"
    :render-label="renderLabel"
    :filter="filter"
    :tag="allowCreate"
    :size="size"
    :loading="!dims.skills.length"
    :autofocus="autofocus"
    filterable
    clearable
    @update:value="(v: string | null) => $emit('update:value', v)"
  />
</template>
