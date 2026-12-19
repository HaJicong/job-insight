<script setup lang="ts">
/**
 * ① 职位分布：南丁格尔玫瑰（可与条形互相变形）+ 类别 × 城市档堆叠条 + 类别 → 学历桑基 + 类别速览。
 * 数据：/api/market/category（tierMix、eduMix 由后端解析为对象）。
 * 钻取：点类别 / 城市档 / 学历 → 岗位列表抽屉；速览行可跳到该类别的技能星图。
 */
import { computed, onMounted, ref } from 'vue';
import { NRadioButton, NRadioGroup } from 'naive-ui';
import { Network } from 'lucide-vue-next';
import type { ECElementEvent } from 'echarts/core';
import BaseChart from '@/components/charts/BaseChart.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import ChartPanel from './ChartPanel.vue';
import { getCategoryDist } from '@/api/market';
import type { CategoryDist } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { gradientOf } from '@/theme/echarts';
import { alpha, cssVar } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { asOption, categoryColor, tierColor, tipRow, tipTitle, useDrill, useLoader } from '../shared';

const drill = useDrill();
const dims = useDimsStore();
const { data, loading, error, load } = useLoader(getCategoryDist);

onMounted(() => {
  void load();
  void dims.loadDims().catch(() => undefined);
});

const asMix = (v: unknown): Record<string, number> => (v && typeof v === 'object' ? (v as Record<string, number>) : {});

const rows = computed(() =>
  [...(data.value ?? [])].filter((r) => (r.jobCnt ?? 0) > 0).sort((a, b) => (a.sortNo ?? 99) - (b.sortNo ?? 99)),
);
const byCode = computed(() => new Map(rows.value.map((r) => [r.jobCategory, r])));
const total = computed(() => rows.value.reduce((s, r) => s + (r.jobCnt ?? 0), 0));
const nameOf = (r: CategoryDist) => r.categoryCn || dims.categoryName(r.jobCategory);
const empty = computed(() => !loading.value && !rows.value.length);

const tiers = computed(() => dims.dims?.tiers ?? ['一线', '新一线', '其他']);
/** 桑基右侧按学历高低排列，「不限」「未注明」放最后（也避免两个小节点挤在一起） */
const eduOrder = computed(() => {
  const list = [...(dims.dims?.educations ?? [])].sort((a, b) => a.rank - b.rank || a.sortNo - b.sortNo).map((e) => e.level);
  const base = list.length ? list : ['中专及以下', '大专', '本科', '硕士', '博士'];
  const tail = ['不限', '未注明'];
  return [...base.filter((e) => !tail.includes(e)), ...tail];
});

function catTip(code: string): string {
  const r = byCode.value.get(code);
  if (!r) return '';
  return (
    tipTitle(nameOf(r)) +
    tipRow(categoryColor(code), '岗位数', `${formatNumber(r.jobCnt)}（${formatPercent(r.share)}）`) +
    tipRow(cssVar('--salary-2'), `薪资中位数（n=${formatNumber(r.salaryN)}）`, formatSalary(r.salaryMedian)) +
    tipRow(cssVar('--ok'), '应届友好率', formatPercent(r.freshRatio)) +
    tipRow(cssVar('--l1-ai_ml'), 'AI 相关率', formatPercent(r.aiRatio))
  );
}

