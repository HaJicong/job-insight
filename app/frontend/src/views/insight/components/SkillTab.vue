<script setup lang="ts">
/**
 * ③ 技能：词云（字号 ∝ √渗透率、颜色 = 技能大类）+ Top20 条形 + 共现星图（后端预计算 x/y 固定布局，
 * 节点大小 = 渗透率、边宽 = lift、颜色 = Louvain 社区或技能大类，悬停只亮邻居）。
 * 范围 scope 可切全量 / 各岗位类别（写入 URL ?scope=）。点任意技能打开技能画像抽屉。
 */
import { computed, onMounted, watch } from 'vue';
import { NRadioButton, NRadioGroup, NSelect } from 'naive-ui';
import type { ECElementEvent } from 'echarts/core';
import BaseChart from '@/components/charts/BaseChart.vue';
import StarfieldGrid from '@/components/effects/StarfieldGrid.vue';
import ChartPanel from './ChartPanel.vue';
import { getSkillCooccur, getSkillRank } from '@/api/market';
import type { SkillRank } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { gradientOf } from '@/theme/echarts';
import { alpha, cssVar } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';
import { asOption, communityColor, graphLayout, tipRow, tipTitle, useDrill, useLoader, useQueryParam } from '../shared';

const drill = useDrill();
const dims = useDimsStore();

const scope = useQueryParam<string>('scope', 'ALL');
const colorMode = useQueryParam<'community' | 'l1'>('color', 'community', ['community', 'l1']);
const scopeOptions = computed(() => [
  { label: '全量（全部岗位）', value: 'ALL' },
  ...[...(dims.dims?.categories ?? [])].sort((a, b) => a.sortNo - b.sortNo).map((c) => ({ label: c.cn, value: c.code })),
]);
const scopeName = computed(() => (scope.value === 'ALL' ? '全量' : dims.categoryName(scope.value)));

const rank = useLoader(() => getSkillRank({ scope: scope.value, limit: 120 }));
const graph = useLoader(() => getSkillCooccur(scope.value));
onMounted(() => {
  void rank.load();
  void graph.load();
  void dims.loadDims().catch(() => undefined);
});
watch(scope, () => {
  void rank.load();
  void graph.load();
});

const ranks = computed(() => [...(rank.data.value ?? [])].filter((r) => r.pen != null).sort((a, b) => (a.rankNo ?? 999) - (b.rankNo ?? 999)));
const nScope = computed(() => ranks.value[0]?.nScope);
const l1Of = (r: { categoryL1?: string | null }) => r.categoryL1 ?? null;

function skillTip(r: SkillRank): string {
  return (
    tipTitle(r.skillName ?? r.skillId) +
    tipRow(colorOfL1(l1Of(r)), '技能大类', dims.l1Name(l1Of(r))) +
    tipRow(cssVar('--brand'), '渗透率', formatPercent(r.pen)) +
    tipRow(cssVar('--brand-2'), '必备占比', formatPercent(r.reqRatio)) +
    tipRow(cssVar('--salary-2'), '薪资中位数', formatSalary(r.salaryMedianWith)) +
    tipRow(cssVar('--ok'), '薪资溢价', r.prem == null ? '样本不足' : formatSignedPercent(r.prem)) +
    tipRow(cssVar('--text-3'), '岗位数', formatNumber(r.jobCnt))
  );
}

