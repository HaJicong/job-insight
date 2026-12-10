<script setup lang="ts">
/**
 * 数据大屏 /screen（免登录、独立全屏）。
 * 1920×1080 设计稿，整体 transform: scale() 等比缩放居中，多余部分留黑边不变形。
 * 布局：标题区 80px → 左列（类别玫瑰 / 学历×经验薪资热力 / 行业矩形树）· 中列（KPI 条 / 3D 地图 / 滚动条）· 右列（技能词云 / AI 新兴渗透 / 共现星图）。
 * 入场：约 2.5 秒的 gsap 时间线（标题 → KPI 滚数 → 地图升起 → 两侧面板错落淡入），之后只保留地图轮播、飞线与边框流光。
 * 每 60 秒静默刷新：数据没变就不触碰图表；变了只更新对应面板，数字用滚动过渡。
 */
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue';
import { useRoute } from 'vue-router';
import { useWindowSize } from '@vueuse/core';
import gsap from 'gsap';
import { Activity, ArrowLeft, Database, Maximize2, Minimize2 } from 'lucide-vue-next';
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
import { categoryColor } from '@/views/insight/shared';
import GeoStage from './components/GeoStage.vue';
import { cloudOption, crossOption, industryOption, miniGraphOption, roseOption, trendOption } from './options';

const route = useRoute();

// ---------------- 等比缩放 ----------------
const designW = 1920;
const designH = 1080;
const { width: vw, height: vh } = useWindowSize();
const scale = computed(() => Math.min(vw.value / designW, vh.value / designH) || 1);
const stageStyle = computed(() => ({ width: `${designW}px`, height: `${designH}px`, transform: `translate(-50%, -50%) scale(${scale.value})` }));

