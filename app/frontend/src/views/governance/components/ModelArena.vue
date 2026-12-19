<script setup lang="ts">
/**
 * 模型竞技场（S7 tab 4）：ads_llm_eval 按 split（dev / test）切换；
 * 冠军卡（综合分最高且 F1 ≥ 0.80）、F1 条形 + bootstrap 95% 误差棒、多指标雷达、明细表（延迟、千条成本、综合分）。
 * 系统名与模型名一律取自数据（演示数据为 demo-*），页面不写死任何模型。
 */
import { computed, h, onMounted, ref } from 'vue';
import { NDataTable, NRadioButton, NRadioGroup, NTooltip, type DataTableColumns } from 'naive-ui';
import { Crown, Gauge, Medal, Target, Timer, Wallet } from 'lucide-vue-next';
import type { EChartsOption } from 'echarts';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import { getLlmEval } from '@/api/admin';
import type { LlmEval } from '@/api/types';
import { brandGradient, gradientOf } from '@/theme/echarts';
import { alpha, readTokens } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { formatNumber, formatPercent } from '@/utils/format';
import { escapeHtml } from '@/utils/escape';

const rows = ref<LlmEval[]>([]);
const loading = ref(true);
const error = ref('');
const split = ref<string>('');

onMounted(async () => {
  try {
    rows.value = await getLlmEval();
    const splits = splitList.value;
    split.value = splits.includes('test') ? 'test' : (splits[0] ?? '');
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    loading.value = false;
  }
});

const splitOrder = ['dev', 'test', 'all'];
const splitList = computed(() =>
  [...new Set(rows.value.map((r) => r.split))].sort((a, b) => (splitOrder.indexOf(a) + 1 || 99) - (splitOrder.indexOf(b) + 1 || 99)),
);
const splitLabel = (s: string) => ({ dev: 'dev 开发集', test: 'test 测试集', all: 'all 全集' })[s] ?? s;

const f1Gate = 0.8;
/** 当前 split：按综合分降序（无综合分的规则基线排在后面），同分按 F1 */
const current = computed(() =>
  rows.value
    .filter((r) => r.split === split.value)
    .sort((a, b) => (b.compositeScore ?? -1) - (a.compositeScore ?? -1) || (b.f1 ?? 0) - (a.f1 ?? 0)),
);
const champion = computed(() => current.value.find((r) => r.compositeScore != null && (r.f1 ?? 0) >= f1Gate) ?? current.value[0] ?? null);
const bestF1 = computed(() => current.value.reduce<LlmEval | null>((m, r) => ((r.f1 ?? -1) > (m?.f1 ?? -1) ? r : m), null));
const nJobs = computed(() => current.value[0]?.nJobs ?? null);
const isChamp = (r: LlmEval) => r.system === champion.value?.system;
const runnersUp = computed(() => {
  let rank = 1;
  return current.value
    .filter((x) => !isChamp(x))
    .map((r) => ({
      row: r,
      rankNo: r.compositeScore != null ? ++rank : null,
    }));
});

const fmtMs = (v?: number | null) => (v == null ? '—' : v >= 1000 ? `${(v / 1000).toFixed(2)} s` : `${Math.round(v)} ms`);
const fmtCost = (v?: number | null) => (v == null ? '—' : `¥${formatNumber(v, 2)}`);

