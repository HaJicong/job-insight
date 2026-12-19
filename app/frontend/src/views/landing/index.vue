<script setup lang="ts">
/**
 * Landing 门面：星系 + 罗盘母题（首屏自动依次充能点亮五座航站 + 悬停航标实时联动）、
 * 全链路五层数仓与多大模型动态架构沙盘、实时 KPI、五步求职导航航线。
 * 接口不通时照常展示（KPI 显示占位）。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, useMessage } from 'naive-ui';
import {
  ArrowRight,
  BrainCircuit,
  ChevronDown,
  Compass,
  Database,
  Layers,
  LogIn,
  MonitorPlay,
  Radar,
  Route,
  ScanSearch,
  ShieldCheck,
  Sparkles,
  Stethoscope,
  Target,
} from 'lucide-vue-next';
import GalaxyBackground from '@/components/effects/GalaxyBackground.vue';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import LetterPullup from '@/components/effects/LetterPullup.vue';
import ClickSpark from '@/components/effects/ClickSpark.vue';
import KpiTile from '@/components/common/KpiTile.vue';
import { openCommandPalette } from '@/utils/commandPalette';
import BrandMark from '@/components/common/BrandMark.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import CompassDial from '@/components/effects/CompassDial.vue';
import VoyageRoute, { type VoyageStep } from './VoyageRoute.vue';
import ArchitectureSandbox from './ArchitectureSandbox.vue';
import { getOverview } from '@/api/market';
import type { Overview } from '@/api/types';
import { useAuthStore } from '@/stores/auth';
import { useSystemStore } from '@/stores/system';
import { prefetchCoreRoutesOnIdle, prefetchRoute } from '@/router';
import { formatDateTime } from '@/utils/format';
import { prefersReducedMotion } from '@/utils/motion';
import { isObsidian } from '@/theme/mode';

const router = useRouter();
const message = useMessage();
const auth = useAuthStore();
const system = useSystemStore();

const overview = ref<Overview | null>(null);
const kpiLoading = ref(true);
const demoLoading = ref(false);

/** 首屏罗盘自启动充能点亮（解决滚到第二屏才点亮导致首屏永远熄灭的问题） */
const heroLit = ref(0);
const voyageLit = ref(0);
const focusStep = ref<number | null>(null);
const dialLit = computed(() => Math.max(heroLit.value, voyageLit.value));

let bootTimers: number[] = [];

onMounted(async () => {
  if (prefersReducedMotion()) {
    heroLit.value = 5;
  } else {
    for (let i = 1; i <= 5; i++) {
      bootTimers.push(
        window.setTimeout(() => {
          heroLit.value = i;
        }, 480 + i * 280),
      );
    }
  }
  bootTimers.push(
    window.setTimeout(() => {
      prefetchCoreRoutesOnIdle();
    }, 1200),
  );
  try {
    overview.value = await getOverview();
  } catch {
    overview.value = null; // 接口不通：KPI 显示占位
  } finally {
    kpiLoading.value = false;
  }
});

onBeforeUnmount(() => {
  bootTimers.forEach(clearTimeout);
  bootTimers = [];
});

const kpiValue = (key: string) => overview.value?.kpis.find((k) => k.key === key)?.value ?? null;
const kpis = computed(() =>
  [
    { key: 'job_cnt', label: '岗位总数', unit: '个', tone: 'brand' as const, hint: '去重后的境内有效岗位数（分析口径，不含境外岗位）' },
    { key: 'skill_cnt', label: '技能标签数', unit: '项', tone: 'violet' as const, hint: '从岗位文本中抽取并归一后实际出现的标准技能数' },
    { key: 'city_cnt', label: '覆盖城市', unit: '座', tone: 'ok' as const, hint: '有岗位分布的境内城市数' },
    { key: 'salary_median', label: '月薪中位数', unit: '元/月', tone: 'gap' as const, hint: '有薪资岗位的月薪中位数（元/月，精确分位）' },
  ].map((k) => ({ ...k, value: kpiValue(k.key) })),
);

const batch = computed(() => overview.value?.batch ?? null);

