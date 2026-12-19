<script setup lang="ts">
/**
 * 数据大屏 /screen（免登录、独立全屏指挥舱）。
 * 1920×1080 设计稿，整体 transform: scale() 等比缩放居中。
 * 现场答辩交互亮点：
 * 1) 左上角「岗位类别分布」玫瑰图与图例支持点击聚焦任一类别 → 右侧「技能热词」词云与「技能共现星图」实时联动按该岗位类别重绘；
 * 2) 中央 3D 全息沙盘支持点击任意城市光柱锁定详情卡，并可现场一键切换全国迁徙飞线发射枢纽（武汉/北京/上海/深圳/杭州/成都等）；
 * 3) 顶栏集成五层数仓（ODS·DIM·DWD·DWS·ADS · 97 表）在线状态灯带与双翼流光 HUD。
 */
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useWindowSize } from '@vueuse/core';
import gsap from 'gsap';
import type { ECElementEvent } from 'echarts/core';
import { Activity, ArrowLeft, Database, FilterX, Layers, Maximize2, Minimize2, Sparkles } from 'lucide-vue-next';
import BaseChart from '@/components/charts/BaseChart.vue';
import DataModeBadge from '@/components/common/DataModeBadge.vue';
import ScreenFrame from '@/components/common/ScreenFrame.vue';
import BrandMark from '@/components/common/BrandMark.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import DataStreamRibbon, { type StreamItem } from '@/components/effects/DataStreamRibbon.vue';
import GalaxyBackground from '@/components/effects/GalaxyBackground.vue';
import ShinyTitle from '@/components/effects/ShinyTitle.vue';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import {
  getCategoryDist,
  getCityOpportunity,
  getEmergingTrend,
  getIndustryDist,
  getOverview,
  getSalaryCross,
  getSkillCooccur,
  getSkillRank,
  getTicker,
} from '@/api/market';
import type { CategoryDist, CityOpportunity, CooccurGraph, EmergingTrend, IndustryDist, Overview, SalaryCross, SkillRank, Ticker, TickerKind } from '@/api/types';
import { formatNumber, formatPercent } from '@/utils/format';
import { prefersReducedMotion } from '@/utils/motion';
import { isObsidian } from '@/theme/mode';
import { categoryColor } from '@/views/insight/shared';
import GeoStage from './components/GeoStage.vue';
import ScreenClock from './components/ScreenClock.vue';
import { cloudOption, crossOption, industryOption, miniGraphOption, roseOption, trendOption } from './options';

const route = useRoute();

// ---------------- 等比缩放 ----------------
const designW = 1920;
const designH = 1080;
const { width: vw, height: vh } = useWindowSize();
const scale = computed(() => Math.min(vw.value / designW, vh.value / designH) || 1);
const galaxyDpr = computed(() => Math.min((typeof window !== 'undefined' ? window.devicePixelRatio || 1 : 1) * scale.value, 0.85));
const stageStyle = computed(() => ({ width: `${designW}px`, height: `${designH}px`, transform: `translate(-50%, -50%) scale(${scale.value})` }));

// ---------------- 联动状态 ----------------
const activeCategory = ref<{ code: string; cn: string } | null>(null);
const activeScope = computed(() => activeCategory.value?.code ?? 'ALL');

const home = ref((typeof route.query.home === 'string' && route.query.home) || '武汉');
watch(
  () => route.query.home,
  (v) => {
    if (typeof v === 'string' && v) home.value = v;
  },
);

// ---------------- 数据 ----------------
function slot<T>(fetcher: () => Promise<T>) {
  const data = shallowRef<T | null>(null);
  const error = ref(false);
  let sig = '';
  let seq = 0;
  async function load(force = false) {
    const my = ++seq;
    try {
      const next = await fetcher();
      if (my !== seq) return;
      error.value = false;
      if (data.value == null) {
        sig = '';
        data.value = next;
        return;
      }
      if (!force) {
        if (!sig) sig = JSON.stringify(data.value);
        const nextSig = JSON.stringify(next);
        if (nextSig === sig) return;
        sig = nextSig;
      } else {
        sig = '';
      }
      data.value = next;
    } catch {
      if (my !== seq) return;
      error.value = data.value == null;
    }
  }
  return { data, error, load };
}

const overview = slot<Overview>(getOverview);
const category = slot<CategoryDist[]>(getCategoryDist);
const cross = slot<SalaryCross[]>(getSalaryCross);
const industry = slot<IndustryDist[]>(getIndustryDist);
const cities = slot<CityOpportunity[]>(getCityOpportunity);
const rank = slot<SkillRank[]>(() => getSkillRank({ scope: activeScope.value, limit: 80 }));
const trend = slot<EmergingTrend[]>(getEmergingTrend);
const cooccur = slot<CooccurGraph>(() => getSkillCooccur(activeScope.value));
const ticker = slot<Ticker>(getTicker);
const batchSlots = [category, cross, industry, cities, rank, trend, cooccur];
const slots = [overview, ...batchSlots, ticker];
const loadAll = () => Promise.all(slots.map((s) => s.load()));

