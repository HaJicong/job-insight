<script setup lang="ts">
/**
 * 顶栏全局技能搜索：调用 /api/skills/suggest，选中后跳 /app/insight?skill=<skillId>。
 * 快捷键 / 聚焦（Ctrl/⌘ + K 已升级为全站答辩领航面板）。
 */
import { computed, h, ref } from 'vue';
import { useRouter } from 'vue-router';
import { NSelect, type SelectOption } from 'naive-ui';
import { onKeyStroke, useDebounceFn, useMediaQuery } from '@vueuse/core';
import { Search } from 'lucide-vue-next';
import { suggestSkills } from '@/api/jobs';
import { colorOfL1 } from '@/theme/skillColors';
import { commandPaletteOpen } from '@/utils/commandPalette';
import { isObsidian } from '@/theme/mode';

const router = useRouter();
const select = ref<InstanceType<typeof NSelect> | null>(null);
const options = ref<SelectOption[]>([]);
const loading = ref(false);
const focused = ref(false);
let seq = 0;

const showKbd = useMediaQuery('(min-width: 1601px)');

// 给左侧放大镜留位置；宽屏展示 / 快捷键徽标时同步预留右侧间距
const selectTheme = computed(() => {
  const pad = {
    paddingSingle: showKbd.value ? '0 34px 0 34px' : '0 12px 0 34px',
  };
  if (!isObsidian.value) {
    return { peers: { InternalSelection: pad } };
  }
  return {
    peers: {
      InternalSelection: {
        ...pad,
        heightMedium: '32px',
        borderRadius: '8px',
        color: 'var(--surface-1)',
        colorActive: 'var(--surface-sunken)',
        border: '1px solid var(--line)',
        borderHover: '1px solid var(--line-strong)',
        borderFocus: '1px solid rgba(45, 212, 230, 0.62)',
        borderActive: '1px solid rgba(45, 212, 230, 0.62)',
        boxShadowFocus: '0 0 0 2px rgba(45, 212, 230, 0.14)',
        boxShadowActive: '0 0 0 2px rgba(45, 212, 230, 0.14)',
      },
    },
  };
});

const search = useDebounceFn(async (q: string) => {
  const query = q.trim();
  if (!query) {
    options.value = [];
    return;
  }
  const id = ++seq;
  loading.value = true;
  try {
    const list = await suggestSkills(query, 10);
    if (id !== seq) return;
    options.value = list.map((s) => ({ label: s.skillName, value: s.skillId, l1: s.categoryL1, l1Cn: s.categoryL1Cn }));
  } catch {
    if (id === seq) options.value = [];
  } finally {
    if (id === seq) loading.value = false;
  }
}, 200);

function renderLabel(option: SelectOption) {
  return h('span', { class: 'skill-opt' }, [
    h('i', { class: 'skill-opt__dot', style: { background: colorOfL1(option.l1 as string) } }),
    h('span', { class: 'skill-opt__name' }, option.label as string),
    option.l1Cn ? h('span', { class: 'skill-opt__l1' }, option.l1Cn as string) : null,
  ]);
}

function onPick(skillId: string | null) {
  if (!skillId) return;
  options.value = [];
  void router.push({ path: '/app/insight', query: { skill: skillId } });
}

onKeyStroke('/', (e) => {
  if (commandPaletteOpen.value) return;
  if (document.querySelector('.n-modal-mask, .n-drawer-mask')) return;
  if (e.ctrlKey || e.metaKey || e.altKey) return;
  const el = e.target as HTMLElement | null;
  if (el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.isContentEditable)) return;
  e.preventDefault();
  select.value?.focusInput();
});
</script>

<template>
  <div class="global-search" title="搜索技能，如 Spark、大模型（按 / 快速聚焦）">
    <Search :size="15" class="global-search__icon" />
    <n-select
      ref="select"
      :value="null"
      :options="options"
      :loading="loading"
      :render-label="renderLabel"
      :show-arrow="false"
      filterable
      remote
      clearable
      placeholder="搜索技能"
      :input-props="{ 'aria-label': '搜索技能，如 Spark、大模型' }"
      :consistent-menu-width="false"
      :theme-overrides="selectTheme"
      @search="search"
      @update:value="onPick"
      @focus="focused = true"
      @blur="focused = false"
    />
    <kbd v-if="!focused && showKbd" class="global-search__kbd">/</kbd>
  </div>
</template>

<style scoped>
.global-search {
  position: relative;
}
.global-search__icon {
  position: absolute;
  left: 12px;
  top: 50%;
  z-index: 1;
  transform: translateY(-50%);
  color: var(--text-3);
  pointer-events: none;
}
.global-search__kbd {
  position: absolute;
  right: 10px;
  top: 50%;
  transform: translateY(-50%);
  padding: 1px 6px;
  border: 1px solid var(--line-strong);
  border-radius: 5px;
  font-family: var(--font-num);
  font-size: 11px;
  color: var(--text-3);
  pointer-events: none;
}
@media (max-width: 1600px) {
  .global-search__kbd { display: none; }
}

/* ========== Round 4: Obsidian GlobalSkillSearch Overrides ========== */
html[data-theme='obsidian'] .global-search :deep(.n-base-selection) {
  min-height: 32px;
  height: 32px;
  border-radius: 8px;
}
html[data-theme='obsidian'] .global-search__kbd {
  right: 7px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 19px;
  height: 19px;
  padding: 0 5px;
  border: 1px solid var(--line-strong);
  border-radius: 4px;
  background: var(--surface-sunken);
  box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.08);
  font-family: var(--font-mono);
  font-size: 10.5px;
  font-weight: 500;
  line-height: 1;
  color: var(--text-3);
}
@media (max-width: 1600px) {
  html[data-theme='obsidian'] .global-search__kbd { display: none; }
}
</style>

<style>
.skill-opt {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 220px;
}
.skill-opt__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}
.skill-opt__name {
  color: var(--text-1);
}
.skill-opt__l1 {
  margin-left: auto;
  font-size: var(--fs-12);
  color: var(--text-3);
}
</style>