// ---------------- 玫瑰 ⇄ 条形（universalTransition 变形） ----------------
const roseMode = ref<'rose' | 'bar'>('rose');
const roseOption = computed(() => {
  const obsidian = isObsidian.value;
  const items = rows.value.map((r) => ({
    name: nameOf(r),
    value: r.jobCnt,
    code: r.jobCategory,
    share: r.share,
    itemStyle: { color: categoryColor(r.jobCategory) },
  }));
  const tooltip = { trigger: 'item', formatter: (p: { data: { code: string } }) => catTip(p.data.code) };
  const morph = { id: 'cat', universalTransition: { enabled: true, divideShape: 'clone' }, animationDurationUpdate: 700 };
  if (roseMode.value === 'rose') {
    return asOption({
      tooltip,
      series: [
        {
          ...morph,
          type: 'pie',
          roseType: 'area',
          radius: ['13%', '48%'],
          center: ['50%', '50%'],
          minShowLabelAngle: 2,
          itemStyle: {
            borderRadius: 6,
            borderColor: obsidian ? cssVar('--surface-1') : cssVar('--bg-0'),
            borderWidth: 2,
            shadowBlur: obsidian ? 0 : 18,
            shadowColor: alpha(cssVar('--brand'), 0.18),
          },
          label: {
            color: cssVar('--text-2'),
            fontSize: 11.5,
            lineHeight: 15,
            formatter: (p: { name: string; data: { share?: number } }) => `${p.name}\n{v|${formatPercent(p.data.share)}}`,
            rich: {
              v: {
                color: cssVar('--text-1'),
                fontFamily: cssVar('--font-num'),
                fontWeight: 600,
                fontSize: 11.5,
                lineHeight: 15,
                padding: [1, 0, 0, 0],
              },
            },
          },
          labelLine: { length: 6, length2: 6, smooth: true },
          labelLayout: { hideOverlap: true },
          data: items,
        },
      ],
    });
  }
  return asOption({
    tooltip,
    grid: { left: 8, right: 56, top: 8, bottom: 8, containLabel: true },
    xAxis: { type: 'value', axisLabel: { formatter: (v: number) => formatNumber(v) } },
    yAxis: { type: 'category', inverse: true, data: items.map((i) => i.name), axisLabel: { color: cssVar('--text-2') } },
    series: [
      {
        ...morph,
        type: 'bar',
        barWidth: 14,
        data: items.map((i) => ({ ...i, itemStyle: { color: gradientOf(i.itemStyle.color, { horizontal: true }), borderRadius: [0, 4, 4, 0] } })),
        label: { show: true, position: 'right', color: cssVar('--text-2'), formatter: (p: { data: { share?: number } }) => formatPercent(p.data.share) },
      },
    ],
  });
});

// ---------------- 类别 × 城市档 堆叠条 ----------------
const tierMode = ref<'count' | 'share'>('count');
const tierOption = computed(() => {
  const share = tierMode.value === 'share';
  return asOption({
    legend: { top: 0, right: 0 },
    grid: { left: 8, right: 16, top: 34, bottom: 4, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (ps: { dataIndex: number }[]) => {
        const r = rows.value[ps[0]?.dataIndex ?? -1];
        if (!r) return '';
        const mix = asMix(r.tierMix);
        return tipTitle(`${nameOf(r)} · ${formatNumber(r.jobCnt)} 个`) + tiers.value.map((t) => tipRow(tierColor(t), t, `${formatNumber(mix[t] ?? 0)}（${formatPercent((mix[t] ?? 0) / (r.jobCnt || 1))}）`)).join('');
      },
    },
    xAxis: { type: 'value', max: share ? 1 : undefined, axisLabel: { formatter: (v: number) => (share ? formatPercent(v, 0) : formatNumber(v)) } },
    yAxis: { type: 'category', inverse: true, data: rows.value.map(nameOf), axisLabel: { color: cssVar('--text-2') } },
    series: tiers.value.map((t, i) => ({
      id: `tier-${t}`,
      name: t,
      type: 'bar',
      stack: 'tier',
      barWidth: 16,
      universalTransition: { enabled: true },
      emphasis: { focus: 'series' },
      itemStyle: { color: gradientOf(tierColor(t), { horizontal: true, from: 0.95, to: 0.55 }), borderRadius: i === tiers.value.length - 1 ? [0, 4, 4, 0] : 0 },
      data: rows.value.map((r) => {
        const c = asMix(r.tierMix)[t] ?? 0;
        return { value: share ? c / (r.jobCnt || 1) : c, code: r.jobCategory, tier: t };
      }),
    })),
  });
});

