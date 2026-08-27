<script setup lang="ts">
import { computed, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useMessage } from 'naive-ui';
import { ArrowRight, BrainCircuit, BriefcaseBusiness, DatabaseZap, LockKeyhole, LogIn, Mail, Radar, UserPlus, UserRound, WalletCards } from 'lucide-vue-next';
import { useAuthStore } from '@/stores/auth';
import ThemeToggle from '@/components/common/ThemeToggle.vue';
import RainbowButton from '@/components/effects/RainbowButton.vue';
import ShinyTitle from '@/components/effects/ShinyTitle.vue';
import { getErrorMessage } from '@/utils/errors';

const router = useRouter();
const route = useRoute();
const message = useMessage();
const authStore = useAuthStore();

const form = reactive({
  username: 'admin',
  password: '',
  confirmPassword: '',
  displayName: '',
  email: '',
});

const loading = ref(false);
const authMode = ref<'login' | 'register'>('login');
const isRegisterMode = computed(() => authMode.value === 'register');
const emailPattern = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const actionDisabled = computed(() => {
  if (loading.value || authStore.loading) return true;
  if (!form.username || !form.password) return true;
  if (!isRegisterMode.value) return false;
  return form.password.length < 8 || form.password !== form.confirmPassword;
});

const loginHighlights = [
  { label: '岗位明细', value: '20,000', caption: 'MariaDB clean_jobs 当前记录', icon: BriefcaseBusiness },
  { label: 'AI 岗位', value: '6,698', caption: 'AI/算法/大模型相关', icon: BrainCircuit },
  { label: '薪资样本', value: '16,726', caption: '可进入薪资统计', icon: WalletCards },
];

async function handleLogin() {
  if (!form.username || !form.password) return;
  loading.value = true;
  try {
    await authStore.login(form);
    message.success('登录成功，欢迎进入智岗洞察');
    await router.replace(String(route.query.redirect || '/dashboard'));
  } catch (error) {
    message.error(getErrorMessage(error, '登录失败，请稍后再试'));
  } finally {
    loading.value = false;
  }
}

async function handleRegister() {
  if (!form.username || !form.password || !form.confirmPassword) return;
  if (form.password.length < 8) {
    message.warning('密码至少需要 8 位');
    return;
  }
  if (form.password !== form.confirmPassword) {
    message.warning('两次输入的密码不一致');
    return;
  }
  const email = form.email.trim();
  if (email && !emailPattern.test(email)) {
    message.warning('请输入有效的邮箱地址，或留空');
    return;
  }
  loading.value = true;
  try {
    await authStore.register({
      username: form.username.trim(),
      password: form.password,
      displayName: form.displayName.trim() || undefined,
      email: email || undefined,
    });
    message.success('注册成功，已进入智岗洞察');
    await router.replace(String(route.query.redirect || '/dashboard'));
  } catch (error) {
    message.error(getErrorMessage(error, '注册失败，请稍后再试'));
  } finally {
    loading.value = false;
  }
}

function handleSubmit() {
  if (isRegisterMode.value) {
    void handleRegister();
    return;
  }
  void handleLogin();
}

function switchAuthMode(mode: 'login' | 'register') {
  if (authMode.value === mode) return;
  authMode.value = mode;
  form.password = '';
  form.confirmPassword = '';
  if (mode === 'register' && form.username === 'admin') {
    form.username = '';
  }
  if (mode === 'login' && !form.username) {
    form.username = 'admin';
  }
}
</script>

