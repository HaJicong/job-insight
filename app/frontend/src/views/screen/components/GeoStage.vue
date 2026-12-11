<script setup lang="ts">
/**
 * 大屏中央：3D 中国地图（echarts-gl geo3D）+ 城市光柱（bar3D，高度 = 岗位数、颜色 = 薪资中位数）
 * + 从「你的城市」飞向岗位数 Top 城市的飞线（lines3D 拖尾）；镜头随轮播城市缓慢转向。
 * 每 6 秒轮播一个城市详情卡（岗位数、中位薪资、应届友好率、机会指数、Top 技能）。
 * WebGL 不可用（或 ?mode=2d）时降级为 2D：双层 geo 伪立体 + effectScatter + lines 飞线，同样有拖尾。
 *
 * Props：cities（ads_city_opportunity）、home（你的城市名）、homeDefault（是否为默认值，图例里注明）、active（入场动画结束后开始轮播）
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { MapPin, Navigation } from 'lucide-vue-next';
import BaseChart from '@/components/charts/BaseChart.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import type { CityOpportunity } from '@/api/types';
import { ensureEchartsGl } from '@/theme/echarts';
import { alpha, cssVar, mix } from '@/theme/cssVar';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { asOption, extent, salaryColorIn, tierColor, tipRow, tipTitle } from '@/views/insight/shared';
import { useDimsStore } from '@/stores/dims';

const props = defineProps<{ cities: CityOpportunity[]; home: string; homeDefault?: boolean; active: boolean }>();

const route = useRoute();
const dims = useDimsStore();
const chart = ref<InstanceType<typeof BaseChart> | null>(null);
const mode = ref<'pending' | '3d' | '2d'>('pending');

function webglAvailable(): boolean {
  try {
    const c = document.createElement('canvas');
    return Boolean(c.getContext('webgl2') || c.getContext('webgl'));
  } catch {
    return false;
  }
}

onMounted(async () => {
  void dims.loadSkills().catch(() => undefined);
  if (route.query.mode === '2d' || !webglAvailable()) {
    mode.value = '2d';
    return;
  }
  try {
    await ensureEchartsGl();
    mode.value = '3d';
  } catch {
    mode.value = '2d';
  }
});

// ---------------- 数据 ----------------
const list = computed(() => props.cities.filter((c) => c.lng != null && c.lat != null && (c.jobCnt ?? 0) > 0));
const byJobs = computed(() => [...list.value].sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)));
const salaryRange = computed(() => extent(list.value.map((c) => c.salaryMedian ?? NaN)));
const colorOf = (c: CityOpportunity) => salaryColorIn(c.salaryMedian, salaryRange.value[0], salaryRange.value[1]);
const homeCity = computed(() => list.value.find((c) => c.city === props.home) ?? null);
const targets = computed(() => byJobs.value.filter((c) => c.city !== homeCity.value?.city).slice(0, 8));
/** 轮播：岗位数前 10 的城市 */
const carousel = computed(() => byJobs.value.slice(0, 10));
const focusIdx = ref(0);
const focus = computed(() => carousel.value[focusIdx.value % Math.max(carousel.value.length, 1)] ?? null);
/** 地图 option 只随数据变化重建；轮播只做局部更新，所以这里用非响应式变量记住当前焦点城市 */
let focusCity: CityOpportunity | null = null;

function cityTip(c: CityOpportunity) {
  return (
    tipTitle(`${c.city} · ${c.cityTier ?? ''}`) +
    tipRow(cssVar('--brand'), '岗位数', formatNumber(c.jobCnt)) +
    tipRow(colorOf(c), '薪资中位数', formatSalary(c.salaryMedian)) +
    tipRow(cssVar('--ok'), '应届友好率', formatPercent(c.freshRatio))
  );
}

// ---------------- 3D ----------------
const brand = () => cssVar('--brand');
function barData(focusCity: string | null) {
  return list.value.map((c) => {
    const on = c.city === focusCity;
    return {
      name: c.city,
      value: [c.lng, c.lat, c.jobCnt],
      c,
      itemStyle: { color: on ? mix(colorOf(c), cssVar('--text-1'), 0.55) : colorOf(c), opacity: on ? 1 : 0.92 },
      label: on
        ? {
            show: true,
            distance: 1.5,
            formatter: `${c.city}  ${formatNumber(c.jobCnt)}`,
            color: cssVar('--text-1'),
            fontSize: 18,
            fontWeight: 600,
            backgroundColor: alpha(cssVar('--bg-1'), 0.82),
            borderColor: brand(),
            borderWidth: 1,
            padding: [6, 10],
            borderRadius: 4,
          }
        : { show: false },
    };
  });
}

