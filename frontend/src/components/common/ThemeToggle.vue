<script setup lang="ts">
import { Moon, Sun } from 'lucide-vue-next';
import { useThemeStore } from '@/stores/theme';

const themeStore = useThemeStore();
</script>

<template>
  <n-button circle secondary class="!h-9 !w-9" :title="themeStore.isDark ? '切换亮色主题' : '切换暗色主题'" :aria-label="themeStore.isDark ? '切换亮色主题' : '切换暗色主题'" @click="themeStore.toggleTheme">
    <template #icon>
      <Sun v-if="themeStore.isDark" :size="17" />
      <Moon v-else :size="17" />
    </template>
  </n-button>
</template>
