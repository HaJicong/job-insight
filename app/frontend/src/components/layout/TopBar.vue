<script setup lang="ts">
/**
 * 领航顶栏：页面面包屑、五步求职领航快捷轨（答辩串讲一键跳步）、全局技能搜索、答辩导览指令舱（Ctrl+K）、数仓沙箱遥测徽标、「我的技能档案」入口、用户菜单。
 * 事件：menu（窄屏打开导航抽屉）、openPalette（打开全局答辩领航面板）
 */
import { computed, h, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NDropdown, useMessage, type DropdownOption } from 'naive-ui';
import { ChevronRight, Compass, IdCard, LogOut, Menu, RotateCcw, UserRound } from 'lucide-vue-next';
import { resetDemoData } from '@/api/auth';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import GlobalSkillSearch from './GlobalSkillSearch.vue';
import { useAuthStore } from '@/stores/auth';
import { useCareerStore } from '@/stores/career';
import { useShortlistStore } from '@/stores/shortlist';
import { useSystemStore } from '@/stores/system';
import { prefetchRoute } from '@/router';
import { navGroups } from '@/router/nav';
import { isObsidian } from '@/theme/mode';

defineEmits<{ menu: []; openPalette: [] }>();

const route = useRoute();
const router = useRouter();
const message = useMessage();
const auth = useAuthStore();
const system = useSystemStore();
const career = useCareerStore();
const shortlist = useShortlistStore();
const resettingDemo = ref(false);

/** 面包屑：所在导航分组 / 页面名 */
const groupTitle = computed(() => navGroups.find((g) => g.items.some((i) => route.path.startsWith(i.to)))?.title ?? '');
const initial = computed(() => (auth.displayName || '访').slice(0, 1).toUpperCase());
const roleText = computed(() => (auth.isAdmin ? '管理员' : '学生'));
const canResetDemo = computed(() => Boolean(system.info?.demoLogin && (auth.isAdmin || auth.user?.username === 'demo')));

/** 五步求职领航快捷轨（方便答辩按 01→05 故事线丝滑串讲） */
const voyageSteps = [
  { no: '01', label: '看市场', to: '/app/insight' },
  { no: '02', label: 'JD透镜', to: '/app/lens' },
  { no: '03', label: '技能体检', to: '/app/check' },
  { no: '04', label: '学习路线', to: '/app/roadmap' },
  { no: '05', label: '岗位匹配', to: '/app/jobs' },
];
const activeVoyageIdx = computed(() => voyageSteps.findIndex((s) => route.path.startsWith(s.to)));

const icon = (c: typeof IdCard) => () => h(c, { size: 16 });
const menuOptions = computed<DropdownOption[]>(() => [
  { key: 'who', type: 'render', render: () => h('div', { class: 'user-head' }, [h('b', auth.displayName), h('small', `@${auth.user?.username ?? ''} · ${roleText.value}`)]) },
  { key: 'divider-1', type: 'divider' },
  { key: 'profile', label: '我的技能档案', icon: icon(IdCard) },
  ...(canResetDemo.value
    ? [{ key: 'reset-demo', label: '重置体验数据', icon: icon(RotateCcw), disabled: resettingDemo.value }]
    : []),
  { key: 'logout', label: '退出登录', icon: icon(LogOut) },
]);

async function handleResetDemo() {
  if (resettingDemo.value) return;
  resettingDemo.value = true;
  try {
    await resetDemoData();
    const isDemoUser = auth.user?.username === 'demo';
    if (isDemoUser) {
      career.reset();
      shortlist.reset();
      message.success('已重置体验账号 demo 的演示数据，正在刷新页面…');
      window.setTimeout(() => window.location.reload(), 350);
      return;
    }
    message.success('已重置演示账号 demo 的体验数据');
    resettingDemo.value = false;
  } catch (e) {
    message.error(e instanceof Error ? e.message : '重置体验数据失败');
    resettingDemo.value = false;
  }
}

function onMenu(key: string) {
  if (key === 'profile') void router.push('/app/check');
  if (key === 'reset-demo') void handleResetDemo();
  if (key === 'logout') {
    auth.logout();
    void router.replace('/login');
  }
}
</script>

