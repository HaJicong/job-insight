<script setup lang="ts">
/**
 * 统一 Obsidian 分段控制栏（SegmentedRail）：
 * - md（46px）：页面级多工位/多视角切换条（支持可选 sticky 吸顶、编号 code、图标 icon、计数 badge 与悬停预加载）
 * - sm（34px）：卡片内轻量化视图/筛选切换条
 * 键盘支持 ArrowLeft / ArrowRight / Home / End，完整兼容 Obsidian 与 ?theme=r3 双主题。
 */
import { nextTick, ref, type Component } from 'vue';

export interface SegmentedTabItem {
  key: string;
  label: string;
  code?: string;
  icon?: Component;
  badge?: string | number;
  title?: string;
  disabled?: boolean;
}

const props = withDefaults(
  defineProps<{
    modelValue: string;
    items: readonly SegmentedTabItem[];
    size?: 'md' | 'sm';
    sticky?: boolean;
    maxWidth?: string;
    idPrefix?: string;
    panelPrefix?: string;
    ariaLabel?: string;
  }>(),
  {
    size: 'md',
    sticky: false,
    maxWidth: undefined,
    idPrefix: undefined,
    panelPrefix: undefined,
    ariaLabel: '视图切换',
  },
);

const emit = defineEmits<{
  'update:modelValue': [key: string];
  prefetch: [key: string];
}>();

const railRef = ref<HTMLElement | null>(null);

function select(item: SegmentedTabItem) {
  if (item.disabled || item.key === props.modelValue) return;
  emit('update:modelValue', item.key);
}

function focusIndex(rawIndex: number, dir: 1 | -1 = 1) {
  const enabled = props.items.map((item, idx) => ({ item, idx })).filter((x) => !x.item.disabled);
  if (!enabled.length) return;
  const n = props.items.length;
  let idx = ((rawIndex % n) + n) % n;
  for (let step = 0; step < n; step++) {
    const candidate = props.items[idx];
    if (candidate && !candidate.disabled) {
      emit('update:modelValue', candidate.key);
      void nextTick(() => {
        const btns = railRef.value?.querySelectorAll<HTMLButtonElement>('[role="tab"]');
        btns?.[idx]?.focus();
      });
      return;
    }
    idx = (idx + dir + n) % n;
  }
}

function onKeydown(e: KeyboardEvent, idx: number) {
  const n = props.items.length;
  if (n <= 1) return;
  if (e.key === 'ArrowRight') {
    e.preventDefault();
    focusIndex(idx + 1, 1);
  } else if (e.key === 'ArrowLeft') {
    e.preventDefault();
    focusIndex(idx - 1, -1);
  } else if (e.key === 'Home') {
    e.preventDefault();
    focusIndex(0, 1);
  } else if (e.key === 'End') {
    e.preventDefault();
    focusIndex(n - 1, -1);
  }
}
</script>

<template>
  <nav class="sr-deck" :class="[`is-${size}`, { 'is-sticky': sticky }]" :aria-label="ariaLabel">
    <div
      ref="railRef"
      class="sr-rail"
      role="tablist"
      :aria-label="ariaLabel"
      :style="[
        size === 'md' ? { gridTemplateColumns: `repeat(${Math.max(items.length, 1)}, minmax(0, 1fr))` } : undefined,
        maxWidth ? { maxWidth } : undefined,
      ]"
    >
      <button
        v-for="(item, idx) in items"
        :id="idPrefix ? `${idPrefix}-${item.key}` : undefined"
        :key="item.key"
        type="button"
        role="tab"
        class="sr-tab"
        :class="{ 'is-active': modelValue === item.key }"
        :aria-selected="modelValue === item.key"
        :aria-controls="panelPrefix ? `${panelPrefix}-${item.key}` : undefined"
        :tabindex="modelValue === item.key ? 0 : -1"
        :disabled="item.disabled"
        :title="item.title"
        @click="select(item)"
        @pointerenter="!item.disabled && emit('prefetch', item.key)"
        @focus="!item.disabled && emit('prefetch', item.key)"
        @keydown="onKeydown($event, idx)"
      >
        <span v-if="item.code" class="sr-tab__code">{{ item.code }}</span>
        <component
          :is="item.icon"
          v-if="item.icon"
          :size="size === 'sm' ? 13 : 15"
          :stroke-width="1.85"
          class="sr-tab__icon"
          aria-hidden="true"
        />
        <span class="sr-tab__label">{{ item.label }}</span>
        <span v-if="item.badge !== undefined && item.badge !== null" class="sr-tab__badge num-cond">{{ item.badge }}</span>
      </button>
    </div>
  </nav>
