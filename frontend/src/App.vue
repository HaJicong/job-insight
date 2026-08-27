<script setup lang="ts">
import { dateZhCN, zhCN } from 'naive-ui';
import MockDataBanner from '@/components/common/MockDataBanner.vue';
import ClickSpark from '@/components/effects/ClickSpark.vue';
import { useThemeStore } from '@/stores/theme';

const themeStore = useThemeStore();
</script>

<template>
  <n-config-provider
    :theme="themeStore.naiveTheme"
    :theme-overrides="themeStore.themeOverrides"
    :locale="zhCN"
    :date-locale="dateZhCN"
  >
    <n-message-provider placement="top-right">
      <n-dialog-provider>
        <n-loading-bar-provider>
          <ClickSpark color="#ff4fb8">
            <MockDataBanner />
            <router-view />
          </ClickSpark>
        </n-loading-bar-provider>
      </n-dialog-provider>
    </n-message-provider>
  </n-config-provider>
</template>