<template>
  <header class="topbar">
    <button type="button" class="topbar__menu" aria-label="打开导航" @click="$emit('menu')"><Menu :size="20" /></button>

    <div class="topbar__crumb">
      <span v-if="groupTitle && groupTitle !== route.meta.title" class="topbar__group">{{ groupTitle }}<i>/</i></span>
      <h2 class="topbar__title">{{ route.meta.title }}</h2>
    </div>

    <!-- 五步求职领航轨（宽屏展示） -->
    <nav class="voyage-rail" aria-label="五步求职领航轨">
      <template v-for="(s, i) in voyageSteps" :key="s.to">
        <RouterLink
          :to="s.to"
          class="voyage-rail__step"
          :class="{ 'is-active': activeVoyageIdx === i, 'is-passed': activeVoyageIdx > i }"
          @pointerenter="prefetchRoute(s.to)"
          @focus="prefetchRoute(s.to)"
        >
          <b class="num-cond">{{ s.no }}</b>
          <span>{{ s.label }}</span>
        </RouterLink>
        <ChevronRight v-if="i < voyageSteps.length - 1" :size="12" class="voyage-rail__sep" aria-hidden="true" />
      </template>
    </nav>

    <div class="topbar__search"><GlobalSkillSearch /></div>

    <div class="topbar__right">
      <button
        type="button"
        class="topbar__cmd"
        title="呼出答辩领航指令面板 (Ctrl + K)"
        aria-label="呼出答辩领航指令面板"
        @click="$emit('openPalette')"
      >
        <Compass :size="14" class="topbar__cmd-icon" />
        <span class="topbar__cmd-label">导览</span>
        <kbd class="topbar__cmd-kbd">Ctrl K</kbd>
      </button>
      <DataModeBadge v-if="!isObsidian" size="sm" />
      <n-button
        v-if="!isObsidian"
        secondary
        size="small"
        class="topbar__profile"
        @pointerenter="prefetchRoute('/app/check')"
        @focus="prefetchRoute('/app/check')"
        @click="router.push('/app/check')"
      >
        <template #icon><IdCard :size="15" /></template>
        <span class="topbar__profile-text">技能档案</span>
      </n-button>
      <n-dropdown trigger="click" placement="bottom-end" :options="menuOptions" @select="onMenu">
        <button type="button" class="topbar__user" aria-label="用户菜单">
          <span class="topbar__avatar">{{ initial }}</span>
          <span class="topbar__name">{{ auth.displayName || '未登录' }}</span>
          <UserRound v-if="!auth.displayName" :size="14" />
        </button>
      </n-dropdown>
    </div>
  </header>
</template>

<style scoped>
.topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  gap: 14px;
  height: var(--topbar-h);
  padding: 0 24px;
  border-bottom: 1px solid var(--line);
  background: rgba(11, 19, 37, 0.8);
  box-shadow: 0 8px 28px -14px rgba(0, 0, 0, 0.5);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
}
.topbar__menu {
  display: none;
  place-items: center;
  width: 36px;
  height: 36px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
}
.topbar__crumb {
  display: flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
}
.topbar__group {
  font-size: var(--fs-14);
  color: var(--text-3);
}
.topbar__group i {
  margin-left: 8px;
  font-style: normal;
  color: var(--line-strong);
}
.topbar__title {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 700;
  color: var(--text-1);
}

/* 五步领航胶囊轨 */
.voyage-rail {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px 6px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: rgba(6, 10, 20, 0.5);
}
.voyage-rail__step {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  border-radius: 999px;
  color: var(--text-3);
  font-size: 12px;
  text-decoration: none;
  white-space: nowrap;
  transition: all var(--dur-1) var(--ease);
}
.voyage-rail__step b {
  font-size: 11px;
  color: var(--text-3);
}
.voyage-rail__step:hover {
  color: var(--text-1);
  background: rgba(130, 175, 255, 0.08);
}
.voyage-rail__step.is-passed {
  color: var(--text-2);
}
.voyage-rail__step.is-passed b {
  color: var(--ok);
}
.voyage-rail__step.is-active {
  color: var(--text-1);
  font-weight: 600;
  background: linear-gradient(90deg, rgba(45, 212, 230, 0.22), rgba(124, 140, 255, 0.16));
  box-shadow: inset 0 0 0 1px rgba(45, 212, 230, 0.45), 0 0 14px rgba(45, 212, 230, 0.28);
}
.voyage-rail__step.is-active b {
  color: var(--brand);
}
.voyage-rail__sep {
  color: var(--text-3);
  opacity: 0.45;
  flex-shrink: 0;
}

