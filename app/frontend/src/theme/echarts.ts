/**
 * ECharts 统一入口：按需注册图表与组件、注册 compass-dark 主题、引入词云。
 * 只被 components/charts/BaseChart.vue（及需要直接调 echarts 的页面）导入，所以 echarts 不进首屏。
 * - 中国地图（含南海诸岛与九段线）随包本地打包，用到 geo / map 时由 ensureChinaMap() 按需加载。
 * - echarts-gl 只在 3D 图里由 ensureEchartsGl() 动态导入（BaseChart 会自动判断）。
 */
import * as echarts from 'echarts/core';
import {
  BarChart,
  BoxplotChart,
  CustomChart,
  EffectScatterChart,
  FunnelChart,
  GaugeChart,
  GraphChart,
  HeatmapChart,
  LineChart,
  LinesChart,
  MapChart,
  ParallelChart,
  PictorialBarChart,
  PieChart,
  RadarChart,
  SankeyChart,
  ScatterChart,
  SunburstChart,
  ThemeRiverChart,
  TreemapChart,
} from 'echarts/charts';
import {
  AriaComponent,
  DatasetComponent,
  DataZoomComponent,
  GeoComponent,
  GraphicComponent,
  GridComponent,
  LegendComponent,
  MarkAreaComponent,
  MarkLineComponent,
  MarkPointComponent,
  ParallelComponent,
  PolarComponent,
  RadarComponent,
  SingleAxisComponent,
  TitleComponent,
  TooltipComponent,
  TransformComponent,
  VisualMapComponent,
} from 'echarts/components';
import { LabelLayout, UniversalTransition } from 'echarts/features';
import { CanvasRenderer } from 'echarts/renderers';
import 'echarts-wordcloud';
import { alpha, readTokens, type Tokens } from './cssVar';
import { themeMode, type ThemeMode } from './mode';
import { colorOfL1 } from './skillColors';

export { echarts };

export const THEME_R3 = 'compass-dark';
export const THEME_OBSIDIAN = 'compass-obsidian';
export const themeName = THEME_R3;

export function echartsThemeFor(mode: ThemeMode): string {
  return mode === 'obsidian' ? THEME_OBSIDIAN : THEME_R3;
}

let componentsRegistered = false;
const registeredThemes = new Set<string>();

function ensureComponents(): void {
  if (componentsRegistered) return;
  componentsRegistered = true;
  echarts.use([
    CanvasRenderer,
    BarChart,
    BoxplotChart,
    CustomChart,
    EffectScatterChart,
    FunnelChart,
    GaugeChart,
    GraphChart,
    HeatmapChart,
    LineChart,
    LinesChart,
    MapChart,
    ParallelChart,
    PictorialBarChart,
    PieChart,
    RadarChart,
    SankeyChart,
    ScatterChart,
    SunburstChart,
    ThemeRiverChart,
    TreemapChart,
    AriaComponent,
    DatasetComponent,
    DataZoomComponent,
    GeoComponent,
    GraphicComponent,
    GridComponent,
    LegendComponent,
    MarkAreaComponent,
    MarkLineComponent,
    MarkPointComponent,
    ParallelComponent,
    PolarComponent,
    RadarComponent,
    SingleAxisComponent,
    TitleComponent,
    TooltipComponent,
    TransformComponent,
    VisualMapComponent,
    LabelLayout,
    UniversalTransition,
  ]);
}

/** 按需惰性注册对应 ECharts 主题（仅在对应 DOM 主题激活时读取 tokens，避免串色） */
export function ensureEchartsTheme(mode: ThemeMode = themeMode.value): string {
  ensureComponents();
  const name = echartsThemeFor(mode);
  if (!registeredThemes.has(name)) {
    echarts.registerTheme(name, buildTheme(readTokens(), mode));
    registeredThemes.add(name);
  }
  return name;
}

/** 幂等：注册组件与当前激活主题。BaseChart 模块加载时自动调用 */
export function setupEcharts(): void {
  ensureEchartsTheme(themeMode.value);
}

let mapPending: Promise<void> | null = null;

