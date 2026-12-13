<script setup lang="ts">
/**
 * ECharts 统一封装（vue-echarts）：compass-dark 主题、autoresize、加载骨架、空状态、事件透传。
 * 用到 geo / map 系列时自动注册本地中国地图；用到 3D（geo3D、bar3D…）时自动动态导入 echarts-gl。
 *
 * Props：
 * - option      ECharts 配置（颜色、坐标轴、tooltip 等交给主题，页面只写数据与布局）
 * - height      数字为 px，字符串原样（如 '100%'），默认 320
 * - loading     显示骨架
 * - empty       显示空状态（页面判断无数据时传 true）
 * - emptyText / emptyDescription 空状态文案
 * - notMerge    setOption 是否不合并（切换维度、图形类型时传 true）
 * - group       联动分组名（echarts.connect）
 * - theme       主题名，默认 compass-dark
 * 事件：click(params)；其余 ECharts 事件可直接以 @xxx 监听（透传给 vue-echarts）。
 * 暴露：getInstance() 取 ECharts 实例（dispatchAction 等）。
 */
import { computed, ref, useAttrs, watch, type StyleValue } from 'vue';
import VChart from 'vue-echarts';
import type { EChartsOption } from 'echarts';
import type { ECElementEvent } from 'echarts/core';
import { ensureChinaMap, ensureEchartsGl, ensureEchartsTheme, optionNeedsGl, optionNeedsMap, setupEcharts } from '@/theme/echarts';
import { themeMode } from '@/theme/mode';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';

setupEcharts();
defineOptions({ inheritAttrs: false });

const props = withDefaults(
  defineProps<{
    option: EChartsOption;
    height?: number | string;
    loading?: boolean;
    empty?: boolean;
    emptyText?: string;
    emptyDescription?: string;
    notMerge?: boolean;
    group?: string;
    theme?: string;
  }>(),
  {
    height: 320,
    loading: false,
    empty: false,
    emptyText: '暂无数据',
    emptyDescription: '',
    notMerge: false,
    group: undefined,
    theme: undefined,
  },
);
const emit = defineEmits<{ click: [params: ECElementEvent] }>();

const attrs = useAttrs();
const chartAttrs = computed(() => {
  const { class: _c, style: _s, ...rest } = attrs;
  return rest;
});

const chart = ref<InstanceType<typeof VChart> | null>(null);
const resourcesReady = ref(false);
const resourceError = ref('');

// 地图 / echarts-gl 按需加载，准备好之前不渲染图表
watch(
  () => props.option,
  async (opt) => {
    const o = opt as Record<string, unknown>;
    const tasks: Promise<void>[] = [];
    if (optionNeedsMap(o)) tasks.push(ensureChinaMap());
    if (optionNeedsGl(o)) tasks.push(ensureEchartsGl());
    if (!tasks.length) {
      resourcesReady.value = true;
      return;
    }
    try {
      await Promise.all(tasks);
      resourcesReady.value = true;
    } catch (e) {
      resourceError.value = e instanceof Error ? e.message : String(e);
    }
  },
  { immediate: true },
);

const boxStyle = computed(() => [{ height: typeof props.height === 'number' ? `${props.height}px` : props.height }, attrs.style as StyleValue]);
const updateOptions = computed(() => ({ notMerge: props.notMerge }));
const resolvedTheme = computed(() => props.theme ?? ensureEchartsTheme(themeMode.value));

defineExpose({ getInstance: () => chart.value?.chart });
</script>

<template>
  <div class="base-chart" :class="attrs.class" :style="boxStyle">
    <EmptyState v-if="empty && !loading" compact :title="emptyText" :description="emptyDescription" class="h-full" />
    <EmptyState v-else-if="resourceError" compact title="图表资源加载失败" :description="resourceError" class="h-full" />
    <div v-else-if="loading || !resourcesReady" class="base-chart__skeleton">
      <SkeletonBlock height="100%" radius="var(--radius-ctl)" />
    </div>
    <v-chart
      v-else
      ref="chart"
      v-bind="chartAttrs"
      class="base-chart__canvas"
      :option="option"
      :theme="resolvedTheme"
      :group="group"
      :update-options="updateOptions"
      autoresize
      @click="(p: ECElementEvent) => emit('click', p)"
    />
  </div>
</template>

<style scoped>
.base-chart {
  position: relative;
  width: 100%;
  min-width: 0;
}
.base-chart__canvas {
  width: 100%;
  height: 100%;
}
.base-chart__skeleton {
  height: 100%;
  padding: 4px;
}
</style>