</template>

<style scoped>
.sr-deck {
  min-width: 0;
}
.sr-deck.is-sticky {
  position: sticky;
  top: var(--topbar-h);
  z-index: 6;
  margin: -4px 0 0;
  padding: 4px 0 6px;
  background: linear-gradient(180deg, color-mix(in srgb, var(--bg-0) 94%, transparent) 78%, transparent);
  -webkit-backdrop-filter: blur(8px);
  backdrop-filter: blur(8px);
}
html[data-theme='obsidian'] .sr-deck.is-sticky {
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}

.sr-rail {
  display: grid;
  gap: 4px;
  padding: 4px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.sr-deck.is-sm .sr-rail {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-ctl);
}

.sr-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  min-width: 0;
  height: 36px;
  padding: 0 12px;
  border: 1px solid transparent;
  border-radius: var(--radius-ctl);
  background: transparent;
  color: var(--text-2);
  font-size: var(--fs-14);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.sr-deck.is-sm .sr-tab {
  gap: 5px;
  height: 26px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-12);
}

.sr-tab::after {
  content: '';
  position: absolute;
  left: 14px;
  right: 14px;
  bottom: 0;
  height: 2px;
  border-radius: 999px;
  background: var(--brand);
  opacity: 0;
  transform: scaleX(0.45);
  transition:
    opacity var(--dur-1) var(--ease),
    transform var(--dur-2) var(--ease);
  pointer-events: none;
}
.sr-deck.is-sm .sr-tab::after {
  left: 10px;
  right: 10px;
  height: 1.5px;
}

.sr-tab:hover:not(:disabled) {
  color: var(--text-1);
  background: color-mix(in srgb, var(--surface-2, var(--bg-2)) 55%, transparent);
}
.sr-tab:focus-visible {
  outline: 2px solid rgba(45, 212, 230, 0.72);
  outline-offset: -2px;
}
.sr-tab:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.sr-tab.is-active {
  background: var(--surface-2, var(--bg-2));
  border-color: var(--line);
  color: var(--text-1);
  font-weight: 600;
  box-shadow: var(--specular-top);
}
.sr-tab.is-active::after {
  opacity: 1;
  transform: scaleX(1);
}

.sr-tab__code {
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.sr-tab:hover:not(:disabled) .sr-tab__code,
.sr-tab.is-active .sr-tab__code {
  color: var(--brand);
}

.sr-tab__icon {
  flex-shrink: 0;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.sr-tab:hover:not(:disabled) .sr-tab__icon,
.sr-tab.is-active .sr-tab__icon {
  color: var(--brand);
}

.sr-tab__label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sr-tab__badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-3);
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.sr-tab.is-active .sr-tab__badge {
  border-color: color-mix(in srgb, var(--brand) 36%, var(--line));
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 12%, transparent));
  color: var(--brand);
}

@media (max-width: 1024px) {
  .sr-deck.is-sticky {
    position: relative;
    top: auto;
    margin: 0;
    padding: 0;
    background: none;
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }
  .sr-deck.is-md .sr-rail {
    display: flex;
    max-width: none !important;
    overflow-x: auto;
    scrollbar-width: none;
  }
  .sr-deck.is-md .sr-rail::-webkit-scrollbar {
    display: none;
  }
  .sr-deck.is-md .sr-tab {
    flex: 0 0 auto;
    padding: 0 14px;
  }
}
</style>
