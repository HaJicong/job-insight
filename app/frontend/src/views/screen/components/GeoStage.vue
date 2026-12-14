<script setup lang="ts">
/**
 * 大屏中央：全息旋转雷达托盘 + 3D 中国地图（echarts-gl geo3D）+ 城市光柱（bar3D，高度 = 岗位数、颜色 = 薪资中位数）
 * + 从「飞线中心城市」飞向岗位数 Top 城市的飞线（lines3D 拖尾）；镜头随轮播城市缓慢转向。
 * 支持现场答辩交互：
 * - 点击地图任意光柱/气泡直接锁定检视该城市；
 * - 城市详情卡内置 ◀ / 暂停·播放 / ▶ 与 Top10 快速导航圆点；
 * - 一键将当前城市或热门枢纽（武汉/北京/上海/深圳/杭州/成都）设为 3D 飞线发射中心！
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ChevronLeft, ChevronRight, MapPin, Navigation, Pause, Play } from 'lucide-vue-next';
import type { ECElementEvent } from 'echarts/core';
import BaseChart from '@/components/charts/BaseChart.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import type { CityOpportunity } from '@/api/types';
import { ensureChinaMap, ensureEchartsGl } from '@/theme/echarts';
import { alpha, cssVar, mix } from '@/theme/cssVar';
import { isObsidian, themeMode } from '@/theme/mode';
import { escapeHtml } from '@/utils/escape';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { asOption, extent, salaryColorIn, tierColor, tipRow, tipTitle } from '@/views/insight/shared';
import { useDimsStore } from '@/stores/dims';

const props = withDefaults(
  defineProps<{ cities: CityOpportunity[]; home: string; active: boolean; stageScale?: number }>(),
  { stageScale: 1 },
);
const emit = defineEmits<{ 'update:home': [city: string] }>();

const route = useRoute();
const dims = useDimsStore();
const chart = ref<InstanceType<typeof BaseChart> | null>(null);
const mode = ref<'pending' | '3d' | '2d'>('pending');

const glDpr = computed(() =>
  Math.max(1, Math.round(Math.min((typeof window !== 'undefined' ? window.devicePixelRatio || 1 : 1) * props.stageScale, 1.25) * 20) / 20),
);
const chartInitOptions = computed(() => ({ devicePixelRatio: glDpr.value }));

const hubPresets = ['武汉', '北京', '上海', '深圳', '杭州', '成都'];

function webglAvailable(): boolean {
  try {
    const c = document.createElement('canvas');
    const gl = c.getContext('webgl2') || c.getContext('webgl');
    if (!gl) return false;
    gl.getExtension('WEBGL_lose_context')?.loseContext();
    return true;
  } catch {
    return false;
  }
}

onMounted(async () => {
  void dims.loadSkills().catch(() => undefined);
  if (route.query.mode === '2d' || !webglAvailable()) {
    await ensureChinaMap().catch(() => undefined);
    mode.value = '2d';
    return;
  }
  try {
    await Promise.all([ensureEchartsGl(), ensureChinaMap()]);
    mode.value = '3d';
  } catch {
    await ensureChinaMap().catch(() => undefined);
    mode.value = '2d';
  }
});

// ---------------- 数据 ----------------
const list = computed(() => props.cities.filter((c) => c.lng != null && c.lat != null && (c.jobCnt ?? 0) > 0));
const byJobs = computed(() => [...list.value].sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)));
const salaryRange = computed(() => extent(list.value.map((c) => c.salaryMedian ?? NaN)));
const colorOf = (c: CityOpportunity) => salaryColorIn(c.salaryMedian, salaryRange.value[0], salaryRange.value[1]);
const obsidianBarStops = ['#1e6494', '#2dd4e6', '#f5c451', '#ff8c42'] as const;
function barColorOf(c: CityOpportunity): string {
  if (!isObsidian.value) return colorOf(c);
  const [min, max] = salaryRange.value;
  const v = c.salaryMedian;
  const t = v == null || !Number.isFinite(v) || max <= min ? 0.5 : Math.min(Math.max((v - min) / (max - min), 0), 1);
  const x = t * (obsidianBarStops.length - 1);
  const i = Math.min(Math.floor(x), obsidianBarStops.length - 2);
  return mix(obsidianBarStops[i]!, obsidianBarStops[i + 1]!, x - i);
}
const homeCity = computed(() => list.value.find((c) => c.city === props.home) ?? byJobs.value[0] ?? null);
const targets = computed(() => byJobs.value.filter((c) => c.city !== homeCity.value?.city).slice(0, 8));

/** 轮播：岗位数前 10 的城市；也允许点击地图任意城市临时检视 */
const carousel = computed(() => byJobs.value.slice(0, 10));
const focusIdx = ref(0);
const customFocus = ref<CityOpportunity | null>(null);
const paused = ref(false);

const focus = computed(() => customFocus.value ?? carousel.value[focusIdx.value % Math.max(carousel.value.length, 1)] ?? null);
let focusCity: CityOpportunity | null = null;

