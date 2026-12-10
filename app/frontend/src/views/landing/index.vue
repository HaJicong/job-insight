<script setup lang="ts">
/**
 * Landing 门面：星系 + 罗盘母题、逐字标题、实时 KPI、五步求职导航航线、三个入口。
 * 接口不通时照常展示（KPI 显示占位）。
 */
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, useMessage } from 'naive-ui';
import { ArrowRight, ChevronDown, LogIn, MonitorPlay, Radar, Route, ScanSearch, Sparkles, Stethoscope, Target } from 'lucide-vue-next';
import GalaxyBackground from '@/components/effects/GalaxyBackground.vue';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import LetterPullup from '@/components/effects/LetterPullup.vue';
import ClickSpark from '@/components/effects/ClickSpark.vue';
import KpiTile from '@/components/common/KpiTile.vue';
import BrandMark from '@/components/common/BrandMark.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import CompassDial from '@/components/effects/CompassDial.vue';
import VoyageRoute, { type VoyageStep } from './VoyageRoute.vue';
import { getOverview } from '@/api/market';
import type { Overview } from '@/api/types';
import { useAuthStore } from '@/stores/auth';
import { useSystemStore } from '@/stores/system';
import { formatDateTime } from '@/utils/format';

const router = useRouter();
const message = useMessage();
const auth = useAuthStore();
const system = useSystemStore();

const overview = ref<Overview | null>(null);
const kpiLoading = ref(true);
const demoLoading = ref(false);
const lit = ref(0);

onMounted(async () => {
  try {
    overview.value = await getOverview();
  } catch {
    overview.value = null; // 接口不通：KPI 显示占位
  } finally {
    kpiLoading.value = false;
  }
});

const kpiValue = (key: string) => overview.value?.kpis.find((k) => k.key === key)?.value ?? null;
const kpis = computed(() => [
  { key: 'job_cnt', label: '岗位总数', unit: '个', hint: '去重后的境内有效岗位数（分析口径，不含境外岗位）' },
  { key: 'skill_cnt', label: '技能标签数', unit: '项', hint: '从岗位文本中抽取并归一后实际出现的标准技能数' },
  { key: 'city_cnt', label: '覆盖城市', unit: '座', hint: '有岗位分布的境内城市数' },
  { key: 'salary_median', label: '月薪中位数', unit: '元/月', hint: '有薪资岗位的月薪中位数（元/月，精确分位）' },
].map((k) => ({ ...k, value: kpiValue(k.key) })));

const batch = computed(() => overview.value?.batch ?? null);

