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

const loadLanding = () => import('@/views/landing/index.vue');
const loadLogin = () => import('@/views/login/index.vue');
const loadScreen = () => import('@/views/screen/index.vue');
const loadAppLayout = () => import('@/layouts/AppLayout.vue');
const loadCockpit = () => import('@/views/cockpit/index.vue');
const loadLens = () => import('@/views/lens/index.vue');
const loadCheck = () => import('@/views/check/index.vue');
const loadRoadmap = () => import('@/views/roadmap/index.vue');
const loadJobs = () => import('@/views/jobs/index.vue');
const loadShortlist = () => import('@/views/shortlist/index.vue');
const loadInsight = () => import('@/views/insight/index.vue');
const loadAsk = () => import('@/views/ask/index.vue');
const loadGovernance = () => import('@/views/governance/index.vue');
const loadNotFound = () => import('@/views/notFound/index.vue');

type ChunkLoader = () => Promise<unknown>;

const namedLoaders: Record<string, ChunkLoader> = {
  landing: loadLanding,
  login: loadLogin,
  screen: loadScreen,
  appLayout: loadAppLayout,
  cockpit: loadCockpit,
  lens: loadLens,
  check: loadCheck,
  roadmap: loadRoadmap,
  jobs: loadJobs,
  shortlist: loadShortlist,
  insight: loadInsight,
  ask: loadAsk,
  governance: loadGovernance,
};

const pathToName: Record<string, string> = {
  '/': 'landing',
  '/login': 'login',
  '/screen': 'screen',
  '/app': 'appLayout',
  '/app/cockpit': 'cockpit',
  '/app/lens': 'lens',
  '/app/check': 'check',
  '/app/roadmap': 'roadmap',
  '/app/jobs': 'jobs',
  '/app/shortlist': 'shortlist',
  '/app/insight': 'insight',
  '/app/ask': 'ask',
  '/app/governance': 'governance',
};

const appRouteNames = new Set([
  'cockpit',
  'lens',
  'check',
  'roadmap',
  'jobs',
  'shortlist',
  'insight',
  'ask',
  'governance',
]);

const prefetchedChunks = new Set<string>();
let idlePrefetchScheduled = false;

function runPrefetch(key: string, loader: ChunkLoader): void {
  if (prefetchedChunks.has(key)) return;
  prefetchedChunks.add(key);
  void loader().catch(() => {
    prefetchedChunks.delete(key);
  });
}

/** 预取指定路由对应的懒加载分片（去重且静默吞错；/app/* 同步预取 AppLayout 外壳） */
export function prefetchRoute(pathOrName: string): void {
  if (!pathOrName) return;
  const cleaned = pathOrName.split(/[?#]/, 1)[0].replace(/\/+$/, '') || '/';
  const name = cleaned.startsWith('/') ? pathToName[cleaned] : cleaned;
  if (!name) return;
  if (cleaned.startsWith('/app/') || appRouteNames.has(name)) {
    runPrefetch('appLayout', loadAppLayout);
  }
  const loader = namedLoaders[name];
  if (loader) {
    runPrefetch(name, loader);
  }
}

interface NetworkInformationLike {
  saveData?: boolean;
  effectiveType?: string;
}

/** 浏览器空闲时轻柔预取高频核心页面（遵守 saveData 省流量偏好） */
export function prefetchCoreRoutesOnIdle(): void {
  if (idlePrefetchScheduled || typeof window === 'undefined') return;
  const conn = (navigator as Navigator & { connection?: NetworkInformationLike }).connection;
  if (conn?.saveData || conn?.effectiveType === 'slow-2g' || conn?.effectiveType === '2g') return;
  idlePrefetchScheduled = true;

  const coreRoutes = ['appLayout', 'cockpit', 'check', 'lens', 'jobs'];
  const trigger = () => {
    coreRoutes.forEach((name, idx) => {
      window.setTimeout(() => prefetchRoute(name), idx * 120);
    });
  };

  const ric = (
    window as Window & {
      requestIdleCallback?: (cb: () => void, opts?: { timeout: number }) => number;
    }
  ).requestIdleCallback;

  if (typeof ric === 'function') {
    ric(trigger, { timeout: 2500 });
  } else {
    window.setTimeout(trigger, 1500);
  }
}

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'landing', component: loadLanding, meta: { title: '用数据和大模型，给每个大学生一张求职航海图' } },
  { path: '/login', name: 'login', component: loadLogin, meta: { title: '登录' } },
  { path: '/screen', name: 'screen', component: loadScreen, meta: { title: '数据大屏' } },
  {
    path: '/app',
    component: loadAppLayout,
    meta: { requiresAuth: true },
    redirect: '/app/cockpit',
    children: [
      { path: 'cockpit', name: 'cockpit', component: loadCockpit, meta: { title: '驾驶舱' } },
      { path: 'lens', name: 'lens', component: loadLens, meta: { title: 'JD 透镜' } },
      { path: 'check', name: 'check', component: loadCheck, meta: { title: '技能体检' } },
      { path: 'roadmap', name: 'roadmap', component: loadRoadmap, meta: { title: '学习路线' } },
      { path: 'jobs', name: 'jobs', component: loadJobs, meta: { title: '岗位匹配' } },
      { path: 'shortlist', name: 'shortlist', component: loadShortlist, meta: { title: '意向备选池' } },
      { path: 'insight', name: 'insight', component: loadInsight, meta: { title: '六维分析' } },
      { path: 'ask', name: 'ask', component: loadAsk, meta: { title: '问数助手' } },
      {
        path: 'governance',
        name: 'governance',
        component: loadGovernance,
        meta: { title: '标签治理中心', requiresAdmin: true },
      },
    ],
  },
  { path: '/:pathMatch(.*)*', name: 'not-found', component: loadNotFound, meta: { title: '页面不存在' } },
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