function cityTip(c: CityOpportunity) {
  return (
    tipTitle(c.cityTier ? `${c.city} · ${c.cityTier}` : c.city) +
    tipRow(cssVar('--brand'), '岗位数', formatNumber(c.jobCnt)) +
    tipRow(barColorOf(c), '薪资中位数', formatSalary(c.salaryMedian)) +
    tipRow(cssVar('--ok'), '应届友好率', formatPercent(c.freshRatio)) +
    `<div style="margin-top:4px;font-size:11px;color:${escapeHtml(cssVar('--brand'))}">点击锁定城市卡片</div>`
  );
}

// ---------------- 3D ----------------
const brand = () => cssVar('--brand');
function barData(focusName: string | null = null) {
  const obsidian = isObsidian.value;
  const dimTarget = obsidian ? '#161e2e' : cssVar('--bg-1');
  const dimRatio = obsidian ? 0.06 : 0.08;
  return list.value.map((c) => {
    const on = focusName != null && c.city === focusName;
    const isHub = c.city === homeCity.value?.city;
    const baseColor = barColorOf(c);
    const emphasisColor = mix(baseColor, '#ffffff', obsidian ? 0.45 : 0.58);
    const normalColor = isHub ? cssVar('--brand') : mix(baseColor, dimTarget, dimRatio);
    const activeLabel = {
      show: true,
      distance: 1.6,
      formatter: `${c.city}  ${formatNumber(c.jobCnt)}`,
      color: cssVar('--text-1'),
      fontSize: obsidian ? 15 : 18,
      fontWeight: 700,
      backgroundColor: obsidian ? 'rgba(9, 13, 21, 0.92)' : alpha(cssVar('--bg-1'), 0.88),
      borderColor: obsidian ? 'rgba(45, 212, 230, 0.52)' : brand(),
      borderWidth: obsidian ? 1 : 1.2,
      padding: obsidian ? [5, 10] : [6, 11],
      borderRadius: obsidian ? 4 : 5,
    };
    return {
      name: c.city,
      value: [c.lng, c.lat, c.jobCnt],
      c,
      itemStyle: {
        color: on ? emphasisColor : normalColor,
        opacity: 1,
      },
      label: on ? activeLabel : { show: false },
      emphasis: {
        itemStyle: {
          color: emphasisColor,
          opacity: 1,
        },
        label: activeLabel,
      },
    };
  });
}

function arc(a: CityOpportunity, b: CityOpportunity): number[][] {
  const maxJobs = byJobs.value[0]?.jobCnt ?? 1;
  const d = Math.hypot((b.lng ?? 0) - (a.lng ?? 0), (b.lat ?? 0) - (a.lat ?? 0));
  const peak = maxJobs * Math.min(0.26 + d / 38, 0.72);
  return Array.from({ length: 25 }, (_, i) => {
    const t = i / 24;
    return [(a.lng ?? 0) + ((b.lng ?? 0) - (a.lng ?? 0)) * t, (a.lat ?? 0) + ((b.lat ?? 0) - (a.lat ?? 0)) * t, Math.sin(Math.PI * t) * peak];
  });
}

const betaFor = (c: CityOpportunity | null) => (c ? Math.max(-16, Math.min(16, ((c.lng ?? 110) - 110) * 0.9)) : 0);

const option3D = computed(() => {
  const obsidian = isObsidian.value;
  const home = homeCity.value;
  const land = obsidian ? '#161e2e' : mix(cssVar('--bg-2'), cssVar('--brand-2'), 0.22);
  const initialFocus = focusCity ?? carousel.value[0] ?? null;
  return asOption({
    tooltip: { formatter: (p: { data?: { c?: CityOpportunity } }) => (p.data?.c ? cityTip(p.data.c) : '') },
    geo3D: {
      map: 'china',
      roam: true,
      regionHeight: 1.35,
      boxWidth: 118,
      boxHeight: 19,
      environment: 'none',
      shading: 'lambert',
      light: {
        main: obsidian
          ? { color: '#eef4ff', intensity: 1.35, shadow: false, alpha: 52, beta: 26 }
          : { color: cssVar('--text-1'), intensity: 1.22, shadow: false, alpha: 50, beta: 30 },
        ambient: obsidian ? { color: '#8fa8cc', intensity: 0.42 } : { color: cssVar('--brand-2'), intensity: 0.6 },
      },
      itemStyle: obsidian
        ? { color: land, opacity: 1, borderWidth: 1.05, borderColor: 'rgba(148, 196, 232, 0.44)' }
        : { color: land, opacity: 1, borderWidth: 1.2, borderColor: alpha(brand(), 0.85) },
      emphasis: { label: { show: false }, itemStyle: { color: obsidian ? '#22314a' : mix(land, cssVar('--brand'), 0.3) } },
      label: { show: false },
      groundPlane: { show: false },
      postEffect: { enable: true, bloom: { enable: true, bloomIntensity: obsidian ? 0.09 : 0.26 } },
      temporalSuperSampling: { enable: false },
      viewControl: {
        projection: 'perspective',
        distance: obsidian ? 102 : 106,
        alpha: obsidian ? 46 : 48,
        beta: betaFor(initialFocus),
        center: obsidian ? [0, 0, -5] : [0, 0, -6],
        minAlpha: 25,
        maxAlpha: 75,
        zoomSensitivity: 0,
        panSensitivity: 0,
        animation: true,
        animationDurationUpdate: 2400,
        animationEasingUpdate: 'cubicInOut',
      },
    },
    series: [
      {
        id: 'bars',
        type: 'bar3D',
        coordinateSystem: 'geo3D',
        shading: 'lambert',
        barSize: obsidian ? 0.88 : 0.95,
        minHeight: obsidian ? 0.55 : 0.45,
        bevelSize: obsidian ? 0.25 : 0.35,
        bevelSmoothness: 1,
        animationDurationUpdate: 900,
        data: barData(),
      },
      {
        id: 'fly',
        type: 'lines3D',
        coordinateSystem: 'geo3D',
        polyline: true,
        blendMode: 'lighter',
        effect: obsidian
          ? { show: true, period: 3.0, trailWidth: 3.2, trailLength: 0.38, trailOpacity: 0.95, trailColor: brand() }
          : { show: true, period: 2.8, trailWidth: 4.5, trailLength: 0.34, trailOpacity: 1, trailColor: brand() },
        lineStyle: obsidian
          ? { width: 1.15, color: 'rgba(148, 196, 232, 0.45)', opacity: 0.38 }
          : { width: 1.6, color: cssVar('--brand-2'), opacity: 0.62 },
        silent: true,
        data: home ? targets.value.map((t) => ({ coords: arc(home, t) })) : [],
      },
      {
        id: 'zero',
        type: 'scatter3D',
        coordinateSystem: 'geo3D',
        symbolSize: 0,
        silent: true,
        itemStyle: { opacity: 0 },
        data: home ? [[home.lng, home.lat, 0]] : [],
      },
    ],
  });
});