.topbar__search {
  flex: 1;
  min-width: 200px;
  max-width: 340px;
  margin-left: auto;
}
.topbar__right {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 10px;
}
.topbar__cmd {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 8px 0 10px;
  border-radius: 999px;
  border: 1px solid rgba(45, 212, 230, 0.36);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.13), rgba(124, 140, 255, 0.13));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.12);
  color: var(--text-1);
  font-size: var(--fs-12);
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: all var(--dur-1) var(--ease);
}
.topbar__cmd:hover {
  border-color: rgba(45, 212, 230, 0.68);
  background: linear-gradient(135deg, rgba(45, 212, 230, 0.22), rgba(124, 140, 255, 0.2));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.18), 0 0 16px rgba(45, 212, 230, 0.28);
}
.topbar__cmd-icon {
  color: var(--brand);
  flex-shrink: 0;
}
.topbar__cmd-kbd {
  padding: 1px 5px;
  border: 1px solid rgba(130, 175, 255, 0.3);
  border-radius: 5px;
  background: rgba(6, 10, 20, 0.62);
  font-family: var(--font-num);
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.3;
  color: var(--brand);
}
.topbar__user {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 3px 10px 3px 3px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: rgba(16, 26, 48, 0.68);
  color: var(--text-1);
  cursor: pointer;
}
.topbar__user:hover { border-color: var(--line-strong); }
.topbar__avatar {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--grad-brand);
  color: var(--text-on-brand);
  font-weight: 700;
  font-size: var(--fs-12);
}
.topbar__name {
  max-width: 110px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-14);
}
@media (min-width: 1461px) and (max-width: 1600px) {
  .voyage-rail__step { padding: 3px 7px; }
  .topbar__cmd-kbd { display: none; }
  .topbar__cmd { padding: 0 10px; }
}
@media (max-width: 1460px) {
  .voyage-rail { display: none; }
  .topbar__search { max-width: 380px; }
}
@media (max-width: 1120px) {
  .topbar__cmd-kbd { display: none; }
  .topbar__cmd { padding: 0 10px; }
}
@media (max-width: 1024px) {
  .topbar { padding: 0 16px; gap: 10px; }
  .topbar__menu { display: grid; }
  .topbar__search { min-width: 140px; }
  .topbar__profile-text,
  .topbar__name { display: none; }
  .topbar__user { padding: 3px; }
}
@media (max-width: 640px) {
  .topbar__crumb { display: none; }
  .topbar__search { margin-left: 0; min-width: 0; }
  .topbar__cmd-label { display: none; }
  .topbar__cmd { width: 30px; height: 30px; padding: 0; justify-content: center; }
  .topbar__right :deep(.demo-badge) { display: none; }
  .topbar__profile { display: none; }
}

