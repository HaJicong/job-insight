<script setup lang="ts">
/**
 * ② 薪资：箱线图 + 抖动散点（雨云图），分组维度可切换（学历 / 经验 / 城市档 / 类别 / 规模 / 行业）；
 * 学历 × 经验中位数热力图（小样本格斜纹标出）。
 * 口径：后端直接给 P5、Q1、中位数、Q3、P95，前端不推算；须线 = P5 / P95（不是 1.5 IQR）；n < 30 的组后端不出。
 */
import { computed, onMounted, watch } from 'vue';
import { NRadioButton, NRadioGroup } from 'naive-ui';
import type { ECElementEvent } from 'echarts/core';
import BaseChart from '@/components/charts/BaseChart.vue';
import ChartPanel from './ChartPanel.vue';
import { getSalaryBox, getSalaryCross } from '@/api/market';
import type { SalaryBox, SalaryGroupType } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { alpha, cssVar } from '@/theme/cssVar';
import { salaryColor } from '@/theme/skillColors';
import { formatNumber, formatSalary } from '@/utils/format';
import { asOption, axisSalary, hatchDecal, jitter, labelOnSalary, salaryVisualMap, tipRow, tipTitle, useDrill, useLoader, useQueryParam } from '../shared';

const drill = useDrill();
const dims = useDimsStore();

const groupTypes = [
  { key: 'edu', label: '学历' },
  { key: 'exp', label: '经验' },
  { key: 'city_tier', label: '城市档' },
  { key: 'category', label: '岗位类别' },
  { key: 'size', label: '公司规模' },
  { key: 'industry', label: '行业' },
] as const satisfies readonly { key: SalaryGroupType; label: string }[];
type GroupKey = (typeof groupTypes)[number]['key'];
const groupType = useQueryParam<GroupKey>('group', 'edu', groupTypes.map((g) => g.key));
const groupLabel = computed(() => groupTypes.find((g) => g.key === groupType.value)?.label ?? '');

const box = useLoader(() => getSalaryBox({ groupType: groupType.value, withSamples: true }));
const cross = useLoader(getSalaryCross);
onMounted(() => {
  void box.load();
  void cross.load();
  void dims.loadDims().catch(() => undefined);
});
watch(groupType, () => void box.load());

// ---------------- 箱线 + 雨云 ----------------
/** 类别、行业按中位数降序（看谁高谁低）；学历、经验、城市档、规模保持自然顺序 */
const groups = computed<SalaryBox[]>(() => {
  const list = [...(box.data.value?.groups ?? [])].filter((g) => g.median != null);
  const byMedian = groupType.value === 'category' || groupType.value === 'industry';
  return list.sort((a, b) => (byMedian ? (b.median ?? 0) - (a.median ?? 0) : (a.sortNo ?? 99) - (b.sortNo ?? 99)));
});
const labelOf = (g: SalaryBox) => (groupType.value === 'category' ? dims.categoryName(g.groupValue) : g.groupLabel || g.groupValue);
const sampleCount = computed(() => box.data.value?.samples.length ?? 0);
const totalN = computed(() => groups.value.reduce((s, g) => s + (g.n ?? 0), 0));