/** 注册 'china' 地图（本地 GeoJSON，含南海九段线），只加载一次 */
export function ensureChinaMap(): Promise<void> {
  if (echarts.getMap('china')) return Promise.resolve();
  // 以 ?raw 文本打包进独立 chunk，避免 TS 推断 580KB 的 GeoJSON 类型
  mapPending ??= import('@/assets/geo/china.json?raw').then((mod) => {
    echarts.registerMap('china', JSON.parse(mod.default) as Parameters<typeof echarts.registerMap>[1]);
  });
  return mapPending;
}

let glPending: Promise<void> | null = null;

/** 动态导入 echarts-gl（geo3D、bar3D、lines3D 等）；只在 3D 图里调用 */
export function ensureEchartsGl(): Promise<void> {
  glPending ??= import('echarts-gl').then(() => undefined);
  return glPending;
}

/** 纵向（或横向）渐变：color → 透明，给柱形、面积用 */
export function gradientOf(color: string, opts: { from?: number; to?: number; horizontal?: boolean } = {}) {
  const { from = 0.95, to = 0.18, horizontal = false } = opts;
  return new echarts.graphic.LinearGradient(0, 0, horizontal ? 1 : 0, horizontal ? 0 : 1, [
    { offset: 0, color: alpha(color, horizontal ? to : from) },
    { offset: 1, color: alpha(color, horizontal ? from : to) },
  ]);
}

/** 双色渐变（品牌青 → 靛），给单系列关键柱形用 */
export function brandGradient(horizontal = false) {
  const t = readTokens();
  return new echarts.graphic.LinearGradient(0, horizontal ? 0 : 1, horizontal ? 1 : 0, 0, [
    { offset: 0, color: alpha(t.brand2, 0.35) },
    { offset: 1, color: t.brand },
  ]);
}

function reducedMotion(): boolean {
  return typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
}