// ---------------- 词云 ----------------
const cloudOption = computed(() => {
  const obsidian = isObsidian.value;
  return asOption({
    tooltip: { formatter: (p: { data: { r: SkillRank } }) => skillTip(p.data.r) },
    series: [
      {
        type: 'wordCloud',
        shape: 'circle',
        keepAspect: false,
        left: 'center',
        top: 'center',
        width: '98%',
        height: '96%',
        sizeRange: [12, 58],
        rotationRange: [0, 0],
        gridSize: 5,
        drawOutOfBound: false,
        shrinkToFit: true,
        layoutAnimation: true,
        textStyle: { fontFamily: cssVar('--font-sans'), fontWeight: 600 },
        emphasis: { focus: 'self', textStyle: { textShadowBlur: obsidian ? 0 : 14, textShadowColor: alpha(cssVar('--brand'), 0.7) } },
        // 字号按 √渗透率 线性映射到 sizeRange（开方压缩头部）
        data: ranks.value.map((r) => ({ name: r.skillName ?? r.skillId, value: Math.sqrt(r.pen ?? 0), skillId: r.skillId, r, textStyle: { color: colorOfL1(l1Of(r)) } })),
      },
    ],
  });
});
/** 词云里出现的技能大类（按出现次数），作为颜色图例 */
const cloudL1 = computed(() => {
  const count = new Map<string, number>();
  ranks.value.forEach((r) => count.set(r.categoryL1 ?? 'other', (count.get(r.categoryL1 ?? 'other') ?? 0) + 1));
  return [...count.entries()].sort((a, b) => b[1] - a[1]).slice(0, 10).map(([code]) => ({ code, name: dims.l1Name(code), color: colorOfL1(code) }));
});

// ---------------- Top20 ----------------
const top20 = computed(() => ranks.value.slice(0, 20));
const topOption = computed(() =>
  asOption({
    grid: { left: 4, right: 52, top: 4, bottom: 4, containLabel: true },
    tooltip: { trigger: 'item', formatter: (p: { dataIndex: number }) => skillTip(top20.value[p.dataIndex]!) },
    xAxis: { type: 'value', show: false, max: (v: { max: number }) => v.max * 1.05 },
    yAxis: { type: 'category', inverse: true, data: top20.value.map((r) => r.skillName ?? r.skillId), axisLine: { show: false }, axisLabel: { color: cssVar('--text-2'), fontSize: 12 } },
    series: [
      {
        type: 'bar',
        barWidth: 10,
        showBackground: true,
        backgroundStyle: { color: alpha(cssVar('--text-3'), 0.08), borderRadius: 999 },
        label: { show: true, position: 'right', color: cssVar('--text-1'), fontFamily: cssVar('--font-num'), formatter: (p: { value: number }) => formatPercent(p.value) },
        data: top20.value.map((r) => ({
          value: r.pen,
          skillId: r.skillId,
          itemStyle: { color: gradientOf(colorOfL1(l1Of(r)), { horizontal: true, from: 1, to: 0.35 }), borderRadius: 999 },
        })),
      },
    ],
  }),
);

