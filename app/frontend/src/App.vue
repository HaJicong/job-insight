<script setup lang="ts">
/** 根组件：Naive UI 深色主题 + 令牌覆盖、中文语言包、消息/对话框提供者。 */
import { NConfigProvider, NDialogProvider, NMessageProvider, NNotificationProvider, dateZhCN, zhCN } from 'naive-ui';
import { createNaiveOverrides, darkTheme } from '@/theme/naive';

const overrides = createNaiveOverrides();
</script>

<template>
  <n-config-provider :theme="darkTheme" :theme-overrides="overrides" :locale="zhCN" :date-locale="dateZhCN" inline-theme-disabled>
    <n-message-provider placement="top" :max="3">
      <n-notification-provider placement="bottom-right">
        <n-dialog-provider>
          <RouterView />
        </n-dialog-provider>
      </n-notification-provider>
    </n-message-provider>
  </n-config-provider>
</template>
