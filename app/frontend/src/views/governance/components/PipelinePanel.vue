<script setup lang="ts">
/**
 * 调度与质量（S7 tab 5）：getPipeline 的运行日志 → 主 Flow DAG（按 dt 着色）与最近几个 dt 的节点耗时甘特图；
 * 回流批次表 + 最新批次各表行数；getQuality 的 DQ 断言（按层分组，未通过置顶）。
 */
import { computed, onMounted, ref } from 'vue';
import { NButton, NTag } from 'naive-ui';
import { Activity, CalendarClock, CheckCircle2, Clock3, DatabaseZap, RefreshCw, ShieldCheck } from 'lucide-vue-next';
import type { EChartsOption } from 'echarts';
import GlassCard from '@/components/common/GlassCard.vue';
import KpiTile from '@/components/common/KpiTile.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import { getPipeline, getQuality } from '@/api/admin';
import type { PipelineResult, QualityResult } from '@/api/types';
import { alpha, readTokens } from '@/theme/cssVar';
import { isObsidian } from '@/theme/mode';
import { formatDateTime, formatNumber } from '@/utils/format';
import { escapeHtml } from '@/utils/escape';
import FlowDag from './FlowDag.vue';
import QualityTable from './QualityTable.vue';
import { mainFlow, stateText, summarizeRuns, topoOrder, type NodeRun } from '../flow';

const pipeline = ref<PipelineResult | null>(null);
const quality = ref<QualityResult | null>(null);
const errors = ref({ pipeline: '', quality: '' });
const loading = ref(true);
const dt = ref('');

async function load() {
  loading.value = true;
  const [p, q] = await Promise.allSettled([getPipeline(180), getQuality()]);
  pipeline.value = p.status === 'fulfilled' ? p.value : null;
  quality.value = q.status === 'fulfilled' ? q.value : null;
  errors.value = { pipeline: p.status === 'rejected' ? (p.reason as Error).message : '', quality: q.status === 'rejected' ? (q.reason as Error).message : '' };
  if (!dts.value.includes(dt.value)) dt.value = dts.value[0] ?? '';
  loading.value = false;
}
onMounted(load);

const byDt = computed(() => summarizeRuns(pipeline.value?.runs ?? []));
const dts = computed(() => [...byDt.value.keys()].sort().reverse());
const nodes = computed(() => byDt.value.get(dt.value) ?? new Map<string, NodeRun>());

const counts = computed(() => {
  const c = { done: 0, fail: 0, running: 0, skip: 0 };
  nodes.value.forEach((r) => {
    if (r.state in c) c[r.state as keyof typeof c] += 1;
  });
  return c;
});
const span = (m: Map<string, NodeRun>) => {
  const starts = [...m.values()].map((r) => r.start).filter((v): v is number => v != null);
  const ends = [...m.values()].map((r) => r.end ?? (r.state === 'running' ? Date.now() : undefined)).filter((v): v is number => v != null);
  return starts.length && ends.length ? { from: Math.min(...starts), to: Math.max(...ends) } : null;
};
const totalMin = computed(() => {
  const s = span(nodes.value);
  return s ? (s.to - s.from) / 60000 : null;
});
const dq = computed(() => {
  const list = quality.value?.checks ?? [];
  return {
    total: list.length,
    pass: list.filter((c) => c.passed === 1).length,
    warn: list.filter((c) => c.passed !== 1 && c.severity !== 'block').length,
    block: list.filter((c) => c.passed !== 1 && c.severity === 'block').length,
  };
});
const latestBatch = computed(() => pipeline.value?.batches[0] ?? null);
const modeType = (m?: string) => (m === 'demo' ? 'warning' : m === 'empty' ? 'default' : 'info');