<template>
  <main class="login-stage login-page relative min-h-screen overflow-hidden px-5 py-5 text-white md:px-8 md:py-8">
    <div class="login-theme-toggle absolute right-8 top-8 z-20">
      <ThemeToggle />
    </div>

    <section class="login-shell relative z-10 mx-auto grid min-h-[calc(100vh-40px)] max-w-6xl grid-cols-1 items-center gap-8 lg:grid-cols-[minmax(0,1fr)_430px]">
      <div v-motion :initial="{ opacity: 0, y: 20 }" :enter="{ opacity: 1, y: 0 }" class="login-hero max-w-2xl">
        <div class="login-kicker mb-5 inline-flex items-center gap-2 rounded-full glass-chip px-4 py-2 text-sm text-[#b4befe]">
          <Radar :size="16" />
          AI 岗位智能洞察平台
        </div>
        <h1 class="login-title max-w-3xl text-5xl font-semibold leading-tight md:text-6xl">
          智岗洞察
          <span class="block">
            <ShinyTitle text="让岗位数据自己说话" />
          </span>
        </h1>
        <p class="login-subtitle mt-5 max-w-xl text-base leading-8 text-[#bac2de] md:text-lg">
          汇聚招聘岗位、技能画像、城市薪资与链路运行状态，把 AI 人才市场趋势整理成可解释、可追踪的分析工作台。
        </p>

        <div class="login-highlights mt-8 grid max-w-2xl grid-cols-1 gap-3 sm:grid-cols-3">
          <div v-for="item in loginHighlights" :key="item.label" class="login-highlight-card hero-glass-card rounded-lg p-4">
            <div class="login-highlight-icon mb-4 grid h-10 w-10 place-items-center rounded-lg bg-[#89b4fa]/12 text-[#89b4fa] ring-1 ring-[#89b4fa]/20">
              <component :is="item.icon" :size="20" />
            </div>
            <p class="text-3xl font-semibold text-[#cdd6f4]">{{ item.value }}</p>
            <p class="mt-1 text-sm text-[#bac2de]">{{ item.label }}</p>
            <p class="mt-2 text-xs leading-5 text-[#7f849c]">{{ item.caption }}</p>
          </div>
        </div>
      </div>

      <div v-motion :initial="{ opacity: 0, x: 28 }" :enter="{ opacity: 1, x: 0 }" class="login-panel-wrap ml-auto w-full max-w-[450px]">
        <div class="login-card rounded-lg p-7">
          <div class="login-card-header mb-8 flex items-center justify-between">
            <div>
              <p class="login-eyebrow text-sm text-[#b4befe]">Secure Console</p>
              <h2 class="mt-2 text-2xl font-semibold">{{ isRegisterMode ? '创建账号' : '登录工作台' }}</h2>
            </div>
            <div class="login-card-icon grid h-12 w-12 place-items-center rounded-lg bg-[#89b4fa]/12 text-[#89b4fa] ring-1 ring-[#89b4fa]/25">
              <DatabaseZap :size="24" />
            </div>
          </div>

          <div class="login-mode-switch mb-5 grid grid-cols-2">
            <button :class="{ active: !isRegisterMode }" type="button" @click="switchAuthMode('login')">
              <LogIn :size="16" />
              <span>登录</span>
            </button>
            <button :class="{ active: isRegisterMode }" type="button" @click="switchAuthMode('register')">
              <UserPlus :size="16" />
              <span>注册</span>
            </button>
          </div>

          <n-form class="login-form" @submit.prevent="handleSubmit">
            <n-form-item label="账号">
              <n-input v-model:value="form.username" size="large" placeholder="请输入账号" clearable :input-props="{ autocomplete: 'username' }">
                <template #prefix>
                  <UserRound :size="17" />
                </template>
              </n-input>
            </n-form-item>
            <template v-if="isRegisterMode">
              <n-form-item label="显示名称">
                <n-input v-model:value="form.displayName" size="large" placeholder="可选" clearable :input-props="{ autocomplete: 'name' }">
                  <template #prefix>
                    <UserRound :size="17" />
                  </template>
                </n-input>
              </n-form-item>
              <n-form-item label="邮箱">
                <n-input v-model:value="form.email" size="large" placeholder="可选" clearable :input-props="{ autocomplete: 'email' }">
                  <template #prefix>
                    <Mail :size="17" />
                  </template>
                </n-input>
              </n-form-item>
            </template>
            <n-form-item label="密码">
              <n-input
                v-model:value="form.password"
                size="large"
                type="password"
                show-password-on="click"
                placeholder="请输入密码"
                :input-props="{ autocomplete: isRegisterMode ? 'new-password' : 'current-password' }"
                @keyup.enter="handleSubmit"
              >
                <template #prefix>
                  <LockKeyhole :size="17" />
                </template>
              </n-input>
            </n-form-item>
            <div v-if="!isRegisterMode" class="mb-3 flex justify-end">
              <RouterLink class="login-forgot-link" to="/forgot-password">忘记密码？</RouterLink>
            </div>
            <n-form-item v-if="isRegisterMode" label="确认密码">
              <n-input
                v-model:value="form.confirmPassword"
                size="large"
                type="password"
                show-password-on="click"
                placeholder="请再次输入密码"
                :input-props="{ autocomplete: 'new-password' }"
                @keyup.enter="handleSubmit"
              >
                <template #prefix>
                  <LockKeyhole :size="17" />
                </template>
              </n-input>
            </n-form-item>
            <p class="login-form-hint">
              {{ isRegisterMode ? '新账号默认 viewer 权限，可浏览岗位分析数据。' : '默认填入管理员账号；口令请使用总控同步的测试口令。' }}
            </p>
            <RainbowButton
              class="login-primary-action mt-2 w-full"
              :loading="loading || authStore.loading"
              :disabled="actionDisabled"
              @click="handleSubmit"
            >
              <span>{{ isRegisterMode ? '注册并进入系统' : '进入系统' }}</span>
              <UserPlus v-if="isRegisterMode" :size="18" />
              <ArrowRight v-else :size="18" />
            </RainbowButton>
          </n-form>
        </div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.login-page {
  isolation: isolate;
}