function batchKey() {
  const b = overview.data.value?.batch;
  return b ? `${b.batchId ?? ''}|${b.syncedAt ?? ''}` : '';
}

async function refresh() {
  const prevKey = batchKey();
  await Promise.all([overview.load(), ticker.load()]);
  if (batchKey() !== prevKey) {
    await Promise.all(batchSlots.map((s) => s.load()));
  } else {
    const failed = batchSlots.filter((s) => s.error.value);
    if (failed.length) await Promise.all(failed.map((s) => s.load()));
  }
}

function toggleCategory(row: CategoryDist) {
  if (activeCategory.value?.code === row.jobCategory) {
    activeCategory.value = null;
  } else {
    activeCategory.value = { code: row.jobCategory, cn: row.categoryCn ?? row.jobCategory };
  }
}

function onRoseClick(params: ECElementEvent) {
  const r = (params.data as { r?: CategoryDist } | undefined)?.r;
  if (r) toggleCategory(r);
}

watch(activeScope, () => {
  void Promise.all([rank.load(true), cooccur.load(true)]);
});

// ---------------- KPI ----------------
const kpiOn = ref(false);
const kpiMap = computed(() => new Map((overview.data.value?.kpis ?? []).map((k) => [k.key, k])));
const kpiValue = (key: string) => (kpiOn.value ? (kpiMap.value.get(key)?.value ?? null) : null);
const kpis = computed(() => [
  { key: 'job_cnt', label: '岗位总数', unit: '个', format: (v: number) => formatNumber(Math.round(v)), note: '去重后的境内有效岗位' },
  { key: 'skill_cnt', label: '标准技能标签', unit: '项', format: (v: number) => formatNumber(Math.round(v)), note: '23 大类词表归一命中' },
  { key: 'skill_coverage', label: '技能抽取覆盖率', unit: '', format: (v: number) => formatPercent(v), note: '抽出 ≥1 项技能的岗位占比' },
  { key: 'salary_median', label: '月薪中位数', unit: '元/月', format: (v: number) => formatNumber(Math.round(v)), note: '全市场精确分位中位数' },
]);

// ---------------- 标题区 ----------------
const batch = computed(() => overview.data.value?.batch ?? null);
const shortTime = (iso?: string | null) => (iso ? iso.replace('T', ' ').slice(5, 16) : '');
const lastRun = computed(() => {
  const items = (ticker.data.value?.items ?? []).filter((i) => i.kind === 'pipeline');
  const latest = [...items].sort((a, b) => String(b.at ?? '').localeCompare(String(a.at ?? '')))[0];
  if (!latest) return null;
  const full = latest.text.replace(/^调度\s*/, '').trim();
  const at = shortTime(latest.at);
  const ok = /\b(done|ok|success|succeeded|completed|finish|finished)\b|成功|完成/i.test(full);
  const fail = /\b(fail|failed|error|aborted|timeout)\b|失败|异常/i.test(full);
  const dateMatch = full.match(/\b\d{4}-(\d{2}-\d{2})\b/) ?? String(latest.at ?? '').match(/^\d{4}-(\d{2}-\d{2})/);
  const mmdd = dateMatch?.[1] ?? '';
  const status = fail ? '异常' : ok ? '调度完成' : '运行中';
  const short = mmdd ? `${mmdd} ${status}` : status;
  const title = at && !full.includes(at) ? `${full} · ${at}` : full;
  return { short, title, ok, fail };
});

const whLayers = ['ODS', 'DIM', 'DWD', 'DWS', 'ADS'];

// ---------------- 滚动条 ----------------
const kindMeta: Record<TickerKind, { label: string; tone: StreamItem['tone'] }> = {
  candidate: { label: '新技能', tone: 'violet' },
  review: { label: '抽样校验', tone: 'ok' },
  pipeline: { label: '调度', tone: 'brand' },
  eval: { label: '评测', tone: 'gap' },
};
const streamItems = computed<StreamItem[]>(() =>
  (ticker.data.value?.items ?? []).map((i, k) => ({
    key: k,
    label: kindMeta[i.kind]?.label ?? i.kind,
    tone: kindMeta[i.kind]?.tone ?? 'brand',
    text: i.at ? `${i.text} · ${shortTime(i.at)}` : i.text,
  })),
);