// ---------------------------------------------------------------- 甘特图
const ganttDts = computed(() => dts.value.slice(0, 3));
const ganttOption = computed<EChartsOption>(() => {
  const t = readTokens();
  const obsidian = isObsidian.value;
  const cats = [...topoOrder].reverse();
  const colors = [t.brand, t.brand2, t.text3];
  const n = ganttDts.value.length;
  return {
    legend: { top: 0, right: 0, data: ganttDts.value },
    grid: { left: 8, right: 44, top: 32, bottom: 8, containLabel: true },
    tooltip: {
      formatter: (p: unknown) => {
        const v = (p as { value: [number, number, number, string, string]; seriesName: string }).value;
        return `<b>${escapeHtml(cats[v[0]])}</b> · ${escapeHtml((p as { seriesName: string }).seriesName)}<br/>第 ${v[1].toFixed(1)} 分钟开始，耗时 ${(v[2] - v[1]).toFixed(1)} 分钟<br/>${escapeHtml(stateText[v[3] as keyof typeof stateText])}${v[4] ? ` · ${escapeHtml(v[4])}` : ''}`;
      },
    },
    xAxis: { type: 'value', name: '分钟', min: 0, axisLabel: { formatter: (v: number) => `${v}` } },
    yAxis: { type: 'category', data: cats, axisLabel: { color: t.text2, fontFamily: t.fontMono, fontSize: 11 }, splitLine: { show: true, lineStyle: { color: t.line, type: 'dashed' } } },
    series: ganttDts.value.map((d, si) => {
      const m = byDt.value.get(d) ?? new Map<string, NodeRun>();
      const s = span(m);
      const data = s
        ? [...m.entries()]
            .filter(([, r]) => r.start != null)
            .map(([name, r]) => [cats.indexOf(name), (r.start! - s.from) / 60000, ((r.end ?? Date.now()) - s.from) / 60000, r.state, r.detail ?? ''])
        : [];
      return {
        name: d,
        type: 'custom' as const,
        itemStyle: { color: colors[si] },
        encode: { x: [1, 2], y: 0 },
        data,
        renderItem: (params: { seriesIndex: number }, api: { value: (i: number) => unknown; coord: (v: unknown[]) => number[]; size: (v: number[]) => number[] }) => {
          const y = api.value(0) as number;
          const a = api.coord([api.value(1), y]);
          const b = api.coord([api.value(2), y]);
          const band = api.size([0, 1])[1];
          const h = Math.max(3, (band * 0.72) / n - 1);
          const top = a[1] - (band * 0.72) / 2 + params.seriesIndex * (h + 1);
          const state = api.value(3) as string;
          const c = state === 'fail' ? t.risk : state === 'running' ? t.ok : colors[params.seriesIndex];
          return {
            type: 'rect',
            shape: { x: a[0], y: top, width: Math.max(b[0] - a[0], 2), height: h, r: 2 },
            style: { fill: alpha(c, si === 0 ? 0.95 : 0.55), shadowBlur: obsidian ? 0 : si === 0 ? 8 : 0, shadowColor: alpha(c, 0.5) },
          };
        },
      };
    }),
  } as EChartsOption;
});
const ganttHeight = computed(() => mainFlow.length * 20 + 70);

const tablesSorted = computed(() => [...(quality.value?.tables ?? [])].sort((a, b) => b.rowCount - a.rowCount));
const maxRows = computed(() => Math.max(1, ...tablesSorted.value.map((x) => x.rowCount)));
</script>

