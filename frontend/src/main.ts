import { createApp } from 'vue';
import {
  create,
  NButton,
  NConfigProvider,
  NDataTable,
  NDatePicker,
  NDialogProvider,
  NDrawer,
  NDrawerContent,
  NForm,
  NFormItem,
  NInput,
  NInputNumber,
  NLoadingBarProvider,
  NMessageProvider,
  NPopconfirm,
  NProgress,
  NSelect,
  NSwitch,
  NTabPane,
  NTabs,
  NTimeline,
  NTimelineItem,
} from 'naive-ui';
import { createPinia } from 'pinia';
import { MotionPlugin } from '@vueuse/motion';
import App from '@/App.vue';
import { router } from '@/router';
import { useAuthStore } from '@/stores/auth';
import '@/styles/main.css';

const app = createApp(App);
const naive = create({
  components: [
    NButton,
    NConfigProvider,
    NDataTable,
    NDatePicker,
    NDialogProvider,
    NDrawer,
    NDrawerContent,
    NForm,
    NFormItem,
    NInput,
    NInputNumber,
    NLoadingBarProvider,
    NMessageProvider,
    NPopconfirm,
    NProgress,
    NSelect,
    NSwitch,
    NTabPane,
    NTabs,
    NTimeline,
    NTimelineItem,
  ],
});

const pinia = createPinia();

app.use(pinia);
void useAuthStore().hydrate();
app.use(router);
app.use(naive);
app.use(MotionPlugin);

app.mount('#app');