// ---------------- 面板 option ----------------
const categoryRows = computed(() => [...(category.data.value ?? [])].sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)));
const legendRows = computed(() => (categoryRows.value.length > 8 ? categoryRows.value.slice(0, 7) : categoryRows.value));
const legendRest = computed(() => {
  if (categoryRows.value.length <= 8) return null;
  const rest = categoryRows.value.slice(7);
  const share = rest.reduce((sum, r) => sum + (r.share ?? 0), 0);
  const title = rest.map((r) => `${r.categoryCn ?? r.jobCategory} ${formatPercent(r.share)}`).join(' · ');
  const hasActive = activeCategory.value != null && rest.some((r) => r.jobCategory === activeCategory.value?.code);
  return { count: rest.length, share, title, hasActive };
});
const opt = {
  rose: computed(() => roseOption(categoryRows.value, activeCategory.value?.code ?? null, isObsidian.value)),
  cross: computed(() => crossOption(cross.data.value ?? [], isObsidian.value)),
  industry: computed(() => industryOption(industry.data.value ?? [], isObsidian.value)),
  cloud: computed(() => cloudOption(rank.data.value ?? [], isObsidian.value)),
  trend: computed(() => trendOption(trend.data.value ?? [], isObsidian.value)),
  graph: computed(() => (cooccur.data.value ? miniGraphOption(cooccur.data.value, 48, isObsidian.value ? 1.5 : 1.8, isObsidian.value) : {})),
};
const empty = {
  rose: computed(() => !categoryRows.value.length),
  cross: computed(() => !(cross.data.value ?? []).length),
  industry: computed(() => !(industry.data.value ?? []).length),
  cloud: computed(() => !(rank.data.value ?? []).length),
  trend: computed(() => !(trend.data.value ?? []).length),
  graph: computed(() => !cooccur.data.value?.nodes.length),
};

// ---------------- 全屏 ----------------
const isFull = ref(false);
const syncFull = () => (isFull.value = Boolean(document.fullscreenElement));
function toggleFull() {
  if (document.fullscreenElement) void document.exitFullscreen();
  else void document.documentElement.requestFullscreen?.().catch(() => undefined);
}

// ---------------- 入场与定时器 ----------------
const stage = ref<HTMLElement | null>(null);
const entered = ref(false);
const reduced = prefersReducedMotion();
let tl: gsap.core.Timeline | null = null;
let refreshTimer: ReturnType<typeof setInterval> | null = null;

function enter() {
  const root = stage.value;
  if (!root || reduced) {
    kpiOn.value = true;
    entered.value = true;
    return;
  }
  const q = (sel: string) => root.querySelectorAll(sel);
  tl = gsap.timeline({ defaults: { ease: 'power3.out' }, onComplete: () => (entered.value = true) });
  tl.fromTo(q('[data-enter="title"]'), { y: -36, opacity: 0 }, { y: 0, opacity: 1, duration: 0.6, stagger: 0.08 })
    .fromTo(q('[data-enter="kpi"]'), { y: 24, opacity: 0 }, { y: 0, opacity: 1, duration: 0.5, stagger: 0.08 }, 0.35)
    .call(() => (kpiOn.value = true), [], 0.35)
    .fromTo(q('[data-enter="map"]'), { y: 40, scale: 0.96, opacity: 0 }, { y: 0, scale: 1, opacity: 1, duration: 0.75 }, 0.35)
    .fromTo(q('[data-enter="left"]'), { x: -48, opacity: 0 }, { x: 0, opacity: 1, duration: 0.6, stagger: 0.1 }, 0.65)
    .fromTo(q('[data-enter="right"]'), { x: 48, opacity: 0 }, { x: 0, opacity: 1, duration: 0.6, stagger: 0.1 }, 0.65)
    .fromTo(q('[data-enter="foot"]'), { y: 20, opacity: 0 }, { y: 0, opacity: 1, duration: 0.45 }, 1.1)
    .set(q('[data-enter]'), { clearProps: 'transform' });
}

onMounted(() => {
  document.addEventListener('fullscreenchange', syncFull);
  void loadAll();
  enter();
  refreshTimer = setInterval(() => {
    if (!document.hidden) void refresh();
  }, 60_000);
});

onBeforeUnmount(() => {
  document.removeEventListener('fullscreenchange', syncFull);
  if (refreshTimer) clearInterval(refreshTimer);
  tl?.kill();
  tl = null;
});
</script>