const steps: VoyageStep[] = [
  { no: '01', title: '看市场', service: 'S6 市场洞察', desc: '六维分析与数据大屏：哪些方向在招、要什么技能、给多少钱。', to: '/app/insight', icon: Radar },
  { no: '02', title: '读岗位', service: 'S1 JD 透镜', desc: '粘贴任意 JD，大模型抽取技能并在原文标出证据，附市场热度与薪资溢价。', to: '/app/lens', icon: ScanSearch },
  { no: '03', title: '诊断自己', service: 'S2 技能体检', desc: '对照目标岗位群算匹配度，找出缺口和每项缺口可解锁的岗位数。', to: '/app/check', icon: Stethoscope },
  { no: '04', title: '规划路线', service: 'S3 学习路线', desc: '按边际收益与前置依赖排出分阶段路线，可投岗位逐阶段上升。', to: '/app/roadmap', icon: Route },
  { no: '05', title: '精准投递', service: 'S4 岗位匹配', desc: '按技能覆盖排序岗位，标出已具备与缺失技能和薪资分位。', to: '/app/jobs', icon: Target },
];

const techPillars = [
  { icon: Layers, text: 'Hive 5 层 · 97 表数仓' },
  { icon: BrainCircuit, text: '多大模型 · 原文 Span 证据锚定' },
  { icon: ShieldCheck, text: 'Text2SQL · 5 层 AST 安全防线' },
  { icon: Database, text: 'Azkaban 3 流调度 · 影子表原子回流' },
];

async function tryDemo() {
  demoLoading.value = true;
  try {
    await auth.demoLogin();
    await router.push('/app/cockpit');
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    demoLoading.value = false;
  }
}

function scrollToSection(id: string) {
  document.getElementById(id)?.scrollIntoView({ behavior: 'smooth' });
}
</script>

