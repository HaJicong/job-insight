<script setup lang="ts">
import { Inbox } from 'lucide-vue-next';

withDefaults(
  defineProps<{
    title?: string;
    description?: string;
  }>(),
  {
    title: '暂无数据',
    description: '当前筛选条件没有可展示的结果。',
  },
);
</script>

<template>
  <div class="flex min-h-48 flex-col items-center justify-center rounded-lg border border-dashed border-slate-400/20 bg-slate-400/5 p-8 text-center">
    <Inbox :size="34" class="text-muted" />
    <p class="mt-3 text-sm font-medium text-secondary">{{ title }}</p>
    <p class="mt-1 text-xs text-muted">{{ description }}</p>
  </div>
</template>
