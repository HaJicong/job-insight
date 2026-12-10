/** 系统信息（/api/system/info）：数据模式、大模型开关、演示登录开关。启动时拉一次。 */
import { defineStore } from 'pinia';
import { computed, ref } from 'vue';
import { getSystemInfo } from '@/api/system';
import type { SystemInfo } from '@/api/types';

export const useSystemStore = defineStore('system', () => {
  const info = ref<SystemInfo | null>(null);
  const loading = ref(false);
  const error = ref<string | null>(null);
  let pending: Promise<SystemInfo | null> | null = null;

  const dataMode = computed(() => info.value?.dataMode ?? null);
  const isDemoData = computed(() => info.value?.dataMode === 'demo');
  const llmEnabled = computed(() => info.value?.llmEnabled ?? false);
  /** 未拉到系统信息时不隐藏「游客体验」，只有后端明确关闭才隐藏 */
  const demoLoginEnabled = computed(() => info.value?.demoLogin !== false);

  /** 拉取系统信息；force=false 时复用已有结果或进行中的请求 */
  function load(force = false): Promise<SystemInfo | null> {
    if (pending && !force) return pending;
    loading.value = true;
    pending = getSystemInfo()
      .then((data) => {
        info.value = data;
        error.value = null;
        return data;
      })
      .catch((e: Error) => {
        error.value = e.message;
        pending = null;
        return null;
      })
      .finally(() => {
        loading.value = false;
      });
    return pending;
  }

  return { info, loading, error, dataMode, isDemoData, llmEnabled, demoLoginEnabled, load };
});
