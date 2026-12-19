<script setup lang="ts">
/**
 * 技能芯片：按技能大类着色（全站同一大类永远同一颜色）。
 * Props：
 * - name     技能名
 * - l1       技能大类编码（决定颜色）；也可直接给 color
 * - color    覆盖颜色
 * - status   neutral 中性 | have 已具备（实心 + ✓）| missing 缺口（琥珀虚线）| new 新技能（灰 + 「新」）
 * - level    required 必备（左侧实心标记）| preferred 加分
 * - size     sm | md
 * - clickable 可点击（渲染为 button，发出 click）
 * - active   选中高亮
 * - suffix   右侧附加文本（如「+412」）
 */
import { computed } from 'vue';
import { Check, Plus, Sparkles } from 'lucide-vue-next';
import { colorOfL1 } from '@/theme/skillColors';

const props = withDefaults(
  defineProps<{
    name: string;
    l1?: string | null;
    color?: string;
    status?: 'neutral' | 'have' | 'missing' | 'new';
    level?: 'required' | 'preferred';
    size?: 'sm' | 'md';
    clickable?: boolean;
    active?: boolean;
    suffix?: string;
  }>(),
  { l1: null, color: '', status: 'neutral', level: undefined, size: 'md', clickable: false, active: false, suffix: '' },
);
defineEmits<{ click: [MouseEvent] }>();

const chipColor = computed(() => (props.status === 'new' ? colorOfL1(null) : props.color || colorOfL1(props.l1)));
const title = computed(() => {
  const parts = [props.name];
  if (props.level) parts.push(props.level === 'required' ? '必备' : '加分');
  if (props.status === 'have') parts.push('已具备');
  if (props.status === 'missing') parts.push('缺口');
  if (props.status === 'new') parts.push('字典未收录');
  return parts.join(' · ');
});
</script>

<template>
  <component
    :is="clickable ? 'button' : 'span'"
    :type="clickable ? 'button' : undefined"
    class="chip"
    :class="[`is-${status}`, `is-${size}`, { 'is-clickable': clickable, 'is-active': active, 'is-required': level === 'required' }]"
    :style="{ '--chip': chipColor }"
    :title="title"
    @click="clickable && $emit('click', $event)"
  >
    <Check v-if="status === 'have'" class="chip__icon" :size="12" :stroke-width="3" />
    <Plus v-else-if="status === 'missing'" class="chip__icon" :size="12" :stroke-width="3" />
    <Sparkles v-else-if="status === 'new'" class="chip__icon" :size="12" />
    <i v-else class="chip__dot" />
    <span class="chip__name">{{ name }}</span>
    <span v-if="status === 'new'" class="chip__tag">新</span>
    <span v-if="suffix" class="chip__suffix num">{{ suffix }}</span>
  </component>
</template>

<style scoped>
.chip {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  height: 28px;
  padding: 0 10px;
  border: 1px solid color-mix(in srgb, var(--chip) 40%, transparent);
  border-radius: 999px;
  background: color-mix(in srgb, var(--chip) 10%, transparent);
  color: var(--text-1);
  font-size: var(--fs-12);
  line-height: 1;
  white-space: nowrap;
  transition:
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease),
    transform var(--dur-1) var(--ease);
}
.chip.is-sm { height: 22px; padding: 0 8px; gap: 4px; }
.chip__dot {
  width: 6px;
  height: 6px;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--chip);
  box-shadow: 0 0 8px var(--chip);
}
.chip__icon { flex-shrink: 0; color: var(--chip); }
.chip__name { overflow: hidden; text-overflow: ellipsis; }
.chip.is-required::before {
  content: '';
  position: absolute;
  left: 3px;
  top: 50%;
  width: 3px;
  height: 12px;
  border-radius: 2px;
  transform: translateY(-50%);
  background: var(--chip);
}
.chip.is-required { padding-left: 12px; }
/* 已具备：实心着色 */
.chip.is-have {
  background: color-mix(in srgb, var(--chip) 24%, transparent);
  border-color: color-mix(in srgb, var(--chip) 65%, transparent);
}
/* 缺口：琥珀虚线描边 */
.chip.is-missing {
  border-style: dashed;
  border-color: color-mix(in srgb, var(--gap) 70%, transparent);
  background: color-mix(in srgb, var(--gap) 8%, transparent);
}
.chip.is-missing .chip__icon { color: var(--gap); }
/* 新技能：灰色 */
.chip.is-new {
  color: var(--text-2);
  border-style: dashed;
}
.chip__tag {
  padding: 1px 4px;
  border-radius: 4px;
  font-size: 10px;
  color: var(--bg-0);
  background: var(--text-2);
}
.chip__suffix {
  margin-left: 2px;
  font-weight: 600;
  color: var(--ok);
}
.chip.is-clickable { cursor: pointer; }
.chip.is-clickable:hover,
.chip.is-active {
  border-color: var(--chip);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--chip) 40%, transparent), 0 0 16px color-mix(in srgb, var(--chip) 35%, transparent);
}
.chip.is-clickable:active { transform: scale(0.97); }

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .chip {
  border-color: color-mix(in srgb, var(--chip) 24%, transparent);
  background: color-mix(in srgb, var(--chip) 8%, transparent);
}
html[data-theme='obsidian'] .chip__dot {
  box-shadow: none;
}
html[data-theme='obsidian'] .chip.is-have {
  background: color-mix(in srgb, var(--chip) 16%, transparent);
  border-color: color-mix(in srgb, var(--chip) 46%, transparent);
}
html[data-theme='obsidian'] .chip.is-missing {
  border-color: color-mix(in srgb, var(--gap) 48%, transparent);
  background: color-mix(in srgb, var(--gap) 8%, transparent);
}
html[data-theme='obsidian'] .chip.is-clickable:hover,
html[data-theme='obsidian'] .chip.is-active {
  border-color: color-mix(in srgb, var(--chip) 72%, transparent);
  background: color-mix(in srgb, var(--chip) 14%, transparent);
  box-shadow: none;
}
</style>