.login-page::before {
  opacity: 0.58;
  background-size: 48px 48px;
  mask-image: linear-gradient(90deg, transparent, black 12%, black 88%, transparent);
}

.login-page::after {
  opacity: 0.54;
  background:
    linear-gradient(112deg, transparent 0 35%, rgba(180, 190, 254, 0.08) 48%, transparent 63%),
    linear-gradient(90deg, rgba(137, 180, 250, 0.05), transparent 24%, transparent 78%, rgba(148, 226, 213, 0.04)),
    linear-gradient(180deg, rgba(255, 255, 255, 0.04), transparent 36%);
}

.login-shell {
  width: min(1280px, calc(100vw - 64px));
  max-width: 1280px;
  gap: clamp(44px, 6vw, 88px);
  grid-template-columns: minmax(0, 1fr) minmax(410px, 500px);
}

.login-hero {
  max-width: 760px;
}

.login-kicker {
  color: #b7c8ff;
  border-color: rgba(180, 190, 254, 0.28);
  background:
    linear-gradient(135deg, rgba(137, 180, 250, 0.18), rgba(148, 226, 213, 0.08)),
    rgba(20, 24, 42, 0.56);
}

.login-title {
  letter-spacing: 0;
  text-shadow: 0 20px 60px rgba(0, 0, 0, 0.42);
}

.login-title :deep(.shiny-title) {
  line-height: 1.08;
}

.login-subtitle {
  max-width: 650px;
  color: rgba(205, 214, 244, 0.86);
  text-wrap: pretty;
}

.login-highlights {
  max-width: 720px;
}

.login-highlight-card {
  position: relative;
  min-height: 156px;
  overflow: hidden;
  border-color: rgba(180, 190, 254, 0.24);
  background:
    linear-gradient(145deg, rgba(205, 214, 244, 0.11), transparent 48%),
    rgba(24, 24, 37, 0.58);
  box-shadow: 0 18px 54px rgba(0, 0, 0, 0.22), inset 0 1px 0 rgba(255, 255, 255, 0.08);
}

.login-highlight-card::after {
  position: absolute;
  right: 0;
  bottom: 0;
  left: 0;
  height: 2px;
  content: '';
  background: linear-gradient(90deg, #89b4fa, #94e2d5, transparent);
  opacity: 0.54;
}

.login-highlight-icon {
  border-radius: 10px;
}

.login-panel-wrap {
  max-width: 500px;
}

.login-card {
  position: relative;
  overflow: hidden;
  padding: clamp(28px, 3vw, 36px);
  border-color: rgba(180, 190, 254, 0.28);
  background:
    linear-gradient(145deg, rgba(255, 255, 255, 0.11), transparent 34%),
    linear-gradient(180deg, rgba(26, 27, 47, 0.92), rgba(17, 18, 32, 0.96));
  box-shadow:
    0 34px 110px rgba(0, 0, 0, 0.44),
    0 0 0 1px rgba(137, 180, 250, 0.04),
    inset 0 1px 0 rgba(255, 255, 255, 0.14);
}

.login-card::before {
  position: absolute;
  top: 0;
  right: 28px;
  left: 28px;
  height: 1px;
  content: '';
  background: linear-gradient(90deg, transparent, rgba(148, 226, 213, 0.56), rgba(180, 190, 254, 0.34), transparent);
}

.login-card-header {
  margin-bottom: 30px;
}

.login-eyebrow {
  color: #adc2ff;
  letter-spacing: 0;
}

.login-card-icon {
  border-radius: 12px;
  background: rgba(137, 180, 250, 0.1);
}

.login-mode-switch {
  height: 46px;
  gap: 4px;
  padding: 4px;
  border: 1px solid rgba(137, 180, 250, 0.2);
  border-radius: 12px;
  background: rgba(9, 14, 27, 0.44);
}

.login-mode-switch button {
  display: inline-flex;
  min-width: 0;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: rgba(205, 214, 244, 0.72);
  font-size: 14px;
  font-weight: 720;
  border-radius: 9px;
  transition: background 180ms ease, color 180ms ease, box-shadow 180ms ease;
}

.login-mode-switch button.active {
  color: #e8f2ff;
  background: linear-gradient(145deg, rgba(137, 180, 250, 0.22), rgba(148, 226, 213, 0.12));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.12), 0 10px 24px rgba(0, 0, 0, 0.18);
}

