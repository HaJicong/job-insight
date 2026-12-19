<script setup lang="ts">
/**
 * 登录 / 注册（全息求职领航舱门户）：
 * 深空星系 + 双极光氛围层 + 五航站微卡悬停联动大罗盘 + GlowBorderCard 锥形追光玻璃登录卡，支持游客一键体验。
 * 成功后按 ?redirect= 跳回（缺省驾驶舱）。
 */
import { computed, reactive, ref, type Component } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NForm, NFormItem, NInput, NTabPane, NTabs, useMessage, type FormInst, type FormRules } from 'naive-ui';
import {
  ArrowLeft,
  IdCard,
  KeyRound,
  Radar,
  Route as RouteIcon,
  ScanSearch,
  Sparkles,
  Stethoscope,
  Target,
  UserRound,
} from 'lucide-vue-next';
import GalaxyBackground from '@/components/effects/GalaxyBackground.vue';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import ClickSpark from '@/components/effects/ClickSpark.vue';
import GlowBorderCard from '@/components/effects/GlowBorderCard.vue';
import BrandMark from '@/components/common/BrandMark.vue';
import CompassDial from '@/components/effects/CompassDial.vue';
import { useAuthStore } from '@/stores/auth';
import { useSystemStore } from '@/stores/system';
import { safeRedirect } from '@/utils/route';
import { isObsidian } from '@/theme/mode';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const auth = useAuthStore();
const system = useSystemStore();

const tab = ref<'login' | 'register'>(route.query.tab === 'register' ? 'register' : 'login');
const busy = ref<'' | 'login' | 'register' | 'demo'>('');
const focusIdx = ref<number | null>(null);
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

interface IntroStation {
  station: number;
  code: string;
  icon: Component;
  title: string;
  text: string;
  wide?: boolean;
}

const features: IntroStation[] = [
  { station: 1, code: '01', icon: Radar, title: '六维市场洞察', text: '职位、薪资与技能星图全维穿透' },
  { station: 2, code: '02', icon: ScanSearch, title: 'JD 证据透镜', text: '粘贴岗位描述，技能证据原文定位' },
  { station: 3, code: '03', icon: Stethoscope, title: '技能缺口体检', text: '对照市场雷达，量化缺口解锁岗位' },
  { station: 4, code: '04', icon: RouteIcon, title: '地铁学习路线', text: '按边际收益排期，分阶解锁可投岗' },
  { station: 5, code: '05', icon: Target, title: '逐岗精准匹配 × AI 问数', text: '五环证据链筛选可投好岗，自然语言对话直查数仓视图', wide: true },
];

const telemetryItems = [
  '20,000+ 招聘样本',
  'Hive 5 层 97 表数仓',
  '原文 Span 证据锚定',
  '5 层 AST 护栏',
];
</script>