<template>
  <div class="landing">
    <ClickSpark v-if="!isObsidian" />

    <!-- 顶部导航 -->
    <header class="nav">
      <RouterLink to="/" class="nav__brand"><BrandMark :size="34" /></RouterLink>
      <nav class="nav__links">
        <button type="button" class="nav__link" @click="scrollToSection('arch')">数仓架构沙盘</button>
        <button type="button" class="nav__link" @click="scrollToSection('voyage')">五步求职领航</button>
        <a
          href="/screen"
          target="_blank"
          rel="noopener"
          class="nav__link nav__link--screen"
          @pointerenter="prefetchRoute('/screen')"
          @focus="prefetchRoute('/screen')"
        >
          <MonitorPlay :size="14" />3D 数据大屏
        </a>
      </nav>
      <div class="nav__right">
        <button type="button" class="nav__cmd" title="呼出答辩领航指令面板 (Ctrl + K)" @click="openCommandPalette()">
          <Compass :size="14" />
          <span>导览</span>
          <kbd class="num">Ctrl K</kbd>
        </button>
        <DataModeBadge size="sm" />
        <n-button
          v-if="auth.isAuthenticated"
          size="small"
          type="primary"
          @pointerenter="prefetchRoute('/app/cockpit')"
          @focus="prefetchRoute('/app/cockpit')"
          @click="router.push('/app/cockpit')"
        >
          进入驾驶舱<template #icon><ArrowRight :size="14" /></template>
        </n-button>
        <n-button
          v-else
          size="small"
          secondary
          @pointerenter="prefetchRoute('/login')"
          @focus="prefetchRoute('/login')"
          @click="router.push('/login')"
        >登录系统</n-button>
      </div>
    </header>

    <!-- 首屏 -->
    <section class="hero">
      <div class="hero__bg">
        <GalaxyBackground :density="1.15" :brightness="1.12" :glow-intensity="0.38" :focal="[0.72, 0.48]" />
        <StarfieldGrid :stars="0" :grid="false" floor />
        <div class="hero__vignette" />
      </div>

      <div class="hero__inner">
        <div class="hero__copy">
          <div class="hero__eyebrow-wrap">
            <span class="hero__eyebrow-pill">
              <i class="hero__pulse" />
              <span class="eyebrow">JobCompass · 大数据 × 多大模型求职领航系统</span>
            </span>
          </div>

          <LetterPullup as="h1" text="智岗罗盘" gradient class="hero__title" :delay="55" :start-delay="40" />
          <p class="hero__subtitle">用企业级数仓与可溯源大模型，<span class="inline-block">给每个大学生一张求职航海图</span></p>

          <!-- 硬核技术底座徽标带 -->
          <ul class="hero__pillars">
            <li v-for="p in techPillars" :key="p.text">
              <component :is="p.icon" :size="13" />
              <span>{{ p.text }}</span>
            </li>
          </ul>

          <!-- 主舞台双核心行动区 -->
          <div class="hero__cta">
            <n-button
              v-if="system.demoLoginEnabled && !auth.isAuthenticated"
              type="primary"
              size="large"
              :loading="demoLoading"
              class="cta-main"
              @pointerenter="prefetchRoute('/app/cockpit')"
              @focus="prefetchRoute('/app/cockpit')"
              @click="tryDemo"
            >
              <template #icon><Sparkles :size="18" /></template>
              一键游客体验
            </n-button>
            <n-button
              v-if="auth.isAuthenticated"
              type="primary"
              size="large"
              class="cta-main"
              @pointerenter="prefetchRoute('/app/cockpit')"
              @focus="prefetchRoute('/app/cockpit')"
              @click="router.push('/app/cockpit')"
            >
              <template #icon><ArrowRight :size="18" /></template>
              进入求职驾驶舱
            </n-button>
            <n-button
              v-else
              size="large"
              :type="system.demoLoginEnabled ? 'default' : 'primary'"
              class="cta-main"
              @pointerenter="prefetchRoute('/login'); prefetchRoute('/app/cockpit')"
              @focus="prefetchRoute('/login'); prefetchRoute('/app/cockpit')"
              @click="router.push('/login')"
            >
              <template #icon><LogIn :size="18" /></template>
              进入业务系统
            </n-button>

            <a
              href="/screen"
              target="_blank"
              rel="noopener"
              class="cta-screen"
              @pointerenter="prefetchRoute('/screen')"
              @focus="prefetchRoute('/screen')"
            >
              <MonitorPlay :size="18" />
              <span>启动 3D 数据大屏</span>
              <em class="num-cond">LIVE</em>
            </a>
          </div>

          <!-- 实时数仓 KPI -->
          <div class="kpis glass">
            <KpiTile
              v-for="k in kpis"
              :key="k.key"
              :label="k.label"
              :value="k.value"
              :unit="k.unit"
              :tone="k.tone"
              :hint="k.hint"
              :loading="kpiLoading"
            />
          </div>

          <!-- 五步航站悬停联动轨道（悬停直接点亮右侧大罗盘对应航站） -->
          <div class="hero__orbit" aria-label="五步航站速览">
            <span class="hero__orbit-label num-cond">5 STATIONS</span>
            <RouterLink
              v-for="(s, idx) in steps"
              :key="s.no"
              :to="s.to"
              class="orbit-chip"
              :class="{ 'is-lit': idx < dialLit, 'is-focus': focusStep === idx + 1 }"
              @mouseenter="focusStep = idx + 1"
              @mouseleave="focusStep = null"
              @pointerenter="prefetchRoute(s.to)"
              @focus="prefetchRoute(s.to)"
            >
              <b class="num-cond">{{ s.no }}</b>
              <span>{{ s.title }}</span>
            </RouterLink>
          </div>

          <p class="hero__batch">
            <template v-if="batch?.dt">
              数仓批次 <b class="num">{{ batch.dt }}</b>
              <span v-if="batch.syncedAt"> · 最近回流 {{ formatDateTime(batch.syncedAt) }}</span>
              <span> · Hadoop / Hive 3.1 / Spark 3.4 驱动</span>
            </template>
            <template v-else-if="!kpiLoading && !overview">数仓指标服务连接中，稍后自动同步</template>
          </p>
        </div>

        <div class="hero__dial">
          <CompassDial :lit="dialLit" :focus="focusStep" />
        </div>
      </div>

      <button type="button" class="hero__scroll" @click="scrollToSection('arch')">
        <span>全链路数仓架构沙盘</span>
        <ChevronDown :size="18" />
      </button>
    </section>

    <!-- 全链路大数据与大模型架构沙盘 -->
    <div id="arch">
      <ArchitectureSandbox />
    </div>

    <!-- 五步求职导航 -->
    <section id="voyage" class="voyage-sec">
      <StarfieldGrid :stars="70" :grid-opacity="0.04" :nebula="false" />
      <div class="voyage-sec__inner">
        <p class="eyebrow">Five-Step Career Navigation</p>
        <h2 class="voyage-sec__title">五步求职导航：从看清市场到精准投递，一条航线走完</h2>
        <p class="voyage-sec__desc">每一步都由 Hive 数仓聚合指标与大模型证据抽取结果实时驱动；随时可唤起 Text2SQL 问数助手对话查数，标签精度由治理中心人工抽样闭环把关。</p>
        <VoyageRoute :steps="steps" class="mt-10" @lit="voyageLit = $event" />
      </div>
    </section>

    <footer class="foot">
      <BrandMark :size="22" subtitle="" />
      <span>Hadoop 3.1 · Hive 五层数仓 (97 表) · Spark on YARN · 多大模型证据定位 · Spring Boot · Vue 3</span>
    </footer>
  </div>
