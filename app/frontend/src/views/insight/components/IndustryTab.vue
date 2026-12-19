<script setup lang="ts">
/**
 * ⑤ 行业：矩形树图（面积 = 岗位数、颜色 = 薪资中位数）；点行业在右侧看 Top5 技能与类别构成；
 * 底部行业 × 岗位类别热力图（行内占比）。行业先按关键词规则映射到 16 个大类（后端）。
 * 岗位检索接口没有行业筛选，所以行业只钻取到「技能画像」，不钻到岗位列表。
 */
import { computed, onMounted, ref, watch } from 'vue';
import type { ECElementEvent } from 'echarts/core';
import BaseChart from '@/components/charts/BaseChart.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import ChartPanel from './ChartPanel.vue';
import { getIndustryDist } from '@/api/market';
import type { IndustryDist } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { alpha, cssVar } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { asOption, categoryColor, salaryColorIn, salaryVisualMap, tipRow, tipTitle, useDrill, useLoader } from '../shared';

const drill = useDrill();
const dims = useDimsStore();
const { data, loading, error, load } = useLoader(getIndustryDist);
onMounted(() => {
  void load();
  void dims.loadDims().catch(() => undefined);
  void dims.loadSkills().catch(() => undefined);
});

const rows = computed(() => [...(data.value ?? [])].filter((r) => (r.jobCnt ?? 0) > 0).sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)));
const empty = computed(() => !loading.value && !rows.value.length);
const range = computed(() => {
  const s = rows.value.map((r) => r.salaryMedian).filter((v): v is number => v != null);
  return s.length ? { lo: Math.min(...s), hi: Math.max(...s) } : { lo: 0, hi: 0 };
});
const total = computed(() => rows.value.reduce((s, r) => s + (r.jobCnt ?? 0), 0));

const selected = ref<string | null>(null);
watch(rows, (list) => {
  if (!selected.value || !list.some((r) => r.industryL1 === selected.value)) selected.value = list[0]?.industryL1 ?? null;
});
const current = computed(() => rows.value.find((r) => r.industryL1 === selected.value) ?? null);

const asMix = (v: unknown): Record<string, number> => (v && typeof v === 'object' ? (v as Record<string, number>) : {});
const asSkills = (v: unknown) => (Array.isArray(v) ? (v as { id: string; name: string; pen: number }[]) : []);

function industryTip(r: IndustryDist): string {
  return (
    tipTitle(r.industryL1) +
    tipRow(cssVar('--brand'), '岗位数', `${formatNumber(r.jobCnt)}（${formatPercent(r.share)}）`) +
    tipRow(salaryColorIn(r.salaryMedian, range.value.lo, range.value.hi), `薪资中位数（n=${formatNumber(r.salaryN)}）`, formatSalary(r.salaryMedian)) +
    tipRow(cssVar('--l1-ai_ml'), 'AI 相关率', formatPercent(r.aiRatio)) +
    tipRow(cssVar('--ok'), '应届友好率', formatPercent(r.freshRatio))
  );
}

// ---------------- 矩形树 ----------------
const treeOption = computed(() => {
  const obsidian = isObsidian.value;
  const { lo, hi } = range.value;
  const totalJobs = Math.max(1, rows.value.reduce((s, r) => s + (r.jobCnt ?? 0), 0));
  const onBrand = cssVar('--text-on-brand');
  const onDark = cssVar('--text-1');
  const fontNum = cssVar('--font-num');
  const makeRich = (color: string) => ({
    n: { fontSize: 13, fontWeight: 600, lineHeight: 18, color },
    v: { fontSize: 12, lineHeight: 18, fontFamily: fontNum, color },
  });
  return asOption({
    tooltip: {
      formatter: (p: { data?: { r?: IndustryDist } }) => {
        const r = p?.data?.r;
        if (!r) return '';
        return industryTip(r);
      },
    },
    visualMap: [{ ...salaryVisualMap(lo, hi), seriesIndex: 0, dimension: 1, orient: 'horizontal', right: 0, top: 0, itemWidth: 10, itemHeight: 160, text: ['薪资中位数高', '低'] }],
    series: [
      {
        type: 'treemap',
        top: 34,
        left: 0,
        right: 0,
        bottom: 0,
        roam: false,
        nodeClick: false,
        breadcrumb: { show: false },
        visualDimension: 1,
        squareRatio: 0.9,
        itemStyle: { borderColor: cssVar('--bg-0'), borderWidth: 2, gapWidth: 2, borderRadius: 6 },
        label: {
          show: true,
          color: onBrand,
          fontSize: 13,
          fontWeight: 600,
          lineHeight: 18,
          overflow: 'truncate',
          formatter: (p: { name?: string; data?: { r?: IndustryDist } }) => {
            const r = p?.data?.r;
            if (!r) return p?.name ?? '';
            const share = (r.jobCnt ?? 0) / totalJobs;
            if (share < 0.018) return '';
            if (share < 0.045) return `{n|${p.name ?? ''}}`;
            return `{n|${p.name ?? ''}}\n{v|${formatNumber(r.jobCnt)} 岗 · ${formatSalary(r.salaryMedian)}}`;
          },
          rich: makeRich(onBrand),
        },
        upperLabel: { show: false },
        data: rows.value.map((r) => {
          const share = (r.jobCnt ?? 0) / totalJobs;
          const isLowSalary = (r.salaryMedian ?? lo) - lo < (hi - lo) * 0.3;
          return {
            name: r.industryL1,
            value: [r.jobCnt ?? 0, r.salaryMedian ?? lo],
            r,
            itemStyle:
              r.industryL1 === selected.value
                ? { borderColor: onDark, borderWidth: 3, shadowBlur: obsidian ? 0 : 24, shadowColor: alpha(cssVar('--brand'), 0.8) }
                : undefined,
            label:
              share < 0.018
                ? { show: false }
                : isLowSalary
                  ? { color: onDark, rich: makeRich(onDark) }
                  : undefined,
          };
        }),
      },
    ],
  });
});
function onTreeClick(p: ECElementEvent) {
  const r = (p.data as { r?: IndustryDist } | undefined)?.r;
  if (r) selected.value = r.industryL1;
}