<template>
  <div class="screen">
    <div ref="stage" class="stage" :class="{ 'is-pre': !reduced }" :style="stageStyle">
      <div class="bg" aria-hidden="true">
        <GalaxyBackground
          v-if="!isObsidian && route.query.bg !== '0'"
          :density="0.65"
          :brightness="0.82"
          :mouse-interaction="false"
          :rotation-speed="0.015"
          :star-speed="0.22"
          :dpr="galaxyDpr"
          :max-fps="30"
        />
        <StarfieldGrid :stars="95" :grid-opacity="0.038" />
      </div>

      <!-- 指挥舱 HUD 标题区 -->
      <header class="hd">
        <div class="hd__side hd__left" data-enter="title">
          <RouterLink to="/" class="hd__logo" title="返回首页"><BrandMark :size="36" :text="false" /></RouterLink>
          <div class="hd__meta">
            <div class="hd__row">
              <Database :size="14" />
              <span v-if="batch">批次 <b class="num">{{ batch.batchId ?? batch.dt ?? '—' }}</b></span>
              <span v-if="batch?.syncedAt" class="hd__dim">回流 {{ shortTime(batch.syncedAt) }}</span>
              <DataModeBadge :mode="batch?.dataMode ?? null" size="sm" />
            </div>
            <div class="hd__row">
              <Layers :size="14" />
              <span class="wh-pills" title="Hive 五层数仓 6 库 97 张外部表">
                <em v-for="l in whLayers" :key="l" class="num-cond">{{ l }}</em>
                <b class="num-cond">97 表</b>
              </span>
              <template v-if="lastRun">
                <Activity :size="13" />
                <b class="hd__run-text num" :class="{ ok: lastRun.ok, bad: lastRun.fail }" :title="lastRun.title">{{ lastRun.short }}</b>
              </template>
            </div>
          </div>
        </div>

        <div class="hd__center" data-enter="title">
          <svg v-if="!isObsidian" class="hd__wing" viewBox="0 0 900 84" preserveAspectRatio="none" aria-hidden="true">
            <defs>
              <linearGradient id="hdWing" x1="0" x2="1">
                <stop offset="0" stop-color="var(--brand)" stop-opacity="0" />
                <stop offset="0.22" stop-color="var(--brand)" stop-opacity="0.7" />
                <stop offset="0.5" stop-color="#ffffff" stop-opacity="0.95" />
                <stop offset="0.78" stop-color="var(--brand)" stop-opacity="0.7" />
                <stop offset="1" stop-color="var(--brand)" stop-opacity="0" />
              </linearGradient>
              <linearGradient id="hdGlowFill" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0" stop-color="var(--brand)" stop-opacity="0.16" />
                <stop offset="1" stop-color="var(--brand-2)" stop-opacity="0.02" />
              </linearGradient>
            </defs>
            <polygon points="165,6 735,6 695,64 205,64" fill="url(#hdGlowFill)" />
            <polyline points="0,10 155,10 198,64 702,64 745,10 900,10" fill="none" stroke="url(#hdWing)" stroke-width="2" />
            <polyline points="80,18 148,18 184,70 716,70 752,18 820,18" fill="none" stroke="var(--brand-2)" stroke-opacity="0.45" stroke-width="1" />
            <polyline points="240,76 660,76" fill="none" stroke="var(--brand)" stroke-opacity="0.65" stroke-width="1.5" stroke-dasharray="6 8" />
            <circle cx="198" cy="64" r="3" fill="#fff" />
            <circle cx="702" cy="64" r="3" fill="#fff" />
          </svg>
          <ShinyTitle as="h1" class="hd__title" text="智岗罗盘 · 就业市场全域洞察" />
          <p class="hd__sub">JOBCOMPASS · HIVE 5-LAYER WAREHOUSE &amp; LLM INTELLIGENCE</p>
        </div>

        <div class="hd__side hd__right" data-enter="title">
          <button v-if="activeCategory" type="button" class="hd__filter-pill" :title="`点击重置（当前联动：${activeCategory.cn}）`" @click="activeCategory = null">
            <Sparkles :size="13" />
            <span class="hd__filter-text">联动：<b>{{ activeCategory.cn }}</b></span>
            <FilterX :size="13" />
          </button>
          <ScreenClock />
          <button type="button" class="hd__btn" :title="isFull ? '退出全屏' : '全屏'" :aria-label="isFull ? '退出全屏' : '全屏'" @click="toggleFull">
            <Minimize2 v-if="isFull" :size="18" />
            <Maximize2 v-else :size="18" />
          </button>
          <RouterLink to="/app/insight" class="hd__btn hd__btn--text" title="进入洞察系统">
            <ArrowLeft :size="16" />
            进入系统
          </RouterLink>
        </div>
      </header>

      <main class="bd">
        <!-- 左列 -->
        <section class="col">
          <ScreenFrame title="岗位类别分布" class="panel" :padding="isObsidian ? '12px 14px 12px' : undefined" data-enter="left">
            <template #extra>
              <button v-if="activeCategory" type="button" class="panel-chip is-hot" @click="activeCategory = null">
                {{ activeCategory.cn }} × 重置
              </button>
              <span v-else class="panel-hint">点击类别联动右列</span>
            </template>
            <div class="rose">
              <BaseChart
                :option="opt.rose.value"
                height="100%"
                :empty="empty.rose.value"
                :empty-text="category.error.value ? '类别数据加载失败' : '暂无数据'"
                @click="onRoseClick"
              />
              <ul class="rose__legend">
                <li
                  v-for="r in legendRows"
                  :key="r.jobCategory"
                  :class="{ 'is-active': activeCategory?.code === r.jobCategory, 'is-dim': activeCategory && activeCategory.code !== r.jobCategory }"
                  @click="toggleCategory(r)"
                >
                  <i :style="{ background: categoryColor(r.jobCategory) }" />
                  <span class="rose__name">{{ r.categoryCn ?? r.jobCategory }}</span>
                  <b class="num">{{ formatPercent(r.share) }}</b>
                </li>
                <li
                  v-if="legendRest"
                  class="rose__rest"
                  :class="{ 'is-active': legendRest.hasActive, 'is-dim': activeCategory && !legendRest.hasActive }"
                  :title="legendRest.hasActive ? `${legendRest.title} · 点击取消筛选` : `${legendRest.title} · 可在玫瑰图中直接点击`"
                >
                  <button
                    type="button"
                    class="rose__rest-btn"
                    :disabled="!legendRest.hasActive"
                    :title="legendRest.hasActive ? '点击取消筛选' : undefined"
                    @click="legendRest.hasActive && (activeCategory = null)"
                  >
                    <i />
                    <span class="rose__name">其余 {{ legendRest.count }} 类</span>
                    <b class="num">{{ formatPercent(legendRest.share) }}</b>
                  </button>
                </li>
              </ul>
            </div>
            <p class="note">花瓣面积 ∝ 岗位数 · 点击扇区或图例过滤右侧技能</p>
          </ScreenFrame>

          <ScreenFrame title="学历 × 经验 · 薪资中位数" class="panel" :padding="isObsidian ? '12px 14px 12px' : undefined" data-enter="left">
            <div class="fill">
              <BaseChart :option="opt.cross.value" height="100%" :empty="empty.cross.value" :empty-text="cross.error.value ? '薪资数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">单位元/月；斜纹格样本不足 30，全行不足的学历档已隐藏</p>
          </ScreenFrame>

          <ScreenFrame title="行业分布与薪资热力" class="panel" :padding="isObsidian ? '12px 14px 12px' : undefined" data-enter="left">
            <div class="fill">
              <BaseChart :option="opt.industry.value" height="100%" :empty="empty.industry.value" :empty-text="industry.error.value ? '行业数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">面积 = 岗位数；颜色 = 薪资中位数（越亮越高）</p>
          </ScreenFrame>
        </section>

        <!-- 中列 -->
        <section class="mid">
          <div class="kpis">
            <div v-for="k in kpis" :key="k.key" class="kpi" data-enter="kpi">
              <span class="kpi__corner kpi__corner--tl" aria-hidden="true" />
              <span class="kpi__corner kpi__corner--br" aria-hidden="true" />
              <span class="kpi__label">{{ k.label }}</span>
              <div class="kpi__value">
                <CountUpNumber :value="kpiValue(k.key)" :format="k.format" :duration="1600" class="num" />
                <em v-if="k.unit">{{ k.unit }}</em>
              </div>
              <span class="kpi__note">{{ k.note }}</span>
            </div>
          </div>
          <div class="map" data-enter="map">
            <GeoStage v-model:home="home" :cities="cities.data.value ?? []" :active="entered" :stage-scale="scale" />
          </div>
          <div class="foot" data-enter="foot">
            <DataStreamRibbon v-if="streamItems.length" :items="streamItems" :speed="56" />
            <span v-else class="foot__empty">数仓实时遥测总线连接正常</span>
          </div>
        </section>

        <!-- 右列 -->
        <section class="col">
          <ScreenFrame title="技能热词" tone="violet" class="panel" :padding="isObsidian ? '12px 14px 12px' : undefined" data-enter="right">
            <template #extra>
              <span class="panel-chip" :class="{ 'is-hot': !!activeCategory }">
                {{ activeCategory ? activeCategory.cn : '全域岗位' }}
              </span>
            </template>
            <div class="fill">
              <BaseChart :option="opt.cloud.value" height="100%" :empty="empty.cloud.value" :empty-text="rank.error.value ? '技能数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">
              {{ isObsidian ? '前 80 技能 · 突出 Top 5 主导技能栈，其余灰阶' : '渗透率前 80 的技能；字号 ∝ √渗透率，颜色 = 23 类标准技能栈' }}
            </p>
          </ScreenFrame>

          <ScreenFrame title="AI 新兴技能渗透与置信带" tone="violet" class="panel" :padding="isObsidian ? '12px 14px 12px' : undefined" data-enter="right">
            <div class="fill">
              <BaseChart :option="opt.trend.value" height="100%" :empty="empty.trend.value" :empty-text="trend.error.value ? '趋势数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">阴影为 Wilson 95% 置信区间，虚线为大数据基础技能对照基线</p>
          </ScreenFrame>

          <ScreenFrame title="技能共现星图（Louvain 社区）" tone="violet" class="panel" :padding="isObsidian ? '12px 14px 12px' : undefined" data-enter="right">
            <template #extra>
              <span class="panel-chip" :class="{ 'is-hot': !!activeCategory }">
                {{ activeCategory ? activeCategory.cn : '全域网络' }}
              </span>
            </template>
            <div class="fill">
              <BaseChart :option="opt.graph.value" height="100%" :empty="empty.graph.value" :empty-text="cooccur.error.value ? '共现数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">渗透率前 48 技能节点；颜色 = Louvain 技能栈社区，连线粗细 = Lift 关联度</p>
          </ScreenFrame>
        </section>
      </main>
    </div>
  </div>