.login-form :deep(.n-form-item) {
  margin-bottom: 14px;
}

.login-form :deep(.n-form-item-label) {
  min-height: 22px;
  padding-bottom: 7px;
  color: rgba(205, 214, 244, 0.8);
  font-size: 13px;
  letter-spacing: 0;
}

.login-form :deep(.n-input) {
  --n-height: 52px;
  --n-color: rgba(9, 14, 27, 0.58) !important;
  --n-color-focus: rgba(11, 18, 32, 0.82) !important;
  --n-color-disabled: rgba(9, 14, 27, 0.46) !important;
  --n-border: 1px solid rgba(137, 180, 250, 0.2) !important;
  --n-border-hover: 1px solid rgba(148, 226, 213, 0.54) !important;
  --n-border-focus: 1px solid rgba(148, 226, 213, 0.72) !important;
  --n-box-shadow-focus: 0 0 0 3px rgba(94, 234, 212, 0.12) !important;
  --n-text-color: #dce7ff !important;
  --n-placeholder-color: rgba(186, 194, 222, 0.48) !important;
  --n-icon-color: rgba(137, 180, 250, 0.76) !important;
  border-radius: 12px;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08), 0 16px 36px rgba(0, 0, 0, 0.22);
}

.login-form :deep(.n-input-wrapper) {
  padding: 0 16px;
}

.login-form :deep(input:-webkit-autofill),
.login-form :deep(input:-webkit-autofill:hover),
.login-form :deep(input:-webkit-autofill:focus) {
  box-shadow: inset 0 0 0 1000px rgba(9, 14, 27, 0.92) !important;
  -webkit-text-fill-color: #dce7ff !important;
  caret-color: #dce7ff;
  transition: background-color 9999s ease-in-out 0s;
}

.login-form-hint {
  margin: -4px 0 14px;
  color: rgba(186, 194, 222, 0.58);
  font-size: 12px;
  line-height: 1.6;
}

.login-forgot-link {
  color: #94e2d5;
  font-size: 13px;
  transition: color 180ms ease;
}

.login-forgot-link:hover {
  color: #c7fff5;
}

.login-primary-action {
  min-height: 52px;
  border-radius: 12px;
}

.login-primary-action:disabled {
  border-color: rgba(137, 180, 250, 0.18);
  background:
    linear-gradient(145deg, rgba(20, 27, 45, 0.72), rgba(18, 18, 32, 0.78)) padding-box,
    linear-gradient(90deg, rgba(137, 180, 250, 0.35), rgba(148, 226, 213, 0.25), rgba(244, 114, 182, 0.25)) border-box;
  opacity: 0.74;
}

.login-secondary-action {
  display: inline-flex;
  min-height: 50px;
  align-items: center;
  justify-content: center;
  gap: 9px;
  color: #d8e3fb;
  font-weight: 760;
  border: 1px solid rgba(180, 190, 254, 0.24);
  border-radius: 12px;
  background:
    linear-gradient(145deg, rgba(137, 180, 250, 0.1), rgba(148, 226, 213, 0.06)),
    rgba(10, 15, 28, 0.52);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1);
  transition: transform 180ms ease, border-color 180ms ease, background 180ms ease;
}

.login-secondary-action:hover {
  border-color: rgba(148, 226, 213, 0.48);
  background:
    linear-gradient(145deg, rgba(137, 180, 250, 0.16), rgba(148, 226, 213, 0.1)),
    rgba(10, 15, 28, 0.64);
  transform: translateY(-1px);
}

