<script setup lang="ts">
/**
 * 顶栏：页面标题、全局技能搜索、演示数据角标、「我的技能档案」入口、用户菜单。
 * 事件：menu（窄屏打开导航抽屉）
 */
import { computed, h } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NDropdown, type DropdownOption } from 'naive-ui';
import { IdCard, LogOut, Menu, UserRound } from 'lucide-vue-next';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import GlobalSkillSearch from './GlobalSkillSearch.vue';
import { useAuthStore } from '@/stores/auth';
import { navGroups } from '@/router/nav';

defineEmits<{ menu: [] }>();

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();

/** 面包屑：所在导航分组 / 页面名 */
const groupTitle = computed(() => navGroups.find((g) => g.items.some((i) => route.path.startsWith(i.to)))?.title ?? '');
const initial = computed(() => (auth.displayName || '访').slice(0, 1).toUpperCase());
const roleText = computed(() => (auth.isAdmin ? '管理员' : '学生'));

const icon = (c: typeof IdCard) => () => h(c, { size: 16 });
const menuOptions = computed<DropdownOption[]>(() => [
  { key: 'who', type: 'render', render: () => h('div', { class: 'user-head' }, [h('b', auth.displayName), h('small', `@${auth.user?.username ?? ''} · ${roleText.value}`)]) },
  { key: 'divider-1', type: 'divider' },
  { key: 'profile', label: '我的技能档案', icon: icon(IdCard) },
  { key: 'logout', label: '退出登录', icon: icon(LogOut) },
]);

function onMenu(key: string) {
  if (key === 'profile') void router.push('/app/check');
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
    <div class="topbar__search"><GlobalSkillSearch /></div>
    <div class="topbar__right">
      <DataModeBadge />
      <n-button secondary size="small" class="topbar__profile" @click="router.push('/app/check')">
        <template #icon><IdCard :size="15" /></template>
        <span class="topbar__profile-text">我的技能档案</span>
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
  gap: 16px;
  height: var(--topbar-h);
  padding: 0 24px;
  border-bottom: 1px solid var(--line);
  background: rgba(11, 18, 34, 0.72);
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
  font-weight: 600;
  color: var(--text-1);
}
.topbar__search {
  flex: 1;
  max-width: 420px;
  margin-left: auto;
}
.topbar__right {
  display: flex;
  align-items: center;
  gap: 12px;
}
.topbar__user {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 3px 10px 3px 3px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: rgba(17, 26, 46, 0.6);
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
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-14);
}
@media (max-width: 1024px) {
  .topbar { padding: 0 16px; gap: 10px; }
  .topbar__menu { display: grid; }
  .topbar__profile-text,
  .topbar__name { display: none; }
  .topbar__user { padding: 3px; }
}
@media (max-width: 640px) {
  .topbar__crumb { display: none; }
  .topbar__search { margin-left: 0; }
  .topbar__right :deep(.demo-badge) { display: none; }
  .topbar__profile { display: none; }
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