</template>

<style scoped>
.landing {
  position: relative;
  min-height: 100vh;
  background: var(--bg-0);
  overflow-x: hidden;
}

/* ---------- 顶部导航 ---------- */
.nav {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 40;
  display: flex;
  align-items: center;
  gap: 24px;
  height: 68px;
  padding: 0 clamp(16px, 4vw, 56px);
  background: linear-gradient(
    180deg,
    color-mix(in srgb, var(--bg-0) 90%, transparent),
    color-mix(in srgb, var(--bg-0) 28%, transparent) 75%,
    transparent
  );
  -webkit-backdrop-filter: blur(8px);
  backdrop-filter: blur(8px);
}
.nav__brand { text-decoration: none; }
.nav__links {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: 20px;
}
.nav__link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 13px;
  border: 1px solid transparent;
  border-radius: 999px;
  background: none;
  color: var(--text-2);
  font-size: var(--fs-14);
  text-decoration: none;
  cursor: pointer;
  transition: all var(--dur-1) var(--ease);
}
.nav__link:hover {
  color: var(--text-1);
  background: var(--surface-2, var(--bg-2));
}
.nav__link--screen {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 30%, transparent);
  background: color-mix(in srgb, var(--brand) 8%, transparent);
}
.nav__link--screen:hover {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, transparent);
  box-shadow: 0 0 14px color-mix(in srgb, var(--brand) 24%, transparent);
}
.nav__right {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
}
.nav__cmd {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 8px 0 10px;
  border: 1px solid var(--line-strong);
  border-radius: 999px;
  background: var(--surface-1, var(--surface));
  color: var(--text-1);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: all var(--dur-1) var(--ease);
}
.nav__cmd svg { color: var(--brand); }
.nav__cmd kbd {
  padding: 1px 5px;
  border: 1px solid var(--line);
  border-radius: 4px;
  background: var(--surface-sunken);
  font-size: 10px;
  color: var(--brand);
}
.nav__cmd:hover {
  border-color: var(--brand);
  background: var(--surface-2, var(--bg-2));
  box-shadow: 0 0 12px color-mix(in srgb, var(--brand) 22%, transparent);
}
@media (max-width: 720px) {
  .nav__cmd kbd { display: none; }
}

/* ---------- 首屏 ---------- */
.hero {
  position: relative;
  isolation: isolate;
  display: flex;
  min-height: 100vh;
  min-height: 100svh;
  padding: 92px clamp(16px, 4vw, 56px) 72px;
}
.hero__bg {
  position: absolute;
  inset: 0;
  overflow: hidden;
}
.hero__vignette {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(60% 60% at 72% 50%, transparent 40%, color-mix(in srgb, var(--bg-0) 48%, transparent) 100%),
    linear-gradient(180deg, transparent 86%, var(--bg-0) 100%);
}
.hero__inner {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.12fr) minmax(0, 0.88fr);
  align-items: center;
  gap: 36px;
  width: 100%;
  max-width: var(--content-max);
  margin: auto;
}
.hero__copy { min-width: 0; }
.hero__eyebrow-wrap {
  opacity: 0;
  animation: fade-up 420ms var(--ease) 0ms forwards;
}
.hero__eyebrow-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 14px 4px 10px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-1, var(--surface));
}
.hero__pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
}

.hero__title {
  margin: 14px 0 10px;
  font-size: clamp(56px, 7.2vw, 114px);
  font-weight: 800;
  line-height: 1.04;
  letter-spacing: 0.1em;
}
html[data-theme='obsidian'] .hero__copy :deep(.letter-pullup__char.is-gradient) {
  background-image: linear-gradient(
    180deg,
    #ffffff 0%,
    #e5eaf2 56%,
    color-mix(in srgb, var(--text-2) 80%, transparent) 100%
  );
  background-size: 100% 100%;
  background-position: 0 0;
}
.hero__subtitle {
  margin: 0;
  font-size: clamp(18px, 1.65vw, 25px);
  font-weight: 500;
  letter-spacing: 0.03em;
  color: var(--text-1);
  opacity: 0;
  animation: fade-up 480ms var(--ease) 160ms forwards;
}