function buildTheme(t: Tokens, mode: ThemeMode) {
  const obsidian = mode === 'obsidian';
  const numFont = `Barlow, ${t.fontSans}`;
  const glow = alpha(t.brand, 0.6);
  const axisBase = {
    axisLine: { show: true, lineStyle: { color: t.lineStrong } },
    axisTick: { show: false },
    axisLabel: { color: t.text3, fontSize: 12, fontFamily: numFont },
    splitLine: { show: true, lineStyle: { color: t.line, type: 'dashed' as const } },
    splitArea: { show: false },
    nameTextStyle: { color: t.text3, fontSize: 12 },
  };
  const emphasisGlow = obsidian
    ? { itemStyle: { shadowBlur: 10, shadowColor: alpha(t.brand, 0.3) } }
    : { itemStyle: { shadowBlur: 18, shadowColor: glow } };
  // echarts-gl 三维坐标（按需加载；主题按组件类型合并，GL 仍用 textStyle 旧写法）
  const axis3D = {
    axisLine: { lineStyle: { color: t.lineStrong } },
    axisTick: { lineStyle: { color: t.lineStrong } },
    axisLabel: { textStyle: { color: t.text3, fontFamily: numFont } },
    nameTextStyle: { color: t.text3 },
    splitLine: { lineStyle: { color: t.line } },
    axisPointer: { lineStyle: { color: alpha(t.brand, 0.6) }, label: { textStyle: { color: t.text1 } } },
  };

  return {
    color: [
      t.brand,
      t.brand2,
      t.ok,
      t.gap,
      colorOfL1('ai_ml'),
      colorOfL1('llm'),
      colorOfL1('backend'),
      colorOfL1('embedded'),
      colorOfL1('robotics'),
      colorOfL1('design_tool'),
      colorOfL1('desktop'),
      colorOfL1('chip'),
    ],
    backgroundColor: 'transparent',
    textStyle: { fontFamily: numFont, color: t.text2 },
    animation: !reducedMotion(),
    animationDuration: t.durChart || 600,
    animationEasing: 'cubicOut',
    animationDurationUpdate: 400,

    title: {
      left: 0,
      textStyle: { color: t.text1, fontSize: 16, fontWeight: 600 },
      subtextStyle: { color: t.text3, fontSize: 12 },
    },
    legend: {
      icon: 'roundRect',
      itemWidth: 10,
      itemHeight: 10,
      itemGap: 16,
      textStyle: { color: t.text2, fontSize: 12 },
      inactiveColor: alpha(t.text3, 0.5),
      pageTextStyle: { color: t.text3 },
      pageIconColor: t.brand,
      pageIconInactiveColor: t.text3,
    },
    tooltip: {
      backgroundColor: obsidian ? alpha(t.bg2, 0.96) : 'rgba(12, 20, 38, 0.9)',
      borderColor: obsidian ? t.lineStrong : 'rgba(45, 212, 230, 0.32)',
      borderWidth: 1,
      padding: [10, 14],
      textStyle: { color: t.text1, fontSize: 13, fontFamily: numFont },
      extraCssText: obsidian
        ? 'border-radius: 10px; box-shadow: 0 16px 40px -8px rgba(0, 0, 0, 0.65);'
        : 'backdrop-filter: blur(12px); -webkit-backdrop-filter: blur(12px); border-radius: 10px; box-shadow: 0 14px 36px rgba(0, 0, 0, 0.55), inset 0 1px 0 rgba(255, 255, 255, 0.14);',
      axisPointer: {
        lineStyle: { color: alpha(t.brand, 0.5), width: 1 },
        crossStyle: { color: alpha(t.brand, 0.5) },
        shadowStyle: { color: alpha(t.brand, 0.06) },
        label: { backgroundColor: t.bg2, color: t.text1 },
      },
    },
    grid: { left: 12, right: 16, top: 36, bottom: 12, containLabel: true },

    categoryAxis: { ...axisBase, splitLine: { show: false } },
    valueAxis: { ...axisBase, axisLine: { show: false } },
    logAxis: { ...axisBase, axisLine: { show: false } },
    timeAxis: axisBase,

    // 单系列柱形默认品牌渐变；多系列请在 series.itemStyle.color 里用 gradientOf(色) 覆盖
    bar: {
      barMaxWidth: 28,
      itemStyle: { borderRadius: [4, 4, 0, 0], color: brandGradientStatic(t, mode) },
      emphasis: emphasisGlow,
    },
    line: {
      smooth: true,
      symbol: 'circle',
      symbolSize: 6,
      showSymbol: false,
      lineStyle: { width: 2 },
      emphasis: { focus: 'series', lineStyle: { width: 3 } },
    },
    scatter: { symbolSize: 8, itemStyle: { opacity: 0.88 }, emphasis: emphasisGlow },
    effectScatter: { symbolSize: 8, rippleEffect: { brushType: 'stroke', scale: 3.5 }, emphasis: emphasisGlow },
    pie: {
      itemStyle: { borderColor: t.bg0, borderWidth: 2 },
      label: { color: t.text2 },
      labelLine: { lineStyle: { color: t.lineStrong } },
      emphasis: { scaleSize: 6, ...emphasisGlow },
    },
    // 同一个键同时作用于雷达坐标系与雷达系列
    radar: {
      axisName: { color: t.text2, fontSize: 12 },
      axisLine: { lineStyle: { color: t.line } },
      splitLine: { lineStyle: { color: t.line } },
      splitArea: {
        areaStyle: {
          color: obsidian ? ['rgba(255, 255, 255, 0.015)', 'rgba(255, 255, 255, 0.035)'] : [alpha(t.brand2, 0.02), alpha(t.brand2, 0.05)],
        },
      },
      symbolSize: 4,
      lineStyle: { width: 2 },
      areaStyle: { opacity: 0.18 },
    },
    boxplot: {
      itemStyle: { color: alpha(t.brand, 0.12), borderColor: t.brand, borderWidth: 1.5 },
      emphasis: { itemStyle: { borderColor: t.brand, shadowBlur: 16, shadowColor: glow } },
    },
    heatmap: { itemStyle: { borderColor: t.bg0, borderWidth: 1 }, emphasis: emphasisGlow },
    graph: {
      itemStyle: { borderColor: 'rgba(255, 255, 255, 0.25)', borderWidth: 1 },
      lineStyle: { color: alpha(t.brand2, 0.35), width: 1, curveness: 0.15 },
      label: { color: t.text1, fontSize: 12 },
      emphasis: { focus: 'adjacency', lineStyle: { width: 2 }, ...emphasisGlow },
    },
    treemap: {
      itemStyle: { borderColor: t.bg0, borderWidth: 1, gapWidth: 2 },
      label: { color: t.text1 },
      upperLabel: { color: t.text1 },
      breadcrumb: { itemStyle: { color: alpha(t.bg1, 0.8), borderColor: t.line, textStyle: { color: t.text2 } } },
    },
    sankey: {
      lineStyle: { color: 'gradient', opacity: 0.28 },
      label: { color: t.text2 },
      itemStyle: { borderWidth: 0 },
      emphasis: { focus: 'adjacency' },
    },
    gauge: {
      axisLine: { lineStyle: { color: [[1, t.line]] } },
      splitLine: { lineStyle: { color: t.lineStrong } },
      axisTick: { lineStyle: { color: t.line } },
      axisLabel: { color: t.text3 },
      pointer: { itemStyle: { color: t.brand } },
      title: { color: t.text2 },
      detail: { color: t.text1, fontFamily: numFont },
    },
    geo: {
      itemStyle: obsidian
        ? { areaColor: t.surface, borderColor: t.lineStrong, borderWidth: 1 }
        : { areaColor: alpha(t.bg1, 0.9), borderColor: alpha(t.brand2, 0.45), borderWidth: 1 },
      label: { color: t.text3 },
      emphasis: { itemStyle: { areaColor: alpha(t.brand, 0.22) }, label: { color: t.text1 } },
      select: { itemStyle: { areaColor: alpha(t.brand, 0.3) }, label: { color: t.text1 } },
    },
    map: {
      itemStyle: obsidian
        ? { areaColor: t.surface, borderColor: t.lineStrong, borderWidth: 1 }
        : { areaColor: alpha(t.bg1, 0.9), borderColor: alpha(t.brand2, 0.45), borderWidth: 1 },
      label: { color: t.text3 },
      emphasis: { itemStyle: { areaColor: alpha(t.brand, 0.22) }, label: { color: t.text1 } },
    },
    visualMap: {
      inRange: { color: t.salary },
      textStyle: { color: t.text3 },
      itemWidth: 12,
      itemHeight: 120,
    },
    dataZoom: {
      backgroundColor: 'transparent',
      borderColor: t.line,
      fillerColor: alpha(t.brand, 0.12),
      handleStyle: { color: t.brand, borderColor: t.brand },
      moveHandleStyle: { color: alpha(t.brand, 0.4) },
      textStyle: { color: t.text3 },
      dataBackground: { lineStyle: { color: t.lineStrong }, areaStyle: { color: alpha(t.brand2, 0.12) } },
    },
    markLine: { lineStyle: { color: alpha(t.gap, 0.8), type: 'dashed' }, label: { color: t.gap } },
    // 词云默认横排，便于阅读；需要倾斜时在 series 里覆盖 rotationRange
    wordCloud: { rotationRange: [0, 0], gridSize: 8, textStyle: { fontFamily: t.fontSans, fontWeight: 600 } },
    grid3D: axis3D,
    xAxis3D: axis3D,
    yAxis3D: axis3D,
    zAxis3D: axis3D,
  };
}

