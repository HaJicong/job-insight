<script setup lang="ts">
import { computed } from 'vue';
import VChart from 'vue-echarts';
import type { EChartsOption } from 'echarts';
import { use } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';
import {
  BarChart,
  BoxplotChart,
  FunnelChart,
  GaugeChart,
  GraphChart,
  HeatmapChart,
  LineChart,
  ParallelChart,
  PictorialBarChart,
  PieChart,
  RadarChart,
  SankeyChart,
  ScatterChart,
  SunburstChart,
  TreemapChart,
} from 'echarts/charts';
import { GraphicComponent, GridComponent, LegendComponent, ParallelComponent, RadarComponent, TitleComponent, TooltipComponent, VisualMapComponent } from 'echarts/components';
import EmptyState from '@/components/common/EmptyState.vue';

use([
  CanvasRenderer,
  BarChart,
  BoxplotChart,
  LineChart,
  PieChart,
  RadarChart,
  ParallelChart,
  GraphChart,
  HeatmapChart,
  ScatterChart,
  TreemapChart,
  SankeyChart,
  SunburstChart,
  FunnelChart,
  GaugeChart,
  PictorialBarChart,
  GridComponent,
  LegendComponent,
  ParallelComponent,
  RadarComponent,
  TitleComponent,
  TooltipComponent,
  VisualMapComponent,
  GraphicComponent,
]);

const props = withDefaults(
  defineProps<{
    option: EChartsOption;
    loading?: boolean;
    height?: number;
    empty?: boolean;
  }>(),
  {
    loading: false,
    height: 320,
    empty: false,
  },
);

const chartStyle = computed(() => ({ height: `${props.height}px`, width: '100%' }));
</script>

<template>
  <div class="relative w-full">
    <EmptyState v-if="empty" />
    <v-chart v-else autoresize :option="option" :loading="loading" :style="chartStyle" />
  </div>
</template>