// ---------------- 2D 降级 ----------------
const option2D = computed(() => {
  const obsidian = isObsidian.value;
  const home = homeCity.value;
  const maxJobs = Math.max(...list.value.map((c) => c.jobCnt ?? 0), 1);
  const size = (c: CityOpportunity) => 5 + Math.sqrt((c.jobCnt ?? 0) / maxJobs) * 26;
  const top = new Set(carousel.value.map((c) => c.city));
  const geoCommon = { map: 'china', roam: false, layoutSize: '96%', silent: false };
  const point = (c: CityOpportunity) => ({ name: c.city, value: [c.lng, c.lat, c.jobCnt], c, symbolSize: size(c), itemStyle: { color: barColorOf(c) } });
  return asOption({
    tooltip: { formatter: (p: { data?: { c?: CityOpportunity } }) => (p.data?.c ? cityTip(p.data.c) : '') },
    geo: [
      {
        ...geoCommon,
        id: 'shadow',
        layoutCenter: ['50%', '52.4%'],
        silent: true,
        z: 1,
        itemStyle: obsidian
          ? { areaColor: 'rgba(17, 24, 39, 0.55)', borderColor: 'rgba(148, 196, 232, 0.18)', shadowColor: 'rgba(45, 212, 230, 0.18)', shadowBlur: 18 }
          : { areaColor: alpha(cssVar('--brand-2'), 0.38), borderColor: alpha(cssVar('--brand-2'), 0.4), shadowColor: alpha(brand(), 0.6), shadowBlur: 40 },
      },
      {
        ...geoCommon,
        id: 'land',
        layoutCenter: ['50%', '50%'],
        z: 2,
        itemStyle: {
          areaColor: {
            type: 'radial',
            x: 0.5,
            y: 0.5,
            r: 0.8,
            colorStops: [
              { offset: 0, color: obsidian ? '#1c2638' : mix(cssVar('--bg-2'), cssVar('--brand-2'), 0.34) },
              { offset: 1, color: obsidian ? '#111827' : cssVar('--bg-1') },
            ],
          },
          borderColor: obsidian ? 'rgba(148, 196, 232, 0.42)' : alpha(brand(), 0.78),
          borderWidth: obsidian ? 1.05 : 1.2,
        },
        emphasis: { itemStyle: { areaColor: obsidian ? '#22314a' : alpha(brand(), 0.25) }, label: { show: false } },
      },
    ],
    series: [
      {
        id: 'cities',
        type: 'scatter',
        coordinateSystem: 'geo',
        geoIndex: 1,
        zlevel: 1,
        itemStyle: { opacity: 0.88 },
        emphasis: { scale: 1.6, label: { show: true, formatter: '{b}', position: 'top', color: cssVar('--text-1'), fontSize: 16, fontWeight: 600 } },
        data: list.value.filter((c) => !top.has(c.city)).map(point),
      },
      {
        id: 'top',
        type: 'effectScatter',
        coordinateSystem: 'geo',
        geoIndex: 1,
        zlevel: 2,
        rippleEffect: { brushType: 'stroke', scale: 3.2, period: 3.6 },
        labelLayout: { hideOverlap: true },
        label: { show: true, formatter: '{b}', position: 'right', color: cssVar('--text-1'), fontSize: 14, textShadowColor: cssVar('--bg-0'), textShadowBlur: 4 },
        emphasis: { scale: 1.5, label: { fontSize: 18, fontWeight: 700 } },
        data: carousel.value.map(point),
      },
      {
        id: 'fly',
        type: 'lines',
        coordinateSystem: 'geo',
        geoIndex: 1,
        zlevel: 3,
        silent: true,
        effect: { show: true, period: 3.2, trailLength: 0.45, symbol: 'circle', symbolSize: 5.5, color: brand() },
        lineStyle: obsidian
          ? { color: 'rgba(148, 196, 232, 0.45)', width: 1.2, opacity: 0.35, curveness: 0.28 }
          : { color: cssVar('--brand-2'), width: 1.4, opacity: 0.48, curveness: 0.28 },
        data: home ? targets.value.map((t) => ({ coords: [[home.lng, home.lat], [t.lng, t.lat]] })) : [],
      },
    ],
  });
});