const steps: VoyageStep[] = [
  { no: '01', title: '看市场', service: 'S6 市场洞察', desc: '六维分析与数据大屏：哪些方向在招、要什么技能、给多少钱。', to: '/app/insight', icon: Radar },
  { no: '02', title: '读岗位', service: 'S1 JD 透镜', desc: '粘贴任意 JD，大模型抽取技能并在原文标出证据，附市场热度与薪资溢价。', to: '/app/lens', icon: ScanSearch },
  { no: '03', title: '诊断自己', service: 'S2 技能体检', desc: '对照目标岗位群算匹配度，找出缺口和每项缺口可解锁的岗位数。', to: '/app/check', icon: Stethoscope },
  { no: '04', title: '规划路线', service: 'S3 学习路线', desc: '按边际收益与前置依赖排出分阶段路线，可投岗位逐阶段上升。', to: '/app/roadmap', icon: Route },
  { no: '05', title: '精准投递', service: 'S4 岗位匹配', desc: '按技能覆盖排序岗位，标出已具备与缺失技能和薪资分位。', to: '/app/jobs', icon: Target },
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

function scrollToVoyage() {
  document.getElementById('voyage')?.scrollIntoView({ behavior: 'smooth' });
}
</script>

<template>
  <div class="landing">
    <ClickSpark />

    <!-- 顶部导航 -->
    <header class="nav">
      <RouterLink to="/" class="nav__brand"><BrandMark :size="34" /></RouterLink>
      <nav class="nav__links">
        <button type="button" class="nav__link" @click="scrollToVoyage">五步导航</button>
        <a href="/screen" target="_blank" rel="noopener" class="nav__link">数据大屏</a>
      </nav>
      <div class="nav__right">
        <DataModeBadge size="sm" />
        <n-button v-if="auth.isAuthenticated" size="small" secondary @click="router.push('/app/cockpit')">
          进入系统<template #icon><ArrowRight :size="14" /></template>
        </n-button>
        <n-button v-else size="small" secondary @click="router.push('/login')">登录</n-button>
      </div>
    </header>

    <!-- 首屏 -->
    <section class="hero">
      <div class="hero__bg">
        <GalaxyBackground :density="1.1" :brightness="1.05" :glow-intensity="0.34" :focal="[0.72, 0.5]" />
        <StarfieldGrid :stars="0" :grid="false" floor />
        <div class="hero__vignette" />
      </div>

      <div class="hero__inner">
        <div class="hero__copy">
          <p class="eyebrow hero__eyebrow">JobCompass · 大学生就业市场洞察</p>
          <LetterPullup as="h1" text="智岗罗盘" gradient class="hero__title" :delay="110" :start-delay="200" />
          <p class="hero__subtitle">用数据和大模型，<span class="inline-block">给每个大学生一张求职航海图</span></p>
          <ul class="hero__tags">
            <li>Hive 五层数仓</li>
            <li>大模型技能抽取 · 证据可追溯</li>
            <li>可解锁岗位数驱动的体检与路线</li>
          </ul>

          <div class="hero__cta">
            <n-button v-if="system.demoLoginEnabled && !auth.isAuthenticated" type="primary" size="large" :loading="demoLoading" class="cta-main" @click="tryDemo">
              <template #icon><Sparkles :size="18" /></template>
              游客体验
            </n-button>
            <n-button v-if="auth.isAuthenticated" type="primary" size="large" class="cta-main" @click="router.push('/app/cockpit')">
              <template #icon><ArrowRight :size="18" /></template>
              进入驾驶舱
            </n-button>
            <n-button v-else size="large" :type="system.demoLoginEnabled ? 'default' : 'primary'" class="cta-ghost" @click="router.push('/login')">
              <template #icon><LogIn :size="18" /></template>
              登录
            </n-button>
            <n-button size="large" quaternary class="cta-link" tag="a" href="/screen" target="_blank" rel="noopener">
              <template #icon><MonitorPlay :size="18" /></template>
              打开数据大屏
            </n-button>
          </div>

          <div class="kpis glass">
            <KpiTile v-for="k in kpis" :key="k.key" :label="k.label" :value="k.value" :unit="k.unit" :hint="k.hint" :loading="kpiLoading" />
          </div>
          <p class="hero__batch">
            <template v-if="batch?.dt">数据批次 {{ batch.dt }}<span v-if="batch.syncedAt"> · 同步于 {{ formatDateTime(batch.syncedAt) }}</span></template>
            <template v-else-if="!kpiLoading && !overview">数据服务连接中，指标稍后显示</template>
          </p>
        </div>

        <div class="hero__dial"><CompassDial :lit="lit" /></div>
      </div>

      <button type="button" class="hero__scroll" @click="scrollToVoyage">
        <span>五步求职导航</span>
        <ChevronDown :size="18" />
      </button>
    </section>

    <!-- 五步求职导航 -->
    <section id="voyage" class="voyage-sec">
      <StarfieldGrid :stars="60" :grid-opacity="0.03" :nebula="false" />
      <div class="voyage-sec__inner">
        <p class="eyebrow">Five-Step Navigation</p>
        <h2 class="voyage-sec__title">五步求职导航：从看市场到精准投递，一条航线走完</h2>
        <p class="voyage-sec__desc">每一步都由数仓指标与大模型抽取结果驱动；随时可以向问数助手提问，标签质量由治理中心人工抽样把关。</p>
        <VoyageRoute :steps="steps" class="mt-10" @lit="lit = $event" />
      </div>
    </section>

    <footer class="foot">
      <BrandMark :size="22" subtitle="" />
      <span>Hive 数仓 · 大模型技能抽取 · Spring Boot · Vue</span>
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
  background: linear-gradient(180deg, rgba(6, 10, 20, 0.85), rgba(6, 10, 20, 0));
}
.nav__brand { text-decoration: none; }
.nav__links {
  display: flex;
  gap: 4px;
  margin-left: 24px;
}
.nav__link {
  padding: 6px 12px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: var(--text-2);
  font-size: var(--fs-14);
  text-decoration: none;
  cursor: pointer;
}
.nav__link:hover { color: var(--text-1); background: rgba(120, 160, 255, 0.08); }
.nav__right {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
}

