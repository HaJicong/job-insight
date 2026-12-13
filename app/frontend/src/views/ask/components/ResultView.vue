<script setup lang="ts">
/**
 * 查询结果展示：按后端图表建议自动出图（bar / line / pie / heatmap / number / table），图与表可切换。
 * Props：columns、rows、chart；animate 首次出现时的入场（新回答为 true）
 */
import { computed, ref } from 'vue';
import { NDataTable, type DataTableColumns } from 'naive-ui';
import { BarChart3, Table2 } from 'lucide-vue-next';
import type { ECElementEvent } from 'echarts/core';
import type { AgentChart, AgentDrilldown } from '@/api/types';
import BaseChart from '@/components/charts/BaseChart.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import { buildChartOption, chartTypeLabel, formatCell, isKpiRow, isNum, isRatioColumn } from '../chartOption';

const props = withDefaults(
  defineProps<{
    columns: string[];
    rows: unknown[][];
    chart?: AgentChart | null;
    drilldown?: AgentDrilldown | null;
    animate?: boolean;
  }>(),
  {
    chart: null,
    drilldown: null,
    animate: false,
  },
);
const emit = defineEmits<{ drill: [rowIndex: number] }>();

const chartSpec = computed<AgentChart>(() => props.chart ?? { type: 'table' });
const kpi = computed(() => isKpiRow(props.columns, props.rows));
const option = computed(() => buildChartOption(props.columns, props.rows, chartSpec.value));
/** 能画的：有 ECharts 配置，或单行数值（大数字） */
const hasVisual = computed(() => Boolean(option.value) || kpi.value);
const mode = ref<'chart' | 'table'>('chart');
const showChart = computed(() => hasVisual.value && mode.value === 'chart');

const ratioCols = computed(() => props.columns.map((c, i) => isRatioColumn(c, props.rows, i)));
const typeLabel = computed(() => (kpi.value && chartSpec.value.type === 'table' ? '指标' : chartTypeLabel[chartSpec.value.type]));
const chartHeight = computed(() => {
  if (chartSpec.value.type === 'heatmap') return 340;
  const n = props.rows.length;
  return chartSpec.value.type === 'bar' && n > 10 ? Math.min(Math.max(n * 24 + 40, 280), 520) : 300;
});

const tableColumns = computed<DataTableColumns<Record<string, unknown>>>(() =>
  props.columns.map((c, i) => ({
    title: c,
    key: `c${i}`,
    ellipsis: { tooltip: true },
    align: props.rows.some((r) => isNum(r[i])) ? 'right' : 'left',
    sorter: (a, b) => {
      const x = a[`c${i}`];
      const y = b[`c${i}`];
      if (isNum(x) && isNum(y)) return x - y;
      return String(x ?? '').localeCompare(String(y ?? ''), 'zh-CN');
    },
    render: (row) => formatCell(row[`c${i}`], ratioCols.value[i]),
  })),
);
const tableData = computed(() => props.rows.map((r, k) => Object.fromEntries([['__k', k], ...r.map((v, i) => [`c${i}`, v])])));

const isHorizontalBar = computed(() => {
  if (chartSpec.value.type !== 'bar' || !option.value) return false;
  const yAxis = (option.value as { yAxis?: { type?: string } }).yAxis;
  return !Array.isArray(yAxis) && yAxis?.type === 'category';
});

function rowProps(row: Record<string, unknown>) {
  if (!props.drilldown) return {};
  return {
    class: 'is-drillable-row',
    onClick: () => {
      const idx = Number(row.__k);
      if (Number.isInteger(idx) && idx >= 0 && idx < props.rows.length) {
        emit('drill', idx);
      }
    },
  };
}

function onChartClick(params: ECElementEvent) {
  if (!props.drilldown || typeof params.dataIndex !== 'number') return;
  const rawIdx = params.dataIndex;
  const rowIdx = isHorizontalBar.value ? props.rows.length - 1 - rawIdx : rawIdx;
  if (rowIdx >= 0 && rowIdx < props.rows.length) {
    emit('drill', rowIdx);
  }
}
</script>

