<script setup lang="ts">
/**
 * ④ 城市：中国地图（省级填色 = 省内城市岗位数之和；城市气泡大小 = 岗位数、颜色 = 薪资中位数）
 * + 城市象限散点（x 岗位数对数轴、y 薪资中位数、气泡 = 机会指数）+ 机会指数排行。
 * 机会指数 = 0.4·z(岗位数) + 0.3·z(薪资中位数) + 0.3·z(应届友好率)，岗位数 < 50 的城市不参与排名。
 */
import { computed, onMounted } from 'vue';
import type { ECElementEvent } from 'echarts/core';
import BaseChart from '@/components/charts/BaseChart.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import ChartPanel from './ChartPanel.vue';
import { getCityOpportunity } from '@/api/market';
import type { CityOpportunity } from '@/api/types';
import { alpha, cssVar } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { escapeHtml } from '@/utils/escape';
import { asOption, axisSalary, provinceGeoName, salaryColorIn, salaryVisualMap, tierColor, tipRow, tipTitle, useDrill, useLoader } from '../shared';

const drill = useDrill();
const { data, loading, error, load } = useLoader(getCityOpportunity);
onMounted(() => void load());

const cities = computed(() => (data.value ?? []).filter((c) => c.lng != null && c.lat != null && (c.jobCnt ?? 0) > 0));
const empty = computed(() => !loading.value && !cities.value.length);
const salaryRange = computed(() => {
  const s = cities.value.map((c) => c.salaryMedian).filter((v): v is number => v != null);
  return { lo: Math.min(...s), hi: Math.max(...s) };
});
const maxJobs = computed(() => Math.max(...cities.value.map((c) => c.jobCnt ?? 0), 1));
const ranked = computed(() => cities.value.filter((c) => c.opportunityIndex != null).sort((a, b) => (a.rankNo ?? 999) - (b.rankNo ?? 999)));
const unranked = computed(() => cities.value.length - ranked.value.length);

function cityTip(c: CityOpportunity): string {
  return (
    tipTitle(`${c.city}${c.cityTier ? ` · ${c.cityTier}` : ''}${c.province && c.province !== c.city ? `（${c.province}）` : ''}`) +
    tipRow(cssVar('--brand'), '岗位数', formatNumber(c.jobCnt)) +
    tipRow(salaryColorIn(c.salaryMedian, salaryRange.value.lo, salaryRange.value.hi), `薪资中位数（n=${formatNumber(c.salaryN)}）`, formatSalary(c.salaryMedian)) +
    tipRow(cssVar('--ok'), '应届友好率', formatPercent(c.freshRatio)) +
    tipRow(cssVar('--l1-ai_ml'), 'AI 相关率', formatPercent(c.aiRatio)) +
    tipRow(cssVar('--gap'), '机会指数', c.opportunityIndex == null ? '样本不足不排名' : `${c.opportunityIndex.toFixed(2)}（第 ${c.rankNo} 名）`)
  );
}

