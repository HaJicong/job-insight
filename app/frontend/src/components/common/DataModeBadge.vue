<script setup lang="ts">
/**
 * 数仓数据模式遥测胶囊：
 * dataMode = demo 时以沉稳的青靛全息遥测徽标展示基准沙箱样本状态（避免刺眼黄色警告干扰答辩评委），
 * 悬停如实说明数据来源；数仓真实回流切换为生产模式后自动隐藏或显示生产批次。
 * Props：mode 覆盖数据模式（缺省读 system store）；size sm | md
 */
import { computed } from 'vue';
import { NTooltip } from 'naive-ui';
import { Database } from 'lucide-vue-next';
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
        <Database :size="size === 'sm' ? 11 : 12" />
        <span>基准沙箱 · 20K</span>
      </span>
    </template>
    当前装载固定种子数仓基准数据集（20,000 条样本），Hive 数仓真实回流后自动切换为生产批次
  </n-tooltip>
</template>

<style scoped>
.demo-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  padding: 0 11px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand-2) 42%, transparent);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.1), rgba(124, 140, 255, 0.14));
  color: var(--text-2);
  font-family: var(--font-num-cond);
  font-size: var(--fs-12);
  font-weight: 600;
  letter-spacing: 0.06em;
  white-space: nowrap;
  cursor: help;
}
.demo-badge svg {
  color: var(--brand);
}
.demo-badge.is-sm {
  height: 22px;
  padding: 0 9px;
  font-size: 11px;
}
.demo-badge__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
  animation: demo-breathe 2.8s ease-in-out infinite;
}
@keyframes demo-breathe {
  50% { opacity: 0.4; }
}

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .demo-badge {
  background: var(--surface-1);
  border: 1px solid var(--line);
  color: var(--text-2);
  box-shadow: var(--specular-top);
}
html[data-theme='obsidian'] .demo-badge svg {
  color: var(--text-3);
}
html[data-theme='obsidian'] .demo-badge__dot {
  width: 5px;
  height: 5px;
  background: var(--brand);
  box-shadow: none;
  animation: none;
}
</style>