</template>

<style scoped>
.screen {
  position: fixed;
  inset: 0;
  overflow: hidden;
  background: color-mix(in srgb, var(--bg-0) 72%, black);
}
.stage {
  position: absolute;
  left: 50%;
  top: 50%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transform-origin: center;
  background:
    radial-gradient(55% 45% at 50% 48%, rgba(45, 212, 230, 0.08), transparent 70%),
    radial-gradient(ellipse at 50% 38%, var(--bg-1), var(--bg-0) 72%);
  color: var(--text-1);
}
.stage.is-pre [data-enter] {
  opacity: 0;
}
.bg {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

/* ---------- 标题区 ---------- */
.hd {
  position: relative;
  display: grid;
  grid-template-columns: 1fr 900px 1fr;
  align-items: center;
  height: 82px;
  padding: 0 24px;
}
.hd__logo {
  display: inline-flex;
  text-decoration: none;
}
.hd__side {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  overflow: hidden;
}
.hd__right {
  justify-content: flex-end;
}
.hd__meta {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
  overflow: hidden;
  font-size: 13px;
  color: var(--text-2);
}
.hd__row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
}
.hd__run-text {
  flex: 0 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.hd__row svg {
  flex: none;
  color: var(--brand);
}
.hd__row b {
  font-weight: 600;
  color: var(--text-1);
}
.hd__row b.ok { color: var(--ok); }
.hd__row b.bad { color: var(--risk); }
.hd__dim { color: var(--text-3); }

/* 五层数仓在线灯带 */
.wh-pills {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 3px;
}
.wh-pills em {
  padding: 1px 5px;
  border-radius: 3px;
  background: rgba(45, 212, 230, 0.12);
  border: 1px solid rgba(45, 212, 230, 0.32);
  color: var(--brand);
  font-style: normal;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.06em;
}
.wh-pills b {
  margin-left: 3px;
  font-size: 12px;
  color: var(--ok);
}

.hd__center {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 100%;
}
.hd__wing {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  filter: drop-shadow(0 0 10px rgba(45, 212, 230, 0.35));
}
.hd__title {
  position: relative;
  margin: -6px 0 0;
  font-size: 36px;
  font-weight: 800;
  letter-spacing: 0.15em;
}
.hd__sub {
  position: relative;
  margin: 1px 0 0;
  font-family: var(--font-num-cond);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.34em;
  color: var(--brand);
  opacity: 0.85;
}
.hd__filter-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  max-width: 184px;
  height: 32px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--brand);
  background: rgba(45, 212, 230, 0.16);
  box-shadow: 0 0 18px rgba(45, 212, 230, 0.35);
  color: var(--text-1);
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
}
.hd__filter-pill svg {
  flex-shrink: 0;
  color: var(--brand);
}
.hd__filter-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.hd__filter-pill b {
  color: var(--brand);
}
.hd__btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 34px;
  min-width: 34px;
  padding: 0 8px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--bg-2) 78%, transparent);
  color: var(--text-2);
  font-size: 13px;
  text-decoration: none;
  cursor: pointer;
  transition: color 0.2s, border-color 0.2s, box-shadow 0.2s;
}
.hd__btn:hover,
.hd__btn:focus-visible {
  color: var(--brand);
  border-color: var(--brand);
  box-shadow: 0 0 12px -2px var(--brand);
  outline: none;
}
.hd__btn--text {
  padding: 0 12px;
}