// ---------------- 地图 ----------------
const provinces = computed(() => {
  const m = new Map<string, { jobs: number; cities: string[] }>();
  cities.value.forEach((c) => {
    const name = provinceGeoName(c.province);
    if (!name) return;
    const p = m.get(name) ?? { jobs: 0, cities: [] };
    p.jobs += c.jobCnt ?? 0;
    p.cities.push(c.city);
    m.set(name, p);
  });
  return m;
});
const top5 = computed(() => new Set([...cities.value].sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)).slice(0, 5).map((c) => c.city)));
/** 头部城市标签左右避让：右侧近处还有头部城市时把标签放左边（如杭州让上海、广州让深圳） */
function labelSide(c: CityOpportunity): 'left' | 'right' {
  const crowded = cities.value.some(
    (o) => o !== c && top5.value.has(o.city) && (o.lng ?? 0) > (c.lng ?? 0) && (o.lng ?? 0) - (c.lng ?? 0) < 2.5 && Math.abs((o.lat ?? 0) - (c.lat ?? 0)) < 2,
  );
  return crowded ? 'left' : 'right';
}
const mapOption = computed(() => {
  const obsidian = isObsidian.value;
  const { lo, hi } = salaryRange.value;
  const point = (c: CityOpportunity) => ({ name: c.city, value: [c.lng, c.lat, c.jobCnt, c.salaryMedian], c });
  const size = (v: number[]) => 5 + Math.sqrt((v[2] ?? 0) / maxJobs.value) * 30;
  const provMax = Math.max(...[...provinces.value.values()].map((p) => p.jobs), 1);
  const brand2 = cssVar('--brand-2');
  return asOption({
    tooltip: {
      trigger: 'item',
      formatter: (p: { seriesType: string; name: string; data?: { c?: CityOpportunity } }) => {
        if (p.data?.c) return cityTip(p.data.c);
        const prov = provinces.value.get(p.name);
        if (!prov) return `${escapeHtml(p.name)}<br/>暂无城市数据`;
        return tipTitle(p.name) + tipRow(brand2, '省内城市岗位数', formatNumber(prov.jobs)) + `<div style="color:${cssVar('--text-3')};margin-top:4px">${escapeHtml(prov.cities.join('、'))}</div>`;
      },
    },
    geo: {
      map: 'china',
      roam: true,
      zoom: 1.22,
      center: [104.5, 36],
      scaleLimit: { min: 1, max: 6 },
      itemStyle: { areaColor: alpha(cssVar('--bg-1'), 0.9), borderColor: alpha(brand2, 0.45), borderWidth: 0.8 },
      emphasis: { itemStyle: { areaColor: alpha(cssVar('--brand'), 0.18) }, label: { show: false } },
      select: { disabled: true },
    },
    visualMap: [
      // 省级填色按 √岗位数 映射（头部省份太集中，开方后中部省份也能看出差别）
      { type: 'continuous', seriesIndex: 0, min: 0, max: Math.sqrt(provMax), show: false, inRange: { color: [alpha(brand2, 0.05), alpha(brand2, 0.7)] } },
      { ...salaryVisualMap(lo, hi), seriesIndex: [1, 2], dimension: 3, left: 12, bottom: 12, itemHeight: 110, text: ['薪资中位数高', '低'] },
    ],
    series: [
      {
        type: 'map',
        geoIndex: 0,
        data: [...provinces.value.entries()].map(([name, p]) => ({ name, value: Math.sqrt(p.jobs) })),
      },
      {
        type: 'scatter',
        coordinateSystem: 'geo',
        symbolSize: size,
        itemStyle: { opacity: 0.85, borderColor: alpha(cssVar('--text-1'), 0.35), borderWidth: 0.5 },
        data: cities.value.filter((c) => !top5.value.has(c.city)).map(point),
        emphasis: { scale: 1.4, label: { show: true, formatter: '{b}', position: 'top', color: cssVar('--text-1') } },
      },
      {
        type: 'effectScatter',
        coordinateSystem: 'geo',
        symbolSize: size,
        rippleEffect: { brushType: 'stroke', scale: 2.6, period: 5 },
        label: { show: true, formatter: '{b}', position: 'right', color: cssVar('--text-1'), fontSize: 12, fontWeight: 600, textShadowColor: cssVar('--bg-0'), textShadowBlur: 4 },
        itemStyle: { shadowBlur: obsidian ? 0 : 12, shadowColor: alpha(cssVar('--brand'), 0.6) },
        zlevel: 1,
        data: cities.value.filter((c) => top5.value.has(c.city)).map((c) => ({ ...point(c), label: { position: labelSide(c) } })),
      },
    ],
  });
});