@media (max-width: 1024px) {
  .login-shell {
    width: min(760px, calc(100vw - 40px));
    grid-template-columns: 1fr;
    padding-top: 54px;
    padding-bottom: 24px;
  }

  .login-panel-wrap {
    max-width: 100%;
    margin-left: 0;
  }
}

@media (max-width: 640px) {
  .login-stage {
    padding: 18px;
  }

  .login-theme-toggle {
    top: 18px;
    right: 18px;
  }

  .login-shell {
    width: 100%;
    gap: 22px;
    padding-top: 58px;
  }

  .login-title {
    font-size: 2.42rem;
    line-height: 1.08;
  }

  .login-title :deep(.shiny-title::after) {
    display: none;
  }

  .login-subtitle {
    font-size: 0.98rem;
    line-height: 1.72;
  }

  .login-highlights {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
    margin-top: 22px;
  }

  .login-highlight-card {
    min-height: 112px;
    padding: 12px;
  }

  .login-highlight-icon {
    width: 32px;
    height: 32px;
    margin-bottom: 10px;
  }

  .login-highlight-card p:first-of-type {
    font-size: 1.55rem;
    line-height: 1.1;
  }

  .login-highlight-card p:nth-of-type(2) {
    font-size: 0.78rem;
  }

  .login-highlight-card p:nth-of-type(3) {
    display: none;
  }

  .login-card {
    padding: 22px;
  }
}
</style>

<style>
@keyframes login-primary-rainbow-border {
  to {
    background-position: 0 0, 200% 0;
  }
}

@keyframes login-primary-rainbow-glow {
  to {
    background-position: 200% 0;
  }
}

:root:not([data-theme='light']) .login-primary-action:not(:disabled) {
  color: #f8fafc;
  background:
    linear-gradient(145deg, rgba(13, 18, 33, 0.96), rgba(16, 24, 42, 0.94)) padding-box,
    linear-gradient(90deg, rgba(137, 180, 250, 0.62), rgba(148, 226, 213, 0.46), rgba(203, 166, 247, 0.48)) border-box;
  background-position: 0 0, 0 0;
  background-size: 100% 100%, 200% 100%;
  box-shadow:
    0 18px 46px rgba(0, 0, 0, 0.32),
    0 0 0 1px rgba(137, 180, 250, 0.1),
    inset 0 1px 0 rgba(255, 255, 255, 0.16);
  animation: login-primary-rainbow-border var(--speed) linear infinite;
}

:root:not([data-theme='light']) .login-primary-action:not(:disabled)::before {
  bottom: -18%;
  width: 54%;
  height: 18%;
  background: linear-gradient(90deg, rgba(137, 180, 250, 0.3), rgba(148, 226, 213, 0.22), rgba(203, 166, 247, 0.22));
  background-size: 200% 100%;
  opacity: 0.62;
  filter: blur(16px);
  animation: login-primary-rainbow-glow var(--speed) linear infinite;
}

:root:not([data-theme='light']) .login-primary-action:not(:disabled):hover {
  border-color: transparent;
  background:
    linear-gradient(145deg, rgba(16, 24, 42, 0.98), rgba(18, 27, 48, 0.96)) padding-box,
    linear-gradient(90deg, rgba(137, 180, 250, 0.72), rgba(148, 226, 213, 0.54), rgba(203, 166, 247, 0.56)) border-box;
  background-position: 0 0, 0 0;
  background-size: 100% 100%, 200% 100%;
  box-shadow:
    0 20px 50px rgba(0, 0, 0, 0.34),
    0 0 0 1px rgba(137, 180, 250, 0.14),
    0 0 24px rgba(137, 180, 250, 0.1),
    inset 0 1px 0 rgba(255, 255, 255, 0.18);
}

