<script setup lang="ts">
/**
 * 「演示数据」角标：dataMode = demo 时显示（醒目但不刺眼），悬停说明数据来源；其他模式不渲染。
 * Props：mode 覆盖数据模式（缺省读 system store）；size sm | md
 */
import { computed } from 'vue';
import { NTooltip } from 'naive-ui';
import type { DataMode } from '@/api/types';
import { useSystemStore } from '@/stores/system';

const props = withDefaults(defineProps<{ mode?: DataMode | null; size?: 'sm' | 'md' }>(), { mode: undefined, size: 'md' });
const system = useSystemStore();
const visible = computed(() => (props.mode === undefined ? system.dataMode : props.mode) === 'demo');
</script>

<template>
  <n-tooltip v-if="visible" placement="bottom">
    <template #trigger>
      <span class="demo-badge" :class="`is-${size}`" tabindex="0">
        <i class="demo-badge__dot" />
        演示数据
      </span>
    </template>
    虚拟演示数据，数仓真实回流后自动替换
  </n-tooltip>
</template>

<style scoped>
.demo-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: color-mix(in srgb, var(--gap) 10%, transparent);
  color: var(--gap);
  font-size: var(--fs-12);
  font-weight: 600;
  letter-spacing: 0.06em;
  white-space: nowrap;
  cursor: help;
}
.demo-badge.is-sm { height: 22px; padding: 0 8px; font-size: 11px; }
.demo-badge__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--gap);
  box-shadow: 0 0 8px var(--gap);
  animation: demo-breathe 2.4s ease-in-out infinite;
}
@keyframes demo-breathe {
  50% { opacity: 0.35; }
}
</style>
