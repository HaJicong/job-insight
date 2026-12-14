<script setup lang="ts">
/**
 * ECharts 统一封装（vue-echarts）：compass-dark / compass-obsidian 主题、autoresize、加载骨架覆盖层、空状态、事件透传。
 * 按需加载本地中国地图、echarts-gl、词云与特种图表模块；使用 manual-update 消除深层 watch 开销。
 *
 * Props：
 * - option      ECharts 配置（颜色、坐标轴、tooltip 等交给主题，页面只写数据与布局）
 * - height      数字为 px，字符串原样（如 '100%'），默认 320
 * - loading     显示骨架覆盖层（已挂载图表保留 DOM 实例不销毁重建）
 * - empty       显示空状态（页面判断无数据时传 true）
 * - emptyText / emptyDescription 空状态文案
 * - notMerge    setOption 是否不合并（切换维度、图形类型时传 true）
 * - group       联动分组名（echarts.connect）
 * - theme       主题名，默认跟随 themeMode
 * - initOptions 透传给 echarts.init 的初始化选项（如 devicePixelRatio）
 * 事件：click(params)；其余 ECharts 事件可直接以 @xxx 监听（透传给 vue-echarts）。
 * 暴露：getInstance() 取 ECharts 实例（dispatchAction 等）。
 */
import { computed, nextTick, ref, shallowRef, useAttrs, watch, type StyleValue } from 'vue';
import VChart from 'vue-echarts';
import type { EChartsOption } from 'echarts';
import type { ECElementEvent, EChartsInitOpts } from 'echarts/core';
import {
  ensureChartTypesForOption,
  ensureChinaMap,
  ensureEchartsGl,
  ensureEchartsTheme,
  hasChinaMap,
  hasEchartsGl,
  optionHasPendingChartTypes,
  optionNeedsGl,
  optionNeedsMap,
  setupEcharts,
} from '@/theme/echarts';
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
    initOptions?: EChartsInitOpts | Record<string, unknown>;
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
    initOptions: undefined,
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
const readyOption = shallowRef<EChartsOption | null>(null);
let loadSeq = 0;

// 地图 / echarts-gl / 词云 / 特种图表按需加载，准备好之前不调用 setOption
watch(
  () => props.option,
  async (opt) => {
    const seq = ++loadSeq;
    const o = (opt ?? {}) as Record<string, unknown>;
    const tasks: Promise<void>[] = [];
    if (optionNeedsMap(o) && !hasChinaMap()) tasks.push(ensureChinaMap());
    if (optionNeedsGl(o) && !hasEchartsGl()) tasks.push(ensureEchartsGl());
    if (optionHasPendingChartTypes(o)) tasks.push(ensureChartTypesForOption(o));
    if (!tasks.length) {
      resourceError.value = '';
      readyOption.value = opt;
      resourcesReady.value = true;
      return;
    }
    resourcesReady.value = false;
    try {
      await Promise.all(tasks);
      if (seq !== loadSeq) return;
      resourceError.value = '';
      readyOption.value = opt;
      resourcesReady.value = true;
    } catch (e) {
      if (seq !== loadSeq) return;
      resourceError.value = e instanceof Error ? e.message : String(e);
    }
  },
  { immediate: true },
);

const boxStyle = computed(() => [{ height: typeof props.height === 'number' ? `${props.height}px` : props.height }, attrs.style as StyleValue]);
const updateOptions = computed(() => ({ notMerge: props.notMerge }));
const resolvedTheme = computed(() => props.theme ?? ensureEchartsTheme(themeMode.value));
const resolvedInitOptions = computed(() => props.initOptions as EChartsInitOpts | undefined);

const showEmpty = computed(() => props.empty && !props.loading);
const showError = computed(() => !showEmpty.value && Boolean(resourceError.value));
const mountedOnce = ref(false);

watch(
  [resourcesReady, () => props.loading, showEmpty, showError],
  ([ready, loading, isEmpty, isError]) => {
    if (isEmpty || isError) {
      mountedOnce.value = false;
    } else if (ready && !loading) {
      mountedOnce.value = true;
    }
  },
  { immediate: true },
);

const showChart = computed(() => !showEmpty.value && !showError.value && mountedOnce.value);

let lastChart: InstanceType<typeof VChart> | null = null;
let lastTheme = '';
let lastInitSig = '';

watch(
  [chart, readyOption, resourcesReady, resolvedTheme, resolvedInitOptions],
  ([inst, opt, ready, theme, initOpts]) => {
    if (!inst) {
      lastChart = null;
      return;
    }
    if (!ready || !opt) return;
    const initSig = initOpts ? JSON.stringify(initOpts) : '';
    const isFreshOrReinit = inst !== lastChart || theme !== lastTheme || initSig !== lastInitSig;
    lastChart = inst;
    lastTheme = theme;
    lastInitSig = initSig;
    if (isFreshOrReinit) {
      const targetOpt = opt;
      const targetNotMerge = props.notMerge;
      void nextTick(() => {
        if (chart.value !== inst || !resourcesReady.value) return;
        const current = readyOption.value ?? targetOpt;
        if (current) inst.setOption(current as Parameters<typeof inst.setOption>[0], { notMerge: targetNotMerge });
      });
    } else {
      inst.setOption(opt as Parameters<typeof inst.setOption>[0], { notMerge: props.notMerge });
    }
  },
  { flush: 'post' },
);

defineExpose({ getInstance: () => chart.value?.chart });
</script>

<template>
  <div class="base-chart" :class="attrs.class" :style="boxStyle">
    <EmptyState v-if="showEmpty" compact :title="emptyText" :description="emptyDescription" class="h-full" />
    <EmptyState v-else-if="showError" compact title="图表资源加载失败" :description="resourceError" class="h-full" />
    <template v-else>
      <v-chart
        v-if="showChart"
        ref="chart"
        v-bind="chartAttrs"
        class="base-chart__canvas"
        :class="{ 'is-hidden': loading || !resourcesReady }"
        :theme="resolvedTheme"
        :init-options="resolvedInitOptions"
        :group="group"
        :update-options="updateOptions"
        manual-update
        autoresize
        @click="(p: ECElementEvent) => emit('click', p)"
      />
      <div v-if="loading || !resourcesReady" class="base-chart__skeleton">
        <SkeletonBlock height="100%" radius="var(--radius-ctl)" />
      </div>
    </template>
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
.base-chart__canvas.is-hidden {
  visibility: hidden;
  pointer-events: none;
}
.base-chart__skeleton {
  position: absolute;
  inset: 0;
  z-index: 2;
  padding: 4px;
}
</style>