// ---------------------------------------------------------------- F1 + 误差棒
const f1Option = computed<EChartsOption>(() => {
  const t = readTokens();
  const obsidian = isObsidian.value;
  const list = [...current.value].filter((r) => r.f1 != null).sort((a, b) => (a.f1 ?? 0) - (b.f1 ?? 0));
  const lows = list.map((r) => r.f1CiLow ?? r.f1 ?? 0);
  const min = Math.max(0, Math.floor((Math.min(...lows, f1Gate) - 0.05) * 10) / 10);
  return {
    grid: { left: 8, right: 56, top: 24, bottom: 8, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (ps: unknown) => {
        const idx = (ps as { dataIndex?: number }[])?.[0]?.dataIndex;
        const r = idx != null ? list[idx] : undefined;
        if (!r) return '';
        return `<b>${escapeHtml(r.system)}</b><br/>F1 ${formatPercent(r.f1, 1)}<br/>95% CI ${formatPercent(r.f1CiLow, 1)} – ${formatPercent(r.f1CiHigh, 1)}`;
      },
    },
    xAxis: { type: 'value', min, max: 1, axisLabel: { formatter: (v: number) => `${Math.round(v * 100)}` } },
    yAxis: {
      type: 'category',
      data: list.map((r) => r.system),
      axisLabel: { color: t.text1, fontFamily: t.fontMono, fontSize: 12, formatter: (v: string) => (v === champion.value?.system ? `{c|♛} ${v}` : v), rich: { c: { color: t.gap, fontSize: 14 } } },
    },
    series: [
      {
        type: 'bar',
        barWidth: 18,
        data: list.map((r) => ({
          value: r.f1,
          itemStyle: isChamp(r)
            ? { color: brandGradient(true), borderRadius: [0, 6, 6, 0], shadowBlur: obsidian ? 0 : 18, shadowColor: alpha(t.brand, 0.6) }
            : { color: gradientOf(r.compositeScore == null ? t.text3 : t.brand2, { horizontal: true, from: 0.75, to: 0.12 }), borderRadius: [0, 6, 6, 0] },
        })),
        markLine: {
          symbol: 'none',
          silent: true,
          data: [{ xAxis: f1Gate }],
          lineStyle: { color: alpha(t.gap, 0.9), type: 'dashed' },
          label: { formatter: 'F1 门槛 0.80', color: t.gap, position: 'end' },
        },
        z: 2,
      },
      {
        type: 'custom',
        name: '95% CI',
        z: 3,
        data: list.map((r, i) => [i, r.f1CiLow ?? r.f1, r.f1CiHigh ?? r.f1, r.f1]),
        encode: { x: [1, 2], y: 0 },
        renderItem: (_params, api) => {
          const y = api.value(0) as number;
          const lo = api.coord([api.value(1), y]);
          const hi = api.coord([api.value(2), y]);
          const cap = 7;
          const style = { stroke: t.text1, lineWidth: 1.6, opacity: 0.9 };
          return {
            type: 'group',
            children: [
              { type: 'line', shape: { x1: lo[0], y1: lo[1], x2: hi[0], y2: hi[1] }, style },
              { type: 'line', shape: { x1: lo[0], y1: lo[1] - cap, x2: lo[0], y2: lo[1] + cap }, style },
              { type: 'line', shape: { x1: hi[0], y1: hi[1] - cap, x2: hi[0], y2: hi[1] + cap }, style },
              {
                type: 'text',
                x: hi[0] + 8,
                y: hi[1],
                style: { text: formatPercent(api.value(3) as number, 1), fill: t.text1, font: `600 12px ${t.fontNum}`, verticalAlign: 'middle' },
              },
            ],
          };
        },
      },
    ],
  } as EChartsOption;
});

