<script setup lang="ts">
const props = withDefaults(
  defineProps<{
    status: 'success' | 'running' | 'failed' | 'pending' | 'missing' | 'active' | 'disabled' | 'warning';
    label?: string;
  }>(),
  {
    label: '',
  },
);

const labels: Record<typeof props.status, string> = {
  success: '成功',
  running: '运行中',
  failed: '失败',
  pending: '等待',
  missing: '缺日志',
  active: '启用',
  disabled: '禁用',
  warning: '预警',
};
</script>

<template>
  <span class="inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs font-medium" :class="{
    'border-emerald-400/30 bg-emerald-400/10 text-emerald-300': status === 'success' || status === 'active',
    'border-cyan-400/30 bg-cyan-400/10 text-cyan-300': status === 'running',
    'border-rose-400/30 bg-rose-400/10 text-rose-300': status === 'failed' || status === 'disabled',
    'border-slate-400/30 bg-slate-400/10 text-slate-300': status === 'pending',
    'border-amber-400/30 bg-amber-400/10 text-amber-300': status === 'warning' || status === 'missing',
  }">
    <span class="h-1.5 w-1.5 rounded-full bg-current"></span>
    {{ label || labels[status] }}
  </span>
</template>