/* ---------- 主体 ---------- */
.bd {
  position: relative;
  flex: 1;
  display: grid;
  grid-template-columns: 468px 1fr 468px;
  gap: 16px;
  min-height: 0;
  padding: 6px 20px 18px;
}
.col {
  display: grid;
  grid-template-rows: repeat(3, minmax(0, 1fr));
  gap: 14px;
  min-height: 0;
}
.panel {
  min-height: 0;
}
.panel :deep(.frame__body) {
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}
.panel-hint {
  font-size: 11px;
  color: var(--text-3);
}
.panel-chip {
  padding: 1px 9px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: rgba(16, 26, 48, 0.72);
  color: var(--text-2);
  font-size: 11px;
  font-weight: 600;
}
button.panel-chip {
  cursor: pointer;
}
.panel-chip.is-hot {
  border-color: var(--brand);
  background: rgba(45, 212, 230, 0.16);
  color: var(--brand);
  box-shadow: 0 0 12px rgba(45, 212, 230, 0.3);
}
.fill {
  flex: 1;
  min-height: 0;
}
.note {
  flex-shrink: 0;
  margin: 4px 0 0;
  font-size: 11.5px;
  line-height: 1.35;
  color: var(--text-3);
}
.rose {
  flex: 1;
  display: grid;
  grid-template-columns: 1fr 196px;
  gap: 8px;
  min-height: 0;
  overflow: hidden;
}
.rose__legend {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 2px;
  min-height: 0;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 12px;
  line-height: 1.2;
  overflow: hidden;
}
.rose__legend li {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 2px 5px;
  border-radius: 5px;
  border: 1px solid transparent;
  cursor: pointer;
  transition: all 0.18s;
}
.rose__legend li:not(.rose__rest):hover {
  background: rgba(45, 212, 230, 0.1);
  border-color: rgba(45, 212, 230, 0.25);
}
.rose__legend li.rose__rest {
  padding: 0;
  cursor: default;
}
.rose__rest-btn {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  min-width: 0;
  padding: 2px 5px;
  border: 0;
  border-radius: inherit;
  background: transparent;
  font: inherit;
  line-height: inherit;
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.rose__rest-btn:disabled {
  cursor: default;
  opacity: 1;
}
.rose__rest-btn:focus-visible {
  outline: 1px solid var(--brand);
  outline-offset: -1px;
}
.rose__legend li.rose__rest i {
  background: var(--text-3);
  opacity: 0.55;
}
.rose__legend li.rose__rest .rose__name,
.rose__legend li.rose__rest b {
  color: var(--text-3);
  font-weight: 500;
}
.rose__legend li.rose__rest.is-active {
  cursor: pointer;
}
.rose__legend li.rose__rest.is-active:hover {
  background: rgba(45, 212, 230, 0.22);
}
.rose__legend li.rose__rest.is-active i {
  background: var(--brand);
  opacity: 1;
}
.rose__legend li.rose__rest.is-active .rose__name,
.rose__legend li.rose__rest.is-active b {
  color: var(--text-1);
  font-weight: 600;
}
.rose__legend li.is-active {
  background: rgba(45, 212, 230, 0.16);
  border-color: var(--brand);
  box-shadow: 0 0 12px rgba(45, 212, 230, 0.25);
}
.rose__legend li.is-dim {
  opacity: 0.45;
}
.rose__legend i {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 2px;
}
.rose__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--text-2);
}
.rose__legend li.is-active .rose__name {
  color: var(--text-1);
  font-weight: 600;
}
.rose__legend b {
  font-weight: 600;
  color: var(--text-1);
}

