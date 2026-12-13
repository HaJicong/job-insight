/**
 * 路由：/ Landing、/login、/screen（独立全屏、免登录）、/app/*（需登录，外壳 AppLayout）、404。
 * 业务页文件固定在 views/<name>/index.vue，后续代理直接替换目录内容即可。
 */
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { syncThemeForRoute } from '@/theme/mode';
import { safeRedirect } from '@/utils/route';

declare module 'vue-router' {
  interface RouteMeta {
    /** 浏览器标题 */
    title?: string;
    requiresAuth?: boolean;
    requiresAdmin?: boolean;
  }
}

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'landing', component: () => import('@/views/landing/index.vue'), meta: { title: '用数据和大模型，给每个大学生一张求职航海图' } },
  { path: '/login', name: 'login', component: () => import('@/views/login/index.vue'), meta: { title: '登录' } },
  { path: '/screen', name: 'screen', component: () => import('@/views/screen/index.vue'), meta: { title: '数据大屏' } },
  {
    path: '/app',
    component: () => import('@/layouts/AppLayout.vue'),
    meta: { requiresAuth: true },
    redirect: '/app/cockpit',
    children: [
      { path: 'cockpit', name: 'cockpit', component: () => import('@/views/cockpit/index.vue'), meta: { title: '驾驶舱' } },
      { path: 'lens', name: 'lens', component: () => import('@/views/lens/index.vue'), meta: { title: 'JD 透镜' } },
      { path: 'check', name: 'check', component: () => import('@/views/check/index.vue'), meta: { title: '技能体检' } },
      { path: 'roadmap', name: 'roadmap', component: () => import('@/views/roadmap/index.vue'), meta: { title: '学习路线' } },
      { path: 'jobs', name: 'jobs', component: () => import('@/views/jobs/index.vue'), meta: { title: '岗位匹配' } },
      { path: 'shortlist', name: 'shortlist', component: () => import('@/views/shortlist/index.vue'), meta: { title: '意向备选池' } },
      { path: 'insight', name: 'insight', component: () => import('@/views/insight/index.vue'), meta: { title: '六维分析' } },
      { path: 'ask', name: 'ask', component: () => import('@/views/ask/index.vue'), meta: { title: '问数助手' } },
      {
        path: 'governance',
        name: 'governance',
        component: () => import('@/views/governance/index.vue'),
        meta: { title: '标签治理中心', requiresAdmin: true },
      },
    ],
  },
  { path: '/:pathMatch(.*)*', name: 'not-found', component: () => import('@/views/notFound/index.vue'), meta: { title: '页面不存在' } },
];

export const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: (_to, _from, saved) => saved ?? { top: 0 },
});

router.beforeEach((to) => {
  const auth = useAuthStore();
  if (to.matched.some((r) => r.meta.requiresAuth) && !auth.isAuthenticated) {
    return { name: 'login', query: { redirect: to.fullPath } };
  }
  if (to.meta.requiresAdmin && !auth.isAdmin) {
    return { name: 'cockpit' };
  }
  if (to.name === 'login' && auth.isAuthenticated) {
    return safeRedirect(to.query.redirect);
  }
  return true;
});

router.beforeResolve((to) => {
  syncThemeForRoute(to.path, to.query.theme);
});

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} · 智岗罗盘` : '智岗罗盘 JobCompass';
});
