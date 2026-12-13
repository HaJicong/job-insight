<script setup lang="ts">
/**
 * ⑥ AI 新兴技能：各技能组渗透率折线 + Wilson 95% 置信带（自适应时间窗）；类别 / 城市档 / 学历 / 薪资段 × 技能组热力图；
 * 命中 vs 未命中薪资中位数对比条。只看渗透率不看绝对数（样本量随时间变化很大）；
 * 首末窗口置信区间重叠时文案写「差异不显著」。发布时间常为刷新时间，趋势仅供参考。
 */
import { computed, onMounted } from 'vue';
import { NRadioButton, NRadioGroup, NSelect } from 'naive-ui';
import { TriangleAlert } from 'lucide-vue-next';
import BaseChart from '@/components/charts/BaseChart.vue';
import ChartPanel from './ChartPanel.vue';
import { getEmergingCross, getEmergingTrend } from '@/api/market';
import type { EmergingCross, EmergingDimType, EmergingTrend } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { gradientOf } from '@/theme/echarts';
import { alpha, cssVar } from '@/theme/cssVar';
import { formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';
import { asOption, axisSalary, emergingGroups, groupColor, groupDesc, groupName, hatchDecal, isBaseline, tipRow, tipTitle, useLoader, useQueryParam } from '../shared';

const dims = useDimsStore();
const trend = useLoader(getEmergingTrend);
const cross = useLoader(() => getEmergingCross());
onMounted(() => {
  void trend.load();
  void cross.load();
  void dims.loadDims().catch(() => undefined);
});

const focus = useQueryParam<string>('focus', 'all', ['all', ...emergingGroups]);
const dimType = useQueryParam<EmergingDimType>('dim', 'category', ['category', 'city_tier', 'edu', 'salary_bucket']);
const salaryGroup = useQueryParam<string>('sg', 'llm_app', [...emergingGroups]);
const dimTypes: { key: EmergingDimType; label: string }[] = [
  { key: 'category', label: '岗位类别' },
  { key: 'city_tier', label: '城市档' },
  { key: 'edu', label: '学历' },
  { key: 'salary_bucket', label: '薪资段' },
];
const dimLabel = computed(() => dimTypes.find((d) => d.key === dimType.value)?.label ?? '');

// ---------------- 趋势 ----------------
const rows = computed(() => trend.data.value ?? []);
const windows = computed(() =>
  [...new Map(rows.value.map((r) => [r.windowId, { id: r.windowId, label: r.windowLabel || r.windowId, sort: r.sortNo ?? 99, n: r.nJobs }])).values()].sort(
    (a, b) => a.sort - b.sort,
  ),
);
const groupsPresent = computed<string[]>(() => emergingGroups.filter((g) => rows.value.some((r) => r.emergingGroup === g)));
const overall = (g: string) => windows.value.map((w) => rows.value.find((r) => r.windowId === w.id && r.emergingGroup === g && r.skillId === '_ALL_') ?? null);

/** 首末窗口对比：置信区间重叠 → 差异不显著 */
const verdicts = computed(() =>
  groupsPresent.value.map((g) => {
    const pts = overall(g).filter((p): p is EmergingTrend => Boolean(p && p.pen != null));
    const a = pts[0];
    const b = pts[pts.length - 1];
    if (!a || !b || a === b) return { g, a, b, text: '窗口不足', tone: 'muted' as const };
    const overlap = (a.ciHigh ?? 1) >= (b.ciLow ?? 0) && (b.ciHigh ?? 1) >= (a.ciLow ?? 0);
    if (overlap) return { g, a, b, text: '差异不显著', tone: 'muted' as const };
    return (b.pen ?? 0) > (a.pen ?? 0) ? { g, a, b, text: '上升（区间不重叠）', tone: 'up' as const } : { g, a, b, text: '下降（区间不重叠）', tone: 'down' as const };
  }),
);

function bandSeries(g: string, pts: (EmergingTrend | null)[], color: string) {
  const stack = `ci-${g}`;
  return [
    { id: `${g}-lo`, type: 'line', stack, symbol: 'none', silent: true, lineStyle: { opacity: 0 }, tooltip: { show: false }, data: pts.map((p) => p?.ciLow ?? null) },
    {
      id: `${g}-band`,
      type: 'line',
      stack,
      symbol: 'none',
      silent: true,
      lineStyle: { opacity: 0 },
      areaStyle: { color: alpha(color, isBaseline(g) ? 0.08 : 0.16) },
      tooltip: { show: false },
      data: pts.map((p) => (p?.ciHigh != null && p.ciLow != null ? p.ciHigh - p.ciLow : null)),
    },
  ];
}

const trendOption = computed(() => {
  const ws = windows.value;
  const series: Record<string, unknown>[] = [];
  const lineOf = (id: string, name: string, color: string, data: (EmergingTrend | null)[], opts: Record<string, unknown> = {}) => ({
    id,
    name,
    type: 'line',
    smooth: false,
    showSymbol: true,
    symbol: 'circle',
    symbolSize: 7,
    universalTransition: { enabled: true },
    itemStyle: { color },
    lineStyle: { color, width: 2.5 },
    data: data.map((p) => (p ? { value: p.pen, p } : null)),
    ...opts,
  });
  if (focus.value === 'all') {
    groupsPresent.value.forEach((g) => {
      const pts = overall(g);
      const color = groupColor(g);
      series.push(...bandSeries(g, pts, color));
      series.push(lineOf(g, groupName(g), color, pts, isBaseline(g) ? { lineStyle: { color, width: 2, type: 'dashed' } } : {}));
    });
  } else {
    const g = focus.value;
    const color = groupColor(g);
    const pts = overall(g);
    series.push(...bandSeries(g, pts, color));
    series.push(lineOf(g, `${groupName(g)}（整体）`, color, pts, { lineStyle: { color, width: 3 } }));
    const last = ws[ws.length - 1]?.id;
    const skills = rows.value
      .filter((r) => r.emergingGroup === g && r.skillId !== '_ALL_' && r.windowId === last)
      .sort((a, b) => (b.pen ?? 0) - (a.pen ?? 0))
      .slice(0, 6);
    const palette = ['--brand', '--brand-2', '--l1-frontend', '--l1-devops', '--l1-design_tool', '--l1-robotics'];
    skills.forEach((s, i) => {
      const pts = ws.map((w) => rows.value.find((r) => r.windowId === w.id && r.emergingGroup === g && r.skillId === s.skillId) ?? null);
      const c = cssVar(palette[i % palette.length]!);
      series.push(lineOf(`${g}-${s.skillId}`, s.skillName ?? s.skillId, c, pts, { symbolSize: 5, lineStyle: { color: c, width: 1.5 } }));
    });
  }
  const legendNames = series.filter((s) => s.name).map((s) => s.name as string);
  return asOption({
    legend: { top: 0, left: 0, data: legendNames },
    grid: { left: 8, right: 20, top: 40, bottom: 8, containLabel: true },
    tooltip: {
      trigger: 'axis',
      formatter: (ps: { seriesName: string; color: string; data: { p?: EmergingTrend } | null }[]) => {
        const valid = ps.filter((p) => p.data?.p);
        if (!valid.length) return '';
        const w = valid[0]!.data!.p!;
        return (
          tipTitle(`${w.windowLabel ?? w.windowId}（n=${formatNumber(w.nJobs)}）`) +
          valid
            .map((p) => {
              const d = p.data!.p!;
              return tipRow(
                typeof p.color === 'string' ? p.color : cssVar('--brand'),
                p.seriesName,
                formatPercent(d.pen),
                `[${formatPercent(d.ciLow)}, ${formatPercent(d.ciHigh)}]`,
              );
            })
            .join('')
        );
      },
    },
    xAxis: {
      type: 'category',
      boundaryGap: true,
      data: ws.map((w) => `${w.label}\n{n|n=${formatNumber(w.n)}}`),
      axisLabel: { color: cssVar('--text-2'), lineHeight: 16, rich: { n: { color: cssVar('--text-3'), fontSize: 11, fontFamily: cssVar('--font-num') } } },
    },
    yAxis: { type: 'value', axisLabel: { formatter: (v: number) => formatPercent(v, 0) } },
    series,
  });
});

// ---------------- 交叉热力 ----------------
const crossRows = computed(() => (cross.data.value ?? []).filter((r) => r.dimType === dimType.value));
const dimValues = computed(() => {
  const tiers = dims.dims?.tiers ?? ['一线', '新一线', '其他'];
  const list = [...new Map(crossRows.value.map((r) => [r.dimValue, r])).values()];
  const order = (r: EmergingCross) => (dimType.value === 'city_tier' ? tiers.indexOf(r.dimValue as never) : (r.sortNo ?? 99));
  return list.sort((a, b) => order(a) - order(b)).map((r) => ({ value: r.dimValue, label: dimType.value === 'category' ? dims.categoryName(r.dimValue) : r.dimLabel || r.dimValue }));
});
const crossGroups = computed<string[]>(() => emergingGroups.filter((g) => crossRows.value.some((r) => r.emergingGroup === g)));
const heatOption = computed(() => {
  const yIdx = new Map(dimValues.value.map((d, i) => [d.value, i]));
  const xIdx = new Map(crossGroups.value.map((g, i) => [g, i]));
  const items = crossRows.value.filter((r) => xIdx.has(r.emergingGroup) && yIdx.has(r.dimValue));
  const max = Math.max(...items.map((r) => r.pen ?? 0), 0.01);
  const small = (r: EmergingCross) => (r.n ?? 0) < 30;
  return asOption({
    grid: { left: 8, right: 12, top: 8, bottom: 48, containLabel: true },
    tooltip: {
      formatter: (p: { data: { r: EmergingCross } }) => {
        const r = p.data.r;
        const label = dimValues.value.find((d) => d.value === r.dimValue)?.label ?? r.dimValue;
        return (
          tipTitle(`${label} · ${groupName(r.emergingGroup)}`) +
          tipRow(groupColor(r.emergingGroup), '渗透率', formatPercent(r.pen)) +
          tipRow(cssVar('--text-3'), '95% 置信区间', `${formatPercent(r.ciLow)} – ${formatPercent(r.ciHigh)}`) +
          tipRow(cssVar('--text-3'), '命中 / 样本', `${formatNumber(r.hitCnt)} / ${formatNumber(r.n)}`) +
          (small(r) ? `<div style="color:${cssVar('--gap')};margin-top:4px">样本不足 30，仅供参考</div>` : '')
        );
      },
    },
    xAxis: { type: 'category', data: crossGroups.value.map(groupName), axisLabel: { color: cssVar('--text-1') } },
    yAxis: { type: 'category', inverse: true, data: dimValues.value.map((d) => d.label), axisLabel: { color: cssVar('--text-2') } },
    visualMap: {
      type: 'continuous',
      min: 0,
      max,
      orient: 'horizontal',
      left: 'center',
      bottom: 0,
      itemWidth: 10,
      itemHeight: 200,
      text: ['渗透率高', '低'],
      formatter: (v: number) => formatPercent(v, 0),
      textStyle: { color: cssVar('--text-3'), fontSize: 11 },
      inRange: { color: [alpha(cssVar('--brand-2'), 0.06), alpha(cssVar('--brand-2'), 0.6), cssVar('--l1-llm')] },
    },
    series: [
      {
        type: 'heatmap',
        itemStyle: { borderColor: cssVar('--bg-0'), borderWidth: 2, borderRadius: 4 },
        label: { show: true, color: cssVar('--text-1'), fontFamily: cssVar('--font-num'), fontSize: 12, formatter: (p: { data: { r: EmergingCross } }) => formatPercent(p.data.r.pen) },
        data: items.map((r) => ({
          value: [xIdx.get(r.emergingGroup), yIdx.get(r.dimValue), r.pen ?? 0],
          r,
          itemStyle: small(r) ? { decal: hatchDecal() } : undefined,
        })),
      },
    ],
  });
});

// ---------------- 命中 vs 未命中薪资 ----------------
const salaryRows = computed(() =>
  dimValues.value
    .map((d) => ({ d, r: crossRows.value.find((r) => r.dimValue === d.value && r.emergingGroup === salaryGroup.value) }))
    .filter((x): x is { d: { value: string; label: string }; r: EmergingCross } => Boolean(x.r && (x.r.salaryMedianHit != null || x.r.salaryMedianNohit != null))),
);
const salaryOption = computed(() => {
  const list = salaryRows.value;
  const hitColor = groupColor(salaryGroup.value);
  const noColor = cssVar('--l1-testing');
  const prem = (r: EmergingCross) => (r.salaryMedianHit != null && r.salaryMedianNohit ? r.salaryMedianHit / r.salaryMedianNohit - 1 : null);
  return asOption({
    legend: { top: 0, right: 0, data: ['命中该技能组', '未命中'] },
    grid: { left: 8, right: 64, top: 32, bottom: 4, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (ps: { dataIndex: number }[]) => {
        const x = list[ps[0]?.dataIndex ?? -1];
        if (!x) return '';
        const p = prem(x.r);
        return (
          tipTitle(`${x.d.label} · ${groupName(salaryGroup.value)}`) +
          tipRow(hitColor, `命中（n=${formatNumber(x.r.hitCnt)}）`, formatSalary(x.r.salaryMedianHit)) +
          tipRow(noColor, `未命中（n=${formatNumber((x.r.n ?? 0) - (x.r.hitCnt ?? 0))}）`, formatSalary(x.r.salaryMedianNohit)) +
          tipRow(cssVar('--gap'), '中位数之比 − 1', p == null ? '—' : formatSignedPercent(p))
        );
      },
    },
    xAxis: { type: 'value', axisLabel: { formatter: axisSalary } },
    yAxis: { type: 'category', inverse: true, data: list.map((x) => x.d.label), axisLabel: { color: cssVar('--text-2') } },
    series: [
      {
        id: 'hit',
        name: '命中该技能组',
        type: 'bar',
        barWidth: 9,
        barGap: '30%',
        universalTransition: { enabled: true },
        itemStyle: { color: gradientOf(hitColor, { horizontal: true }), borderRadius: [0, 4, 4, 0] },
        label: {
          show: true,
          position: 'right',
          color: cssVar('--gap'),
          fontFamily: cssVar('--font-num'),
          fontSize: 11,
          formatter: (p: { dataIndex: number }) => {
            const v = prem(list[p.dataIndex]!.r);
            return v == null ? '' : formatSignedPercent(v);
          },
        },
        data: list.map((x) => x.r.salaryMedianHit ?? null),
      },
      {
        id: 'nohit',
        name: '未命中',
        type: 'bar',
        barWidth: 9,
        universalTransition: { enabled: true },
        itemStyle: { color: alpha(noColor, 0.55), borderRadius: [0, 4, 4, 0] },
        data: list.map((x) => x.r.salaryMedianNohit ?? null),
      },
    ],
  });
});
const groupOptions = computed(() => emergingGroups.map((g) => ({ label: groupName(g), value: g })));
</script>

<template>
  <div class="grid grid-cols-12 gap-5">
    <div class="col-span-12 caveat">
      <TriangleAlert :size="16" class="shrink-0" />
      <p>
        招聘网站的「发布时间」常常是<strong>刷新时间</strong>，各月样本量差异很大，所以这里只看<strong>渗透率</strong>（命中岗位 ÷ 窗口岗位）而不看绝对数，并合并稀疏月份为样本足够的时间窗；
        趋势仅供参考，主结论请看下方横截面（类别、城市档、学历、薪资段）。
      </p>
    </div>

    <ChartPanel
      class="col-span-12 xl:col-span-8"
      title="新兴技能渗透率走势"
      subtitle="阴影带为 Wilson 95% 置信区间；虚线为 Hadoop / Hive / Spark 对照组"
      :error="trend.error.value"
      :note="`${windows.length} 个自适应时间窗（相邻月份合并到样本足够）；每点 = 窗口内命中该技能组的岗位数 ÷ 窗口岗位数，置信区间用 Wilson 方法；区间重叠的差异不能认为显著`"
      @retry="trend.load"
    >
      <template #extra>
        <n-select v-model:value="focus" size="small" class="w-44" :options="[{ label: '四组对比', value: 'all' }, ...groupOptions.map((o) => ({ ...o, label: `${o.label} 明细` }))]" />
      </template>
      <BaseChart :option="trendOption" :height="380" :loading="trend.loading.value" :empty="!trend.loading.value && !windows.length" not-merge />
    </ChartPanel>

    <ChartPanel class="col-span-12 xl:col-span-4" title="首末窗口对比" subtitle="置信区间不重叠才算有变化" :error="trend.error.value" @retry="trend.load">
      <ul class="verdicts">
        <li v-for="v in verdicts" :key="v.g" :style="{ '--c': groupColor(v.g) }">
          <div class="verdicts__head">
            <i />
            <b>{{ groupName(v.g) }}</b>
            <span class="verdicts__tag" :data-tone="v.tone">{{ v.text }}</span>
          </div>
          <p class="verdicts__desc">{{ groupDesc(v.g) }}</p>
          <p v-if="v.a && v.b" class="verdicts__nums num">
            {{ v.a.windowLabel }}：{{ formatPercent(v.a.pen) }} <em>[{{ formatPercent(v.a.ciLow) }}, {{ formatPercent(v.a.ciHigh) }}]</em><br />
            {{ v.b.windowLabel }}：{{ formatPercent(v.b.pen) }} <em>[{{ formatPercent(v.b.ciLow) }}, {{ formatPercent(v.b.ciHigh) }}]</em>
          </p>
        </li>
      </ul>
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-7"
      :title="`谁最需要 AI 技能 · 按${dimLabel}`"
      subtitle="横截面结论不受发布时间偏差影响"
      :error="cross.error.value"
      note="格内为渗透率 = 该分组中命中技能组的岗位数 ÷ 该分组岗位数；斜纹格样本不足 30，仅供参考；悬停看 95% 置信区间"
      @retry="cross.load"
    >
      <template #extra>
        <n-radio-group v-model:value="dimType" size="small">
          <n-radio-button v-for="d in dimTypes" :key="d.key" :value="d.key">{{ d.label }}</n-radio-button>
        </n-radio-group>
      </template>
      <BaseChart :option="heatOption" :height="Math.max(360, dimValues.length * 38 + 80)" :loading="cross.loading.value" :empty="!cross.loading.value && !crossRows.length" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-5"
      title="会这些技能，薪资差多少"
      :subtitle="`按${dimLabel}分组，命中 vs 未命中的薪资中位数`"
      :error="cross.error.value"
      :note="`标签为中位数之比 − 1（命中 ÷ 未命中 − 1），是同组内的描述性对比，不代表因果；${dimType === 'salary_bucket' ? '按薪资段分组时组内薪资已被限定，差异天然很小；' : ''}只用有薪资的岗位`"
      @retry="cross.load"
    >
      <template #extra>
        <n-select v-model:value="salaryGroup" size="small" class="w-36" :options="groupOptions" />
      </template>
      <BaseChart :option="salaryOption" :height="Math.max(360, dimValues.length * 38 + 80)" :loading="cross.loading.value" :empty="!cross.loading.value && !salaryRows.length" />
    </ChartPanel>
  </div>
</template>

<style scoped>
.caveat {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 16px;
  border: 1px solid color-mix(in srgb, var(--gap) 35%, transparent);
  border-radius: var(--radius-ctl);
  background: color-mix(in srgb, var(--gap) 8%, transparent);
  color: var(--gap);
}
.caveat p {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 20px;
  color: var(--text-2);
}
.caveat strong {
  color: var(--text-1);
}
.verdicts {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.verdicts li {
  padding: 10px 12px;
  border-left: 3px solid var(--c);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
  background: var(--surface-sunken);
}
.verdicts__head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.verdicts__head i {
  display: none;
}
.verdicts__head b {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.verdicts__tag {
  margin-left: auto;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 11px;
  line-height: 20px;
  color: var(--text-2);
  background: color-mix(in srgb, var(--text-3) 18%, transparent);
}
.verdicts__tag[data-tone='up'] {
  color: var(--ok);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
}
.verdicts__tag[data-tone='down'] {
  color: var(--risk);
  background: color-mix(in srgb, var(--risk) 14%, transparent);
}
.verdicts__desc {
  margin: 2px 0 4px;
  font-size: 11px;
  color: var(--text-3);
}
.verdicts__nums {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 18px;
  color: var(--text-2);
}
.verdicts__nums em {
  font-style: normal;
  color: var(--text-3);
}
</style>
