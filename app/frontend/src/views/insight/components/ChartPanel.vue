<script setup lang="ts">
/**
 * 洞察页图表卡：GlassCard + 底部沉降玻璃口径条（样本量、计算方式）+ 自动识别交互下钻微胶囊。
 * Props：title、subtitle、note（口径）、tone、error（加载失败时显示并提供重试）、drillable（可选显式覆盖）
 * 插槽：默认（图表）、#extra（右上角控件）
 * 事件：retry
 */
import { computed } from 'vue';
import { Info, RotateCw } from 'lucide-vue-next';
import { NButton } from 'naive-ui';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';

const props = withDefaults(
  defineProps<{
    title: string;
    subtitle?: string;
    note?: string;
    tone?: 'default' | 'brand' | 'violet' | 'gap' | 'ok' | 'risk';
    error?: string;
    drillable?: boolean;
  }>(),
  { subtitle: '', note: '', tone: 'default', error: '', drillable: undefined },
);
defineEmits<{ retry: [] }>();

/** 自动检测 note / subtitle 中的点击钻取提示（排除「雨点」「每点」等名词用法） */
const DRILL_HINT_RE = /点击|钻取|下钻|(?:^|[；;，,。、\s（(])点/;
const isDrillable = computed(
  () => !props.error && (props.drillable ?? (DRILL_HINT_RE.test(props.note) || DRILL_HINT_RE.test(props.subtitle))),
);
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
    <template v-if="note || isDrillable" #footer>
      <div class="chart-panel__note">
        <p v-if="note" class="chart-panel__note-text">
          <Info :size="13" class="chart-panel__note-icon shrink-0" />
          <span>{{ note }}</span>
        </p>
        <span v-if="isDrillable" class="chart-panel__drill">
          <i class="chart-panel__drill-dot" aria-hidden="true" />
          可点击图元下钻 ↗
        </span>
      </div>
    </template>
  </GlassCard>
</template>

<style scoped>
.chart-panel {
  height: 100%;
}
.chart-panel :deep(.glass-card__foot) {
  padding: 10px 22px 11px;
  border-top: 1px solid rgba(120, 160, 255, 0.12);
  background: linear-gradient(180deg, rgba(6, 11, 24, 0.34), rgba(5, 9, 19, 0.56));
  border-radius: 0 0 var(--radius-card) var(--radius-card);
}
.chart-panel__note {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px 14px;
}
.chart-panel__note-text {
  display: flex;
  flex: 1 1 260px;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  margin: 0;
  font-size: 12.5px;
  line-height: 19px;
  color: var(--text-2);
}
.chart-panel__note-icon {
  margin-top: 3px;
  color: rgba(130, 175, 255, 0.8);
}
.chart-panel__drill {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 6px;
  margin-left: auto;
  height: 22px;
  padding: 0 9px 0 8px;
  border-radius: 999px;
  border: 1px solid rgba(45, 212, 230, 0.32);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.11), rgba(124, 140, 255, 0.08));
  color: var(--brand);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.02em;
  line-height: 1;
  white-space: nowrap;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.12),
    0 0 12px rgba(45, 212, 230, 0.12);
}
.chart-panel__drill-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 7px var(--brand);
}
</style>
