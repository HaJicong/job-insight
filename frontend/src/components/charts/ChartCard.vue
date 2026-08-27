<script setup lang="ts">
import { RefreshCw } from 'lucide-vue-next';
import GlowBorderCard from '@/components/effects/GlowBorderCard.vue';

withDefaults(
  defineProps<{
    title: string;
    subtitle?: string;
    loading?: boolean;
  }>(),
  {
    subtitle: '',
    loading: false,
  },
);

const emit = defineEmits<{
  refresh: [];
}>();
</script>

<template>
  <GlowBorderCard tone="slate">
    <section class="glass-panel card-hover chart-card-enhanced flex h-full min-w-0 flex-col rounded-lg p-5" :data-loading="loading">
      <div class="mb-4 flex items-start justify-between gap-4">
        <div class="min-w-0">
          <h2 class="break-words text-lg font-semibold text-primary">{{ title }}</h2>
          <p v-if="subtitle" class="mt-1 break-words text-xs leading-5 text-muted">{{ subtitle }}</p>
        </div>
        <n-button class="glass-chip" quaternary circle size="small" :loading="loading" @click="emit('refresh')">
          <template #icon>
            <RefreshCw :size="15" />
          </template>
        </n-button>
      </div>
      <div class="premium-divider mb-4"></div>
      <slot />
    </section>
  </GlowBorderCard>
</template>