// ---------------- 类别 → 学历 桑基 ----------------
const eduColors = ['--l1-office', '--brand-2', '--brand', '--l1-ai_ml', '--l1-llm', '--l1-testing', '--l1-testing'];
const sankeyOption = computed(() => {
  const catNodes = rows.value.map((r) => ({
    name: nameOf(r),
    kind: 'cat',
    code: r.jobCategory,
    itemStyle: { color: categoryColor(r.jobCategory) },
    label: { position: 'left' },
  }));
  const present = new Set(rows.value.flatMap((r) => Object.keys(asMix(r.eduMix))));
  const edus = [...eduOrder.value.filter((e) => present.has(e)), ...[...present].filter((e) => !eduOrder.value.includes(e))];
  const eduNodes = edus.map((e, i) => ({
    name: e,
    kind: 'edu',
    edu: e,
    itemStyle: { color: cssVar(eduColors[Math.min(eduOrder.value.indexOf(e) < 0 ? 0 : eduOrder.value.indexOf(e), eduColors.length - 1)] ?? '--l1-other') },
    label: { position: 'right' },
    depth: 1,
    sortKey: i,
  }));
  const links = rows.value.flatMap((r) =>
    Object.entries(asMix(r.eduMix))
      .filter(([, v]) => v > 0)
      .map(([e, v]) => ({ source: nameOf(r), target: e, value: v, cat: r.jobCategory, edu: e })),
  );
  const eduTotal = new Map<string, number>();
  links.forEach((l) => eduTotal.set(l.edu, (eduTotal.get(l.edu) ?? 0) + l.value));
  return asOption({
    tooltip: {
      trigger: 'item',
      formatter: (p: { dataType: string; data: { kind?: string; code?: string; edu?: string; cat?: string; value?: number; source?: string; target?: string } }) => {
        const d = p.data;
        if (p.dataType === 'edge') {
          const r = byCode.value.get(d.cat ?? '');
          return tipTitle(`${d.source} → ${d.target}`) + tipRow(categoryColor(d.cat), '岗位数', `${formatNumber(d.value)}（占该类别 ${formatPercent((d.value ?? 0) / (r?.jobCnt || 1))}）`);
        }
        if (d.kind === 'cat') return catTip(d.code ?? '');
        const n = eduTotal.get(d.edu ?? '') ?? 0;
        return tipTitle(`学历要求：${d.edu}`) + tipRow(cssVar('--brand'), '岗位数', `${formatNumber(n)}（${formatPercent(n / (total.value || 1))}）`);
      },
    },
    series: [
      {
        type: 'sankey',
        left: 118,
        right: 96,
        top: 8,
        bottom: 8,
        nodeWidth: 12,
        nodeGap: 8,
        layoutIterations: 0,
        draggable: false,
        emphasis: { focus: 'adjacency' },
        lineStyle: { color: 'gradient', opacity: 0.3, curveness: 0.5 },
        label: { color: cssVar('--text-2'), fontSize: 12 },
        data: [...catNodes, ...eduNodes],
        links,
      },
    ],
  });
});

// ---------------- 速览 ----------------
const quick = computed(() => [...rows.value].sort((a, b) => (b.jobCnt ?? 0) - (a.jobCnt ?? 0)));

// ---------------- 钻取 ----------------
function drillCategory(code?: string) {
  const r = code ? byCode.value.get(code) : undefined;
  if (r) drill.openJobs({ category: r.jobCategory }, `${nameOf(r)} 类岗位`);
}
const onRoseClick = (p: ECElementEvent) => drillCategory((p.data as { code?: string } | undefined)?.code);
function onTierClick(p: ECElementEvent) {
  const d = p.data as { code?: string; tier?: string } | undefined;
  const r = d?.code ? byCode.value.get(d.code) : undefined;
  if (r && d?.tier) drill.openJobs({ category: r.jobCategory, tier: d.tier }, `${nameOf(r)} · ${d.tier}城市`);
}
function onSankeyClick(p: ECElementEvent) {
  const d = p.data as { kind?: string; code?: string; edu?: string; cat?: string } | undefined;
  if (!d) return;
  if (p.dataType === 'edge' && d.cat && d.edu) {
    const r = byCode.value.get(d.cat);
    drill.openJobs({ category: d.cat, education: d.edu }, `${r ? nameOf(r) : d.cat} · 学历${d.edu}`);
  } else if (d.kind === 'cat' && d.code) {
    drillCategory(d.code);
  } else if (d.kind === 'edu' && d.edu) {
    drill.openJobs({ education: d.edu }, `学历要求「${d.edu}」的岗位`);
  }
}
</script>