.mid {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  min-height: 0;
}
.kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}
.kpi {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 12px 10px 10px;
  border: 1px solid color-mix(in srgb, var(--brand) 36%, transparent);
  border-radius: var(--radius-sm);
  background:
    radial-gradient(80% 100% at 50% 0%, rgba(45, 212, 230, 0.16), transparent 72%),
    linear-gradient(180deg, rgba(16, 26, 48, 0.8), rgba(11, 19, 37, 0.65));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1), 0 12px 28px -12px rgba(0, 0, 0, 0.6);
  overflow: hidden;
}
.kpi::before {
  content: '';
  position: absolute;
  left: 16%;
  right: 16%;
  top: 0;
  height: 2px;
  background: var(--grad-brand);
  box-shadow: 0 0 14px var(--brand);
}
.kpi__corner {
  position: absolute;
  width: 8px;
  height: 8px;
  border-color: var(--brand);
  border-style: solid;
  opacity: 0.75;
}
.kpi__corner--tl { top: 3px; left: 3px; border-width: 1.5px 0 0 1.5px; }
.kpi__corner--br { bottom: 3px; right: 3px; border-width: 0 1.5px 1.5px 0; }
.kpi__label {
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.12em;
  color: var(--text-2);
}
.kpi__value {
  display: flex;
  align-items: baseline;
  gap: 6px;
  margin: 2px 0;
}
.kpi__value .num {
  font-family: var(--font-num-cond);
  font-size: 46px;
  font-weight: 700;
  line-height: 1.08;
  color: var(--text-1);
  text-shadow: 0 0 22px rgba(45, 212, 230, 0.55);
}
.kpi__value em {
  font-size: 14px;
  font-style: normal;
  color: var(--brand);
  opacity: 0.85;
}
.kpi__note {
  max-width: 100%;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: 12px;
  color: var(--text-3);
}
.map {
  position: relative;
  flex: 1;
  min-height: 0;
}
.foot {
  display: flex;
  align-items: center;
  height: 44px;
  padding: 0 4px;
  border-top: 1px solid var(--line-strong);
  border-bottom: 1px solid var(--line-strong);
  background: linear-gradient(90deg, rgba(11, 19, 37, 0.5), rgba(16, 28, 52, 0.78), rgba(11, 19, 37, 0.5));
}
.foot > * {
  flex: 1;
  min-width: 0;
}
.foot__empty {
  padding-left: 12px;
  font-size: 13px;
  color: var(--text-2);
}