// ---------------- 象限散点 ----------------
const quadOption = computed(() => {
  const obsidian = isObsidian.value;
  const list = cities.value.filter((c) => c.salaryMedian != null);
  const opps = ranked.value.map((c) => c.opportunityIndex!);
  const oLo = Math.min(...opps);
  const oHi = Math.max(...opps);
  const med = (arr: number[]) => {
    const s = [...arr].sort((a, b) => a - b);
    return s.length ? (s[Math.floor((s.length - 1) / 2)]! + s[Math.ceil((s.length - 1) / 2)]!) / 2 : 0;
  };
  const xMed = med(list.map((c) => c.jobCnt ?? 0));
  const yMed = med(list.map((c) => c.salaryMedian ?? 0));
  const xMax = Math.max(...list.map((c) => c.jobCnt ?? 0)) * 1.6;
  const yMax = Math.ceil((Math.max(...list.map((c) => c.salaryMedian ?? 0)) * 1.06) / 1000) * 1000;
  const yMin = Math.floor((Math.min(...list.map((c) => c.salaryMedian ?? 0)) * 0.94) / 1000) * 1000;
  const xMin = Math.min(...list.map((c) => c.jobCnt ?? 1)) * 0.8;
  const labelTop = new Set([...list].sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)).slice(0, 12).map((c) => c.city));
  const quadLabel = (pos: string, text: string) => ({ show: true, position: pos, color: alpha(cssVar('--text-3'), 0.9), fontSize: 12, formatter: text });
  return asOption({
    grid: { left: 12, right: 28, top: 28, bottom: 30, containLabel: true },
    tooltip: { trigger: 'item', formatter: (p: { data?: { c?: CityOpportunity } }) => (p.data?.c ? cityTip(p.data.c) : '') },
    xAxis: {
      type: 'log',
      name: '岗位数（对数轴）',
      nameLocation: 'middle',
      nameGap: 26,
      min: xMin,
      max: xMax,
      axisLabel: { formatter: (v: number) => formatNumber(v), showMinLabel: false, showMaxLabel: false },
    },
    yAxis: { type: 'value', name: '薪资中位数', min: yMin, max: yMax, axisLabel: { formatter: axisSalary } },
    series: [
      {
        type: 'scatter',
        data: list.map((c) => ({
          value: [c.jobCnt, c.salaryMedian],
          c,
          symbolSize: c.opportunityIndex == null ? 6 : 8 + ((c.opportunityIndex - oLo) / (oHi - oLo || 1)) * 34,
          itemStyle:
            c.opportunityIndex == null
              ? { color: 'transparent', borderColor: tierColor(c.cityTier), borderWidth: 1, borderType: 'dashed' }
              : { color: alpha(tierColor(c.cityTier), 0.6), borderColor: tierColor(c.cityTier), borderWidth: 1, shadowBlur: obsidian ? 0 : 10, shadowColor: alpha(tierColor(c.cityTier), 0.5) },
          label: { show: labelTop.has(c.city), formatter: c.city, position: 'top', color: cssVar('--text-1'), fontSize: 11 },
        })),
        labelLayout: { hideOverlap: true },
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { color: alpha(cssVar('--text-3'), 0.6), type: 'dashed' },
          label: { color: cssVar('--text-3'), fontSize: 11 },
          data: [
            { xAxis: xMed, label: { formatter: `岗位数中位 ${formatNumber(xMed)}`, position: 'end' } },
            { yAxis: yMed, label: { formatter: `薪资中位 ${formatSalary(yMed)}`, position: 'insideEndTop' } },
          ],
        },
        markArea: {
          silent: true,
          itemStyle: { color: 'transparent' },
          data: [
            [{ coord: [xMed, yMed], label: quadLabel('insideTopRight', '岗多 · 薪高') }, { coord: [xMax, yMax] }],
            [{ coord: [xMin, yMed], label: quadLabel('insideTopLeft', '岗少 · 薪高') }, { coord: [xMed, yMax] }],
            [{ coord: [xMin, yMin], label: quadLabel('insideBottomLeft', '岗少 · 薪低') }, { coord: [xMed, yMed] }],
            [{ coord: [xMed, yMin], label: quadLabel('insideBottomRight', '岗多 · 薪低') }, { coord: [xMax, yMed] }],
          ],
        },
      },
    ],
  });
});

function onCityClick(p: ECElementEvent) {
  const c = (p.data as { c?: CityOpportunity } | undefined)?.c;
  if (c) drill.openJobs({ city: c.city }, `${c.city} 的岗位`);
}
const maxOpp = computed(() => Math.max(...ranked.value.map((c) => c.opportunityIndex ?? 0), 0.0001));
const minOpp = computed(() => Math.min(...ranked.value.map((c) => c.opportunityIndex ?? 0), 0));
const oppWidth = (v: number) => `${Math.max(((v - minOpp.value) / (maxOpp.value - minOpp.value || 1)) * 100, 2)}%`;
</script>

