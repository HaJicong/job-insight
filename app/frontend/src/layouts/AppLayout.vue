<script setup lang="ts">
/**
 * 业务系统外壳（全息极夜领航舱）：双层极光星网背景 + 左侧可折叠领航栏 + 顶栏 + 内容区（最大宽 1440px）。
 * 窄屏（≤ 1024px）侧栏收进抽屉。
 */
import { ref } from 'vue';
import { NDrawer } from 'naive-ui';
import { useLocalStorage } from '@vueuse/core';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import SideNav from '@/components/layout/SideNav.vue';
import TopBar from '@/components/layout/TopBar.vue';
import { openCommandPalette } from '@/utils/commandPalette';
import { isObsidian } from '@/theme/mode';

const collapsed = useLocalStorage('jc.sidebarCollapsed', false);
const drawer = ref(false);
</script>

<template>
  <div class="shell" :class="{ 'is-collapsed': collapsed }">
    <div v-if="!isObsidian" class="shell__bg" aria-hidden="true">
      <div class="shell__aurora" />
      <StarfieldGrid :stars="85" :grid-opacity="0.045" />
    </div>

    <aside class="shell__side">
      <SideNav :collapsed="collapsed" @toggle="collapsed = !collapsed" />
    </aside>
    <n-drawer v-model:show="drawer" placement="left" :width="264">
      <SideNav mobile @navigate="drawer = false" />
    </n-drawer>

    <div class="shell__main">
      <TopBar @menu="drawer = true" @open-palette="openCommandPalette()" />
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
  pointer-events: none;
}
.shell__aurora {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(50% 42% at 24% 0%, rgba(45, 212, 230, 0.11), transparent 72%),
    radial-gradient(45% 48% at 88% 14%, rgba(124, 140, 255, 0.12), transparent 72%),
    radial-gradient(50% 45% at 70% 92%, rgba(192, 132, 252, 0.06), transparent 72%);
}
.shell__side {
  position: fixed;
  top: 0;
  bottom: 0;
  left: 0;
  z-index: 30;
  width: var(--side);
  border-right: 1px solid var(--line);
  background:
    radial-gradient(120% 50% at 0% 0%, rgba(45, 212, 230, 0.08), transparent 60%),
    linear-gradient(180deg, rgba(11, 19, 37, 0.94), rgba(6, 10, 20, 0.9));
  box-shadow: 4px 0 32px rgba(0, 0, 0, 0.35);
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
  padding: 24px 28px 52px;
}
@media (max-width: 1024px) {
  .shell__side { display: none; }
  .shell__main { margin-left: 0; }
  .shell__content { padding: 16px 16px 40px; }
}

/* ========== Round 4: Obsidian Shell Overrides ========== */
html[data-theme='obsidian'] .shell__side {
  background: var(--bg-1);
  border-right: 1px solid var(--line);
  box-shadow: none;
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
</style>