// ---------------- 共现星图 ----------------
const graphView = computed(() => {
  const obsidian = isObsidian.value;
  const nodes = graph.data.value?.nodes ?? [];
  const links = graph.data.value?.links ?? [];
  const byCommunity = colorMode.value === 'community';
  const cats = byCommunity
    ? [...new Map(nodes.map((n) => [n.communityId ?? -1, n.communityLabel || `社区 ${n.communityId}`])).entries()].sort((a, b) => a[0] - b[0])
    : [...new Map(nodes.map((n) => [n.categoryL1 ?? 'other', n.categoryL1Cn || dims.l1Name(n.categoryL1)])).entries()];
  const catIndex = new Map<string | number, number>(cats.map(([k], i) => [k, i]));
  const catColor = (i: number, key: string | number) => (byCommunity ? communityColor(i) : colorOfL1(String(key)));
  const categories = cats.map(([key, name], i) => ({ name, itemStyle: { color: catColor(i, key) } }));
  const maxPen = Math.max(...nodes.map((n) => n.pen ?? 0), 0.0001);
  const labelCut = [...nodes].sort((a, b) => (b.pen ?? 0) - (a.pen ?? 0))[Math.min(28, nodes.length - 1)]?.pen ?? 0;
  const idx = new Map(nodes.map((n, i) => [n.skillId, i]));
  const pos = graphLayout(nodes);
  const lifts = links.map((l) => Math.log2(Math.max(l.lift ?? 1, 1)));
  const maxLift = Math.max(...lifts, 1);
  return {
    count: nodes.length,
    linkCount: links.length,
    categories,
    nodes: nodes.map((n) => {
      const ci = catIndex.get(byCommunity ? (n.communityId ?? -1) : (n.categoryL1 ?? 'other')) ?? 0;
      const color = categories[ci]?.itemStyle.color ?? colorOfL1(null);
      const [fx, fy] = pos.get(n.skillId) ?? [0, 0];
      return {
        id: n.skillId,
        name: n.skillName ?? n.skillId,
        x: fx,
        y: fy,
        category: ci,
        value: n.pen,
        n,
        symbolSize: 6 + Math.sqrt((n.pen ?? 0) / maxPen) * 30,
        itemStyle: { color, shadowBlur: obsidian ? 0 : 14, shadowColor: alpha(color, 0.75) },
        label: { show: (n.pen ?? 0) >= labelCut },
      };
    }),
    links: links
      .filter((l) => idx.has(l.skillA) && idx.has(l.skillB))
      .map((l, i) => {
        const t = lifts[i]! / maxLift;
        return { source: idx.get(l.skillA)!, target: idx.get(l.skillB)!, l, lineStyle: { width: 0.4 + t * 3.6, opacity: 0.12 + t * 0.4 } };
      }),
  };
});
const graphOption = computed(() =>
  asOption({
    legend: { type: 'scroll', top: 0, left: 0, right: 0, data: graphView.value.categories.map((c) => c.name), textStyle: { color: cssVar('--text-2'), fontSize: 12 } },
    tooltip: {
      trigger: 'item',
      formatter: (p: { dataType: string; data: { n?: { skillName?: string; skillId: string; pen?: number; communityLabel?: string; degree?: number; categoryL1?: string }; l?: { aName?: string; bName?: string; lift?: number; pairCnt?: number; confAb?: number; confBa?: number } } }) => {
        if (p.dataType === 'edge' && p.data.l) {
          const l = p.data.l;
          return (
            tipTitle(`${l.aName} ⇄ ${l.bName}`) +
            tipRow(cssVar('--brand'), 'lift（提升度）', (l.lift ?? 0).toFixed(2)) +
            tipRow(cssVar('--brand-2'), '共现岗位数', formatNumber(l.pairCnt)) +
            tipRow(cssVar('--text-3'), `P(${l.bName}｜${l.aName})`, formatPercent(l.confAb)) +
            tipRow(cssVar('--text-3'), `P(${l.aName}｜${l.bName})`, formatPercent(l.confBa))
          );
        }
        const n = p.data.n;
        if (!n) return '';
        return (
          tipTitle(n.skillName ?? n.skillId) +
          tipRow(colorOfL1(n.categoryL1), '渗透率', formatPercent(n.pen)) +
          tipRow(cssVar('--brand-2'), '技能栈（社区）', n.communityLabel ?? '—') +
          tipRow(cssVar('--text-3'), '共现技能数（度）', formatNumber(n.degree))
        );
      },
    },
    series: [
      {
        type: 'graph',
        layout: 'none',
        top: 44,
        bottom: 16,
        left: 24,
        right: 24,
        roam: true,
        scaleLimit: { min: 0.6, max: 5 },
        draggable: false,
        categories: graphView.value.categories,
        data: graphView.value.nodes,
        links: graphView.value.links,
        lineStyle: { color: 'source', curveness: 0.18 },
        label: {
          position: 'right',
          fontSize: 11,
          color: cssVar('--text-1'),
          textShadowColor: cssVar('--bg-0'),
          textShadowBlur: 4,
        },
        labelLayout: { hideOverlap: true },
        emphasis: { focus: 'adjacency', label: { show: true, fontWeight: 600 }, lineStyle: { width: 3, opacity: 0.95 } },
        blur: { itemStyle: { opacity: 0.1 }, lineStyle: { opacity: 0.02 }, label: { show: false } },
        universalTransition: { enabled: true },
      },
    ],
  }),
);

function onSkillClick(p: ECElementEvent) {
  const d = p.data as { skillId?: string; id?: string; n?: unknown } | undefined;
  if (p.dataType === 'edge') return;
  const id = d?.skillId ?? (d?.n ? d.id : undefined);
  if (id) drill.openSkill(id);
}
</script>

