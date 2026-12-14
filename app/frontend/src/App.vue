<script setup lang="ts">
/** 根组件：Naive UI 深色主题 + 令牌覆盖、中文语言包、消息/对话框提供者 + 按需加载的全站 Ctrl+K 答辩领航面板。 */
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch, type VNode } from 'vue';
import { NConfigProvider, NDialogProvider, NMessageProvider, zhCN } from 'naive-ui';
import { createNaiveOverrides, darkTheme } from '@/theme/naive';
import { themeMode } from '@/theme/mode';
import { commandPaletteOpen, openCommandPalette } from '@/utils/commandPalette';

let loadedPaletteComp: unknown = null;
const CommandPalette = defineAsyncComponent(async () => {
  const mod = await import('@/components/layout/CommandPalette.vue');
  loadedPaletteComp = mod.default;
  return mod;
});

const overrides = computed(() => createNaiveOverrides(themeMode.value));
const paletteLoaded = ref(false);
const paletteReady = ref(false);

function onPaletteShortcut(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault();
    e.stopPropagation();
    openCommandPalette();
  }
}

function detachShortcut() {
  window.removeEventListener('keydown', onPaletteShortcut, true);
}

watch(
  commandPaletteOpen,
  (open) => {
    if (open && !paletteLoaded.value) paletteLoaded.value = true;
  },
  { immediate: true },
);

function onPaletteMounted(vnode: VNode) {
  // 忽略 AsyncComponentWrapper 占位挂载，仅在真实 CommandPalette 挂载后卸载首击引导监听并触发 watch(show) 自动聚焦
  if (!loadedPaletteComp || vnode.type !== loadedPaletteComp) return;
  detachShortcut();
  paletteReady.value = true;
}

onMounted(() => {
  if (!paletteReady.value) {
    window.addEventListener('keydown', onPaletteShortcut, true);
  }
});

onBeforeUnmount(detachShortcut);
</script>

<template>
  <n-config-provider :theme="darkTheme" :theme-overrides="overrides" :locale="zhCN" inline-theme-disabled>
    <n-message-provider placement="top" :max="3">
      <n-dialog-provider>
        <RouterView />
        <CommandPalette
          v-if="paletteLoaded"
          :show="paletteReady ? commandPaletteOpen : false"
          @update:show="(v: boolean) => (commandPaletteOpen = v)"
          @vue:mounted="onPaletteMounted"
        />
      </n-dialog-provider>
    </n-message-provider>
  </n-config-provider>
</template>
