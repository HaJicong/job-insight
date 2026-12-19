<script setup lang="ts">
/**
 * 空状态：罗盘图标 + 标题 + 说明 + 下一步操作（默认插槽放按钮）。
 * Props：title（默认「暂无数据」）、description、icon（lucide 组件，可替换默认罗盘）、compact（小尺寸）
 */
import type { Component } from 'vue';
import { Compass } from 'lucide-vue-next';

withDefaults(defineProps<{ title?: string; description?: string; icon?: Component; compact?: boolean }>(), {
  title: '暂无数据',
  description: '',
  icon: () => Compass,
  compact: false,
});
</script>

<template>
  <div class="empty" :class="{ 'is-compact': compact }" role="status">
    <div class="empty__icon">
      <span class="empty__orbit" />
      <component :is="icon" :size="compact ? 20 : 26" :stroke-width="1.6" />
    </div>
    <p class="empty__title">{{ title }}</p>
    <p v-if="description" class="empty__desc">{{ description }}</p>
    <div v-if="$slots.default" class="empty__actions"><slot /></div>
  </div>
</template>

<style scoped>
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 40px 16px;
  text-align: center;
}
.empty.is-compact { padding: 20px 12px; }
.empty__icon {
  position: relative;
  display: grid;
  place-items: center;
  width: 64px;
  height: 64px;
  margin-bottom: 8px;
  border-radius: 50%;
  color: var(--brand);
  background: radial-gradient(circle, rgba(45, 212, 230, 0.14), transparent 70%);
}
.is-compact .empty__icon { width: 44px; height: 44px; margin-bottom: 4px; }
.empty__orbit {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  border: 1px dashed var(--line-strong);
  animation: orbit 18s linear infinite;
}
.empty__title {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.empty__desc {
  margin: 0;
  max-width: 360px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.empty__actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}
@keyframes orbit {
  to { transform: rotate(360deg); }
}

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .empty__icon {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  box-shadow: var(--specular-top);
  color: var(--text-2);
}
html[data-theme='obsidian'] .is-compact .empty__icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
}
html[data-theme='obsidian'] .empty__orbit {
  display: none;
  animation: none;
}
</style>
