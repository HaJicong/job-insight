<script setup lang="ts">
/**
 * 登录 / 注册：深空背景 + 玻璃登录卡，支持游客体验。成功后按 ?redirect= 跳回（缺省驾驶舱）。
 */
import { computed, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NForm, NFormItem, NInput, NTabPane, NTabs, useMessage, type FormInst, type FormRules } from 'naive-ui';
import { ArrowLeft, KeyRound, ScanSearch, Sparkles, Stethoscope, Route as RouteIcon, UserRound, IdCard } from 'lucide-vue-next';
import GalaxyBackground from '@/components/effects/GalaxyBackground.vue';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import ClickSpark from '@/components/effects/ClickSpark.vue';
import BrandMark from '@/components/common/BrandMark.vue';
import CompassDial from '@/components/effects/CompassDial.vue';
import { useAuthStore } from '@/stores/auth';
import { useSystemStore } from '@/stores/system';
import { safeRedirect } from '@/utils/route';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const auth = useAuthStore();
const system = useSystemStore();

const tab = ref<'login' | 'register'>(route.query.tab === 'register' ? 'register' : 'login');
const busy = ref<'' | 'login' | 'register' | 'demo'>('');
const loginForm = ref<FormInst | null>(null);
const registerForm = ref<FormInst | null>(null);

const login = reactive({ username: '', password: '' });
const reg = reactive({ username: '', displayName: '', password: '', confirm: '' });

const loginRules: FormRules = {
  username: { required: true, message: '请输入用户名', trigger: 'blur' },
  password: { required: true, message: '请输入密码', trigger: 'blur' },
};
const registerRules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[A-Za-z0-9_]{3,32}$/, message: '3–32 位字母、数字或下划线', trigger: ['blur', 'input'] },
  ],
  displayName: [
    { required: true, message: '请输入昵称', trigger: 'blur' },
    { max: 32, message: '不超过 32 个字', trigger: 'input' },
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 8, message: '至少 8 位', trigger: ['blur', 'input'] },
  ],
  confirm: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    { validator: (_r, v: string) => v === reg.password, message: '两次输入的密码不一致', trigger: ['blur', 'input'] },
  ],
};

const target = computed(() => safeRedirect(route.query.redirect));

async function done(name: string) {
  message.success(`欢迎，${name}`);
  await router.replace(target.value);
}

async function submitLogin() {
  try {
    await loginForm.value?.validate();
  } catch {
    return;
  }
  busy.value = 'login';
  try {
    const user = await auth.login({ username: login.username.trim(), password: login.password });
    await done(user.displayName || user.username);
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    busy.value = '';
  }
}

async function submitRegister() {
  try {
    await registerForm.value?.validate();
  } catch {
    return;
  }
  busy.value = 'register';
  try {
    const user = await auth.register({ username: reg.username.trim(), displayName: reg.displayName.trim(), password: reg.password });
    await done(user.displayName || user.username);
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    busy.value = '';
  }
}

async function tryDemo() {
  busy.value = 'demo';
  try {
    await auth.demoLogin();
    await done('游客');
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    busy.value = '';
  }
}

const features = [
  { icon: ScanSearch, title: 'JD 透镜', text: '粘贴岗位描述，技能与原文证据一目了然' },
  { icon: Stethoscope, title: '技能体检', text: '算出匹配度，以及每项缺口能解锁多少岗位' },
  { icon: RouteIcon, title: '学习路线', text: '按收益排好学习顺序，可投岗位逐阶段上升' },
];
</script>