/**
 * 飞线弧：在经纬度上线性插值、高度按正弦拱起（高度单位与光柱相同，即岗位数），越远拱得越高。
 * lines3D 自带的贝塞尔弧在平面坐标系下拱高很低，贴着地图几乎看不见，所以自己生成折线点。
 */
function arc(a: CityOpportunity, b: CityOpportunity): number[][] {
  const maxJobs = byJobs.value[0]?.jobCnt ?? 1;
  const d = Math.hypot((b.lng ?? 0) - (a.lng ?? 0), (b.lat ?? 0) - (a.lat ?? 0));
  const peak = maxJobs * Math.min(0.25 + d / 40, 0.7);
  return Array.from({ length: 25 }, (_, i) => {
    const t = i / 24;
    return [(a.lng ?? 0) + ((b.lng ?? 0) - (a.lng ?? 0)) * t, (a.lat ?? 0) + ((b.lat ?? 0) - (a.lat ?? 0)) * t, Math.sin(Math.PI * t) * peak];
  });
}

/** 镜头朝向：按城市经度在 ±16° 内转动，制造缓慢的环绕感 */
const betaFor = (c: CityOpportunity | null) => (c ? Math.max(-16, Math.min(16, ((c.lng ?? 110) - 110) * 0.9)) : 0);

const option3D = computed(() => {
  const home = homeCity.value;
  const land = mix(cssVar('--bg-2'), cssVar('--brand-2'), 0.18);
  return asOption({
    tooltip: { formatter: (p: { data?: { c?: CityOpportunity } }) => (p.data?.c ? cityTip(p.data.c) : '') },
    geo3D: {
      map: 'china',
      roam: true,
      regionHeight: 1.2,
      boxWidth: 118,
      boxHeight: 18,
      environment: 'none',
      shading: 'lambert',
      light: {
        main: { color: cssVar('--text-1'), intensity: 1.15, shadow: false, alpha: 50, beta: 30 },
        ambient: { color: cssVar('--brand-2'), intensity: 0.55 },
      },
      itemStyle: { color: land, opacity: 1, borderWidth: 1, borderColor: alpha(brand(), 0.7) },
      emphasis: { label: { show: false }, itemStyle: { color: mix(land, cssVar('--brand'), 0.25) } },
      label: { show: false },
      groundPlane: { show: false },
      postEffect: { enable: true, bloom: { enable: true, bloomIntensity: 0.12 } },
      temporalSuperSampling: { enable: true },
      viewControl: {
        projection: 'perspective',
        distance: 108,
        alpha: 48,
        beta: betaFor(focusCity),
        center: [0, 0, -6],
        minAlpha: 25,
        maxAlpha: 75,
        zoomSensitivity: 0,
        panSensitivity: 0,
        animation: true,
        animationDurationUpdate: 2800,
        animationEasingUpdate: 'cubicInOut',
      },
    },
    series: [
      {
        id: 'bars',
        type: 'bar3D',
        coordinateSystem: 'geo3D',
        shading: 'lambert',
        barSize: 0.9,
        minHeight: 0.4,
        bevelSize: 0.35,
        bevelSmoothness: 2,
        animationDurationUpdate: 900,
        data: barData(focusCity?.city ?? null),
      },
      {
        id: 'fly',
        type: 'lines3D',
        coordinateSystem: 'geo3D',
        polyline: true,
        blendMode: 'lighter',
        effect: { show: true, period: 3, trailWidth: 4, trailLength: 0.3, trailOpacity: 1, trailColor: brand() },
        lineStyle: { width: 1.5, color: cssVar('--brand-2'), opacity: 0.55 },
        silent: true,
        data: home ? targets.value.map((t) => ({ coords: arc(home, t) })) : [],
      },
      // 高度轴零点锚：geo3D 的高度轴默认取 [数据最小, 数据最大]，补一个高度 0 的不可见点，光柱高度才与岗位数成正比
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
  const home = homeCity.value;
  const maxJobs = Math.max(...list.value.map((c) => c.jobCnt ?? 0), 1);
  const size = (c: CityOpportunity) => 5 + Math.sqrt((c.jobCnt ?? 0) / maxJobs) * 26;
  const top = new Set(carousel.value.map((c) => c.city));
  const geoCommon = { map: 'china', roam: false, layoutSize: '96%', silent: false };
  const point = (c: CityOpportunity) => ({ name: c.city, value: [c.lng, c.lat, c.jobCnt], c, symbolSize: size(c), itemStyle: { color: colorOf(c) } });
  return asOption({
    tooltip: { formatter: (p: { data?: { c?: CityOpportunity } }) => (p.data?.c ? cityTip(p.data.c) : '') },
    geo: [
      {
        ...geoCommon,
        id: 'shadow',
        layoutCenter: ['50%', '52.4%'],
        silent: true,
        z: 1,
        itemStyle: { areaColor: alpha(cssVar('--brand-2'), 0.35), borderColor: alpha(cssVar('--brand-2'), 0.35), shadowColor: alpha(brand(), 0.55), shadowBlur: 36 },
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
              { offset: 0, color: mix(cssVar('--bg-2'), cssVar('--brand-2'), 0.3) },
              { offset: 1, color: cssVar('--bg-1') },
            ],
          },
          borderColor: alpha(brand(), 0.65),
          borderWidth: 1,
        },
        emphasis: { itemStyle: { areaColor: alpha(brand(), 0.22) }, label: { show: false } },
      },
    ],
    series: [
      {
        id: 'cities',
        type: 'scatter',
        coordinateSystem: 'geo',
        geoIndex: 1,
        zlevel: 1,
        itemStyle: { opacity: 0.85 },
        emphasis: { scale: 1.6, label: { show: true, formatter: '{b}', position: 'top', color: cssVar('--text-1'), fontSize: 16, fontWeight: 600 } },
        data: list.value.filter((c) => !top.has(c.city)).map(point),
      },
      {
        id: 'top',
        type: 'effectScatter',
        coordinateSystem: 'geo',
        geoIndex: 1,
        zlevel: 2,
        rippleEffect: { brushType: 'stroke', scale: 3, period: 4 },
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
        effect: { show: true, period: 3.6, trailLength: 0.45, symbol: 'circle', symbolSize: 5, color: brand() },
        lineStyle: { color: cssVar('--brand-2'), width: 1.2, opacity: 0.4, curveness: 0.28 },
        data: home ? targets.value.map((t) => ({ coords: [[home.lng, home.lat], [t.lng, t.lat]] })) : [],
      },
    ],
  });
});