<template>
  <div class="login">
    <ClickSpark v-if="!isObsidian" />
    <div class="login__bg" aria-hidden="true">
      <GalaxyBackground :density="0.82" :brightness="0.88" :focal="[0.28, 0.45]" />
      <div v-if="!isObsidian" class="login__aurora" />
      <StarfieldGrid :stars="0" :grid="false" floor />
    </div>

    <RouterLink to="/" class="login__back"><ArrowLeft :size="16" />返回首页</RouterLink>

    <div class="login__inner">
      <aside class="login__intro">
        <div class="login__brand-row">
          <BrandMark :size="42" />
        </div>

        <div class="login__eyebrow-wrap">
          <span class="login__eyebrow-pill">
            <i class="login__eyebrow-dot" />
            <span class="eyebrow">JOBCOMPASS · 全息求职领航舱</span>
          </span>
        </div>

        <h1 class="login__headline">继续你的<span class="text-gradient">求职航线</span></h1>
        <p class="login__lead">登录后，个人技能档案、双层缺口体检与个性化学习路线将全程随航同步。</p>

        <ul class="login__features" aria-label="五步求职领航能力矩阵">
          <li
            v-for="f in features"
            :key="f.station"
            class="login__feature-card"
            :class="{ 'is-wide': f.wide, 'is-focus': focusIdx === f.station }"
            tabindex="0"
            @mouseenter="focusIdx = f.station"
            @mouseleave="focusIdx = null"
            @focus="focusIdx = f.station"
            @blur="focusIdx = null"
          >
            <span class="login__feature-icon">
              <component :is="f.icon" :size="17" :stroke-width="1.85" />
            </span>
            <div class="login__feature-copy">
              <div class="login__feature-head">
                <b>{{ f.title }}</b>
                <em class="login__feature-code num-cond">{{ f.code }}</em>
              </div>
              <p>{{ f.text }}</p>
            </div>
          </li>
        </ul>

        <div class="login__telemetry" aria-label="底层工程指标背书">
          <template v-for="(item, idx) in telemetryItems" :key="item">
            <span class="login__telemetry-item">
              <i v-if="idx === 0" class="login__telemetry-dot" />
              {{ item }}
            </span>
            <span v-if="idx < telemetryItems.length - 1" class="login__telemetry-sep" aria-hidden="true">·</span>
          </template>
        </div>

        <div class="login__dial">
          <CompassDial :lit="5" :focus="focusIdx" />
        </div>
      </aside>

      <GlowBorderCard class="login__card-shell" resting :glow-radius="16">
        <section class="card" aria-label="登录与注册">
          <span class="card__specular" aria-hidden="true" />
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
                <n-button attr-type="submit" type="primary" size="large" block :loading="busy === 'login'" :disabled="!!busy && busy !== 'login'">
                  登录
                </n-button>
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
      </GlowBorderCard>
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
  pointer-events: none;
}
/* 双极光径向辉光层（呼应 AppLayout 全息极夜领航舱） */
.login__aurora {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(52% 46% at 22% 16%, rgba(45, 212, 230, 0.07), transparent 72%),
    radial-gradient(46% 52% at 86% 22%, rgba(124, 140, 255, 0.08), transparent 72%),
    radial-gradient(48% 44% at 64% 90%, rgba(192, 132, 252, 0.04), transparent 74%);
}
.login__back {
  position: absolute;
  top: 24px;
  left: clamp(16px, 5vw, 72px);
  z-index: 3;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 12px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-1, var(--surface));
  -webkit-backdrop-filter: blur(10px);
  backdrop-filter: blur(10px);
  color: var(--text-2);
  font-size: var(--fs-14);
  text-decoration: none;
  transition: all var(--dur-1) var(--ease);
}
.login__back:hover {
  color: var(--brand);
  border-color: var(--line-strong);
  background: var(--surface-2, var(--bg-2));
}

.login__inner {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 440px;
  align-items: center;
  gap: clamp(32px, 5.5vw, 88px);
  width: 100%;
  max-width: 1220px;
  margin: auto;
}
.login__intro {
  position: relative;
  isolation: isolate;
  min-width: 0;
}
.login__brand-row {
  display: flex;
  align-items: center;
}
.login__eyebrow-wrap {
  margin-top: 20px;
}
.login__eyebrow-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 13px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-1, var(--surface));
}
.login__eyebrow-pill .eyebrow {
  letter-spacing: 0.18em;
}
.login__eyebrow-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
}
.login__headline {
  margin: 14px 0 10px;
  font-size: clamp(32px, 3.5vw, 50px);
  font-weight: 800;
  line-height: 1.18;
  letter-spacing: 0.04em;
  color: var(--text-1);
}
.login__lead {
  margin: 0;
  max-width: 540px;
  font-size: var(--fs-16);
  color: var(--text-2);
}