const option = computed(() => (mode.value === '3d' ? option3D.value : option2D.value));

// ---------------- 轮播与手控交互 ----------------
interface InternalBarMesh {
  dataIndex?: number;
  on?: (event: string, handler: () => void) => void;
  off?: (event: string, handler: () => void) => void;
}
interface InternalBar3DView {
  _labelsBuilder?: { updateLabels?: (indices?: number[]) => void };
  _barMesh?: InternalBarMesh;
}
interface InternalGeo3DView {
  _control?: {
    getBeta?: () => number;
    stopAllAnimation?: () => void;
    animateTo?: (opts: { beta: number; duration: number; easing: string }) => void;
  };
}
interface InternalEChartsInstance {
  getModel?: () => {
    getSeriesByType?: (type: string) => unknown[];
    getComponent?: (mainType: string, idx?: number) => unknown;
  } | null;
  getViewOfSeriesModel?: (model: unknown) => InternalBar3DView | null;
  getViewOfComponentModel?: (model: unknown) => InternalGeo3DView | null;
}

function get3DViews(inst: unknown): { barView: InternalBar3DView | null; geoView: InternalGeo3DView | null } {
  const internal = inst as InternalEChartsInstance;
  const ecModel = internal.getModel?.();
  const barModel = ecModel?.getSeriesByType?.('bar3D')?.[0];
  const barView = barModel ? (internal.getViewOfSeriesModel?.(barModel) ?? null) : null;
  const geoModel = ecModel?.getComponent?.('geo3D', 0);
  const geoView = geoModel ? (internal.getViewOfComponentModel?.(geoModel) ?? null) : null;
  return { barView, geoView };
}

let timer: ReturnType<typeof setInterval> | null = null;
let lastFocus: string | null = null;
let boundBarMesh: InternalBarMesh | null = null;

function restoreFocus3D() {
  if (mode.value !== '3d' || !focusCity) return;
  const inst = chart.value?.getInstance();
  if (!inst) return;
  const { barView } = get3DViews(inst);
  if (barView?._barMesh?.dataIndex != null && barView._barMesh.dataIndex >= 0) return;
  const idx = list.value.findIndex((x) => x.city === focusCity!.city);
  if (idx < 0) return;
  inst.dispatchAction({ type: 'highlight', seriesId: 'bars', name: focusCity.city });
  barView?._labelsBuilder?.updateLabels?.([idx]);
}

function unbindBarMesh() {
  boundBarMesh?.off?.('mouseout', restoreFocus3D);
  boundBarMesh = null;
}

function applyFocus(retriesLeft = 3) {
  const inst = chart.value?.getInstance();
  const c = focus.value;
  if (!c) return;
  focusCity = c;
  if (!inst) {
    if (retriesLeft > 0) void nextTick(() => applyFocus(retriesLeft - 1));
    return;
  }
  if (mode.value === '3d') {
    const { barView, geoView } = get3DViews(inst);
    const hasLabelApi = typeof barView?._labelsBuilder?.updateLabels === 'function';
    const hasControlApi = typeof geoView?._control?.animateTo === 'function';
    if (!hasLabelApi && !hasControlApi) {
      if (retriesLeft > 0) {
        void nextTick(() => applyFocus(retriesLeft - 1));
        return;
      }
      inst.setOption({ geo3D: { viewControl: { beta: betaFor(c) } }, series: [{ id: 'bars', data: barData(c.city) }] } as never);
    } else {
      if (lastFocus && lastFocus !== c.city) {
        inst.dispatchAction({ type: 'downplay', seriesId: 'bars', name: lastFocus });
      }
      inst.dispatchAction({ type: 'highlight', seriesId: 'bars', name: c.city });
      const idx = list.value.findIndex((x) => x.city === c.city);
      if (hasLabelApi && idx >= 0) {
        barView!._labelsBuilder!.updateLabels!([idx]);
      }
      if (barView?._barMesh) {
        if (boundBarMesh && boundBarMesh !== barView._barMesh) {
          boundBarMesh.off?.('mouseout', restoreFocus3D);
        }
        barView._barMesh.off?.('mouseout', restoreFocus3D);
        barView._barMesh.on?.('mouseout', restoreFocus3D);
        boundBarMesh = barView._barMesh;
      }
      if (hasControlApi) {
        const targetBeta = betaFor(c);
        const curBeta = geoView!._control!.getBeta?.();
        geoView!._control!.stopAllAnimation?.();
        if (curBeta == null || Math.abs(curBeta - targetBeta) >= 0.05) {
          geoView!._control!.animateTo!({ beta: targetBeta, duration: 2400, easing: 'cubicInOut' });
        }
      }
    }
  } else {
    if (lastFocus) inst.dispatchAction({ type: 'downplay', seriesId: 'top', name: lastFocus });
    inst.dispatchAction({ type: 'highlight', seriesId: 'top', name: c.city });
  }
  lastFocus = c.city;
}

