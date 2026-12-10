<script setup lang="ts">
/**
 * 业务系统外壳（极夜玻璃）：左侧可折叠导航 + 顶栏 + 内容区（最大宽 1440px），页面切换淡入上移 8px。
 * 窄屏（≤ 1024px）侧栏收进抽屉。
 */
import { ref } from 'vue';
import { NDrawer } from 'naive-ui';
import { useLocalStorage } from '@vueuse/core';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import SideNav from '@/components/layout/SideNav.vue';
import TopBar from '@/components/layout/TopBar.vue';

const collapsed = useLocalStorage('jc.sidebarCollapsed', false);
const drawer = ref(false);
</script>

<template>
  <div class="shell" :class="{ 'is-collapsed': collapsed }">
    <div class="shell__bg"><StarfieldGrid :stars="70" :grid-opacity="0.028" /></div>

    <aside class="shell__side">
      <SideNav :collapsed="collapsed" @toggle="collapsed = !collapsed" />
    </aside>
    <n-drawer v-model:show="drawer" placement="left" :width="260">
      <SideNav mobile @navigate="drawer = false" />
    </n-drawer>

    <div class="shell__main">
      <TopBar @menu="drawer = true" />
      <main class="shell__content">
        <RouterView v-slot="{ Component, route }">
          <Transition name="page" mode="out-in">
            <component :is="Component" :key="route.path" />
          </Transition>
        </RouterView>
      </main>
    </div>
  </div>
</template>

<style scoped>
.shell {
  --side: var(--sidebar-w);
  position: relative;
  min-height: 100vh;
  background: var(--bg-0);
}
.shell.is-collapsed { --side: var(--sidebar-w-collapsed); }
.shell__bg {
  position: fixed;
  inset: 0;
  z-index: 0;
}
.shell__side {
  position: fixed;
  top: 0;
  bottom: 0;
  left: 0;
  z-index: 30;
  width: var(--side);
  border-right: 1px solid var(--line);
  background: linear-gradient(180deg, rgba(11, 18, 34, 0.92), rgba(6, 10, 20, 0.88));
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  transition: width var(--dur-2) var(--ease);
}
.shell__main {
  position: relative;
  z-index: 1;
  margin-left: var(--side);
  min-width: 0;
  transition: margin-left var(--dur-2) var(--ease);
}
.shell__content {
  max-width: var(--content-max);
  margin: 0 auto;
  padding: 24px 28px 48px;
}
@media (max-width: 1024px) {
  .shell__side { display: none; }
  .shell__main { margin-left: 0; }
  .shell__content { padding: 16px 16px 40px; }
}
</style>