:root[data-theme='light'] .login-page {
  --login-panel-surface:
    linear-gradient(145deg, rgba(255, 255, 255, 0.22), rgba(255, 255, 255, 0.055) 34%, rgba(102, 124, 240, 0.06) 68%),
    linear-gradient(180deg, rgba(218, 229, 243, 0.98), rgba(199, 214, 233, 0.96));
  --login-panel-surface-hover:
    linear-gradient(145deg, rgba(255, 255, 255, 0.3), rgba(255, 255, 255, 0.08) 34%, rgba(102, 124, 240, 0.075) 68%),
    linear-gradient(180deg, rgba(222, 233, 246, 0.99), rgba(202, 217, 236, 0.98));
  --login-panel-border: rgba(105, 125, 158, 0.56);
  --login-panel-shadow:
    0 20px 48px rgba(76, 96, 126, 0.16),
    0 1px 2px rgba(83, 102, 130, 0.1),
    inset 0 1px 1px rgba(255, 255, 255, 0.58),
    inset 0 -1px 0 rgba(117, 136, 164, 0.22);
  color: var(--text-primary);
  background:
    radial-gradient(circle at 12% 10%, rgba(102, 124, 240, 0.16), transparent 25%),
    radial-gradient(circle at 88% 16%, rgba(85, 183, 232, 0.13), transparent 28%),
    radial-gradient(circle at 70% 70%, rgba(37, 200, 122, 0.09), transparent 30%),
    linear-gradient(135deg, rgba(255, 255, 255, 0.12), transparent 34%),
    linear-gradient(180deg, #e5edf7 0%, #dce7f3 42%, #d1ddeb 100%);
}

:root[data-theme='light'] .login-page::before {
  opacity: 0.3;
  background-image:
    linear-gradient(rgba(121, 138, 168, 0.075) 1px, transparent 1px),
    linear-gradient(90deg, rgba(121, 138, 168, 0.06) 1px, transparent 1px);
}

:root[data-theme='light'] .login-page::after {
  opacity: 0.34;
  background:
    linear-gradient(115deg, transparent 0 34%, rgba(102, 124, 240, 0.08) 49%, transparent 66%),
    linear-gradient(90deg, rgba(37, 200, 122, 0.045), transparent 22%, transparent 80%, rgba(85, 183, 232, 0.055));
}

:root[data-theme='light'] .login-kicker {
  color: var(--brand);
  border-color: var(--login-panel-border);
  background: var(--login-panel-surface);
  box-shadow: var(--login-panel-shadow);
}

:root[data-theme='light'] .login-title {
  color: var(--text-primary);
  text-shadow: 0 14px 34px rgba(105, 121, 146, 0.16);
}

:root[data-theme='light'] .login-title .shiny-title {
  color: transparent;
  background: linear-gradient(92deg, #667cf0 0%, #25c87a 34%, #f2a317 58%, #596579 82%, #667cf0 100%);
  background-clip: text;
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
}

:root[data-theme='light'] .login-subtitle {
  color: var(--text-secondary);
  text-shadow: none;
}

:root[data-theme='light'] .login-highlight-card {
  border-color: var(--login-panel-border);
  background: var(--login-panel-surface);
  box-shadow: var(--login-panel-shadow);
}

:root[data-theme='light'] .login-highlight-card p:first-of-type {
  color: var(--text-primary) !important;
}

:root[data-theme='light'] .login-highlight-card p:nth-of-type(2) {
  color: var(--text-secondary) !important;
}

:root[data-theme='light'] .login-highlight-card p:nth-of-type(3) {
  color: var(--text-muted) !important;
}

:root[data-theme='light'] .login-card {
  color: var(--text-primary);
  border-color: var(--login-panel-border);
  background: var(--login-panel-surface);
  box-shadow: var(--login-panel-shadow);
}

:root[data-theme='light'] .login-eyebrow {
  color: var(--brand);
}

:root[data-theme='light'] .login-card h2 {
  color: var(--text-primary);
}

:root[data-theme='light'] .login-card-icon {
  color: var(--brand);
  background: rgba(102, 124, 240, 0.1);
}

:root[data-theme='light'] .login-mode-switch {
  border-color: var(--login-panel-border);
  background: rgba(211, 225, 242, 0.72);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.72);
}

:root[data-theme='light'] .login-mode-switch button {
  color: var(--text-muted);
}

:root[data-theme='light'] .login-mode-switch button.active {
  color: var(--text-primary);
  background: linear-gradient(145deg, rgba(246, 250, 255, 0.96), rgba(218, 230, 246, 0.9));
  box-shadow:
    0 8px 18px rgba(101, 119, 148, 0.12),
    inset 0 1px 1px rgba(255, 255, 255, 0.86);
}

:root[data-theme='light'] .login-form .n-form-item-label {
  color: var(--text-secondary);
}

:root[data-theme='light'] .login-form .n-input {
  --n-color: rgba(211, 225, 242, 0.92) !important;
  --n-color-focus: rgba(229, 239, 250, 0.98) !important;
  --n-border: 1px solid rgba(126, 146, 179, 0.62) !important;
  --n-border-hover: 1px solid rgba(102, 124, 240, 0.46) !important;
  --n-border-focus: 1px solid rgba(102, 124, 240, 0.62) !important;
  --n-box-shadow-focus: 0 0 0 3px rgba(102, 124, 240, 0.12) !important;
  --n-text-color: var(--text-primary) !important;
  --n-placeholder-color: rgba(71, 85, 105, 0.62) !important;
  --n-icon-color: rgba(102, 124, 240, 0.72) !important;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.78),
    0 10px 22px rgba(101, 119, 148, 0.1);
}