function start() {
  stop();
  if (!carousel.value.length) return;
  applyFocus();
  if (paused.value) return;
  timer = setInterval(() => {
    if (document.hidden) return;
    customFocus.value = null;
    focusIdx.value = (focusIdx.value + 1) % Math.max(carousel.value.length, 1);
    applyFocus();
  }, 6000);
}

function stop() {
  if (timer) clearInterval(timer);
  timer = null;
}

function stepBy(delta: number) {
  const n = Math.max(carousel.value.length, 1);
  customFocus.value = null;
  focusIdx.value = (focusIdx.value + delta + n) % n;
  if (props.active && mode.value !== 'pending') start();
}

function jumpTo(idx: number) {
  customFocus.value = null;
  focusIdx.value = idx;
  if (props.active && mode.value !== 'pending') start();
}

function togglePause() {
  paused.value = !paused.value;
  if (paused.value) stop();
  else if (props.active && mode.value !== 'pending') start();
}

function onMapClick(params: ECElementEvent) {
  const raw = (params.data as { c?: CityOpportunity } | undefined)?.c;
  const targetCity = raw ?? list.value.find((x) => x.city === params.name) ?? null;
  if (!targetCity) return;
  const idx = carousel.value.findIndex((x) => x.city === targetCity.city);
  if (idx >= 0) {
    customFocus.value = null;
    focusIdx.value = idx;
  } else {
    customFocus.value = targetCity;
  }
  paused.value = true;
  stop();
  applyFocus();
}

function setAsHome(city: string) {
  if (!city) return;
  emit('update:home', city);
}

watch(
  () => [props.active, mode.value, carousel.value.length] as const,
  ([active, m]) => {
    if (active && m !== 'pending') start();
    else stop();
  },
);
watch([homeCity, themeMode, glDpr], () => {
  if (props.active && mode.value !== 'pending') {
    void nextTick(() => applyFocus(3));
  }
});
onBeforeUnmount(() => {
  stop();
  unbindBarMesh();
});

// ---------------- 卡片 ----------------
const topSkills = computed(() => (Array.isArray(focus.value?.topSkills) ? focus.value!.topSkills!.slice(0, 2) : []));
const legendStops = computed(() =>
  isObsidian.value ? obsidianBarStops.join(', ') : ['--salary-0', '--salary-1', '--salary-2', '--salary-3'].map((v) => `var(${v})`).join(', '),
);
const availablePresets = computed(() => hubPresets.filter((name) => list.value.some((c) => c.city === name)));
</script>