.hero__pillars {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 0;
  margin: 18px 0 0;
  padding: 0;
  list-style: none;
  opacity: 0;
  animation: fade-up 480ms var(--ease) 240ms forwards;
}
.hero__pillars li {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 12px 2px 0;
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  line-height: 1.4;
}
.hero__pillars li + li {
  padding-left: 12px;
  border-left: 1px solid var(--line);
}
.hero__pillars svg {
  color: var(--brand);
  flex-shrink: 0;
}

.hero__cta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px;
  margin-top: 28px;
  opacity: 0;
  animation: fade-up 500ms var(--ease) 300ms forwards;
}
.cta-main {
  min-width: 168px;
  height: 48px;
  font-size: var(--fs-16);
}

/* 并列王炸入口：启动 3D 数据大屏 */
.cta-screen {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 10px;
  height: 48px;
  padding: 0 20px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line-strong);
  background: var(--surface-2, var(--bg-2));
  color: var(--text-1);
  font-size: var(--fs-16);
  font-weight: 600;
  text-decoration: none;
  box-shadow: var(--specular-top), 0 4px 16px -6px rgba(0, 0, 0, 0.45);
  overflow: hidden;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.cta-screen svg {
  color: var(--brand);
}
.cta-screen em {
  padding: 1px 7px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--brand) 12%, transparent);
  border: 1px solid color-mix(in srgb, var(--brand) 36%, transparent);
  color: var(--brand);
  font-style: normal;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.12em;
}
.cta-screen:hover {
  transform: translateY(-2px);
  border-color: var(--brand);
  background: var(--surface-hover);
  box-shadow:
    var(--specular-top),
    0 12px 30px -8px color-mix(in srgb, var(--brand) 48%, transparent);
}

.kpis {
  position: relative;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-top: 28px;
  padding: 18px 8px;
  opacity: 0;
  animation: fade-up 520ms var(--ease) 360ms forwards;
}
.kpis > * {
  padding: 0 18px;
}
.kpis > * + * {
  border-left: 1px solid var(--line);
}

/* 五步航站联动胶囊 */
.hero__orbit {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 16px;
  opacity: 0;
  animation: fade-up 520ms var(--ease) 420ms forwards;
}
.hero__orbit-label {
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.18em;
  color: var(--text-2);
  margin-right: 4px;
}
.orbit-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 11px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  color: var(--text-2);
  font-size: 12px;
  text-decoration: none;
  transition: all var(--dur-1) var(--ease);
}
.orbit-chip b {
  color: var(--text-3);
  font-weight: 700;
}
.orbit-chip.is-lit {
  border-color: color-mix(in srgb, var(--brand) 30%, var(--line));
  color: var(--text-1);
}
.orbit-chip.is-lit b {
  color: var(--brand);
}
.orbit-chip:hover,
.orbit-chip.is-focus {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-2, var(--bg-2)));
  box-shadow: 0 0 12px color-mix(in srgb, var(--brand) 26%, transparent);
  transform: translateY(-1px);
}

.hero__batch {
  min-height: 20px;
  margin: 12px 0 0 4px;
  font-size: 12.5px;
  color: var(--text-2);
}
.hero__batch b {
  color: var(--text-1);
}
.hero__dial {
  justify-self: center;
  width: min(100%, 600px);
}
.hero__scroll {
  position: absolute;
  left: 50%;
  bottom: 18px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  transform: translateX(-50%);
  border: 0;
  background: none;
  color: var(--text-2);
  font-size: var(--fs-12);
  letter-spacing: 0.18em;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    transform var(--dur-1) var(--ease);
}
.hero__scroll:hover {
  color: var(--brand);
  transform: translate(-50%, 3px);
}