<template>
  <div class="login">
    <ClickSpark />
    <div class="login__bg">
      <GalaxyBackground :density="0.8" :brightness="0.85" :focal="[0.3, 0.45]" />
      <StarfieldGrid :stars="0" :grid="false" floor />
    </div>

    <RouterLink to="/" class="login__back"><ArrowLeft :size="16" />返回首页</RouterLink>

    <div class="login__inner">
      <aside class="login__intro">
        <BrandMark :size="44" />
        <h1 class="login__headline">继续你的<span class="text-gradient">求职航线</span></h1>
        <p class="login__lead">登录后，技能档案、体检结果与学习路线会跟着你走。</p>
        <ul class="login__features">
          <li v-for="f in features" :key="f.title">
            <span class="login__feature-icon"><component :is="f.icon" :size="18" :stroke-width="1.8" /></span>
            <div>
              <b>{{ f.title }}</b>
              <p>{{ f.text }}</p>
            </div>
          </li>
        </ul>
        <div class="login__dial"><CompassDial :lit="5" /></div>
      </aside>

      <section class="card grad-border" aria-label="登录与注册">
        <div class="card__mobile-brand"><BrandMark :size="36" /></div>
        <n-tabs v-model:value="tab" type="line" justify-content="space-evenly" size="large" animated>
          <n-tab-pane name="login" tab="登录">
            <form class="card__form" @submit.prevent="submitLogin">
              <n-form ref="loginForm" :model="login" :rules="loginRules" :show-require-mark="false" size="large">
                <n-form-item path="username" label="用户名">
                  <n-input v-model:value="login.username" placeholder="请输入用户名" autocomplete="username" :input-props="{ name: 'username' }">
                    <template #prefix><UserRound :size="16" /></template>
                  </n-input>
                </n-form-item>
                <n-form-item path="password" label="密码">
                  <n-input
                    v-model:value="login.password"
                    type="password"
                    show-password-on="click"
                    placeholder="请输入密码"
                    autocomplete="current-password"
                    :input-props="{ name: 'password' }"
                  >
                    <template #prefix><KeyRound :size="16" /></template>
                  </n-input>
                </n-form-item>
              </n-form>
              <n-button attr-type="submit" type="primary" size="large" block :loading="busy === 'login'" :disabled="!!busy && busy !== 'login'">登录</n-button>
            </form>
          </n-tab-pane>
          <n-tab-pane name="register" tab="注册">
            <form class="card__form" @submit.prevent="submitRegister">
              <n-form ref="registerForm" :model="reg" :rules="registerRules" :show-require-mark="false" size="large">
                <n-form-item path="username" label="用户名">
                  <n-input v-model:value="reg.username" placeholder="3–32 位字母、数字或下划线" autocomplete="username" maxlength="32">
                    <template #prefix><UserRound :size="16" /></template>
                  </n-input>
                </n-form-item>
                <n-form-item path="displayName" label="昵称">
                  <n-input v-model:value="reg.displayName" placeholder="页面上显示的名字" maxlength="32">
                    <template #prefix><IdCard :size="16" /></template>
                  </n-input>
                </n-form-item>
                <n-form-item path="password" label="密码">
                  <n-input v-model:value="reg.password" type="password" show-password-on="click" placeholder="至少 8 位" autocomplete="new-password">
                    <template #prefix><KeyRound :size="16" /></template>
                  </n-input>
                </n-form-item>
                <n-form-item path="confirm" label="确认密码">
                  <n-input v-model:value="reg.confirm" type="password" show-password-on="click" placeholder="再次输入密码" autocomplete="new-password">
                    <template #prefix><KeyRound :size="16" /></template>
                  </n-input>
                </n-form-item>
              </n-form>
              <n-button attr-type="submit" type="primary" size="large" block :loading="busy === 'register'" :disabled="!!busy && busy !== 'register'">
                注册并登录
              </n-button>
            </form>
          </n-tab-pane>
        </n-tabs>

        <template v-if="system.demoLoginEnabled">
          <div class="card__divider"><span>或</span></div>
          <n-button size="large" block secondary :loading="busy === 'demo'" :disabled="!!busy && busy !== 'demo'" @click="tryDemo">
            <template #icon><Sparkles :size="16" /></template>
            游客体验（共享演示账号）
          </n-button>
        </template>
        <p class="card__note">注册账号角色为学生；治理中心仅管理员可见。</p>
      </section>
    </div>
  </div>
</template>

<style scoped>
.login {
  position: relative;
  display: flex;
  min-height: 100vh;
  min-height: 100svh;
  padding: 72px clamp(16px, 5vw, 72px) 40px;
  background: var(--bg-0);
  overflow: hidden;
}
.login__bg {
  position: absolute;
  inset: 0;
}
.login__back {
  position: absolute;
  top: 24px;
  left: clamp(16px, 5vw, 72px);
  z-index: 2;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text-2);
  font-size: var(--fs-14);
  text-decoration: none;
}
.login__back:hover { color: var(--brand); }
.login__inner {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 440px;
  align-items: center;
  gap: clamp(32px, 6vw, 96px);
  width: 100%;
  max-width: 1200px;
  margin: auto;
}
.login__intro {
  position: relative;
  isolation: isolate;
  min-width: 0;
}
.login__headline {
  margin: 28px 0 10px;
  font-size: clamp(32px, 3.6vw, 52px);
  font-weight: 800;
  line-height: 1.2;
  letter-spacing: 0.04em;
  color: var(--text-1);
}
.login__lead {
  margin: 0;
  font-size: var(--fs-16);
  color: var(--text-2);
}
.login__features {
  display: flex;
  flex-direction: column;
  gap: 16px;
  margin: 32px 0 0;
  padding: 0;
  list-style: none;
}
.login__features li {
  display: flex;
  gap: 14px;
  align-items: flex-start;
  max-width: 420px;
}
.login__features b {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.login__features p {
  margin: 2px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.login__feature-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  color: var(--brand);
  background: rgba(45, 212, 230, 0.1);
  box-shadow: inset 0 0 0 1px rgba(45, 212, 230, 0.28);
}
/* 罗盘压在介绍区与卡片之间，一部分藏到玻璃卡后面被模糊，不挡标题 */
.login__dial {
  position: absolute;
  top: 50%;
  right: -260px;
  z-index: -1;
  width: 440px;
  transform: translateY(-50%);
  opacity: 0.45;
  pointer-events: none;
}
@media (max-width: 1280px) {
  .login__dial { display: none; }
}

.card {
  position: relative;
  padding: 28px 32px 24px;
  border-radius: 20px;
  background: rgba(17, 26, 46, 0.72);
  box-shadow: var(--shadow-pop), 0 0 60px -20px rgba(45, 212, 230, 0.45);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  --grad-border: linear-gradient(140deg, rgba(45, 212, 230, 0.7), rgba(124, 140, 255, 0.12) 40%, rgba(124, 140, 255, 0.55));
}
.card__mobile-brand { display: none; }
.card__form {
  padding-top: 12px;
}
.card__divider {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 18px 0;
  color: var(--text-3);
  font-size: var(--fs-12);
}
.card__divider::before,
.card__divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--line);
}
.card__note {
  margin: 14px 0 0;
  font-size: var(--fs-12);
  text-align: center;
  color: var(--text-3);
}

@media (max-width: 960px) {
  .login { padding-top: 64px; }
  .login__inner { grid-template-columns: minmax(0, 440px); justify-content: center; }
  .login__intro { display: none; }
  .card__mobile-brand { display: flex; justify-content: center; margin-bottom: 8px; }
}
@media (max-width: 480px) {
  .card { padding: 22px 18px 18px; }
}
</style>