const boxOption = computed(() => {
  const gs = groups.value;
  const index = new Map(gs.map((g, i) => [g.groupValue, i]));
  const lo = Math.min(...gs.map((g) => g.p05 ?? Infinity));
  const hi = Math.max(...gs.map((g) => g.p95 ?? 0));
  // 雨：落在箱体下方 0.2–0.44 个类目带宽内，按确定性抖动排开
  const rain = (box.data.value?.samples ?? [])
    .filter((s) => index.has(s.groupValue) && s.salaryAvg != null)
    .map((s, k) => [s.salaryAvg, (index.get(s.groupValue) ?? 0) + 0.2 + jitter(k) * 0.24]);
  const names = gs.map((g) => `${labelOf(g)}\n{n|n=${formatNumber(g.n)}}`);
  return asOption({
    grid: { left: 8, right: 72, top: 16, bottom: 8, containLabel: true },
    tooltip: {
      trigger: 'item',
      formatter: (p: { seriesId: string; dataIndex: number; value: number[] }) => {
        if (p.seriesId === 'rain') return `抽样岗位月薪 <b>${formatSalary(p.value[0])}</b>`;
        const g = gs[p.dataIndex];
        if (!g) return '';
        const c = cssVar('--brand');
        return (
          tipTitle(`${labelOf(g)} · n=${formatNumber(g.n)}`) +
          tipRow(alpha(c, 0.4), 'P95（上须）', formatSalary(g.p95, false)) +
          tipRow(alpha(c, 0.7), 'Q3', formatSalary(g.q3, false)) +
          tipRow(cssVar('--gap'), '中位数', formatSalary(g.median, false)) +
          tipRow(alpha(c, 0.7), 'Q1', formatSalary(g.q1, false)) +
          tipRow(alpha(c, 0.4), 'P5（下须）', formatSalary(g.p05, false)) +
          tipRow(cssVar('--text-3'), '均值', formatSalary(g.mean, false))
        );
      },
    },
    xAxis: {
      type: 'value',
      min: Number.isFinite(lo) ? Math.max(0, Math.floor((lo * 0.8) / 1000) * 1000) : 0,
      axisLabel: { formatter: axisSalary },
    },
    yAxis: [
      {
        type: 'category',
        inverse: true,
        data: names,
        axisLabel: {
          color: cssVar('--text-1'),
          fontSize: 12,
          lineHeight: 16,
          rich: { n: { color: cssVar('--text-3'), fontSize: 11, fontFamily: cssVar('--font-num') } },
        },
      },
      { type: 'value', inverse: true, min: -0.5, max: Math.max(gs.length - 0.5, 0.5), show: false },
    ],
    visualMap: [{ ...salaryVisualMap(lo, hi), show: false, seriesIndex: 1, dimension: 0 }],
    series: [
      {
        id: 'box',
        type: 'boxplot',
        boxWidth: [10, 22],
        universalTransition: { enabled: true },
        itemStyle: { color: alpha(cssVar('--brand'), 0.14), borderColor: cssVar('--brand'), borderWidth: 1.5 },
        data: gs.map((g) => ({ value: [g.p05, g.q1, g.median, g.q3, g.p95], groupValue: g.groupValue })),
      },
      {
        id: 'rain',
        type: 'scatter',
        yAxisIndex: 1,
        symbolSize: 3.5,
        itemStyle: { opacity: 0.55 },
        emphasis: { scale: 2 },
        universalTransition: { enabled: true },
        data: rain,
      },
      {
        // 中位数标注：贴在上须右侧
        id: 'median',
        type: 'scatter',
        symbolSize: 0,
        silent: true,
        tooltip: { show: false },
        label: {
          show: true,
          position: 'right',
          distance: 8,
          color: cssVar('--gap'),
          fontFamily: cssVar('--font-num'),
          fontWeight: 600,
          formatter: (p: { data: { median: number } }) => `中位 ${formatSalary(p.data.median)}`,
        },
        data: gs.map((g, i) => ({ value: [g.p95, i], median: g.median })),
      },
    ],
  });
});
const boxHeight = computed(() => Math.max(360, groups.value.length * 52 + 40));

function onBoxClick(p: ECElementEvent) {
  if (p.seriesId !== 'box') return;
  const g = groups.value[p.dataIndex];
  if (!g) return;
  const name = labelOf(g);
  if (groupType.value === 'edu') drill.openJobs({ education: g.groupValue }, `学历要求「${name}」的岗位`);
  else if (groupType.value === 'city_tier') drill.openJobs({ tier: g.groupValue }, `${name}城市的岗位`);
  else if (groupType.value === 'category') drill.openJobs({ category: g.groupValue }, `${name} 类岗位`);
  else if (groupType.value === 'exp') drill.openJobs({ exp: g.groupValue }, `经验要求「${name}」的岗位`);
  else if (groupType.value === 'size') drill.openJobs({ companySize: g.groupValue }, `公司规模「${name}」的岗位`);
  else if (groupType.value === 'industry') drill.openJobs({ industry: g.groupValue }, `${name} 行业的岗位`);
  else drill.notDrillable(groupLabel.value);
}