<template>
  <div class="result" :class="{ 'is-animate': animate }">
    <div class="result__bar">
      <div class="result__bar-left">
        <span class="result__meta">
          <b class="num">{{ rows.length }}</b> 行 · {{ columns.length }} 列
          <template v-if="hasVisual"> · 建议{{ typeLabel }}</template>
        </span>
        <span v-if="drilldown" class="result__drill-hint">
          <i aria-hidden="true" />
          点击行或柱形可下钻查看原始岗位
        </span>
      </div>
      <div v-if="hasVisual" class="seg" role="tablist" aria-label="结果展示方式">
        <button type="button" role="tab" :aria-selected="mode === 'chart'" :class="{ 'is-on': mode === 'chart' }" @click="mode = 'chart'">
          <BarChart3 :size="13" />图表
        </button>
        <button type="button" role="tab" :aria-selected="mode === 'table'" :class="{ 'is-on': mode === 'table' }" @click="mode = 'table'">
          <Table2 :size="13" />表格
        </button>
      </div>
    </div>

    <template v-if="showChart">
      <!-- 单行数值：大数字 -->
      <div v-if="kpi" class="kpis" :style="{ '--n': columns.length }">
        <div v-for="(c, i) in columns" :key="c" class="kpis__item">
          <span class="kpis__label">{{ c }}</span>
          <span class="kpis__value">
            <CountUpNumber
              :value="isNum(rows[0][i]) ? (rows[0][i] as number) : null"
              :decimals="ratioCols[i] ? 1 : Number.isInteger(rows[0][i]) ? 0 : 2"
              :format="ratioCols[i] ? (v: number) => (v * 100).toFixed(1) : undefined"
            />
            <small v-if="ratioCols[i]">%</small>
          </span>
        </div>
      </div>
      <BaseChart
        v-else-if="option"
        :option="option"
        :height="chartHeight"
        not-merge
        class="result__chart"
        :class="{ 'is-drillable': Boolean(drilldown) }"
        @click="onChartClick"
      />
    </template>

    <n-data-table
      v-else
      size="small"
      :columns="tableColumns"
      :data="tableData"
      :row-key="(r: Record<string, unknown>) => r.__k as number"
      :row-props="rowProps"
      :max-height="320"
      :pagination="rows.length > 10 ? { pageSize: 10, simple: true } : false"
      :bordered="false"
      class="result__table"
    />
  </div>
</template>

<style scoped>
.result {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.result.is-animate {
  animation: result-in var(--dur-3) var(--ease) both;
  animation-delay: 240ms;
}
@keyframes result-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
}
.result__bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}
.result__bar-left {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  min-width: 0;
}
.result__meta {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.result__meta b { color: var(--text-1); font-weight: 600; }
.result__drill-hint {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 30%, var(--line));
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 10%, var(--surface-sunken)));
  font-size: 11px;
  color: var(--text-2);
  white-space: nowrap;
}
.result__drill-hint i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  flex-shrink: 0;
}
.seg {
  display: inline-flex;
  padding: 2px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-sunken);
}
.seg button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: none;
  color: var(--text-3);
  font-size: var(--fs-12);
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.seg button:hover { color: var(--text-1); }
.seg button.is-on {
  color: var(--text-on-brand);
  background: var(--grad-brand);
}
.kpis {
  display: grid;
  grid-template-columns: repeat(var(--n), minmax(0, 1fr));
  gap: 12px;
}
.kpis__item {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 16px 18px;
  border: 1px solid color-mix(in srgb, var(--brand) 26%, var(--line));
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  overflow: hidden;
}
.kpis__label {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.kpis__value {
  display: flex;
  align-items: baseline;
  gap: 4px;
  font-family: var(--font-num-cond);
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 1.1;
  color: var(--text-1);
  text-shadow: var(--text-glow);
}
.kpis__value small {
  font-size: var(--fs-16);
  color: var(--text-2);
}
.result__table :deep(.n-data-table-th) { white-space: nowrap; }
.result__table :deep(.is-drillable-row) {
  cursor: pointer;
}
.result__table :deep(.is-drillable-row td) {
  transition: background-color var(--dur-1) var(--ease);
}
.result__table :deep(.is-drillable-row:hover td) {
  background-color: color-mix(in srgb, var(--brand) 9%, var(--surface-2, var(--surface-hover))) !important;
}
</style>