const option = computed(() => (mode.value === '3d' ? option3D.value : option2D.value));

// ---------------- 轮播（只做局部 setOption，避免整图重建） ----------------
let timer: ReturnType<typeof setInterval> | null = null;
let lastFocus: string | null = null;

function applyFocus() {
  const inst = chart.value?.getInstance();
  const c = focus.value;
  if (!inst || !c) return;
  focusCity = c;
  if (mode.value === '3d') {
    inst.setOption({ geo3D: { viewControl: { beta: betaFor(c) } }, series: [{ id: 'bars', data: barData(c.city) }] } as never);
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
  timer = setInterval(() => {
    focusIdx.value = (focusIdx.value + 1) % Math.max(carousel.value.length, 1);
    applyFocus();
  }, 6000);
}
function stop() {
  if (timer) clearInterval(timer);
  timer = null;
}

watch(
  () => [props.active, mode.value, carousel.value.length] as const,
  ([active, m]) => {
    if (active && m !== 'pending') start();
    else stop();
  },
);
onBeforeUnmount(stop);


// ---------------- 卡片 ----------------
const topSkills = computed(() => (Array.isArray(focus.value?.topSkills) ? focus.value!.topSkills!.slice(0, 3) : []));
const legendStops = computed(() => ['--salary-0', '--salary-1', '--salary-2', '--salary-3'].map((v) => `var(${v})`).join(', '));
</script>

<template>
  <div class="geo">
    <BaseChart v-if="mode !== 'pending'" ref="chart" :option="option" height="100%" :empty="!list.length" empty-text="暂无城市数据" />

    <!-- 图例：左下 -->
    <div class="legend">
      <div class="legend__row">
        <span class="legend__key">{{ mode === '2d' ? '气泡大小' : '光柱高度' }}</span>
        <span>= 岗位数</span>
      </div>
      <div class="legend__row">
        <span class="legend__key">颜色</span>
        <span>= 薪资中位数</span>
      </div>
      <div class="legend__bar" :style="{ background: `linear-gradient(90deg, ${legendStops})` }" />
      <div class="legend__ends num">
        <span>{{ formatSalary(salaryRange[0]) }}</span>
        <span>{{ formatSalary(salaryRange[1]) }}</span>
      </div>
      <div v-if="homeCity" class="legend__row legend__fly">
        <Navigation :size="13" />
        <span>飞线：你的城市 <b>{{ homeCity.city }}</b> → 岗位数前 {{ targets.length }} 城</span>
      </div>
      <div v-if="homeCity && homeDefault" class="legend__mode">「你的城市」为默认值，地址后加 ?home=城市名 可切换</div>
      <div class="legend__mode">{{ mode === '3d' ? 'WebGL 3D · 拖拽可旋转' : mode === '2d' ? '2D 模式' : '' }}</div>
    </div>

    <!-- 城市详情卡：左上（新疆以北的空白处，不遮地图），6 秒轮播 -->
    <div class="card-slot">
      <article v-if="focus" :key="focus.city" class="card">
        <header class="card__head">
          <span class="card__no num">NO.{{ String(focusIdx + 1).padStart(2, '0') }}<em>/ {{ carousel.length }}</em></span>
          <h4 class="card__city"><MapPin :size="18" />{{ focus.city }}</h4>
          <span class="card__tier" :style="{ color: tierColor(focus.cityTier), borderColor: tierColor(focus.cityTier) }">{{ focus.cityTier }}</span>
        </header>
        <div class="card__grid">
          <div>
            <span>岗位数</span><b class="num">{{ formatNumber(focus.jobCnt) }}</b>
          </div>
          <div>
            <span>中位薪资</span><b class="num" :style="{ color: colorOf(focus) }">{{ formatSalary(focus.salaryMedian) }}</b>
          </div>
          <div>
            <span>应届友好率</span><b class="num">{{ formatPercent(focus.freshRatio) }}</b>
          </div>
          <div>
            <span>机会指数</span>
            <b class="num">{{ focus.opportunityIndex == null ? '—' : focus.opportunityIndex.toFixed(2) }}</b>
            <em v-if="focus.rankNo">第 {{ focus.rankNo }}</em>
          </div>
        </div>
        <div v-if="topSkills.length" class="card__skills">
          <span class="card__label">Top 技能</span>
          <SkillChip v-for="s in topSkills" :key="s.id" :name="s.name" :l1="dims.skillById.get(s.id)?.categoryL1" :suffix="formatPercent(s.pen, 0)" size="sm" />
        </div>
        <div class="card__progress"><i /></div>
      </article>
    </div>
  </div>
</template>

<style scoped>
.geo {
  position: relative;
  width: 100%;
  height: 100%;
}
.legend {
  position: absolute;
  left: 8px;
  bottom: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  width: 300px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--bg-0) 72%, transparent);
  font-size: 13px;
  color: var(--text-2);
  pointer-events: none;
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
  height: 8px;
  margin-top: 4px;
  border-radius: 999px;
}
.legend__ends {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-3);
}
.legend__fly {
  margin-top: 6px;
  color: var(--text-2);
}
.legend__fly svg {
  color: var(--brand);
}
.legend__fly b {
  color: var(--brand);
}
.legend__mode {
  font-size: 11px;
  letter-spacing: 0.06em;
  color: var(--text-3);
}
.card-slot {
  position: absolute;
  left: 8px;
  top: 8px;
  width: 420px;
}
.card {
  position: relative;
  padding: 16px 18px 14px;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--brand) 45%, transparent);
  border-radius: var(--radius-sm);
  background: linear-gradient(160deg, color-mix(in srgb, var(--bg-2) 92%, transparent), color-mix(in srgb, var(--bg-0) 88%, transparent));
  box-shadow:
    0 0 32px -6px color-mix(in srgb, var(--brand) 45%, transparent),
    inset 0 1px 0 rgba(255, 255, 255, 0.06);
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
  gap: 10px;
}
.card__no {
  font-family: var(--font-num-cond);
  font-size: 14px;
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
  gap: 6px;
  margin: 0;
  font-size: 26px;
  font-weight: 700;
  color: var(--text-1);
  text-shadow: var(--text-glow);
}
.card__city svg {
  color: var(--brand);
}
.card__tier {
  margin-left: auto;
  padding: 0 8px;
  border: 1px solid;
  border-radius: 999px;
  font-size: 12px;
  line-height: 20px;
}
.card__grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  margin: 12px 0 10px;
}
.card__grid div {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 2px 8px;
}
.card__grid span {
  width: 100%;
  font-size: 12px;
  color: var(--text-3);
}
.card__grid b {
  font-size: 24px;
  font-weight: 600;
  line-height: 30px;
  color: var(--text-1);
}
.card__grid em {
  font-size: 12px;
  font-style: normal;
  color: var(--gap);
}
.card__skills {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.card__label {
  margin-right: 2px;
  font-size: 12px;
  color: var(--text-3);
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
@keyframes card-progress {
  from { transform: scaleX(0); }
  to { transform: scaleX(1); }
}
/* 换城市时整张卡按 key 重建，用纯 CSS 动画入场（不依赖逐帧回调，低帧率下也不会卡在透明态） */
.card {
  animation: card-in 0.5s var(--ease) both;
}
@keyframes card-in {
  from {
    opacity: 0;
    transform: translateX(24px);
  }
}
@media (prefers-reduced-motion: reduce) {
  .card,
  .card__progress i {
    animation: none;
  }
}
</style>