// ---------------------------------------------------------------- 雷达
const radarMetrics: { key: string; name: string; get: (r: LlmEval) => number | null | undefined }[] = [
  { key: 'p', name: '精确率', get: (r) => r.precisionMicro },
  { key: 'r', name: '召回率', get: (r) => r.recallMicro },
  { key: 'f1', name: 'F1', get: (r) => r.f1 },
  { key: 'cov', name: '覆盖率', get: (r) => r.coverage },
  { key: 'hal', name: '1 − 幻觉率', get: (r) => (r.hallucRate == null ? null : 1 - r.hallucRate) },
  { key: 'json', name: 'JSON 有效率', get: (r) => r.jsonValid },
  { key: 'lv', name: '级别准确率', get: (r) => r.levelAcc },
  { key: 'cat', name: '类别准确率', get: (r) => r.categoryAcc },
];
const radarMin = computed(() => {
  const vals = current.value.flatMap((r) => radarMetrics.map((m) => m.get(r))).filter((v): v is number => v != null);
  return vals.length ? Math.max(0, Math.floor((Math.min(...vals) - 0.05) * 10) / 10) : 0;
});
const radarOption = computed<EChartsOption>(() => {
  const t = readTokens();
  const obsidian = isObsidian.value;
  const palette = [t.brand, t.brand2, t.ok, t.gap, t.risk, t.text2];
  const list = current.value;
  const colorOf = (r: LlmEval, i: number) => (isChamp(r) ? t.brand : palette[(i % (palette.length - 1)) + 1]);
  return {
    legend: { bottom: 0, type: 'scroll', textStyle: { fontFamily: t.fontMono } },
    tooltip: { trigger: 'item', valueFormatter: (v: unknown) => `${v}%` },
    radar: {
      radius: '64%',
      center: ['50%', '46%'],
      indicator: radarMetrics.map((m) => ({ name: m.name, min: Math.round(radarMin.value * 100), max: 100 })),
      splitNumber: Math.round((1 - radarMin.value) * 10) > 6 ? Math.round((1 - radarMin.value) * 5) : Math.max(1, Math.round((1 - radarMin.value) * 10)),
      axisName: { color: t.text2, fontSize: 12 },
    },
    series: [
      {
        type: 'radar',
        data: list.map((r, i) => ({
          name: r.system,
          value: radarMetrics.map((m) => Math.round((m.get(r) ?? radarMin.value) * 1000) / 10),
          symbolSize: isChamp(r) ? 6 : 3,
          lineStyle: { color: colorOf(r, i), width: isChamp(r) ? 3 : 1.5, shadowBlur: obsidian ? 0 : isChamp(r) ? 14 : 0, shadowColor: alpha(t.brand, 0.7) },
          itemStyle: { color: colorOf(r, i) },
          areaStyle: { color: alpha(colorOf(r, i), isChamp(r) ? 0.22 : 0.05) },
        })),
      },
    ],
  } as EChartsOption;
});

// ---------------------------------------------------------------- 明细表
const pct = (v?: number | null) => formatPercent(v, 1);
const columns = computed<DataTableColumns<LlmEval>>(() => [
  {
    title: '#',
    key: 'rank',
    width: 44,
    fixed: 'left',
    render: (_r, i) => h('span', { class: `rank rank-${i + 1}` }, i + 1),
  },
  {
    title: '系统',
    key: 'system',
    width: 170,
    fixed: 'left',
    render: (r) =>
      h('span', { class: 'sys' }, [
        isChamp(r) ? h(Crown, { size: 14, class: 'sys__crown' }) : null,
        h('b', r.system),
        r.system === bestF1.value?.system && !isChamp(r) ? h('em', { class: 'sys__tag' }, 'F1 最高') : null,
      ]),
  },
  { title: 'Prompt', key: 'promptVersion', width: 140, ellipsis: { tooltip: true }, render: (r) => r.promptVersion ?? '—' },
  { title: '样本', key: 'nJobs', width: 60, align: 'right', render: (r) => formatNumber(r.nJobs) },
  { title: '精确率', key: 'precisionMicro', width: 74, align: 'right', render: (r) => pct(r.precisionMicro) },
  { title: '召回率', key: 'recallMicro', width: 74, align: 'right', render: (r) => pct(r.recallMicro) },
  {
    title: 'F1（95% CI）',
    key: 'f1',
    width: 164,
    align: 'right',
    render: (r) => h('span', [h('b', { class: 'f1' }, pct(r.f1)), h('small', { class: 'ci' }, ` ${pct(r.f1CiLow)}–${pct(r.f1CiHigh)}`)]),
  },
  { title: 'Macro-F1', key: 'macroF1', width: 84, align: 'right', render: (r) => pct(r.macroF1) },
  { title: '幻觉率', key: 'hallucRate', width: 70, align: 'right', render: (r) => pct(r.hallucRate) },
  { title: 'JSON 有效', key: 'jsonValid', width: 84, align: 'right', render: (r) => pct(r.jsonValid) },
  { title: '级别准确', key: 'levelAcc', width: 80, align: 'right', render: (r) => pct(r.levelAcc) },
  { title: '类别准确', key: 'categoryAcc', width: 80, align: 'right', render: (r) => pct(r.categoryAcc) },
  { title: '延迟 P50', key: 'latencyP50', width: 84, align: 'right', render: (r) => fmtMs(r.latencyP50) },
  { title: '延迟 P95', key: 'latencyP95', width: 84, align: 'right', render: (r) => fmtMs(r.latencyP95) },
  { title: '千条成本', key: 'costPer1k', width: 84, align: 'right', render: (r) => fmtCost(r.costPer1k) },
  {
    title: '综合分',
    key: 'compositeScore',
    width: 168,
    align: 'right',
    fixed: 'right',
    render: (r) =>
      r.compositeScore == null
        ? h('span', { class: 'score-baseline', title: '规则基线不参与综合排名，仅作单项指标对照' }, '基线对照 · 仅单项指标')
        : h('span', { class: 'score' }, [h('i', { style: { width: `${r.compositeScore * 100}%` } }), h('b', formatNumber(r.compositeScore, 3))]),
  },
]);
const rowClass = (r: LlmEval) => (isChamp(r) ? 'is-champ' : '');
</script>

