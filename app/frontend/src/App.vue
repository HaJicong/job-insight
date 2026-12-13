<script setup lang="ts">
/** 根组件：Naive UI 深色主题 + 令牌覆盖、中文语言包、消息/对话框提供者 + 全站 Ctrl+K 答辩领航面板。 */
import { computed } from 'vue';
import { NConfigProvider, NDialogProvider, NMessageProvider, NNotificationProvider, dateZhCN, zhCN } from 'naive-ui';
import CommandPalette from '@/components/layout/CommandPalette.vue';
import { createNaiveOverrides, darkTheme } from '@/theme/naive';
import { themeMode } from '@/theme/mode';
import { commandPaletteOpen } from '@/utils/commandPalette';

const overrides = computed(() => createNaiveOverrides(themeMode.value));
</script>

<template>
  <n-config-provider :theme="darkTheme" :theme-overrides="overrides" :locale="zhCN" :date-locale="dateZhCN" inline-theme-disabled>
    <n-message-provider placement="top" :max="3">
      <n-notification-provider placement="bottom-right">
        <n-dialog-provider>
          <RouterView />
          <CommandPalette v-model:show="commandPaletteOpen" />
        </n-dialog-provider>
      </n-notification-provider>
    </n-message-provider>
  </n-config-provider>
</template>