// ---------------- 右侧明细 ----------------
const topSkills = computed(() => asSkills(current.value?.topSkills));
const maxSkillPen = computed(() => Math.max(...topSkills.value.map((s) => s.pen), 0.0001));
const mix = computed(() => {
  const m = asMix(current.value?.categoryMix);
  const sum = Object.values(m).reduce((s, v) => s + v, 0) || 1;
  return Object.entries(m)
    .filter(([, v]) => v > 0)
    .sort((a, b) => b[1] - a[1])
    .map(([code, v]) => ({ code, name: dims.categoryName(code), v, share: v / sum, color: categoryColor(code) }));
});

// ---------------- 行业 × 类别热力 ----------------
const heatOption = computed(() => {
  const cats = [...(dims.dims?.categories ?? [])].sort((a, b) => a.sortNo - b.sortNo).map((c) => c.code);
  const present = new Set(rows.value.flatMap((r) => Object.keys(asMix(r.categoryMix))));
  const cols = [...cats.filter((c) => present.has(c)), ...[...present].filter((c) => !cats.includes(c))];
  const data = rows.value.flatMap((r, y) => {
    const m = asMix(r.categoryMix);
    const sum = Object.values(m).reduce((s, v) => s + v, 0) || 1;
    return cols.map((c, x) => ({ value: [x, y, (m[c] ?? 0) / sum], cnt: m[c] ?? 0, ind: r.industryL1, cat: c }));
  });
  const brand = cssVar('--brand');
  return asOption({
    grid: { left: 8, right: 16, top: 8, bottom: 44, containLabel: true },
    tooltip: {
      formatter: (p: { data?: { value?: number[]; cnt?: number; ind?: string; cat?: string } }) => {
        const d = p?.data;
        if (!d || d.ind == null || d.cat == null || !d.value) return '';
        return tipTitle(`${d.ind} × ${dims.categoryName(d.cat)}`) + tipRow(categoryColor(d.cat), '岗位数', `${formatNumber(d.cnt)}（行内 ${formatPercent(d.value[2])}）`);
      },
    },
    xAxis: { type: 'category', data: cols.map((c) => dims.categoryName(c)), axisLabel: { color: cssVar('--text-2'), interval: 0, fontSize: 12, rotate: 24 } },
    yAxis: { type: 'category', inverse: true, data: rows.value.map((r) => r.industryL1), axisLabel: { color: cssVar('--text-2'), fontSize: 12 } },
    visualMap: {
      type: 'continuous',
      min: 0,
      max: 0.4,
      show: false,
      inRange: { color: [alpha(cssVar('--brand-2'), 0.06), alpha(cssVar('--brand-2'), 0.75), brand] },
    },
    series: [
      {
        type: 'heatmap',
        data,
        itemStyle: { borderColor: cssVar('--bg-0'), borderWidth: 2, borderRadius: 3 },
        label: {
          show: true,
          fontSize: 12,
          fontFamily: cssVar('--font-num'),
          color: cssVar('--text-1'),
          formatter: (p: { data?: { value?: number[] } }) => {
            const v = p?.data?.value?.[2];
            return v != null && v >= 0.05 ? formatPercent(v, 0) : '';
          },
        },
      },
    ],
  });
});
</script>