<template>
  <div class="grid grid-cols-12 gap-5">
    <ChartPanel
      class="col-span-12 xl:col-span-5"
      title="岗位类别构成"
      subtitle="点花瓣查看该类别岗位"
      :error="error"
      :note="`共 ${formatNumber(total)} 个岗位（去重后、不含境外）；花瓣半径 ∝ 岗位数，百分比 = 类别岗位数 ÷ 总数`"
      @retry="load"
    >
      <template #extra>
        <n-radio-group v-model:value="roseMode" size="small">
          <n-radio-button value="rose">玫瑰</n-radio-button>
          <n-radio-button value="bar">条形</n-radio-button>
        </n-radio-group>
      </template>
      <BaseChart :option="roseOption" :height="380" :loading="loading" :empty="empty" not-merge @click="onRoseClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-7"
      title="类别 × 城市档"
      subtitle="点色段查看该类别在该城市档的岗位"
      :error="error"
      note="城市档按 dim_city 分为一线 / 新一线 / 其他；占比模式为类别内各城市档岗位数 ÷ 该类别岗位数"
      @retry="load"
    >
      <template #extra>
        <n-radio-group v-model:value="tierMode" size="small">
          <n-radio-button value="count">数量</n-radio-button>
          <n-radio-button value="share">占比</n-radio-button>
        </n-radio-group>
      </template>
      <BaseChart :option="tierOption" :height="380" :loading="loading" :empty="empty" @click="onTierClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-7"
      title="类别 → 学历要求"
      subtitle="点节点或流带钻取岗位"
      :error="error"
      note="带宽 = 岗位数（类别 × JD 学历要求）；「未注明」为 JD 未写学历，「不限」为 JD 明确不限"
      @retry="load"
    >
      <BaseChart :option="sankeyOption" :height="440" :loading="loading" :empty="empty" @click="onSankeyClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-5"
      title="类别速览"
      subtitle="按岗位数排序"
      :error="error"
      note="薪资中位数只用有薪资的岗位；应届友好率 = 标注应届可投的岗位占比；AI 相关率 = 要求 AI 相关技能的岗位占比"
      @retry="load"
    >
      <div v-if="loading" class="quick-skeleton" aria-busy="true">
        <SkeletonBlock v-for="i in 9" :key="i" :height="30" radius="var(--radius-sm)" />
      </div>
      <ul v-else class="quick">
        <li class="quick__head">
          <span>类别 / 占比</span><span>薪资中位数</span><span>应届友好</span><span>AI 相关</span><span />
        </li>
        <li v-for="r in quick" :key="r.jobCategory" class="quick__row" @click="drillCategory(r.jobCategory)">
          <span class="quick__name">
            <i :style="{ background: categoryColor(r.jobCategory) }" />
            <span class="truncate">{{ nameOf(r) }}</span>
            <em class="num">{{ formatPercent(r.share) }}</em>
          </span>
          <span class="num">{{ formatSalary(r.salaryMedian) }}</span>
          <span class="num">{{ formatPercent(r.freshRatio, 0) }}</span>
          <span class="num">{{ formatPercent(r.aiRatio, 0) }}</span>
          <button type="button" class="quick__link" title="看该类别的技能星图" @click.stop="drill.goTab('skill', { scope: r.jobCategory })">
            <Network :size="14" />
          </button>
        </li>
      </ul>
    </ChartPanel>
  </div>
</template>

<style scoped>
.quick-skeleton {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 6px 0;
}
.quick {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}
.quick__head,
.quick__row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 76px 64px 56px 28px;
  align-items: center;
  gap: 8px;
  padding: 0 8px;
}
.quick__head {
  height: 28px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.quick__head span:not(:first-child),
.quick__row > span:not(:first-child) {
  text-align: right;
}
.quick__row {
  height: 37px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-12);
  color: var(--text-2);
  cursor: pointer;
  transition: background var(--dur-1) var(--ease);
}
.quick__row:hover {
  background: var(--surface-hover);
  color: var(--text-1);
}
.quick__name {
  display: grid;
  grid-template-columns: 8px minmax(0, 1fr) 44px;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--text-1);
}
.quick__name i {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}
.quick__name em {
  font-style: normal;
  text-align: right;
  color: var(--text-2);
}
.quick__link {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-sm);
  background: none;
  color: var(--text-3);
  cursor: pointer;
}
.quick__link:hover {
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 12%, transparent);
}
</style>