/* ---------- 五步导航 ---------- */
.voyage-sec {
  position: relative;
  padding: 76px clamp(16px, 4vw, 56px) 104px;
  overflow: hidden;
  background: radial-gradient(70% 60% at 50% 100%, var(--aurora-indigo), transparent 70%);
}
.voyage-sec__inner {
  position: relative;
  max-width: var(--content-max);
  margin: 0 auto;
}
.voyage-sec__title {
  margin: 10px 0 8px;
  font-size: clamp(26px, 2.8vw, 38px);
  font-weight: 800;
  line-height: 1.25;
  color: var(--text-1);
}
.voyage-sec__desc {
  max-width: 880px;
  margin: 0;
  font-size: var(--fs-16);
  color: var(--text-2);
}

.foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 24px clamp(16px, 4vw, 56px);
  border-top: 1px solid var(--line);
  color: var(--text-2);
  font-size: 12.5px;
}

@keyframes fade-up {
  from { opacity: 0; transform: translateY(14px); }
  to { opacity: 1; transform: none; }
}

/* ---------- 响应式 ---------- */
@media (max-width: 1180px) {
  .hero__inner { grid-template-columns: 1fr; }
  .hero__dial {
    position: absolute;
    top: -40px;
    right: -18%;
    width: min(70vw, 560px);
    opacity: 0.38;
    pointer-events: none;
    z-index: -1;
  }
}
@media (max-width: 720px) {
  .nav { gap: 12px; height: 60px; }
  .nav__links { display: none; }
  .hero { padding-top: 84px; padding-bottom: 80px; }
  .hero__title { letter-spacing: 0.06em; }
  .hero__pillars { gap: 8px 14px; }
  .hero__pillars li,
  .hero__pillars li + li { padding: 0; border-left: 0; }
  .hero__dial { top: 40px; right: -40%; width: 110vw; opacity: 0.26; }
  .hero__cta :deep(.n-button),
  .cta-screen { flex: 1 1 100%; justify-content: center; }
  .kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); row-gap: 18px; }
  .kpis > * { padding: 0 14px; }
  .kpis > :nth-child(3) { border-left: 0; }
  .voyage-sec { padding-top: 64px; }
  .hero__scroll { display: none; }
}

/* ========== Round 4: Obsidian Landing Overrides ========== */
html[data-theme='obsidian'] .nav {
  background: rgba(10, 11, 14, 0.94);
  border-bottom: 1px solid var(--line);
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
html[data-theme='obsidian'] .nav__link--screen {
  border-color: var(--line-strong);
  background: var(--surface-1);
  color: var(--text-1);
}
html[data-theme='obsidian'] .nav__link--screen:hover {
  border-color: var(--brand);
  background: var(--surface-2);
  color: var(--brand);
  box-shadow: 0 4px 14px -4px rgba(0, 0, 0, 0.55);
}
html[data-theme='obsidian'] .nav__cmd {
  border-color: var(--line);
  background: var(--surface-1);
  color: var(--text-2);
  font-weight: 500;
}
html[data-theme='obsidian'] .nav__cmd svg {
  color: var(--text-2);
}
html[data-theme='obsidian'] .nav__cmd kbd {
  border: 1px solid var(--line-strong);
  background: var(--surface-sunken);
  box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.08);
  font-family: var(--font-mono);
  color: var(--text-3);
}
html[data-theme='obsidian'] .nav__cmd:hover {
  border-color: var(--line-strong);
  background: var(--surface-2);
  color: var(--text-1);
  box-shadow: 0 4px 14px -4px rgba(0, 0, 0, 0.55);
}
html[data-theme='obsidian'] .nav__cmd:hover svg {
  color: var(--brand);
}
html[data-theme='obsidian'] .hero__title {
  font-weight: 700;
  letter-spacing: 0.03em;
}
html[data-theme='obsidian'] .cta-screen {
  border-color: var(--line-strong);
  background: var(--surface-2);
  box-shadow: var(--specular-top), 0 4px 16px -6px rgba(0, 0, 0, 0.5);
}
html[data-theme='obsidian'] .cta-screen:hover {
  border-color: var(--brand);
  background: var(--surface-hover);
  box-shadow: var(--specular-top), 0 10px 24px -8px rgba(0, 0, 0, 0.62);
}
html[data-theme='obsidian'] .orbit-chip:hover,
html[data-theme='obsidian'] .orbit-chip.is-focus {
  border-color: var(--brand);
  background: var(--surface-2);
  color: var(--text-1);
  box-shadow: 0 4px 14px -4px rgba(0, 0, 0, 0.52);
}
html[data-theme='obsidian'] .voyage-sec__title {
  font-weight: 700;
  letter-spacing: -0.01em;
}
</style>
