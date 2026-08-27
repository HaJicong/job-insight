<script setup lang="ts">
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  BarChart3,
  Bell,
  Bot,
  DatabaseZap,
  FileSearch,
  LayoutDashboard,
  LogOut,
  ScrollText,
  SlidersHorizontal,
  UserRound,
  Users,
  Waypoints,
} from 'lucide-vue-next';
import DockNav from '@/components/navigation/DockNav.vue';
import ThemeToggle from '@/components/common/ThemeToggle.vue';
import { useAuthStore } from '@/stores/auth';
import { resolveMediaUrl } from '@/utils/media';

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();

const navItems = computed(() => [
  { label: '工作台', path: '/dashboard', icon: LayoutDashboard },
  { label: '数据分析', path: '/analysis', icon: BarChart3 },
  { label: '数据质量', path: '/quality', icon: SlidersHorizontal },
  { label: '岗位明细', path: '/jobs', icon: FileSearch },
  { label: '对比分析', path: '/compare', icon: Waypoints },
  { label: '数据链路', path: '/pipeline', icon: DatabaseZap },
  ...(authStore.isAdmin ? [
    { label: '日志中心', path: '/logs', icon: ScrollText },
    { label: '用户管理', path: '/users', icon: Users },
  ] : []),
  { label: '智能问答', path: '/agent', icon: Bot },
]);

const activeTitle = computed(() => String(route.meta.title || '智岗洞察'));
const avatarSrc = computed(() => resolveMediaUrl(authStore.user?.avatarUrl));
const roleText = computed(() => {
  const labels: Record<string, string> = {
    admin: '管理员',
    analyst: '分析师',
    viewer: '查看者',
  };
  return authStore.user?.roles?.map((role) => labels[role] || role).join('、') || '查看者';
});

async function handleLogout() {
  await authStore.logout();
  await router.replace('/login');
}

async function goProfile() {
  if (route.path !== '/profile') {
    await router.push('/profile');
  }
}
</script>

<template>
  <div class="app-shell page-surface flex bg-transparent">
    <DockNav :items="navItems" :active-path="route.path" />

    <div class="min-w-0 flex-1 md:ml-[112px]">
      <header class="sticky top-0 z-10 px-4 py-3 md:px-8 md:py-4">
        <div class="glass-panel flex items-center justify-between gap-3 rounded-lg px-4 py-3 md:gap-5 md:px-5">
          <div>
            <p class="hidden text-xs text-muted sm:block">AI 岗位需求、技能画像与薪资趋势</p>
            <h1 class="mt-1 text-xl font-semibold text-primary">{{ activeTitle }}</h1>
          </div>
          <div class="flex min-w-0 items-center gap-2 md:gap-3">
            <n-button quaternary circle>
              <template #icon>
                <Bell :size="17" />
              </template>
            </n-button>
            <ThemeToggle />
            <div class="hidden h-8 w-px bg-[var(--line)] md:block"></div>
            <div
              class="flex min-w-0 items-center gap-2 rounded-lg border border-[var(--line)] bg-white/[0.06] px-2 py-2 text-left shadow-[inset_0_1px_0_rgba(255,255,255,0.08)] backdrop-blur-xl transition hover:border-[var(--line-strong)] md:gap-3 md:px-3"
              role="button"
              tabindex="0"
              @click="goProfile"
              @keyup.enter="goProfile"
            >
              <div class="grid h-8 w-8 shrink-0 place-items-center overflow-hidden rounded-lg bg-gradient-to-br from-emerald-200/20 to-amber-200/12 text-sm font-semibold text-emerald-50">
                <img v-if="avatarSrc" :src="avatarSrc" alt="" class="h-full w-full object-cover" />
                <span v-else>{{ authStore.user?.displayName?.slice(0, 1) || '智' }}</span>
              </div>
              <div class="hidden min-w-0 max-w-[132px] sm:block md:min-w-[108px]">
                <p class="truncate text-sm font-medium text-primary">{{ authStore.user?.displayName || '演示用户' }}</p>
                <p class="truncate text-xs text-muted">{{ roleText }}</p>
              </div>
              <n-button quaternary circle @click.stop="goProfile">
                <template #icon>
                  <UserRound :size="16" />
                </template>
              </n-button>
              <n-button quaternary circle @click.stop="handleLogout">
                <template #icon>
                  <LogOut :size="16" />
                </template>
              </n-button>
            </div>
          </div>
        </div>
      </header>

      <main class="min-w-0 px-4 pb-24 pt-5 md:px-8 md:pb-7 md:pt-7">
        <RouterView v-slot="{ Component }">
          <Transition name="page" mode="out-in">
            <component :is="Component" />
          </Transition>
        </RouterView>
      </main>
    </div>
  </div>
</template>