// ---------------- 学历 × 经验热力 ----------------
const crossView = computed(() => {
  const rows = cross.data.value ?? [];
  const edus = [...new Map(rows.map((r) => [r.educationLevel, r.eduSort ?? 99])).entries()].sort((a, b) => a[1] - b[1]).map(([e]) => e);
  const exps = [...new Map(rows.map((r) => [r.expBucket, { label: r.expLabel || r.expBucket, sort: r.expSort ?? 99 }])).entries()].sort((a, b) => a[1].sort - b[1].sort);
  const ok = rows.filter((r) => !r.smallSample && r.median != null);
  const lo = Math.min(...ok.map((r) => r.median!));
  const hi = Math.max(...ok.map((r) => r.median!));
  return { rows, edus, exps, lo, hi, small: rows.filter((r) => r.smallSample).length };
});
const crossOption = computed(() => {
  const { rows, edus, exps, lo, hi } = crossView.value;
  const xi = new Map(exps.map(([code], i) => [code, i]));
  const yi = new Map(edus.map((e, i) => [e, i]));
  const cell = (r: (typeof rows)[number]) => [xi.get(r.expBucket), yi.get(r.educationLevel), r.median ?? null];
  const span = hi - lo || 1;
  return asOption({
    grid: { left: 8, right: 16, top: 8, bottom: 56, containLabel: true },
    tooltip: {
      formatter: (p: { data: { r: (typeof rows)[number] } }) => {
        const r = p.data.r;
        const head = tipTitle(`${r.educationLevel} × ${r.expLabel || r.expBucket}`);
        if (r.smallSample) return head + `样本不足（n=${formatNumber(r.n)} &lt; 30）${r.median != null ? `<br/>中位数 ${formatSalary(r.median)} 仅供参考` : ''}`;
        return head + tipRow(salaryColor((r.median! - lo) / span), `中位数（n=${formatNumber(r.n)}）`, formatSalary(r.median, false));
      },
    },
    xAxis: { type: 'category', data: exps.map(([, v]) => v.label), splitArea: { show: false }, axisLabel: { color: cssVar('--text-2') } },
    yAxis: { type: 'category', data: edus, axisLabel: { color: cssVar('--text-2') } },
    visualMap: [
      { ...salaryVisualMap(lo, hi), seriesIndex: 0, orient: 'horizontal', left: 'center', bottom: 0, itemWidth: 10, itemHeight: 220 },
      // 小样本格：heatmap 必须挂 visualMap，这里给一个不显示的单色映射
      { type: 'continuous', seriesIndex: 1, show: false, min: 0, max: 1, inRange: { color: [alpha(cssVar('--text-3'), 0.1), alpha(cssVar('--text-3'), 0.1)] } },
    ],
    series: [
      {
        type: 'heatmap',
        itemStyle: { borderColor: cssVar('--bg-0'), borderWidth: 2, borderRadius: 4 },
        label: { show: true, fontFamily: cssVar('--font-num'), fontWeight: 600, fontSize: 12, formatter: (p: { data: { value: number[] } }) => formatSalary(p.data.value[2]) },
        data: rows
          .filter((r) => !r.smallSample && r.median != null)
          .map((r) => ({ value: cell(r), r, label: { color: labelOnSalary((r.median! - lo) / span) } })),
      },
      {
        type: 'heatmap',
        itemStyle: { color: alpha(cssVar('--text-3'), 0.08), borderColor: cssVar('--bg-0'), borderWidth: 2, borderRadius: 4, decal: hatchDecal() },
        label: { show: true, color: cssVar('--text-3'), fontSize: 11, formatter: (p: { data: { r: { n?: number } } }) => `n=${p.data.r.n ?? 0}` },
        data: rows.filter((r) => r.smallSample || r.median == null).map((r) => ({ value: [cell(r)[0], cell(r)[1], 0], r })),
      },
    ],
  });
});
</script>