// ---------------- 数据 ----------------
/** 每个面板一份数据；刷新时内容没变就不替换引用，图表不会重绘（不闪） */
function slot<T>(fetcher: () => Promise<T>) {
  const data = shallowRef<T | null>(null);
  const error = ref(false);
  let sig = '';
  async function load() {
    try {
      const next = await fetcher();
      const nextSig = JSON.stringify(next);
      error.value = false;
      if (nextSig === sig) return;
      sig = nextSig;
      data.value = next;
    } catch {
      // 刷新失败时保留上一次的数据，只有从未成功过才显示空状态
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
const rank = slot<SkillRank[]>(() => getSkillRank({ scope: 'ALL', limit: 80 }));
const trend = slot<EmergingTrend[]>(getEmergingTrend);
const cooccur = slot<CooccurGraph>(() => getSkillCooccur('ALL'));
const ticker = slot<Ticker>(getTicker);
const slots = [overview, category, cross, industry, cities, rank, trend, cooccur, ticker];
const loadAll = () => Promise.all(slots.map((s) => s.load()));

// ---------------- KPI ----------------
const kpiOn = ref(false);
const kpiMap = computed(() => new Map((overview.data.value?.kpis ?? []).map((k) => [k.key, k])));
const kpiValue = (key: string) => (kpiOn.value ? (kpiMap.value.get(key)?.value ?? null) : null);
const kpis = computed(() => [
  { key: 'job_cnt', label: '岗位总数', unit: '个', format: (v: number) => formatNumber(Math.round(v)), note: '去重后的境内岗位' },
  { key: 'skill_cnt', label: '技能标签数', unit: '个', format: (v: number) => formatNumber(Math.round(v)), note: '被岗位命中的标准技能' },
  { key: 'skill_coverage', label: '技能覆盖率', unit: '', format: (v: number) => formatPercent(v), note: '抽出 ≥1 个技能的岗位占比' },
  { key: 'salary_median', label: '中位薪资', unit: '元/月', format: (v: number) => formatNumber(Math.round(v)), note: '有薪资岗位的月薪中位数' },
]);

// ---------------- 标题区 ----------------
const batch = computed(() => overview.data.value?.batch ?? null);
const shortTime = (iso?: string | null) => (iso ? iso.replace('T', ' ').slice(5, 16) : '');
/** 最近一次 Azkaban 调度：取 ticker 中时间最新的 pipeline 条目；没有就只显示批次 */
const lastRun = computed(() => {
  const items = (ticker.data.value?.items ?? []).filter((i) => i.kind === 'pipeline');
  const latest = [...items].sort((a, b) => String(b.at ?? '').localeCompare(String(a.at ?? '')))[0];
  if (!latest) return null;
  const text = latest.text.replace(/^调度\s*/, '');
  return { text, at: shortTime(latest.at), ok: /done|success|succeeded|成功/i.test(text), fail: /fail|error|失败/i.test(text) };
});

const now = ref(new Date());
const clock = computed(() => now.value.toLocaleTimeString('zh-CN', { hour12: false }));
const today = computed(() => {
  const d = now.value;
  const w = '日一二三四五六'[d.getDay()];
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} 星期${w}`;
});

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
const opt = {
  rose: computed(() => roseOption(categoryRows.value)),
  cross: computed(() => crossOption(cross.data.value ?? [])),
  industry: computed(() => industryOption(industry.data.value ?? [])),
  cloud: computed(() => cloudOption(rank.data.value ?? [])),
  trend: computed(() => trendOption(trend.data.value ?? [])),
  graph: computed(() => (cooccur.data.value ? miniGraphOption(cooccur.data.value) : {})),
};
const empty = {
  rose: computed(() => !categoryRows.value.length),
  cross: computed(() => !(cross.data.value ?? []).length),
  industry: computed(() => !(industry.data.value ?? []).length),
  cloud: computed(() => !(rank.data.value ?? []).length),
  trend: computed(() => !(trend.data.value ?? []).length),
  graph: computed(() => !cooccur.data.value?.nodes.length),
};

const home = computed(() => (typeof route.query.home === 'string' && route.query.home) || '武汉');
const homeIsDefault = computed(() => typeof route.query.home !== 'string' || !route.query.home);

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
let clockTimer: ReturnType<typeof setInterval> | null = null;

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
    .call(() => (kpiOn.value = true), [], 0.55)
    .fromTo(q('[data-enter="map"]'), { y: 70, scale: 0.94, opacity: 0 }, { y: 0, scale: 1, opacity: 1, duration: 1.1 }, 0.75)
    .fromTo(q('[data-enter="left"]'), { x: -48, opacity: 0 }, { x: 0, opacity: 1, duration: 0.7, stagger: 0.14 }, 1.15)
    .fromTo(q('[data-enter="right"]'), { x: 48, opacity: 0 }, { x: 0, opacity: 1, duration: 0.7, stagger: 0.14 }, 1.15)
    .fromTo(q('[data-enter="foot"]'), { y: 20, opacity: 0 }, { y: 0, opacity: 1, duration: 0.5 }, 1.9)
    // 动画结束后清掉内联 transform，避免长期保留合成层
    .set(q('[data-enter]'), { clearProps: 'transform' });
}

onMounted(() => {
  document.addEventListener('fullscreenchange', syncFull);
  clockTimer = setInterval(() => (now.value = new Date()), 1000);
  void loadAll();
  enter();
  refreshTimer = setInterval(() => {
    if (!document.hidden) void loadAll();
  }, 60_000);
});

onBeforeUnmount(() => {
  document.removeEventListener('fullscreenchange', syncFull);
  if (clockTimer) clearInterval(clockTimer);
  if (refreshTimer) clearInterval(refreshTimer);
  tl?.kill();
  tl = null;
});
</script>

<template>
  <div class="screen">
    <div ref="stage" class="stage" :class="{ 'is-pre': !reduced }" :style="stageStyle">
      <div class="bg" aria-hidden="true">
        <GalaxyBackground v-if="route.query.bg !== '0'" :density="0.5" :brightness="0.7" :mouse-interaction="false" :rotation-speed="0.015" :star-speed="0.2" :dpr="0.5" />
        <StarfieldGrid :stars="90" :grid-opacity="0.03" />
      </div>

      <!-- 标题区 -->
      <header class="hd">
        <div class="hd__side hd__left" data-enter="title">
          <BrandMark :size="34" :text="false" />
          <div class="hd__meta">
            <div class="hd__row">
              <Database :size="14" />
              <span v-if="batch">批次 <b class="num">{{ batch.batchId ?? batch.dt ?? '—' }}</b></span>
              <span v-if="batch?.syncedAt" class="hd__dim">回流 {{ shortTime(batch.syncedAt) }}</span>
              <DataModeBadge :mode="batch?.dataMode ?? null" size="sm" />
            </div>
            <div class="hd__row">
              <Activity :size="14" />
              <template v-if="lastRun">
                <span>Azkaban 最近调度</span>
                <b :class="{ ok: lastRun.ok, bad: lastRun.fail }">{{ lastRun.text }}</b>
                <span class="hd__dim num">{{ lastRun.at }}</span>
              </template>
              <span v-else class="hd__dim">暂无调度记录，仅显示批次</span>
            </div>
          </div>
        </div>
        <div class="hd__center" data-enter="title">
          <svg class="hd__wing" viewBox="0 0 900 80" preserveAspectRatio="none" aria-hidden="true">
            <defs>
              <linearGradient id="hdWing" x1="0" x2="1">
                <stop offset="0" stop-color="var(--brand)" stop-opacity="0" />
                <stop offset="0.5" stop-color="var(--brand)" stop-opacity="0.9" />
                <stop offset="1" stop-color="var(--brand)" stop-opacity="0" />
              </linearGradient>
            </defs>
            <polyline points="0,8 160,8 200,62 700,62 740,8 900,8" fill="none" stroke="url(#hdWing)" stroke-width="1.5" />
            <polyline points="220,72 680,72" fill="none" stroke="var(--brand-2)" stroke-opacity="0.5" stroke-width="1" stroke-dasharray="4 6" />
          </svg>
          <ShinyTitle as="h1" class="hd__title" text="智岗罗盘 · 就业市场洞察" />
          <p class="hd__sub">JOBCOMPASS · MARKET INTELLIGENCE</p>
        </div>
        <div class="hd__side hd__right" data-enter="title">
          <div class="hd__clock">
            <b class="num">{{ clock }}</b>
            <span>{{ today }}</span>
          </div>
          <button type="button" class="hd__btn" :title="isFull ? '退出全屏' : '全屏'" :aria-label="isFull ? '退出全屏' : '全屏'" @click="toggleFull">
            <Minimize2 v-if="isFull" :size="18" />
            <Maximize2 v-else :size="18" />
          </button>
          <RouterLink to="/app/insight" class="hd__btn hd__btn--text" title="返回系统">
            <ArrowLeft :size="16" />
            返回系统
          </RouterLink>
        </div>
      </header>

      <main class="bd">
        <!-- 左列 -->
        <section class="col">
          <ScreenFrame title="岗位类别分布" class="panel" data-enter="left">
            <div class="rose">
              <BaseChart :option="opt.rose.value" height="100%" :empty="empty.rose.value" :empty-text="category.error.value ? '类别数据加载失败' : '暂无数据'" />
              <ul class="rose__legend">
                <li v-for="r in categoryRows.slice(0, 8)" :key="r.jobCategory">
                  <i :style="{ background: categoryColor(r.jobCategory) }" />
                  <span class="rose__name">{{ r.categoryCn ?? r.jobCategory }}</span>
                  <b class="num">{{ formatPercent(r.share) }}</b>
                </li>
              </ul>
            </div>
            <p class="note">花瓣面积 ∝ 岗位数；右侧为岗位数前 8 的类别占比</p>
          </ScreenFrame>
          <ScreenFrame title="学历 × 经验 · 薪资中位数" class="panel" data-enter="left">
            <div class="fill">
              <BaseChart :option="opt.cross.value" height="100%" :empty="empty.cross.value" :empty-text="cross.error.value ? '薪资数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">单位元/月；斜纹格样本不足 30，不显示数值</p>
          </ScreenFrame>
          <ScreenFrame title="行业分布" class="panel" data-enter="left">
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
              <span class="kpi__label">{{ k.label }}</span>
              <div class="kpi__value">
                <CountUpNumber :value="kpiValue(k.key)" :format="k.format" :duration="1600" class="num" />
                <em v-if="k.unit">{{ k.unit }}</em>
              </div>
              <span class="kpi__note">{{ k.note }}</span>
            </div>
          </div>
          <div class="map" data-enter="map">
            <GeoStage :cities="cities.data.value ?? []" :home="home" :home-default="homeIsDefault" :active="entered" />
          </div>
          <div class="foot" data-enter="foot">
            <DataStreamRibbon v-if="streamItems.length" :items="streamItems" :speed="56" />
            <span v-else class="foot__empty">暂无动态</span>
          </div>
        </section>

        <!-- 右列 -->
        <section class="col">
          <ScreenFrame title="技能热词" tone="violet" class="panel" data-enter="right">
            <div class="fill">
              <BaseChart :option="opt.cloud.value" height="100%" :empty="empty.cloud.value" :empty-text="rank.error.value ? '技能数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">渗透率前 80 的技能；字号 ∝ √渗透率，颜色 = 技能大类</p>
          </ScreenFrame>
          <ScreenFrame title="AI 新兴技能渗透" tone="violet" class="panel" data-enter="right">
            <div class="fill">
              <BaseChart :option="opt.trend.value" height="100%" :empty="empty.trend.value" :empty-text="trend.error.value ? '趋势数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">阴影为 Wilson 95% 置信区间，重叠即差异不显著；发布时间常为刷新时间，趋势仅供参考</p>
          </ScreenFrame>
          <ScreenFrame title="技能共现星图" tone="violet" class="panel" data-enter="right">
            <div class="fill">
              <BaseChart :option="opt.graph.value" height="100%" :empty="empty.graph.value" :empty-text="cooccur.error.value ? '共现数据加载失败' : '暂无数据'" />
            </div>
            <p class="note">渗透率前 48 的技能；颜色 = 技能栈，连线越粗 lift 越高</p>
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
  background: color-mix(in srgb, var(--bg-0) 70%, black);
}
.stage {
  position: absolute;
  left: 50%;
  top: 50%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transform-origin: center;
  background: radial-gradient(ellipse at 50% 40%, var(--bg-1), var(--bg-0) 70%);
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
  height: 80px;
  padding: 0 24px;
}
.hd__side {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.hd__right {
  justify-content: flex-end;
}
.hd__meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  font-size: 13px;
  color: var(--text-2);
}
.hd__row {
  display: flex;
  align-items: center;
  gap: 8px;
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
.hd__row b.ok {
  color: var(--ok);
}
.hd__row b.bad {
  color: var(--risk);
}
.hd__dim {
  color: var(--text-3);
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
}
.hd__title {
  position: relative;
  margin: -6px 0 0;
  font-size: 36px;
  font-weight: 800;
  letter-spacing: 0.14em;
}
.hd__sub {
  position: relative;
  margin: 0;
  font-family: var(--font-num-cond);
  font-size: 12px;
  letter-spacing: 0.5em;
  color: var(--text-3);
}
.hd__clock {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  line-height: 1.1;
}
.hd__clock b {
  font-size: 26px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--brand);
  text-shadow: var(--text-glow);
}
.hd__clock span {
  font-size: 12px;
  color: var(--text-3);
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
  background: color-mix(in srgb, var(--bg-2) 70%, transparent);
  color: var(--text-2);
  font-size: 13px;
  text-decoration: none;
  cursor: pointer;
  transition:
    color 0.2s,
    border-color 0.2s,
    box-shadow 0.2s;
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
  padding: 8px 20px 18px;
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
}
.fill {
  flex: 1;
  min-height: 0;
}
.note {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.4;
  color: var(--text-3);
}
.rose {
  flex: 1;
  display: grid;
  grid-template-columns: 1fr 190px;
  gap: 8px;
  min-height: 0;
}
.rose__legend {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: 13px;
}
.rose__legend li {
  display: flex;
  align-items: center;
  gap: 8px;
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
  border: 1px solid color-mix(in srgb, var(--brand) 28%, transparent);
  border-radius: var(--radius-sm);
  background:
    linear-gradient(180deg, color-mix(in srgb, var(--brand) 10%, transparent), transparent 70%),
    color-mix(in srgb, var(--bg-1) 70%, transparent);
  overflow: hidden;
}
.kpi::before {
  content: '';
  position: absolute;
  left: 20%;
  right: 20%;
  top: 0;
  height: 2px;
  background: var(--grad-brand);
  box-shadow: 0 0 12px var(--brand);
}
.kpi__label {
  font-size: 14px;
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
  font-size: 44px;
  font-weight: 700;
  line-height: 1.1;
  color: var(--text-1);
  text-shadow: var(--text-glow);
}
.kpi__value em {
  font-size: 14px;
  font-style: normal;
  color: var(--text-3);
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
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
  background: color-mix(in srgb, var(--bg-1) 60%, transparent);
}
.foot > * {
  flex: 1;
  min-width: 0;
}
.foot__empty {
  padding-left: 12px;
  font-size: 13px;
  color: var(--text-3);
}
</style>