<template>
  <div class="geo">
    <!-- 全息旋转雷达底座（3D 透视悬浮托盘） -->
    <div class="pedestal" aria-hidden="true">
      <div class="pedestal__disc">
        <svg viewBox="0 0 600 600" class="pedestal__svg">
          <defs>
            <radialGradient id="ped-glow">
              <stop offset="0" stop-color="var(--brand)" stop-opacity="0.22" />
              <stop offset="0.6" stop-color="var(--brand-2)" stop-opacity="0.08" />
              <stop offset="1" stop-color="var(--brand)" stop-opacity="0" />
            </radialGradient>
          </defs>
          <circle cx="300" cy="300" r="286" fill="url(#ped-glow)" />
          <circle cx="300" cy="300" r="278" class="ped__ring ped__ring--outer" />
          <circle cx="300" cy="300" r="132" class="ped__ring ped__ring--dot" />
          <line x1="20" y1="300" x2="580" y2="300" class="ped__cross" />
          <line x1="300" y1="20" x2="300" y2="580" class="ped__cross" />
        </svg>
        <svg viewBox="0 0 600 600" class="pedestal__svg ped__spin">
          <circle cx="300" cy="300" r="236" class="ped__ring ped__ring--dash" />
        </svg>
        <svg viewBox="0 0 600 600" class="pedestal__svg ped__spin-rev">
          <circle cx="300" cy="300" r="188" class="ped__ring ped__ring--inner" />
        </svg>
        <div class="pedestal__sweep" />
      </div>
    </div>

    <BaseChart
      v-if="mode !== 'pending'"
      ref="chart"
      class="geo__chart"
      :option="option"
      :init-options="chartInitOptions"
      height="100%"
      :empty="!list.length"
      empty-text="暂无城市数据"
      @click="onMapClick"
      @mouseout="restoreFocus3D"
      @globalout="restoreFocus3D"
    />

    <!-- 图例与飞线枢纽快捷控制台：左下 -->
    <div class="legend">
      <div class="legend__row">
        <span class="legend__key">{{ mode === '2d' ? '气泡大小' : '3D 光柱高度' }}</span>
        <span>= 岗位规模 · 点击光柱锁定城市</span>
      </div>
      <div class="legend__row">
        <span class="legend__key">光柱色阶</span>
        <span>= 城市薪资中位数</span>
      </div>
      <div class="legend__bar" :style="{ background: `linear-gradient(90deg, ${legendStops})` }" />
      <div class="legend__ends num">
        <span>{{ formatSalary(salaryRange[0]) }}</span>
        <span>{{ formatSalary(salaryRange[1]) }}</span>
      </div>

      <div v-if="homeCity" class="legend__hub">
        <div class="legend__row legend__fly">
          <Navigation :size="13" />
          <span>飞线枢纽：<b>{{ homeCity.city }}</b> → 全国 Top {{ targets.length }} 城</span>
        </div>
        <div v-if="availablePresets.length" class="legend__presets">
          <button
            v-for="city in availablePresets"
            :key="city"
            type="button"
            class="hub-pill"
            :class="{ 'is-active': homeCity.city === city }"
            @click="setAsHome(city)"
          >
            {{ city }}
          </button>
        </div>
      </div>
      <div class="legend__mode">{{ mode === '3d' ? 'WebGL 3D 全息沙盘 · 拖拽可旋转视角' : mode === '2d' ? '2D 矢量沙盘模式' : '' }}</div>
    </div>

    <!-- 城市详情卡：左上，支持播放暂停、前后切换、一键设为飞线中心 -->
    <div class="card-slot">
      <article v-if="focus" :key="focus.city" class="card">
        <header class="card__head">
          <span class="card__no num">
            <template v-if="customFocus">LOCK</template>
            <template v-else>NO.{{ String(focusIdx + 1).padStart(2, '0')}}<em>/ {{ carousel.length }}</em></template>
          </span>
          <h4 class="card__city"><MapPin :size="18" />{{ focus.city }}</h4>
          <span class="card__tier" :style="{ color: tierColor(focus.cityTier), borderColor: tierColor(focus.cityTier) }">{{ focus.cityTier }}</span>

          <div class="card__ctls">
            <button
              v-if="homeCity?.city !== focus.city"
              type="button"
              class="card__hub-btn"
              title="从该城市发射全国迁徙飞线"
              @click="setAsHome(focus.city)"
            >
              <Navigation :size="11" />飞线起点
            </button>
            <span v-else class="card__hub-tag">飞线中心</span>
            <button type="button" class="card__ctl" aria-label="上一个城市" @click="stepBy(-1)"><ChevronLeft :size="14" /></button>
            <button type="button" class="card__ctl" :aria-label="paused ? '继续轮播' : '暂停轮播'" @click="togglePause">
              <Play v-if="paused" :size="12" />
              <Pause v-else :size="12" />
            </button>
            <button type="button" class="card__ctl" aria-label="下一个城市" @click="stepBy(1)"><ChevronRight :size="14" /></button>
          </div>
        </header>

        <div class="card__grid">
          <div>
            <span>岗位数</span><b class="num">{{ formatNumber(focus.jobCnt) }}</b>
          </div>
          <div>
            <span>中位薪资</span><b class="num" :style="{ color: barColorOf(focus) }">{{ formatSalary(focus.salaryMedian) }}</b>
          </div>
          <div>
            <span>应届友好率</span><b class="num">{{ formatPercent(focus.freshRatio) }}</b>
          </div>
          <div>
            <span>机会指数</span>
            <b class="num">{{ focus.opportunityIndex == null ? '—' : focus.opportunityIndex.toFixed(2) }}</b>
            <em v-if="focus.rankNo">#{{ focus.rankNo }}</em>
          </div>
        </div>

        <div class="card__foot">
          <div v-if="topSkills.length" class="card__skills">
            <span class="card__label">Top 技能</span>
            <SkillChip v-for="s in topSkills" :key="s.id" :name="s.name" :l1="dims.skillById.get(s.id)?.categoryL1" :suffix="formatPercent(s.pen, 0)" size="sm" />
          </div>
          <div class="card__dots" role="tablist" aria-label="Top10 城市">
            <button
              v-for="(c, idx) in carousel"
              :key="c.city"
              type="button"
              class="card__dot"
              :class="{ 'is-on': !customFocus && idx === focusIdx }"
              :title="c.city"
              @click="jumpTo(idx)"
            />
          </div>
        </div>

        <div class="card__progress"><i :class="{ 'is-paused': paused }" /></div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.geo {
  position: relative;
  width: 100%;
  height: 100%;
  isolation: isolate;
}
.geo__chart {
  position: relative;
  z-index: 1;
}

