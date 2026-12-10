<script setup lang="ts">
/**
 * 洞察页图表卡：GlassCard + 底部一行口径说明（样本量、计算方式）。
 * Props：title、subtitle、note（口径）、tone、error（加载失败时显示并提供重试）
 * 插槽：默认（图表）、#extra（右上角控件）
 * 事件：retry
 */
import { Info, RotateCw } from 'lucide-vue-next';
import { NButton } from 'naive-ui';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';

withDefaults(
  defineProps<{ title: string; subtitle?: string; note?: string; tone?: 'default' | 'brand' | 'violet' | 'gap'; error?: string }>(),
  { subtitle: '', note: '', tone: 'default', error: '' },
);
defineEmits<{ retry: [] }>();
</script>

<template>
  <GlassCard :title="title" :subtitle="subtitle" :tone="tone" class="chart-panel">
    <template v-if="$slots.extra" #extra><slot name="extra" /></template>
    <EmptyState v-if="error" compact title="数据加载失败" :description="error">
      <n-button size="small" secondary @click="$emit('retry')">
        <template #icon><RotateCw :size="14" /></template>
        重试
      </n-button>
    </EmptyState>
    <slot v-else />
    <template v-if="note" #footer>
      <p class="chart-panel__note"><Info :size="13" class="shrink-0" /><span>{{ note }}</span></p>
    </template>
  </GlassCard>
</template>

<style scoped>
.chart-panel {
  height: 100%;
}
.chart-panel :deep(.glass-card__foot) {
  padding: 10px 24px 12px;
}
.chart-panel__note {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  font-size: var(--fs-12);
  line-height: 18px;
  color: var(--text-3);
}
.chart-panel__note svg {
  margin-top: 2px;
}
</style>