/* 五步航站玻璃微卡（悬停实时点亮并脉冲右侧罗盘对应航站） */
.login__features {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 11px;
  max-width: 560px;
  margin: 24px 0 0;
  padding: 0;
  list-style: none;
}
.login__feature-card {
  position: relative;
  display: flex;
  gap: 11px;
  align-items: flex-start;
  padding: 11px 13px;
  border: 1px solid var(--line);
  border-radius: 13px;
  background: var(--surface-1, var(--surface));
  box-shadow: var(--specular-top);
  -webkit-backdrop-filter: blur(12px);
  backdrop-filter: blur(12px);
  cursor: default;
  transition:
    transform var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    background-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.login__feature-card.is-wide {
  grid-column: 1 / -1;
}
.login__feature-card:hover,
.login__feature-card.is-focus {
  transform: translateY(-2px);
  border-color: color-mix(in srgb, var(--brand) 52%, transparent);
  background: var(--surface-2, var(--surface-hover));
  box-shadow: var(--shadow-card);
}
.login__feature-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 28%, transparent);
  transition: all var(--dur-2) var(--ease);
}
.login__feature-card:hover .login__feature-icon,
.login__feature-card.is-focus .login__feature-icon {
  color: var(--text-on-brand);
  background: var(--brand);
  box-shadow: none;
}
.login__feature-copy {
  min-width: 0;
  flex: 1;
}
.login__feature-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.login__feature-copy b {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--text-1);
  line-height: 1.3;
}
.login__feature-code {
  flex-shrink: 0;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  font-style: normal;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.login__feature-card:hover .login__feature-code,
.login__feature-card.is-focus .login__feature-code {
  color: var(--brand);
}
.login__feature-copy p {
  margin: 4px 0 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--text-2);
}

/* 底部硬核工程遥测徽标条 */
.login__telemetry {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 9px;
  margin-top: 20px;
  padding: 7px 14px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-sunken);
  -webkit-backdrop-filter: blur(10px);
  backdrop-filter: blur(10px);
  font-family: var(--font-num-cond);
  font-size: 13px;
  letter-spacing: 0.04em;
  color: var(--text-2);
}
.login__telemetry-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.login__telemetry-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ok);
}
.login__telemetry-sep {
  color: var(--brand);
  opacity: 0.7;
}

/* 罗盘压在介绍区与玻璃登录卡之间，961–1280px 保留为柔和全息底纹 */
.login__dial {
  position: absolute;
  top: 50%;
  right: -250px;
  z-index: -1;
  width: 440px;
  transform: translateY(-50%);
  opacity: 0.46;
  pointer-events: none;
  transition:
    opacity var(--dur-3) var(--ease),
    width var(--dur-3) var(--ease),
    right var(--dur-3) var(--ease);
}
@media (max-width: 1280px) {
  .login__dial {
    right: -120px;
    width: 360px;
    opacity: 0.24;
  }
}

/* 右侧锥形追光玻璃登录卡外壳 */
.login__card-shell {
  border-radius: 20px;
  box-shadow: var(--shadow-pop);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
}
.card {
  position: relative;
  padding: 28px 32px 24px;
  border-radius: inherit;
  background: var(--surface-strong);
  box-shadow:
    var(--specular-top),
    inset 0 0 0 1px var(--line);
}
html[data-theme='obsidian'] .login__back,
html[data-theme='obsidian'] .login__feature-card,
html[data-theme='obsidian'] .login__telemetry,
html[data-theme='obsidian'] .login__card-shell {
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
.card__specular {
  position: absolute;
  top: 0;
  left: 14%;
  right: 14%;
  height: 1px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, var(--brand) 55%, transparent), transparent);
  opacity: 0.7;
  pointer-events: none;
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
  font-size: 12.5px;
  line-height: 1.5;
  text-align: center;
  color: var(--text-2);
}

@media (min-width: 1680px) {
  .login__inner {
    max-width: 1320px;
    grid-template-columns: minmax(0, 1fr) 460px;
  }
  .login__features {
    max-width: 600px;
  }
}

@media (max-width: 1080px) {
  .login__telemetry {
    border-radius: 14px;
  }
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

/* ========== Round 4: Obsidian Login Overrides ========== */
html[data-theme='obsidian'] .login__headline {
  font-weight: 700;
  letter-spacing: 0.02em;
}
html[data-theme='obsidian'] .login__feature-card {
  border-radius: var(--radius-ctl);
}
html[data-theme='obsidian'] .login__feature-icon {
  border-radius: var(--radius-sm);
}
html[data-theme='obsidian'] .login__card-shell {
  border-radius: var(--radius-card);
}
html[data-theme='obsidian'] .card {
  background: transparent;
  box-shadow: var(--specular-top);
}
html[data-theme='obsidian'] .card__specular {
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.12), transparent);
  opacity: 1;
}
@media (max-width: 1080px) {
  html[data-theme='obsidian'] .login__telemetry {
    border-radius: var(--radius-ctl);
  }
}
</style>