/* ---------- 3D 全息旋转雷达底座 ---------- */
.pedestal {
  position: absolute;
  left: 50%;
  top: 56%;
  width: 760px;
  height: 760px;
  transform: translate(-50%, -50%) perspective(950px) rotateX(66deg);
  pointer-events: none;
  z-index: 0;
  contain: layout style paint;
}
.pedestal__disc {
  position: relative;
  width: 100%;
  height: 100%;
}
.pedestal__svg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  overflow: visible;
}
.ped__ring {
  fill: none;
  stroke: rgba(45, 212, 230, 0.32);
  stroke-width: 1.4;
}
.ped__ring--outer {
  stroke: rgba(45, 212, 230, 0.48);
  stroke-width: 2;
  filter: drop-shadow(0 0 12px rgba(45, 212, 230, 0.55));
}
.ped__ring--dash {
  stroke: rgba(124, 140, 255, 0.48);
  stroke-width: 2.5;
  stroke-dasharray: 14 18 4 18;
}
.ped__ring--inner {
  stroke: rgba(45, 212, 230, 0.4);
  stroke-dasharray: 6 10;
}
.ped__ring--dot {
  stroke: rgba(130, 175, 255, 0.28);
  stroke-dasharray: 2 8;
}
.ped__cross {
  stroke: rgba(45, 212, 230, 0.14);
  stroke-width: 1;
  stroke-dasharray: 4 8;
}
.ped__spin {
  transform-origin: 50% 50%;
  will-change: transform;
  animation: ped-rot 42s linear infinite;
}
.ped__spin-rev {
  transform-origin: 50% 50%;
  will-change: transform;
  animation: ped-rot 28s linear infinite reverse;
}
.pedestal__sweep {
  position: absolute;
  inset: 8%;
  border-radius: 50%;
  background: conic-gradient(from 0deg, transparent 0deg, rgba(45, 212, 230, 0) 290deg, rgba(45, 212, 230, 0.22) 355deg, rgba(45, 212, 230, 0.45) 360deg);
  -webkit-mask-image: radial-gradient(circle, transparent 15%, #000 22%, #000 72%, transparent 74%);
  mask-image: radial-gradient(circle, transparent 15%, #000 22%, #000 72%, transparent 74%);
  will-change: transform;
  animation: ped-rot 8s linear infinite;
}
@keyframes ped-rot {
  to { transform: rotate(360deg); }
}

/* ---------- 图例与枢纽切换 ---------- */
.legend {
  position: absolute;
  left: 8px;
  bottom: 8px;
  z-index: 3;
  display: flex;
  flex-direction: column;
  gap: 4px;
  width: 332px;
  padding: 12px 14px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-sm);
  background: linear-gradient(160deg, rgba(11, 19, 37, 0.88), rgba(6, 10, 20, 0.84));
  box-shadow: var(--specular-top), 0 14px 32px rgba(0, 0, 0, 0.45);
  font-size: 12px;
  color: var(--text-2);
}
.legend__row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.legend__key {
  color: var(--text-1);
  font-weight: 600;
}
.legend__bar {
  height: 7px;
  margin-top: 3px;
  border-radius: 999px;
}
.legend__ends {
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--text-3);
}
.legend__hub {
  margin-top: 5px;
  padding-top: 6px;
  border-top: 1px solid var(--line);
}
.legend__fly {
  color: var(--text-2);
}
.legend__fly svg,
.legend__fly b {
  color: var(--brand);
}
.legend__presets {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 6px;
}
.hub-pill {
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: rgba(16, 26, 48, 0.72);
  color: var(--text-2);
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.18s;
}
.hub-pill:hover {
  color: var(--text-1);
  border-color: var(--brand);
}
.hub-pill.is-active {
  color: var(--text-on-brand);
  border-color: transparent;
  background: var(--grad-brand);
  box-shadow: 0 0 12px rgba(45, 212, 230, 0.55);
}
.legend__mode {
  margin-top: 3px;
  font-size: 11px;
  letter-spacing: 0.04em;
  color: var(--text-3);
}

/* ---------- 城市详情轮播卡 ---------- */
.card-slot {
  position: absolute;
  left: 8px;
  top: 8px;
  z-index: 3;
  width: 472px;
}
.card {
  position: relative;
  padding: 14px 16px 13px;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--brand) 52%, transparent);
  border-radius: var(--radius-sm);
  background: linear-gradient(160deg, rgba(18, 29, 53, 0.92), rgba(6, 10, 20, 0.88));
  box-shadow:
    0 0 36px -6px color-mix(in srgb, var(--brand) 48%, transparent),
    inset 0 1px 0 rgba(255, 255, 255, 0.12);
  animation: card-in 0.45s var(--ease) both;
}
.card::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 2px;
  background: var(--grad-brand);
}
.card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.card__no {
  flex-shrink: 0;
  white-space: nowrap;
  font-family: var(--font-num-cond);
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 0.1em;
  color: var(--brand);
}
.card__no em {
  margin-left: 2px;
  font-style: normal;
  color: var(--text-3);
}
.card__city {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  margin: 0;
  font-size: 23px;
  font-weight: 800;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  color: var(--text-1);
  text-shadow: var(--text-glow);
}
.card__city svg {
  flex-shrink: 0;
  color: var(--brand);
}
.card__tier {
  flex-shrink: 0;
  white-space: nowrap;
  padding: 0 7px;
  border: 1px solid;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 19px;
}
.card__ctls {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  gap: 4px;
  margin-left: auto;
}
.card__hub-btn {
  display: inline-flex;
  flex-shrink: 0;
  white-space: nowrap;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 8px;
  margin-right: 2px;
  border-radius: 999px;
  border: 1px solid rgba(45, 212, 230, 0.45);
  background: rgba(45, 212, 230, 0.12);
  color: var(--brand);
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.18s;
}
.card__hub-btn:hover {
  background: var(--brand);
  color: var(--text-on-brand);
  box-shadow: 0 0 12px var(--brand);
}
.card__hub-tag {
  flex-shrink: 0;
  white-space: nowrap;
  padding: 0 8px;
  margin-right: 2px;
  border-radius: 999px;
  background: rgba(61, 220, 151, 0.14);
  border: 1px solid rgba(61, 220, 151, 0.42);
  color: var(--ok);
  font-size: 11px;
  font-weight: 600;
  line-height: 22px;
}
.card__ctl {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border-radius: 5px;
  border: 1px solid var(--line-strong);
  background: rgba(11, 19, 37, 0.75);
  color: var(--text-2);
  cursor: pointer;
  transition: all 0.18s;
}
.card__ctl:hover {
  color: var(--brand);
  border-color: var(--brand);
}

