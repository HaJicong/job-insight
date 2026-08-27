<script setup lang="ts">
import { computed } from 'vue';
import { AlertTriangle } from 'lucide-vue-next';
import { mockFallbackNotices } from '@/stores/mockFallback';

const labels = computed(() => mockFallbackNotices.value.map((item) => item.label));
const reasonLabel = computed(() => {
  const hasFallback = mockFallbackNotices.value.some((item) => item.reason === 'api-fallback');
  return hasFallback ? '真实接口不可用，已按开关回落到模拟数据。' : '当前处于显式模拟数据模式。';
});
</script>

<template>
  <Teleport to="body">
    <div v-if="labels.length" class="mock-data-banner" role="status" aria-live="polite">
      <AlertTriangle :size="18" class="shrink-0" />
      <div class="min-w-0">
        <strong>模拟数据提示</strong>
        <span>{{ reasonLabel }}当前模块：{{ labels.join('、') }}。正式验收请设置 VITE_MOCK_FALLBACK=false。</span>
      </div>
    </div>
  </Teleport>
</template>
