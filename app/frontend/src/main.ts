/** 入口：先加载字体与令牌 CSS（主题在运行时读取令牌），再挂 Pinia、路由与 401 处理。 */
import '@fontsource/barlow/latin-400.css';
import '@fontsource/barlow/latin-500.css';
import '@fontsource/barlow/latin-600.css';
import '@fontsource/barlow/latin-700.css';
import '@fontsource/barlow-condensed/latin-500.css';
import '@fontsource/barlow-condensed/latin-600.css';
import '@fontsource/barlow-condensed/latin-700.css';
import '@/styles/tokens.css';
import '@/styles/base.css';
import { initThemeFromLocation } from '@/theme/mode';

import { createApp } from 'vue';
import { createPinia } from 'pinia';
import App from '@/App.vue';
import { router } from '@/router';
import { onUnauthorized } from '@/api/http';
import { useAuthStore } from '@/stores/auth';
import { useSystemStore } from '@/stores/system';

initThemeFromLocation();

const app = createApp(App);
app.use(createPinia());
app.use(router);

const auth = useAuthStore();

// 401：清登录态；当前页需要登录时带上 redirect 跳登录页（公开页如 Landing、大屏只清不跳）
let redirecting = false;
onUnauthorized(() => {
  auth.clearSession();
  const current = router.currentRoute.value;
  if (redirecting || !current.matched.some((r) => r.meta.requiresAuth)) return;
  redirecting = true;
  void router.replace({ name: 'login', query: { redirect: current.fullPath } }).finally(() => (redirecting = false));
});

void useSystemStore().load();
void auth.refreshMe();

app.mount('#app');