<template>
  <div class="grid grid-cols-12 gap-5">
    <ChartPanel
      class="col-span-12 xl:col-span-8"
      title="行业版图"
      subtitle="面积 = 岗位数，颜色 = 薪资中位数；点行业看右侧技能与类别构成"
      :error="error"
      :note="`共 ${rows.length} 个行业大类、${formatNumber(total)} 个岗位；行业由企业所属行业按关键词规则映射，「未分类」为无法映射的岗位；薪资中位数只用有薪资的岗位`"
      @retry="load"
    >
      <BaseChart :option="treeOption" :height="460" :loading="loading" :empty="empty" @click="onTreeClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-4"
      tone="brand"
      :title="current ? current.industryL1 : '行业详情'"
      subtitle="Top5 技能与岗位类别构成"
      :error="error"
      note="技能渗透率为该行业内要求该技能的岗位占比"
      @retry="load"
    >
      <div v-if="current" class="detail">
        <div class="stats">
          <div><span>岗位数</span><b class="num">{{ formatNumber(current.jobCnt) }}</b><em class="num">{{ formatPercent(current.share) }}</em></div>
          <div><span>薪资中位数</span><b class="num" :style="{ color: salaryColorIn(current.salaryMedian, range.lo, range.hi) }">{{ formatSalary(current.salaryMedian) }}</b><em class="num">n={{ formatNumber(current.salaryN) }}</em></div>
          <div><span>AI 相关</span><b class="num">{{ formatPercent(current.aiRatio, 0) }}</b></div>
          <div><span>应届友好</span><b class="num">{{ formatPercent(current.freshRatio, 0) }}</b></div>
        </div>

        <h4>Top 5 技能 <small>点技能看画像</small></h4>
        <ul class="skills">
          <li v-for="s in topSkills" :key="s.id" @click="drill.openSkill(s.id)">
            <SkillChip :name="s.name" :l1="dims.skillById.get(s.id)?.categoryL1" size="sm" />
            <span class="skills__bar"><b :style="{ width: `${(s.pen / maxSkillPen) * 100}%`, background: `var(--l1-${dims.skillById.get(s.id)?.categoryL1 ?? 'other'}, var(--l1-other))` }" /></span>
            <span class="num">{{ formatPercent(s.pen) }}</span>
          </li>
        </ul>

        <button type="button" class="jobs-link" @click="drill.openJobs({ industry: current.industryL1 }, `${current.industryL1} 行业的岗位`)">
          查看该行业的 {{ formatNumber(current.jobCnt) }} 个岗位 →
        </button>

        <h4>岗位类别构成</h4>
        <div class="mixbar">
          <span v-for="m in mix" :key="m.code" :style="{ flex: m.v, background: m.color }" :title="`${m.name} ${formatPercent(m.share)}`" />
        </div>
        <ul class="mix">
          <li v-for="m in mix.slice(0, 6)" :key="m.code">
            <i :style="{ background: m.color }" />{{ m.name }}<b class="num">{{ formatPercent(m.share, 0) }}</b>
          </li>
        </ul>
      </div>
    </ChartPanel>

    <ChartPanel
      class="col-span-12"
      title="行业 × 岗位类别"
      subtitle="每行加总 100%：这个行业主要招哪些岗位"
      :error="error"
      note="格内为该行业岗位中各类别的占比（行内占比），小于 5% 的格不标数字；行按岗位数排序"
      @retry="load"
    >
      <BaseChart :option="heatOption" :height="520" :loading="loading" :empty="empty" />
    </ChartPanel>
  </div>
</template>

<style scoped>
.jobs-link {
  display: inline-flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  margin: 2px 0 4px;
  padding: 7px 12px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-ctl);
  background: var(--surface-2, var(--surface-sunken));
  box-shadow: var(--specular-top);
  color: var(--brand);
  font-size: 13px;
  font-weight: 500;
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.jobs-link:hover {
  border-color: var(--brand);
  background: var(--surface-hover);
  color: var(--text-1);
}
.jobs-link:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.detail {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.detail h4 {
  margin: 4px 0 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.detail h4 small {
  margin-left: 6px;
  font-size: var(--fs-12);
  font-weight: 400;
  color: var(--text-3);
}
.stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.stats div {
  display: flex;
  flex-direction: column;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
}
.stats span {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.stats b {
  font-size: var(--fs-20);
  line-height: 28px;
  color: var(--text-1);
}
.stats em {
  font-size: var(--fs-12);
  font-style: normal;
  color: var(--text-2);
}
.skills {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.skills li {
  display: grid;
  grid-template-columns: 120px minmax(0, 1fr) 48px;
  align-items: center;
  gap: 10px;
  font-size: var(--fs-12);
  color: var(--text-1);
  cursor: pointer;
}
.skills li > :last-child {
  text-align: right;
}
.skills__bar {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}
.skills__bar b {
  display: block;
  height: 100%;
  border-radius: inherit;
}
.mixbar {
  display: flex;
  gap: 2px;
  height: 12px;
  overflow: hidden;
  border-radius: 999px;
}
.mix {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px 12px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.mix li {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.mix i {
  flex-shrink: 0;
  width: 8px;
  height: 8px;
  border-radius: 2px;
}
.mix b {
  margin-left: auto;
  font-weight: 600;
  color: var(--text-1);
}
</style>