<template>
  <div class="grid grid-cols-12 gap-5">
    <ChartPanel
      class="col-span-12"
      :title="`薪资分布 · 按${groupLabel}`"
      subtitle="横轴为月薪（元/月）；箱体 = 四分位区间，须线 = P5 / P95，彩色雨点 = 抽样岗位；点箱体查看该组岗位"
      :error="box.error.value"
      :note="`共 ${groups.length} 组、${formatNumber(totalN)} 个有薪资岗位；须线取 P5 / P95（不用 1.5 IQR），后端用 percentile 精确计算，前端不推算；n < 30 的组不展示；雨点为每组至多 200 个抽样岗位（本图 ${formatNumber(sampleCount)} 个），颜色按薪资色阶`"
      @retry="box.load"
    >
      <template #extra>
        <n-radio-group v-model:value="groupType" size="small">
          <n-radio-button v-for="g in groupTypes" :key="g.key" :value="g.key">{{ g.label }}</n-radio-button>
        </n-radio-group>
      </template>
      <BaseChart :option="boxOption" :height="boxHeight" :loading="box.loading.value && !groups.length" :empty="!box.loading.value && !groups.length" @click="onBoxClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-8"
      title="学历 × 经验 · 薪资中位数"
      subtitle="越往右下越高？看看学历和经验谁更值钱"
      :error="cross.error.value"
      :note="`格内为有薪资岗位的月薪中位数；斜纹格为样本不足（n < 30，共 ${crossView.small} 格），不着色、只标样本量`"
      @retry="cross.load"
    >
      <BaseChart :option="crossOption" :height="400" :loading="cross.loading.value" :empty="!cross.loading.value && !crossView.rows.length" />
    </ChartPanel>

    <ChartPanel class="col-span-12 xl:col-span-4" title="怎么读箱线图" subtitle="五个数都由后端精确计算">
      <svg viewBox="0 0 320 150" class="legend-svg" role="img" aria-label="箱线图读法：P5、Q1、中位数、Q3、P95">
        <line x1="30" y1="60" x2="90" y2="60" class="w" />
        <line x1="230" y1="60" x2="290" y2="60" class="w" />
        <line x1="30" y1="48" x2="30" y2="72" class="w" />
        <line x1="290" y1="48" x2="290" y2="72" class="w" />
        <rect x="90" y="42" width="140" height="36" rx="3" class="b" />
        <line x1="150" y1="42" x2="150" y2="78" class="m" />
        <circle v-for="i in 18" :key="i" :cx="40 + ((i * 47) % 240)" :cy="96 + ((i * 13) % 14)" r="2.2" class="r" />
        <text x="30" y="34" class="t">P5</text>
        <text x="90" y="34" class="t">Q1</text>
        <text x="150" y="34" class="t m-t">中位数</text>
        <text x="230" y="34" class="t">Q3</text>
        <text x="290" y="34" class="t">P95</text>
        <text x="160" y="134" class="t s">雨点：抽样岗位的真实月薪</text>
      </svg>
      <ul class="tips">
        <li><b>箱体</b>：中间 50% 岗位的月薪（Q1–Q3），越窄越集中</li>
        <li><b>须线</b>：P5 到 P95，即去掉最低、最高各 5% 后的范围</li>
        <li><b>雨点</b>：每组随机抽样至多 200 个岗位，看分布是否偏斜</li>
        <li><b>n</b>：该组有薪资的岗位数，n 越小越要谨慎解读</li>
      </ul>
    </ChartPanel>
  </div>
</template>

<style scoped>
.legend-svg {
  display: block;
  width: 100%;
  max-width: 360px;
  margin: 4px auto 8px;
}
.legend-svg .w {
  stroke: var(--brand);
  stroke-width: 1.5;
}
.legend-svg .b {
  fill: color-mix(in srgb, var(--brand) 14%, transparent);
  stroke: var(--brand);
  stroke-width: 1.5;
}
.legend-svg .m {
  stroke: var(--gap);
  stroke-width: 2.5;
}
.legend-svg .r {
  fill: var(--salary-1);
  opacity: 0.7;
}
.legend-svg .t {
  fill: var(--text-2);
  font-size: 12px;
  text-anchor: middle;
  font-family: var(--font-num);
}
.legend-svg .m-t {
  fill: var(--gap);
}
.legend-svg .s {
  fill: var(--text-3);
  font-family: var(--font-sans);
}
.tips {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.tips b {
  margin-right: 4px;
  color: var(--text-1);
}
</style>