<template>
  <div class="arena">
    <div class="arena__bar">
      <n-radio-group v-if="splitList.length" v-model:value="split" size="small">
        <n-radio-button v-for="s in splitList" :key="s" :value="s">{{ splitLabel(s) }}</n-radio-button>
      </n-radio-group>
      <span class="arena__meta">
        金标准 <b class="num">{{ nJobs ?? '—' }}</b> 条岗位 · F1 置信区间为按岗位 bootstrap 1,000 次 ·
        <n-tooltip placement="bottom" :style="{ maxWidth: '320px' }">
          <template #trigger><u tabindex="0">选型规则</u></template>
          F1 ≥ 0.80 为门槛；综合分 = 0.5·F1 + 0.2·(1 − 幻觉率) + 0.15·成本分 + 0.15·延迟分（成本、延迟在参赛的大模型系统间 min-max 归一；规则基线无综合分）。
        </n-tooltip>
      </span>
    </div>

    <div v-if="loading" class="arena__grid">
      <SkeletonBlock :height="260" radius="var(--radius-card)" />
      <SkeletonBlock :height="260" radius="var(--radius-card)" />
    </div>
    <EmptyState v-else-if="error" title="评测结果加载失败" :description="error" />
    <EmptyState v-else-if="!rows.length" title="还没有评测结果" description="运行 Azkaban jobinsight_llm_eval Flow 后，ads_llm_eval 回流到这里" />

    <template v-else>
      <!-- 冠军 + 排位 -->
      <div class="podium">
        <GlassCard v-if="champion" tone="gap" :glow="!isObsidian" padding="lg" class="champ">
          <div v-if="!isObsidian" class="champ__glow" aria-hidden="true" />
          <Crown class="champ__watermark" :size="140" :stroke-width="1.2" aria-hidden="true" />
          <p class="champ__eyebrow"><Crown :size="16" />综合冠军 · {{ splitLabel(split) }}</p>
          <h3 class="champ__name">{{ champion.system }}</h3>
          <p class="champ__sub">{{ [champion.model !== champion.system ? champion.model : '', champion.promptVersion].filter(Boolean).join(' · ') || '—' }}</p>
          <div class="champ__nums">
            <div>
              <span><Gauge :size="13" />综合分</span>
              <b class="num-cond"><CountUpNumber :value="champion.compositeScore" :decimals="3" /></b>
            </div>
            <div>
              <span><Target :size="13" />F1</span>
              <b class="num-cond"><CountUpNumber :value="champion.f1 == null ? null : champion.f1 * 100" :decimals="1" /><small>%</small></b>
              <em class="num">CI {{ pct(champion.f1CiLow) }} – {{ pct(champion.f1CiHigh) }}</em>
            </div>
            <div>
              <span><Timer :size="13" />延迟 P50</span>
              <b class="num-cond is-sm">{{ fmtMs(champion.latencyP50) }}</b>
            </div>
            <div>
              <span><Wallet :size="13" />千条成本</span>
              <b class="num-cond is-sm">{{ fmtCost(champion.costPer1k) }}</b>
            </div>
          </div>
        </GlassCard>

        <div class="ranks">
          <div v-for="({ row: r, rankNo }, i) in runnersUp" :key="r.system" class="rk" :style="{ animationDelay: `${i * 80}ms` }">
            <span class="rk__no" :class="rankNo != null ? 'num-cond' : 'is-baseline'">{{ rankNo != null ? `#${rankNo}` : '基线' }}</span>
            <div class="rk__body">
              <b>{{ r.system }}</b>
              <span v-if="r.compositeScore != null" class="rk__sub num">
                F1 {{ pct(r.f1) }} · 综合 {{ formatNumber(r.compositeScore, 3) }}
              </span>
              <span v-else class="rk__sub num">
                <span>F1 {{ pct(r.f1) }}</span>
                <span class="rk__baseline">规则基线 · 不参与综合排名</span>
              </span>
            </div>
            <span v-if="r.system === bestF1?.system" class="rk__tag"><Medal :size="12" />F1 最高</span>
            <span v-else-if="r.compositeScore != null && (r.f1 ?? 0) < f1Gate" class="rk__tag is-risk">未过门槛</span>
          </div>
        </div>
      </div>

      <div class="arena__grid">
        <GlassCard title="F1 与 95% 置信区间" subtitle="误差棒为 bootstrap 区间；虚线为 0.80 选型门槛">
          <BaseChart :option="f1Option" :height="Math.max(240, current.length * 56 + 60)" not-merge />
        </GlassCard>
        <GlassCard title="多指标雷达" :subtitle="`8 项指标，径向坐标从 ${Math.round(radarMin * 100)}% 起`">
          <BaseChart :option="radarOption" :height="Math.max(300, current.length * 56 + 60)" not-merge />
        </GlassCard>
      </div>

      <GlassCard title="明细" subtitle="延迟为单条请求耗时；千条成本 = 实测 token × 当期单价（元）">
        <n-data-table :columns="columns" :data="current" :row-key="(r: LlmEval) => r.system" :row-class-name="rowClass" :scroll-x="1582" :bordered="false" size="small" class="arena__table" />
      </GlassCard>
    </template>
  </div>