<template>
  <div class="pipe">
    <GlassCard padding="md">
      <div class="pipe__kpis">
        <div class="dtkpi">
          <span class="dtkpi__label"><i><CalendarClock :size="16" :stroke-width="1.8" /></i>调度批次 dt</span>
          <div class="dtkpi__value">
            <SkeletonBlock v-if="loading" :width="120" :height="36" />
            <span v-else class="dtkpi__val num-cond">{{ dt || '—' }}</span>
          </div>
          <div class="dtkpi__bar" aria-hidden="true"><i /></div>
          <span class="dtkpi__sub">共 {{ dts.length }} 个调度批次 dt</span>
        </div>
        <KpiTile label="主 Flow 节点就绪" :icon="CheckCircle2" tone="ok" :value="loading ? null : counts.done + counts.skip" :unit="`/ ${mainFlow.length}`" :loading="loading" :hint="counts.skip ? `完成 ${counts.done} · 按配置跳过 ${counts.skip}` : '按所选 dt 的 pipeline_run_log 最后一个事件判定'">
          <template v-if="counts.skip" #footer>
            <span class="pipe__dq">完成 <b class="text-ok">{{ counts.done }}</b> · 按配置跳过 <b>{{ counts.skip }}</b></span>
          </template>
        </KpiTile>
        <KpiTile label="主 Flow 总耗时" :icon="Clock3" tone="violet" :value="totalMin" :decimals="1" unit="分钟" :loading="loading" hint="最早 start 到最晚 done / fail" />
        <KpiTile label="DQ 断言通过" :icon="ShieldCheck" :tone="dq.block ? 'risk' : dq.warn ? 'gap' : 'ok'" :value="loading ? null : dq.pass" :unit="`/ ${dq.total}`" :loading="loading">
          <template #footer>
            <span class="pipe__dq">告警 <b class="text-gap">{{ dq.warn }}</b> · 阻断 <b class="text-risk">{{ dq.block }}</b></span>
          </template>
        </KpiTile>
        <KpiTile label="最新回流" :icon="DatabaseZap" tone="gap" :value="latestBatch?.tables ?? null" unit="张表" :loading="loading">
          <template #footer>
            <n-tag v-if="latestBatch" size="small" :type="modeType(latestBatch.exportMode)" :bordered="false">{{ latestBatch.exportMode }}</n-tag>
            <span class="num">{{ formatDateTime(latestBatch?.finishedAt) }}</span>
          </template>
        </KpiTile>
      </div>
    </GlassCard>

    <GlassCard padding="md" title="主 Flow 调度 DAG" subtitle="azkaban/jobinsight_main.flow · 22 个节点 · 按所选 dt 的运行日志着色">
      <template #extra>
        <div class="pipe__dts">
          <button v-for="d in dts" :key="d" type="button" class="dt-chip num" :class="{ 'is-on': d === dt }" @click="dt = d">{{ d }}</button>
          <n-button size="small" quaternary :loading="loading" aria-label="刷新" @click="load"><template #icon><RefreshCw :size="14" /></template></n-button>
        </div>
      </template>
      <SkeletonBlock v-if="loading" :height="340" radius="var(--radius-ctl)" />
      <EmptyState v-else-if="errors.pipeline" compact title="运行日志加载失败" :description="errors.pipeline" />
      <template v-else>
        <FlowDag :nodes="nodes" />
        <div class="legend">
          <span class="is-done">完成</span>
          <span class="is-running">运行中</span>
          <span class="is-fail">失败</span>
          <span class="is-skip">跳过</span>
          <span class="is-idle">未运行</span>
          <em v-if="!dts.length">暂无主 Flow 运行日志（report_and_refresh 节点同步 pipeline_run_log）</em>
        </div>
      </template>
    </GlassCard>

    <div class="pipe__grid">
      <GlassCard padding="md" title="节点耗时甘特图" :subtitle="`最近 ${ganttDts.length} 个 dt，横轴为相对该批次开始的分钟`">
        <template #extra><Activity :size="16" class="text-brand" /></template>
        <BaseChart :option="ganttOption" :height="ganttHeight" :loading="loading" :empty="!loading && !ganttDts.length" empty-text="暂无运行日志" not-merge />
      </GlassCard>

      <div class="pipe__side">
        <GlassCard padding="md" title="回流批次" subtitle="ads_sync_batch：export_mariadb 写入">
          <SkeletonBlock v-if="loading" :height="80" />
          <EmptyState v-else-if="!pipeline?.batches.length" compact title="暂无回流批次" />
          <div v-else class="mini-wrap">
            <table class="mini">
              <thead>
                <tr><th>批次</th><th>dt</th><th>模式</th><th class="r">表数</th><th class="r">完成时间</th></tr>
              </thead>
              <tbody>
                <tr v-for="b in pipeline.batches" :key="b.batchId">
                  <td><code>{{ b.batchId }}</code></td>
                  <td class="num">{{ b.dt }}</td>
                  <td><n-tag size="small" :type="modeType(b.exportMode)" :bordered="false">{{ b.exportMode }}</n-tag></td>
                  <td class="r num">{{ b.tables }}</td>
                  <td class="r num">{{ formatDateTime(b.finishedAt) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </GlassCard>

        <GlassCard padding="md" title="最新批次各表行数" :subtitle="`${tablesSorted.length} 张回流表`" class="pipe__tables">
          <SkeletonBlock v-if="loading" :lines="6" />
          <EmptyState v-else-if="errors.quality" compact title="加载失败" :description="errors.quality" />
          <ul v-else class="tbls">
            <li v-for="x in tablesSorted" :key="x.tableName">
              <code :title="x.tableName">{{ x.tableName }}</code>
              <span class="tbls__bar"><i :style="{ width: `${Math.max(2, (Math.log10(x.rowCount + 1) / Math.log10(maxRows + 1)) * 100)}%` }" /></span>
              <b class="num">{{ formatNumber(x.rowCount) }}</b>
            </li>
          </ul>
        </GlassCard>
      </div>
    </div>

    <GlassCard padding="md" title="数据质量断言" subtitle="ads_data_quality：dq_check 节点产出；block 级不通过即 Flow 失败，warn 级只告警">
      <template #extra>
        <span class="pipe__dq">
          <b class="text-ok num">{{ dq.pass }}</b> 通过 · <b class="text-gap num">{{ dq.warn }}</b> 告警 · <b class="text-risk num">{{ dq.block }}</b> 阻断
        </span>
      </template>
      <SkeletonBlock v-if="loading" :lines="8" />
      <EmptyState v-else-if="errors.quality" compact title="质量断言加载失败" :description="errors.quality" />
      <EmptyState v-else-if="!quality?.checks.length" compact title="暂无质量断言" />
      <QualityTable v-else :checks="quality.checks" />
    </GlassCard>
  </div>
</template>

<style scoped>
.pipe {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
.pipe__kpis {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 20px;
}
@media (max-width: 1100px) {
  .pipe__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
.dtkpi {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.dtkpi__label {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  letter-spacing: 0.04em;
  color: var(--text-2);
}
.dtkpi__label i {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 8px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 30%, transparent);
}
.dtkpi__value {
  display: flex;
  align-items: baseline;
  min-height: 36px;
}
.dtkpi__val {
  font-family: var(--font-num-cond);
  font-size: 32px;
  font-weight: 700;
  letter-spacing: 0.02em;
  line-height: 1.1;
  color: var(--text-1);
  white-space: nowrap;
  text-shadow: 0 0 18px color-mix(in srgb, var(--brand) 35%, transparent);
}
.dtkpi__bar {
  height: 2px;
  width: 100%;
  max-width: 96px;
  border-radius: 999px;
  background: rgba(130, 175, 255, 0.14);
  overflow: hidden;
}
.dtkpi__bar i {
  display: block;
  width: 56%;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--brand), transparent);
}
.dtkpi__sub {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.pipe__dq {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.pipe__dts {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.dt-chip {
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
}
.dt-chip.is-on {
  border-color: var(--brand);
  color: var(--brand);
  box-shadow: 0 0 12px color-mix(in srgb, var(--brand) 35%, transparent);
}
.legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  margin-top: 12px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.legend span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.legend span::before {
  content: '';
  width: 14px;
  height: 8px;
  border-radius: 3px;
  border: 1px solid var(--c);
  background: color-mix(in srgb, var(--c) 25%, transparent);
}
.legend .is-done { --c: var(--ok); }
.legend .is-running { --c: var(--brand); }
.legend .is-fail { --c: var(--risk); }
.legend .is-skip { --c: var(--text-3); }
.legend .is-idle { --c: var(--line-strong); }
.legend em { font-style: normal; color: var(--gap); }
.pipe__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: var(--gutter);
  align-items: start;
}
@media (max-width: 1100px) {
  .pipe__grid { grid-template-columns: 1fr; }
}
.pipe__side {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
code {
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--text-1);
}
.mini-wrap {
  overflow-x: auto;
}
.mini {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--fs-12);
}
.mini th,
.mini td {
  white-space: nowrap;
}
.mini th {
  padding: 6px 8px;
  border-bottom: 1px solid var(--line);
  font-weight: 400;
  text-align: left;
  color: var(--text-3);
}
.mini td {
  padding: 8px;
  border-bottom: 1px solid var(--line);
  color: var(--text-2);
}
.mini .r { text-align: right; }
.tbls {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 300px;
  margin: 0;
  padding: 0 4px 0 0;
  overflow-y: auto;
  list-style: none;
}
.tbls li {
  display: grid;
  grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr) 64px;
  gap: 10px;
  align-items: center;
  font-size: var(--fs-12);
}
.tbls code {
  overflow: hidden;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tbls__bar {
  height: 4px;
  border-radius: 2px;
  background: rgba(120, 160, 255, 0.08);
}
.tbls__bar i {
  display: block;
  height: 100%;
  border-radius: 2px;
  background: var(--grad-brand);
}
.tbls b {
  font-weight: 600;
  text-align: right;
  color: var(--text-1);
}

/* ========== Round 4: Obsidian Pipeline Overrides ========== */
html[data-theme='obsidian'] .dtkpi__label i {
  width: 24px;
  height: 24px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.04);
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.09);
}
html[data-theme='obsidian'] .dtkpi__val {
  font-size: 36px;
  letter-spacing: -0.01em;
  font-variant-numeric: tabular-nums;
  text-shadow: none;
}
html[data-theme='obsidian'] .dtkpi__bar {
  max-width: 100%;
  height: 1px;
  background: rgba(255, 255, 255, 0.07);
}
html[data-theme='obsidian'] .dtkpi__bar i {
  width: 28px;
  background: color-mix(in srgb, var(--brand) 75%, transparent);
}
html[data-theme='obsidian'] .dt-chip.is-on {
  background: var(--brand-soft);
  box-shadow: none;
}
html[data-theme='obsidian'] .tbls__bar {
  background: var(--surface-sunken);
}
html[data-theme='obsidian'] .tbls__bar i {
  background: var(--brand);
}
</style>