/* ---------- Round 4 Obsidian Pilot ---------- */
html[data-theme='obsidian'] .stage {
  background:
    radial-gradient(60% 50% at 50% 48%, rgba(20, 22, 27, 0.72), transparent 72%),
    #0a0b0e;
}
html[data-theme='obsidian'] .bg {
  opacity: 0.26;
}
html[data-theme='obsidian'] .hd {
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}
html[data-theme='obsidian'] .hd::after {
  content: '';
  position: absolute;
  left: 50%;
  bottom: -1px;
  width: 240px;
  height: 1px;
  transform: translateX(-50%);
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.3) 35%, rgba(255, 255, 255, 0.3) 65%, transparent);
  pointer-events: none;
}
html[data-theme='obsidian'] .bd {
  grid-template-columns: 370px 1fr 370px;
  gap: 14px;
}
html[data-theme='obsidian'] .rose {
  grid-template-columns: 1fr 164px;
  gap: 6px;
}
html[data-theme='obsidian'] .rose__legend {
  font-size: 11.5px;
}
html[data-theme='obsidian'] .rose__legend li {
  gap: 5px;
  padding: 2px 4px;
}
html[data-theme='obsidian'] .rose__legend li.rose__rest {
  padding: 0;
}
html[data-theme='obsidian'] .rose__rest-btn {
  gap: 5px;
  padding: 2px 4px;
}
html[data-theme='obsidian'] .rose__legend li.is-active {
  box-shadow: none;
  background: rgba(45, 212, 230, 0.1);
  border-color: rgba(45, 212, 230, 0.45);
}
html[data-theme='obsidian'] .kpis {
  gap: 0;
  padding: 4px 0 8px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}
html[data-theme='obsidian'] .kpi {
  align-items: flex-start;
  padding: 2px 20px 4px;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
}
html[data-theme='obsidian'] .kpi:first-child {
  padding-left: 8px;
}
html[data-theme='obsidian'] .kpi + .kpi {
  border-left: 1px solid rgba(255, 255, 255, 0.08);
}
html[data-theme='obsidian'] .kpi::before,
html[data-theme='obsidian'] .kpi__corner {
  display: none;
}
html[data-theme='obsidian'] .kpi__label {
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.1em;
  color: var(--text-3);
}
html[data-theme='obsidian'] .kpi__value {
  margin: 4px 0 2px;
  gap: 6px;
}
html[data-theme='obsidian'] .kpi__value .num {
  font-size: 54px;
  font-weight: 700;
  line-height: 1;
  letter-spacing: -0.01em;
  color: var(--text-1);
  text-shadow: none;
}
html[data-theme='obsidian'] .kpi__value em {
  font-size: 13px;
  color: var(--text-2);
  opacity: 0.9;
}
html[data-theme='obsidian'] .kpi__note {
  font-size: 11.5px;
  color: var(--text-3);
  opacity: 0.82;
}
html[data-theme='obsidian'] .hd__wing {
  display: none;
}
html[data-theme='obsidian'] .hd__title {
  margin: 0;
  font-weight: 700;
  letter-spacing: 0.04em;
}
html[data-theme='obsidian'] .hd__sub {
  margin-top: 2px;
  letter-spacing: 0.26em;
  color: var(--text-3);
  opacity: 0.88;
}
html[data-theme='obsidian'] .hd__btn {
  border-color: var(--line);
  background: rgba(20, 22, 27, 0.72);
}
html[data-theme='obsidian'] .hd__btn:hover,
html[data-theme='obsidian'] .hd__btn:focus-visible {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-2);
  box-shadow: none;
}
html[data-theme='obsidian'] .hd__filter-pill {
  box-shadow: none;
}
html[data-theme='obsidian'] .wh-pills em {
  background: rgba(255, 255, 255, 0.04);
  border-color: rgba(255, 255, 255, 0.12);
  color: var(--text-2);
}
html[data-theme='obsidian'] .panel-chip {
  background: rgba(255, 255, 255, 0.04);
  border-color: rgba(255, 255, 255, 0.12);
}
html[data-theme='obsidian'] .panel-chip.is-hot {
  border-color: var(--brand);
  box-shadow: none;
  background: rgba(45, 212, 230, 0.12);
}
html[data-theme='obsidian'] .foot {
  border-color: rgba(255, 255, 255, 0.08);
  background: rgba(20, 22, 27, 0.72);
}
</style>
