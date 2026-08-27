<script setup lang="ts">
import { AlertTriangle, RefreshCw } from 'lucide-vue-next';

defineProps<{
  message: string;
}>();

const emit = defineEmits<{
  retry: [];
}>();
</script>

<template>
  <div v-if="message" class="mb-5 flex items-center justify-between gap-4 rounded-lg border border-rose-400/25 bg-rose-400/10 px-4 py-3 text-rose-200">
    <div class="flex min-w-0 items-center gap-3">
      <AlertTriangle :size="18" class="shrink-0" />
      <p class="truncate text-sm">{{ message }}</p>
    </div>
    <n-button size="small" tertiary type="error" @click="emit('retry')">
      <template #icon>
        <RefreshCw :size="14" />
      </template>
      重试
    </n-button>
  </div>
</template>