:root[data-theme='light'] .login-form input:-webkit-autofill,
:root[data-theme='light'] .login-form input:-webkit-autofill:hover,
:root[data-theme='light'] .login-form input:-webkit-autofill:focus {
  box-shadow: inset 0 0 0 1000px rgba(249, 252, 255, 0.98) !important;
  -webkit-text-fill-color: #1f2a3d !important;
  caret-color: #1f2a3d;
}

:root[data-theme='light'] .login-form-hint {
  color: var(--text-muted);
}

:root[data-theme='light'] .login-forgot-link {
  color: var(--brand);
}

:root[data-theme='light'] .login-forgot-link:hover {
  color: var(--brand-strong);
}

:root[data-theme='light'] .login-primary-action:not(:disabled) {
  color: var(--text-primary);
  border-color: transparent;
  background:
    linear-gradient(145deg, rgba(239, 246, 255, 0.98), rgba(203, 220, 243, 0.94)) padding-box,
    linear-gradient(90deg, rgba(102, 124, 240, 0.94), rgba(85, 183, 232, 0.86), rgba(37, 200, 122, 0.72), rgba(242, 163, 23, 0.68)) border-box;
  background-size: 100%;
  box-shadow:
    0 16px 32px rgba(76, 96, 126, 0.18),
    0 0 0 1px rgba(102, 124, 240, 0.24),
    0 0 26px rgba(85, 183, 232, 0.2),
    0 0 18px rgba(37, 200, 122, 0.12),
    inset 0 1px 1px rgba(255, 255, 255, 0.78),
    inset 0 -2px 0 rgba(85, 183, 232, 0.22);
  animation: none;
}

:root[data-theme='light'] .login-primary-action:not(:disabled)::before {
  bottom: -28%;
  width: 76%;
  height: 34%;
  background: linear-gradient(90deg, rgba(102, 124, 240, 0.38), rgba(85, 183, 232, 0.34), rgba(37, 200, 122, 0.26), rgba(242, 163, 23, 0.18));
  opacity: 0.96;
  filter: blur(18px);
  animation: none;
}

:root[data-theme='light'] .login-primary-action:not(:disabled):hover {
  background:
    linear-gradient(145deg, rgba(244, 249, 255, 0.99), rgba(210, 227, 247, 0.96)) padding-box,
    linear-gradient(90deg, rgba(102, 124, 240, 1), rgba(85, 183, 232, 0.92), rgba(37, 200, 122, 0.78), rgba(242, 163, 23, 0.72)) border-box;
  box-shadow:
    0 18px 36px rgba(76, 96, 126, 0.2),
    0 0 0 1px rgba(102, 124, 240, 0.28),
    0 0 30px rgba(85, 183, 232, 0.22),
    0 0 22px rgba(37, 200, 122, 0.14),
    inset 0 1px 1px rgba(255, 255, 255, 0.82),
    inset 0 -2px 0 rgba(85, 183, 232, 0.24);
}

:root[data-theme='light'] .login-secondary-action {
  color: var(--text-primary);
  border-color: var(--login-panel-border);
  background: var(--login-panel-surface);
  box-shadow: var(--login-panel-shadow);
}

:root[data-theme='light'] .login-secondary-action:hover {
  border-color: var(--line-strong);
  background: var(--login-panel-surface-hover);
}

:root[data-theme='light'] .login-primary-action:disabled {
  color: rgba(71, 85, 105, 0.76);
  border-color: rgba(121, 138, 168, 0.44);
  background:
    linear-gradient(145deg, rgba(215, 228, 244, 0.92), rgba(201, 216, 235, 0.9)) padding-box,
    linear-gradient(90deg, rgba(102, 124, 240, 0.3), rgba(85, 183, 232, 0.24), rgba(37, 200, 122, 0.18)) border-box;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.68),
    0 12px 24px rgba(101, 119, 148, 0.12);
  opacity: 1;
}

</style>