/** 主题对象里不能放实例方法，这里直接给 LinearGradient 的纯对象写法 */
function brandGradientStatic(t: Tokens, mode: ThemeMode) {
  return {
    type: 'linear',
    x: 0,
    y: 1,
    x2: 0,
    y2: 0,
    colorStops: [
      { offset: 0, color: mode === 'obsidian' ? alpha(t.brand, 0.72) : alpha(t.brand2, 0.3) },
      { offset: 1, color: t.brand },
    ],
  };
}

/** 判断 option 是否需要中国地图 */
export function optionNeedsMap(option: Record<string, unknown>): boolean {
  if (option.geo || option.geo3D) return true;
  const series = ([] as Record<string, unknown>[]).concat((option.series as Record<string, unknown>[]) ?? []);
  return series.some((s) => s?.type === 'map' || s?.map === 'china' || s?.coordinateSystem === 'geo' || s?.coordinateSystem === 'geo3D');
}

/** 判断 option 是否需要 echarts-gl */
export function optionNeedsGl(option: Record<string, unknown>): boolean {
  if (option.geo3D || option.globe || option.grid3D || option.mapbox3D) return true;
  const series = ([] as Record<string, unknown>[]).concat((option.series as Record<string, unknown>[]) ?? []);
  return series.some((s) => typeof s?.type === 'string' && /3D$|GL$/.test(s.type));
}