<template>
  <div class="grid grid-cols-12 gap-5">
    <ChartPanel
      class="col-span-12 xl:col-span-7"
      title="城市机会地图"
      subtitle="气泡越大岗位越多，颜色越暖薪资越高；点城市查看岗位"
      :error="error"
      :note="`共 ${cities.length} 个城市；省级填色 = 省内这些城市的岗位数之和；气泡直径 ∝ √岗位数，颜色 = 有薪资岗位的月薪中位数；脉冲为岗位数前 5 城市`"
      @retry="load"
    >
      <BaseChart :option="mapOption" :height="540" :loading="loading" :empty="empty" @click="onCityClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-5"
      title="机会指数排行"
      subtitle="点城市查看岗位"
      :error="error"
      :note="`机会指数 = 0.4·z(岗位数) + 0.3·z(薪资中位数) + 0.3·z(应届友好率)；岗位数 < 50 的 ${unranked} 个城市不参与排名`"
      @retry="load"
    >
      <div v-if="loading" class="rank-skeleton" aria-busy="true">
        <SkeletonBlock v-for="i in 9" :key="i" :height="30" radius="var(--radius-sm)" />
      </div>
      <ol v-else class="rank">
        <li v-for="c in ranked.slice(0, 15)" :key="c.city" @click="drill.openJobs({ city: c.city }, `${c.city} 的岗位`)">
          <span class="rank__no num" :class="{ 'is-top': (c.rankNo ?? 99) <= 3 }">{{ c.rankNo }}</span>
          <span class="rank__city">
            {{ c.city }}<i :style="{ color: tierColor(c.cityTier) }">{{ c.cityTier }}</i>
          </span>
          <span class="rank__bar"><b :style="{ width: oppWidth(c.opportunityIndex ?? 0) }" /></span>
          <span class="rank__val num">{{ c.opportunityIndex?.toFixed(2) }}</span>
          <span class="rank__sub num">{{ formatNumber(c.jobCnt) }} 岗 · {{ formatSalary(c.salaryMedian) }} · 应届 {{ formatPercent(c.freshRatio, 0) }}</span>
        </li>
      </ol>
    </ChartPanel>

    <ChartPanel
      class="col-span-12"
      title="城市象限：岗位多不多 × 薪资高不高"
      subtitle="气泡越大机会指数越高；虚线为全体城市的中位线；颜色 = 城市档（青 一线 / 靛 新一线 / 灰 其他）"
      :error="error"
      note="x 为岗位数（对数轴），y 为薪资中位数；气泡大小按机会指数线性映射（最低者最小）；虚线空心圈为岗位数 < 50、不参与排名的城市"
      @retry="load"
    >
      <BaseChart :option="quadOption" :height="440" :loading="loading" :empty="empty" @click="onCityClick" />
    </ChartPanel>
  </div>
</template>

<style scoped>
.rank-skeleton {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 6px 0;
}
.rank {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.rank li {
  display: grid;
  grid-template-columns: 28px 92px minmax(0, 1fr) 44px;
  grid-template-rows: 18px 16px;
  align-items: center;
  column-gap: 10px;
  padding: 4px 8px;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: background var(--dur-1) var(--ease);
}
.rank li:hover {
  background: var(--surface-hover);
}
.rank__no {
  grid-row: span 2;
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 6px;
  font-size: var(--fs-12);
  font-weight: 700;
  color: var(--text-2);
  background: var(--surface-sunken);
}
.rank__no.is-top {
  color: var(--text-on-brand);
  background: var(--grad-brand);
  box-shadow: var(--glow-brand);
}
.rank__city {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.rank__city i {
  margin-left: 6px;
  font-size: 11px;
  font-style: normal;
  font-weight: 400;
}
.rank__bar {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}
.rank__bar b {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--brand-2), var(--gap));
}
.rank__val {
  font-size: var(--fs-14);
  font-weight: 600;
  text-align: right;
  color: var(--gap);
}
.rank__sub {
  grid-column: 2 / span 3;
  font-size: 11px;
  color: var(--text-3);
}
html[data-theme='obsidian'] .rank__no.is-top {
  background: var(--brand);
  box-shadow: none;
}
html[data-theme='obsidian'] .rank__bar b {
  background: var(--brand);
  box-shadow: none;
}
</style>