.card__grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  margin: 10px 0 9px;
}
.card__grid div {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 2px 6px;
}
.card__grid span {
  width: 100%;
  font-size: 12px;
  color: var(--text-3);
}
.card__grid b {
  font-size: 23px;
  font-weight: 700;
  line-height: 28px;
  color: var(--text-1);
}
.card__grid em {
  font-size: 12px;
  font-style: normal;
  font-weight: 600;
  color: var(--gap);
}
.card__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.card__skills {
  display: flex;
  flex-wrap: nowrap;
  align-items: center;
  gap: 5px;
  min-width: 0;
  overflow: hidden;
}
.card__label {
  flex-shrink: 0;
  white-space: nowrap;
  margin-right: 2px;
  font-size: 12px;
  color: var(--text-3);
}
.card__dots {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.card__dot {
  width: 6px;
  height: 6px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: rgba(130, 175, 255, 0.28);
  cursor: pointer;
  transition: all 0.2s;
}
.card__dot.is-on {
  width: 16px;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
}
.card__progress {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 2px;
  background: var(--line);
}
.card__progress i {
  display: block;
  height: 100%;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
  transform-origin: left;
  animation: card-progress 6s linear forwards;
}
.card__progress i.is-paused {
  animation-play-state: paused;
  opacity: 0.45;
}
@keyframes card-progress {
  from { transform: scaleX(0); }
  to { transform: scaleX(1); }
}
@keyframes card-in {
  from {
    opacity: 0;
    transform: translateX(20px);
  }
}
@media (prefers-reduced-motion: reduce) {
  .card,
  .card__progress i,
  .ped__spin,
  .ped__spin-rev,
  .pedestal__sweep {
    animation: none;
  }
}

/* ---------- Round 4 Obsidian Pilot ---------- */
html[data-theme='obsidian'] .pedestal {
  opacity: 0.34;
}
html[data-theme='obsidian'] .ped__ring--outer {
  stroke: rgba(148, 196, 232, 0.28);
  stroke-width: 1.2;
  filter: none;
}
html[data-theme='obsidian'] .ped__ring--dash {
  stroke: rgba(148, 163, 184, 0.22);
  stroke-width: 1.5;
}
html[data-theme='obsidian'] .ped__ring--inner {
  stroke: rgba(45, 212, 230, 0.22);
}
html[data-theme='obsidian'] .ped__ring--dot {
  stroke: rgba(148, 163, 184, 0.16);
}
html[data-theme='obsidian'] .ped__cross {
  stroke: rgba(148, 163, 184, 0.08);
}
html[data-theme='obsidian'] .pedestal__sweep {
  opacity: 0.18;
}
html[data-theme='obsidian'] .card-slot {
  width: 416px;
}
html[data-theme='obsidian'] .card {
  padding: 11px 14px 10px;
  border: 1px solid rgba(255, 255, 255, 0.11);
  background: rgba(10, 14, 22, 0.91);
  box-shadow:
    0 12px 32px rgba(0, 0, 0, 0.55),
    inset 0 1px 0 rgba(255, 255, 255, 0.06);
}
html[data-theme='obsidian'] .card::before {
  height: 1px;
  background: linear-gradient(90deg, var(--brand), transparent 70%);
  opacity: 0.7;
}
html[data-theme='obsidian'] .card__city {
  font-size: 20px;
  text-shadow: none;
}
html[data-theme='obsidian'] .card__grid {
  gap: 8px;
  margin: 8px 0 7px;
}
html[data-theme='obsidian'] .card__grid b {
  font-size: 20px;
  line-height: 24px;
}
html[data-theme='obsidian'] .card__ctl {
  background: rgba(255, 255, 255, 0.04);
  border-color: rgba(255, 255, 255, 0.11);
}
html[data-theme='obsidian'] .card__ctl:hover {
  color: var(--brand);
  border-color: var(--brand);
}
html[data-theme='obsidian'] .card__hub-btn {
  border-color: rgba(45, 212, 230, 0.32);
  background: rgba(45, 212, 230, 0.08);
}
html[data-theme='obsidian'] .card__hub-btn:hover {
  background: var(--brand);
  color: var(--text-on-brand);
  box-shadow: none;
}
html[data-theme='obsidian'] .card__dot.is-on,
html[data-theme='obsidian'] .card__progress i {
  box-shadow: none;
}
html[data-theme='obsidian'] .legend {
  width: 310px;
  padding: 9px 12px;
  gap: 3px;
  border: 1px solid rgba(255, 255, 255, 0.1);
  background: rgba(10, 14, 22, 0.89);
  box-shadow: 0 10px 26px rgba(0, 0, 0, 0.48);
  font-size: 11.5px;
}
html[data-theme='obsidian'] .legend__bar {
  height: 5px;
}
html[data-theme='obsidian'] .hub-pill {
  padding: 1px 6.5px;
  border-color: rgba(255, 255, 255, 0.11);
  background: rgba(255, 255, 255, 0.04);
}
html[data-theme='obsidian'] .hub-pill:hover {
  color: var(--text-1);
  border-color: var(--brand);
}
html[data-theme='obsidian'] .hub-pill.is-active {
  border-color: transparent;
  background: var(--brand);
  color: var(--text-on-brand);
  box-shadow: none;
}
</style>