<template>
  <div class="grid grid-cols-12 gap-5">
    <div class="col-span-12 flex flex-wrap items-center gap-3">
      <span class="text-14 text-ink-2">分析范围</span>
      <n-select v-model:value="scope" :options="scopeOptions" class="w-56" size="small" />
      <span class="text-12 text-ink-3">切换后词云、排行与星图同时变为「{{ scopeName }}」口径</span>
    </div>

    <ChartPanel
      class="col-span-12 xl:col-span-7"
      title="技能词云"
      subtitle="点技能查看市场画像"
      :error="rank.error.value"
      :note="`范围：${scopeName}，取渗透率前 ${ranks.length} 个技能；字号 ∝ √渗透率（开方压缩头部），颜色 = 技能大类（全站统一色板）`"
      @retry="rank.load"
    >
      <BaseChart :option="cloudOption" :height="380" :loading="rank.loading.value" :empty="!rank.loading.value && !ranks.length" not-merge @click="onSkillClick" />
      <div v-if="cloudL1.length" class="l1-legend">
        <span v-for="c in cloudL1" :key="c.code"><i :style="{ background: c.color }" />{{ c.name }}</span>
      </div>
    </ChartPanel>

    <ChartPanel
      class="col-span-12 xl:col-span-5"
      title="热门技能 Top 20"
      subtitle="按渗透率排序"
      :error="rank.error.value"
      :note="`渗透率 = 要求该技能的岗位数 ÷ 范围内有技能标签的岗位数（n = ${formatNumber(nScope)}）`"
      @retry="rank.load"
    >
      <BaseChart :option="topOption" :height="420" :loading="rank.loading.value" :empty="!rank.loading.value && !top20.length" @click="onSkillClick" />
    </ChartPanel>

    <ChartPanel
      class="col-span-12"
      tone="violet"
      title="技能共现星图"
      subtitle="悬停技能只亮它的邻居，滚轮缩放、拖拽平移；点技能查看画像与组合强度"
      :error="graph.error.value"
      :note="`节点 ${graphView.count} 个、边 ${graphView.linkCount} 条；节点大小 ∝ √渗透率，边宽 ∝ log₂ lift（lift = 共现支持度 ÷ 两技能独立出现概率之积）；只保留共现次数达阈值且 lift > 1 的边，每个范围至多 400 条；坐标由 networkx 预计算（显示时做径向对数压缩，并把漂得很远的孤立小簇收到外圈，方向不变），颜色 = ${colorMode === 'community' ? 'Louvain 社区（技能栈）' : '技能大类'}`"
      @retry="graph.load"
    >
      <template #extra>
        <n-radio-group v-model:value="colorMode" size="small">
          <n-radio-button value="community">按技能栈</n-radio-button>
          <n-radio-button value="l1">按技能大类</n-radio-button>
        </n-radio-group>
      </template>
      <div class="galaxy">
        <StarfieldGrid v-if="!isObsidian" :stars="90" :grid="false" />
        <BaseChart :option="graphOption" :height="600" :loading="graph.loading.value" :empty="!graph.loading.value && !graphView.count" empty-text="该范围暂无共现网络" @click="onSkillClick" />
      </div>
    </ChartPanel>
  </div>
</template>

<style scoped>
.l1-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin-top: 8px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.l1-legend span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.l1-legend i {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}
.galaxy {
  position: relative;
  overflow: hidden;
  border-radius: var(--radius-ctl);
  background:
    radial-gradient(ellipse 60% 55% at 50% 50%, color-mix(in srgb, var(--brand-2) 14%, transparent), transparent 70%),
    radial-gradient(ellipse 40% 35% at 25% 30%, color-mix(in srgb, var(--brand) 8%, transparent), transparent 70%),
    var(--bg-0);
  box-shadow: inset 0 0 60px color-mix(in srgb, var(--bg-0) 80%, transparent);
}
.galaxy :deep(.base-chart) {
  position: relative;
}
html[data-theme='obsidian'] .galaxy {
  background: var(--surface-sunken);
  box-shadow: inset 0 0 0 1px var(--line);
}
</style>