</template>

<style scoped>
.arena {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
.arena__bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
}
.arena__meta {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.arena__meta b { color: var(--text-1); }
.arena__meta u {
  text-decoration-style: dotted;
  cursor: help;
}
.arena__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr);
  gap: var(--gutter);
}
@media (max-width: 1100px) {
  .arena__grid,
  .podium { grid-template-columns: 1fr !important; }
}
.podium {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
  gap: var(--gutter);
}
.champ { overflow: hidden; }
.champ__watermark {
  position: absolute;
  right: 18px;
  top: 12px;
  color: var(--gap);
  opacity: 0.1;
  transform: rotate(12deg);
  pointer-events: none;
}
.champ__glow {
  position: absolute;
  right: -80px;
  top: -80px;
  width: 260px;
  height: 260px;
  border-radius: 50%;
  background: radial-gradient(circle, color-mix(in srgb, var(--gap) 18%, transparent), transparent 68%);
  pointer-events: none;
}
.champ__eyebrow {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: var(--fs-12);
  font-weight: 600;
  letter-spacing: 0.12em;
  color: var(--gap);
}
.champ__name {
  margin: 6px 0 0;
  font-family: var(--font-mono);
  font-size: var(--fs-40);
  font-weight: 700;
  line-height: 1.15;
  color: var(--text-1);
}
.champ__sub {
  margin: 2px 0 18px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.champ__nums {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
}
@media (max-width: 1280px) {
  .champ__nums {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.champ__nums div {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 24%, var(--line));
  background: var(--surface-sunken);
}
.champ__nums > div > span {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.champ__nums b {
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 1.1;
  color: var(--text-1);
}
.champ__nums b.is-sm { font-size: var(--fs-28); line-height: 1.45; }
.champ__nums b small { font-size: var(--fs-16); color: var(--text-2); }
.champ__nums em {
  font-size: var(--fs-12);
  font-style: normal;
  color: var(--text-2);
}
.ranks {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.rk {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 14px;
  padding: 12px 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--surface-1, var(--surface));
  animation: slide var(--dur-3) var(--ease) both;
}
@keyframes slide {
  from { opacity: 0; transform: translateX(12px); }
}
.rk__no {
  flex-shrink: 0;
  width: 40px;
  font-size: var(--fs-28);
  font-weight: 600;
  color: var(--text-3);
}
.rk__no.is-baseline {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 2px 0;
  border-radius: 6px;
  border: 1px solid var(--line-strong);
  background: var(--surface-2, var(--bg-2));
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: 0.04em;
  color: var(--text-2);
  white-space: nowrap;
}
.rk__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}
.rk__body b {
  font-family: var(--font-mono);
  color: var(--text-1);
}
.rk__sub {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.rk__baseline {
  display: inline-flex;
  align-items: center;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-2, var(--bg-2));
  font-family: var(--font-sans);
  font-size: var(--fs-12);
  line-height: 1.45;
  color: var(--text-2);
  white-space: nowrap;
}
.rk__tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand-2) 45%, transparent);
  color: var(--brand-2);
  font-size: var(--fs-12);
  white-space: nowrap;
}
.rk__tag.is-risk { border-color: color-mix(in srgb, var(--risk) 45%, transparent); color: var(--risk); }
.arena__table :deep(.n-data-table-td--fixed-left),
.arena__table :deep(.n-data-table-td--fixed-right),
.arena__table :deep(.n-data-table-th--fixed-left),
.arena__table :deep(.n-data-table-th--fixed-right) {
  background-color: var(--surface-1, var(--bg-1));
}
.arena__table :deep(.is-champ td) {
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-1, var(--bg-1))) !important;
}
.arena__table :deep(.sys) {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-family: var(--font-mono);
}
.arena__table :deep(.sys__crown) { color: var(--gap); }
.arena__table :deep(.sys__tag) {
  padding: 0 6px;
  border-radius: 999px;
  font-family: var(--font-sans);
  font-size: var(--fs-12);
  font-style: normal;
  color: var(--brand-2);
  border: 1px solid color-mix(in srgb, var(--brand-2) 45%, transparent);
}
.arena__table :deep(.rank) {
  display: inline-grid;
  place-items: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: var(--surface-2, var(--bg-2));
  font-family: var(--font-num);
  font-size: 12px;
  color: var(--text-2);
}
.arena__table :deep(.rank-1) { color: var(--bg-0); background: var(--gap); }
.arena__table :deep(.f1) { color: var(--text-1); }
.arena__table :deep(.ci) { color: var(--text-2); font-size: var(--fs-12); }
.arena__table :deep(.score-baseline) {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-2, var(--bg-2));
  font-family: var(--font-sans);
  font-size: var(--fs-12);
  line-height: 1.4;
  color: var(--text-2);
  white-space: nowrap;
}
.arena__table :deep(.score) {
  position: relative;
  display: inline-flex;
  justify-content: flex-end;
  min-width: 80px;
  padding-bottom: 4px;
}
.arena__table :deep(.score i) {
  position: absolute;
  right: 0;
  bottom: 0;
  height: 3px;
  border-radius: 2px;
  background: var(--grad-brand);
}
.arena__table :deep(.score b) { font-family: var(--font-num); color: var(--text-1); }

/* ========== Round 4: Obsidian Arena Overrides ========== */
html[data-theme='obsidian'] .champ__watermark {
  opacity: 0.04;
}
html[data-theme='obsidian'] .champ__glow {
  display: none;
}
html[data-theme='obsidian'] .arena__table :deep(.score i) {
  background: var(--brand);
}
</style>