/* ---------- 首屏 ---------- */
.hero {
  position: relative;
  isolation: isolate;
  display: flex;
  min-height: 100vh;
  min-height: 100svh;
  padding: 96px clamp(16px, 4vw, 56px) 72px;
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
    radial-gradient(60% 60% at 72% 50%, transparent 40%, rgba(6, 10, 20, 0.45) 100%),
    linear-gradient(180deg, transparent 88%, var(--bg-0) 100%);
}
.hero__inner {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
  align-items: center;
  gap: 40px;
  width: 100%;
  max-width: var(--content-max);
  margin: auto;
}
.hero__copy { min-width: 0; }
.hero__eyebrow {
  opacity: 0;
  animation: fade-up 700ms var(--ease) 100ms forwards;
}
.hero__title {
  margin: 14px 0 10px;
  font-size: clamp(56px, 7.4vw, 120px);
  font-weight: 800;
  line-height: 1.05;
  letter-spacing: 0.1em;
  filter: drop-shadow(0 0 30px rgba(45, 212, 230, 0.25));
}
.hero__subtitle {
  margin: 0;
  font-size: clamp(18px, 1.7vw, 26px);
  font-weight: 500;
  letter-spacing: 0.04em;
  color: var(--text-1);
  opacity: 0;
  animation: fade-up 800ms var(--ease) 800ms forwards;
}
.hero__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 20px 0 0;
  padding: 0;
  list-style: none;
  opacity: 0;
  animation: fade-up 800ms var(--ease) 1000ms forwards;
}
.hero__tags li {
  padding: 4px 12px;
  border: 1px solid var(--line-strong);
  border-radius: 999px;
  background: rgba(17, 26, 46, 0.5);
  color: var(--text-2);
  font-size: var(--fs-12);
}
.hero__cta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 32px;
  opacity: 0;
  animation: fade-up 800ms var(--ease) 1150ms forwards;
}
.cta-main { min-width: 152px; height: 48px; font-size: var(--fs-16); }
.cta-ghost { min-width: 120px; height: 48px; font-size: var(--fs-16); }
.cta-link { height: 48px; font-size: var(--fs-16); color: var(--text-2); }
.kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-top: 36px;
  padding: 18px 8px;
  opacity: 0;
  animation: fade-up 800ms var(--ease) 1300ms forwards;
}
.kpis > * {
  padding: 0 18px;
}
.kpis > * + * {
  border-left: 1px solid var(--line);
}
.hero__batch {
  min-height: 20px;
  margin: 12px 0 0 4px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.hero__dial {
  justify-self: center;
  width: min(100%, 620px);
}
.hero__scroll {
  position: absolute;
  left: 50%;
  bottom: 22px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  transform: translateX(-50%);
  border: 0;
  background: none;
  color: var(--text-3);
  font-size: var(--fs-12);
  letter-spacing: 0.2em;
  cursor: pointer;
  animation: bob 2.4s ease-in-out infinite;
}
.hero__scroll:hover { color: var(--brand); }

/* ---------- 五步导航 ---------- */
.voyage-sec {
  position: relative;
  padding: 96px clamp(16px, 4vw, 56px) 104px;
  overflow: hidden;
  background: radial-gradient(70% 60% at 50% 100%, rgba(124, 140, 255, 0.08), transparent 70%);
}
.voyage-sec__inner {
  position: relative;
  max-width: var(--content-max);
  margin: 0 auto;
}
.voyage-sec__title {
  margin: 10px 0 8px;
  font-size: var(--fs-40);
  font-weight: 700;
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
  color: var(--text-3);
  font-size: var(--fs-12);
}

@keyframes fade-up {
  from { opacity: 0; transform: translateY(14px); }
  to { opacity: 1; transform: none; }
}
@keyframes bob {
  50% { transform: translate(-50%, 6px); }
}

/* ---------- 响应式 ---------- */
@media (max-width: 1180px) {
  .hero__inner { grid-template-columns: 1fr; }
  .hero__dial {
    position: absolute;
    top: -40px;
    right: -18%;
    width: min(70vw, 560px);
    opacity: 0.4;
    pointer-events: none;
    z-index: -1;
  }
}
@media (max-width: 720px) {
  .nav { gap: 12px; height: 60px; }
  .nav__links { display: none; }
  .hero { padding-top: 84px; padding-bottom: 80px; }
  .hero__title { letter-spacing: 0.06em; }
  .hero__dial { top: 40px; right: -40%; width: 110vw; opacity: 0.28; }
  .hero__cta :deep(.n-button) { flex: 1 1 100%; }
  .kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); row-gap: 18px; }
  .kpis > * { padding: 0 14px; }
  .kpis > :nth-child(3) { border-left: 0; }
  .voyage-sec { padding-top: 64px; }
  .voyage-sec__title { font-size: var(--fs-28); }
  .hero__scroll { display: none; }
}
</style>