/* ========== Round 4: Obsidian TopBar Overrides ========== */
html[data-theme='obsidian'] .topbar {
  background: rgba(10, 11, 14, 0.86);
  border-bottom: 1px solid var(--line);
  box-shadow: none;
  -webkit-backdrop-filter: blur(12px);
  backdrop-filter: blur(12px);
}
html[data-theme='obsidian'] .topbar__menu {
  width: 32px;
  height: 32px;
  border-radius: 8px;
}
html[data-theme='obsidian'] .voyage-rail {
  gap: 4px;
  padding: 0;
  border: none;
  border-radius: 0;
  background: transparent;
}
html[data-theme='obsidian'] .voyage-rail__step {
  position: relative;
  height: 28px;
  padding: 0 9px;
  border: 1px solid transparent;
  border-radius: 8px;
  color: var(--text-3);
  overflow: hidden;
}
html[data-theme='obsidian'] .voyage-rail__step:hover {
  color: var(--text-1);
  background: rgba(255, 255, 255, 0.045);
}
html[data-theme='obsidian'] .voyage-rail__step.is-passed {
  color: var(--text-2);
}
html[data-theme='obsidian'] .voyage-rail__step.is-active {
  color: var(--text-1);
  font-weight: 600;
  background: var(--surface-2);
  border: 1px solid var(--line);
  box-shadow: var(--specular-top);
}
html[data-theme='obsidian'] .voyage-rail__step.is-active::after {
  content: '';
  position: absolute;
  left: 9px;
  right: 9px;
  bottom: 0;
  height: 2px;
  border-radius: 2px 2px 0 0;
  background: var(--brand);
}
html[data-theme='obsidian'] .voyage-rail__sep {
  opacity: 0.35;
}
@media (min-width: 1281px) and (max-width: 1460px) {
  html[data-theme='obsidian'] .voyage-rail {
    display: inline-flex;
  }
}
@media (min-width: 1281px) and (max-width: 1600px) {
  html[data-theme='obsidian'] .voyage-rail__step {
    padding: 0 7px;
  }
}
html[data-theme='obsidian'] .topbar__cmd {
  height: 32px;
  padding: 0 7px 0 10px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: var(--surface-1);
  box-shadow: none;
  color: var(--text-2);
  font-weight: 500;
}
html[data-theme='obsidian'] .topbar__cmd:hover {
  border-color: var(--line-strong);
  background: var(--surface-2);
  color: var(--text-1);
  box-shadow: none;
}
html[data-theme='obsidian'] .topbar__cmd-icon {
  color: var(--text-2);
}
html[data-theme='obsidian'] .topbar__cmd:hover .topbar__cmd-icon {
  color: var(--brand);
}
html[data-theme='obsidian'] .topbar__cmd-kbd {
  display: inline-flex;
  align-items: center;
  height: 19px;
  padding: 0 5px;
  border: 1px solid var(--line-strong);
  border-radius: 4px;
  background: var(--surface-sunken);
  box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.08);
  font-family: var(--font-mono);
  font-size: 10.5px;
  font-weight: 500;
  line-height: 1;
  color: var(--text-3);
}
html[data-theme='obsidian'] .topbar__user {
  height: 32px;
  padding: 0 10px 0 4px;
  gap: 7px;
  border-radius: 8px;
  border-color: var(--line);
  background: var(--surface-1);
}
html[data-theme='obsidian'] .topbar__user:hover {
  border-color: var(--line-strong);
  background: var(--surface-2);
}
html[data-theme='obsidian'] .topbar__avatar {
  width: 22px;
  height: 22px;
  border-radius: 5px;
  background: var(--brand-soft);
  border: 1px solid rgba(45, 212, 230, 0.28);
  color: var(--brand);
}
@media (min-width: 1461px) and (max-width: 1600px) {
  html[data-theme='obsidian'] .topbar__cmd-kbd { display: none; }
  html[data-theme='obsidian'] .topbar__cmd { padding: 0 10px; }
}
@media (max-width: 1120px) {
  html[data-theme='obsidian'] .topbar__cmd-kbd { display: none; }
  html[data-theme='obsidian'] .topbar__cmd { padding: 0 10px; }
}
@media (max-width: 1024px) {
  html[data-theme='obsidian'] .topbar__user {
    width: 32px;
    padding: 0;
    justify-content: center;
  }
}
@media (max-width: 640px) {
  html[data-theme='obsidian'] .topbar__cmd {
    width: 32px;
    height: 32px;
    padding: 0;
    justify-content: center;
  }
}
</style>

<style>
.user-head {
  display: flex;
  flex-direction: column;
  padding: 8px 14px 6px;
  min-width: 180px;
}
.user-head b { color: var(--text-1); font-size: var(--fs-14); }
.user-head small { color: var(--text-3); font-size: var(--fs-12); }
</style>
