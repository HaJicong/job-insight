<script setup lang="ts">
/**
 * F3A 全赛道适配罗盘（TrackCompassPanel）：
 * 对照当前技能画像横评全部岗位赛道，输出各赛道匹配度、可投岗位、薪资中位数、核心优势/缺口与短期冲刺预览，支持一键切换目标赛道。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { NButton } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import type { EChartsOption } from 'echarts';
import { AlertTriangle, ArrowRightLeft, Award, Check, Compass, Zap } from 'lucide-vue-next';
import { compareTracks } from '@/api/career';
import { ApiError } from '@/api/http';
import type { CompareTracksRes, ProfileSkill, RegionScope, TrackCompareItem } from '@/api/types';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import { regionLabel } from '@/components/job/labels';
import { alpha, cssVar } from '@/theme/cssVar';
import { escapeHtml } from '@/utils/escape';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { prefersReducedMotion } from '@/utils/motion';

const props = defineProps<{
  regionScope: RegionScope;
  educationLevel: string;
  theta: number;
  skills: ProfileSkill[];
  currentCategory: string;
  ready: boolean;
}>();

const emit = defineEmits<{
  switchTrack: [categoryCode: string];
}>();

const loading = ref(false);
const errorMsg = ref('');
const v04Unavailable = ref(false);
const data = ref<CompareTracksRes | null>(null);

let seq = 0;
let lastFetchedKey = '';

function isV04Unavailable(err: unknown): boolean {
  if (err instanceof ApiError) return err.status === 404 || err.status === 503;
  if (err && typeof err === 'object' && 'status' in err) {
    const st = (err as { status?: unknown }).status;
    return st === 404 || st === 503;
  }
  return false;
}

const requestKey = computed(() =>
  JSON.stringify({
    r: props.regionScope,
    e: props.educationLevel,
    t: props.theta,
    s: props.skills.map((x) => `${x.skillId}:${x.level}`).sort(),
  }),
);

async function load(force = false) {
  if (!props.ready) {
    seq += 1;
    loading.value = false;
    data.value = null;
    errorMsg.value = '';
    v04Unavailable.value = false;
    lastFetchedKey = '';
    return;
  }
  const key = requestKey.value;
  if (!force && key === lastFetchedKey && data.value) {
    if (loading.value) {
      seq += 1;
      loading.value = false;
    }
    return;
  }

  const my = ++seq;
  loading.value = true;
  errorMsg.value = '';
  v04Unavailable.value = false;

  try {
    const res = await compareTracks({
      regionScope: props.regionScope,
      educationLevel: props.educationLevel,
      theta: props.theta,
      skills: props.skills,
    });
    if (my !== seq) return;
    data.value = res;
    lastFetchedKey = key;
  } catch (err) {
    if (my !== seq) return;
    if (isV04Unavailable(err)) {
      v04Unavailable.value = true;
    } else {
      errorMsg.value = err instanceof Error ? err.message : '赛道横评请求失败';
    }
  } finally {
    if (my === seq) loading.value = false;
  }
}

const debouncedLoad = useDebounceFn(() => void load(), 300);

watch([() => props.ready, requestKey], ([isReady]) => {
  if (!isReady) {
    seq += 1;
    loading.value = false;
    data.value = null;
    lastFetchedKey = '';
    return;
  }
  void debouncedLoad();
});

onMounted(() => {
  if (props.ready) void load(true);
});

const activeCategory = computed(() => props.currentCategory || data.value?.currentTargetCategory || '');

const sortedTracks = computed<TrackCompareItem[]>(() => {
  const list = data.value?.tracks ?? [];
  return [...list].sort((a, b) => b.match - a.match || b.eligible - a.eligible);
});

const isCurrentAlsoRecommended = computed(() =>
  sortedTracks.value.some((t) => t.recommended && t.category === activeCategory.value),
);
const hasNonCurrentRecommended = computed(() =>
  sortedTracks.value.some((t) => t.recommended && t.category !== activeCategory.value),
);

const gridEl = ref<HTMLElement | null>(null);
const pingedCategory = ref<string | null>(null);
let pingTimer: number | null = null;

onBeforeUnmount(() => {
  if (pingTimer != null) clearTimeout(pingTimer);
});

function onBarClick(params: { dataIndex?: number }) {
  const idx = params.dataIndex;
  if (idx == null) return;
  const track = sortedTracks.value[idx];
  if (!track) return;
  const card = gridEl.value?.querySelector<HTMLElement>(`[data-category="${CSS.escape(track.category)}"]`);
  card?.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'center' });
  if (pingTimer != null) clearTimeout(pingTimer);
  pingedCategory.value = null;
  void nextTick(() => {
    pingedCategory.value = track.category;
    pingTimer = window.setTimeout(() => {
      pingedCategory.value = null;
      pingTimer = null;
    }, 1400);
  });
}

const chartHeight = computed(() => {
  const count = sortedTracks.value.length;
  return Math.max(220, Math.min(460, count * 30 + 48));
});

const barOption = computed<EChartsOption>(() => {
  const list = sortedTracks.value;
  if (!list.length) return {};

  const brand = cssVar('--brand');
  const brand2 = cssVar('--brand-2');
  const ok = cssVar('--ok');
  const text1 = cssVar('--text-1');
  const text2 = cssVar('--text-2');
  const text3 = cssVar('--text-3');
  const line = cssVar('--line');
  const fontNum = cssVar('--font-num');
  const cur = activeCategory.value;

  return {
    animationDuration: 420,
    grid: { left: 8, right: 54, top: 10, bottom: 18, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params: unknown) => {
        const arr = Array.isArray(params) ? params : [params];
        const first = arr[0] as { dataIndex?: number } | undefined;
        const item = first?.dataIndex != null ? list[first.dataIndex] : undefined;
        if (!item) return '';
        const tags: string[] = [];
        if (item.recommended) tags.push('推荐');
        if (item.category === cur) tags.push('当前目标');
        const sal = item.eligibleMedianSalary ?? item.trackMedianSalary;
        const salLabel = item.eligibleMedianSalary != null ? '可投中位月薪' : '赛道中位月薪';
        return [
          `<div style="font-weight:600;margin-bottom:4px">${escapeHtml(item.categoryCn)}${tags.length ? ` · ${escapeHtml(tags.join(' / '))}` : ''}</div>`,
          `<div>匹配度：<b>${formatPercent(item.match, 1)}</b></div>`,
          `<div>可投岗位：<b>${formatNumber(item.eligible)}</b> / ${formatNumber(item.totalInGroup)}</div>`,
          `<div>${salLabel}：<b>${formatSalary(sal)}</b></div>`,
          `<div>冲刺 ${item.sprintHours}h → 可投 <b>${formatNumber(item.eligibleAfterSprint)}</b> 岗</div>`,
        ].join('');
      },
    },
    xAxis: {
      type: 'value',
      min: 0,
      max: 100,
      axisLabel: {
        color: text3,
        fontFamily: fontNum,
        fontSize: 11,
        formatter: '{value}%',
      },
      splitLine: { lineStyle: { color: line, type: 'dashed' } },
    },
    yAxis: {
      type: 'category',
      inverse: true,
      data: list.map((t) => t.categoryCn),
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: {
        color: text2,
        fontSize: 12,
        width: 112,
        overflow: 'truncate',
      },
    },
    series: [
      {
        type: 'bar',
        cursor: 'pointer',
        barMaxWidth: 16,
        data: list.map((t) => {
          const isCur = t.category === cur;
          const isRec = t.recommended;
          const fill = isRec ? brand : isCur ? alpha(ok, 0.78) : alpha(brand2, 0.42);
          return {
            value: Number((t.match * 100).toFixed(1)),
            itemStyle: {
              color: fill,
              borderRadius: [0, 4, 4, 0],
              borderColor: isCur ? (isRec ? text1 : ok) : 'transparent',
              borderWidth: isCur ? 1.5 : 0,
            },
          };
        }),
        label: {
          show: true,
          position: 'right',
          distance: 6,
          color: text1,
          fontFamily: fontNum,
          fontSize: 12,
          fontWeight: 600,
          formatter: '{c}%',
        },
      },
    ],
  };
});

function displaySalary(t: TrackCompareItem): { value: string; label: string } {
  if (t.eligibleMedianSalary != null) {
    return { value: formatSalary(t.eligibleMedianSalary), label: '可投中位月薪' };
  }
  return { value: formatSalary(t.trackMedianSalary), label: '赛道中位月薪' };
}
</script>

<template>
  <div class="tc">
    <GlassCard v-if="!ready" padding="lg">
      <EmptyState
        :icon="Compass"
        title="完善技能档案后开启全赛道罗盘"
        description="先在上方添加至少 1 项技能并选择求职目标，即可横向对比所有赛道的匹配度与岗位机会。"
      />
    </GlassCard>

    <GlassCard v-else-if="v04Unavailable" padding="lg">
      <EmptyState :icon="Compass" title="全赛道罗盘暂不可用" description="该分析能力需后端 v0.4 接口就绪" />
    </GlassCard>

    <GlassCard v-else-if="errorMsg" padding="lg">
      <EmptyState :icon="AlertTriangle" title="赛道横评加载失败" :description="errorMsg">
        <n-button size="small" @click="load(true)">重试</n-button>
      </EmptyState>
    </GlassCard>

    <template v-else>
      <GlassCard
        class="tc__chart-card"
        title="全赛道匹配横评"
        :subtitle="`按当前技能画像与阈值 θ = ${theta.toFixed(2)}，跨赛道对比匹配度（${regionLabel(regionScope)} · ${educationLevel}）`"
      >
        <template #extra>
          <div class="tc__legend">
            <span v-if="isCurrentAlsoRecommended" class="tc__legend-item"><i class="is-rec-cur" />当前目标 (推荐)</span>
            <span v-if="hasNonCurrentRecommended" class="tc__legend-item"><i class="is-rec" />推荐赛道</span>
            <span v-if="!isCurrentAlsoRecommended" class="tc__legend-item"><i class="is-cur" />当前目标</span>
            <span class="tc__legend-item"><i class="is-other" />其他赛道</span>
          </div>
        </template>
        <BaseChart
          :option="barOption"
          :height="chartHeight"
          :loading="loading && !data"
          :empty="!loading && !sortedTracks.length"
          empty-text="暂无可对比赛道数据"
          not-merge
          @click="onBarClick"
        />
      </GlassCard>

      <div v-if="loading && !data" class="tc__grid">
        <SkeletonBlock v-for="n in 4" :key="n" :height="184" radius="var(--radius-card)" />
      </div>

      <div v-else-if="sortedTracks.length" ref="gridEl" class="tc__grid" :class="{ 'is-busy': loading }">
        <article
          v-for="t in sortedTracks"
          :key="t.category"
          :data-category="t.category"
          class="tc-card"
          :class="{
            'is-rec': t.recommended,
            'is-cur': t.category === activeCategory,
            'is-pinged': pingedCategory === t.category,
          }"
        >
          <header class="tc-card__head">
            <div class="tc-card__title-wrap">
              <div class="tc-card__title-row">
                <h4 class="tc-card__title">{{ t.categoryCn }}</h4>
                <span v-if="t.recommended" class="tc-badge is-rec"><Award :size="11" />推荐</span>
                <span v-if="t.category === activeCategory" class="tc-badge is-cur"><Check :size="11" :stroke-width="2.8" />当前目标</span>
              </div>
              <span class="tc-card__scope">
                {{ t.fallback ? '地区样本不足，回退全国口径' : `${regionLabel(t.scopeUsed)} · 群样本 ${formatNumber(t.totalInGroup)} 岗` }}
              </span>
            </div>
            <div class="tc-card__match">
              <strong class="num-cond">{{ formatPercent(t.match, 0) }}</strong>
              <small>匹配度</small>
            </div>
          </header>

          <div class="tc-card__metrics">
            <div class="tc-metric">
              <span>可投 / 群总量</span>
              <b class="num">{{ formatNumber(t.eligible) }} <small>/ {{ formatNumber(t.totalInGroup) }}</small></b>
            </div>
            <div class="tc-metric">
              <span>{{ displaySalary(t).label }}</span>
              <b class="num">{{ displaySalary(t).value }}</b>
            </div>
            <div class="tc-metric is-ratio">
              <span>可投占比</span>
              <b class="num">{{ formatPercent(t.eligibleRatio, 0) }}</b>
              <span class="tc-metric__bar" aria-hidden="true">
                <i :style="{ width: `${Math.max(0, Math.min(100, (t.eligibleRatio ?? 0) * 100))}%` }" />
              </span>
            </div>
          </div>

          <div class="tc-card__skills">
            <div class="tc-skill-row">
              <span class="tc-skill-row__label">核心优势</span>
              <div v-if="t.topStrengths.length" class="tc-skill-row__chips">
                <SkillChip
                  v-for="s in t.topStrengths.slice(0, 4)"
                  :key="s.skillId"
                  :name="s.skillName"
                  :l1="s.categoryL1"
                  status="have"
                  size="sm"
                />
              </div>
              <span v-else class="tc-skill-row__none">暂未命中该赛道高权重技能</span>
            </div>

            <div class="tc-skill-row">
              <span class="tc-skill-row__label">关键缺口</span>
              <div v-if="t.topGaps.length" class="tc-skill-row__chips">
                <SkillChip
                  v-for="g in t.topGaps.slice(0, 4)"
                  :key="g.skillId"
                  :name="g.skillName"
                  :l1="g.categoryL1"
                  status="missing"
                  size="sm"
                  :suffix="g.unlock > 0 ? `+${g.unlock}` : ''"
                />
              </div>
              <span v-else class="tc-skill-row__none">高权重核心技能已基本覆盖</span>
            </div>
          </div>

          <footer class="tc-card__foot">
            <span class="tc-card__sprint-note num">
              <Zap :size="12" class="tc-card__sprint-icon" aria-hidden="true" />
              冲刺 {{ t.sprintHours }}h → 可投 {{ formatNumber(t.eligibleAfterSprint) }} 岗
              <template v-if="t.eligibleAfterSprint > t.eligible">
                （<b class="is-ok">+{{ formatNumber(t.eligibleAfterSprint - t.eligible) }}</b>）
              </template>
            </span>
            <n-button
              size="small"
              :type="t.recommended && t.category !== activeCategory ? 'primary' : 'default'"
              :secondary="!t.recommended || t.category === activeCategory"
              :disabled="t.category === activeCategory"
              @click="emit('switchTrack', t.category)"
            >
              <template #icon><ArrowRightLeft :size="13" /></template>
              {{ t.category === activeCategory ? '当前目标赛道' : '切换为目标赛道' }}
            </n-button>
          </footer>
        </article>
      </div>
    </template>
  </div>
</template>

<style scoped>
.tc {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
.tc__legend {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  font-size: 12px;
  color: var(--text-2);
}
.tc__legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  white-space: nowrap;
}
.tc__legend-item i {
  width: 10px;
  height: 10px;
  border-radius: 2px;
}
.tc__legend-item i.is-rec-cur {
  background: var(--brand);
  box-shadow: inset 0 0 0 1.5px var(--text-1);
}
.tc__legend-item i.is-rec {
  background: var(--brand);
}
.tc__legend-item i.is-cur {
  background: color-mix(in srgb, var(--ok) 75%, transparent);
  box-shadow: inset 0 0 0 1.5px var(--ok);
}
.tc__legend-item i.is-other {
  background: color-mix(in srgb, var(--brand-2) 45%, transparent);
}
@media (max-width: 640px) {
  .tc__legend { display: none; }
}
.tc__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
  transition: opacity var(--dur-2) var(--ease);
}
.tc__grid.is-busy {
  opacity: 0.72;
}
@media (max-width: 920px) {
  .tc__grid { grid-template-columns: 1fr; }
}
.tc-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.tc-card:hover {
  border-color: var(--line-strong);
  background: var(--surface-2, var(--bg-2));
}
.tc-card.is-rec {
  border-color: color-mix(in srgb, var(--brand) 52%, var(--line));
}
.tc-card.is-cur {
  border-color: color-mix(in srgb, var(--ok) 56%, var(--line));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--ok) 24%, transparent), var(--shadow-card);
}
.tc-card.is-pinged {
  border-color: var(--brand);
  background: var(--surface-2, var(--bg-2));
  box-shadow:
    0 0 0 2px color-mix(in srgb, var(--brand) 38%, transparent),
    var(--shadow-pop);
}
.tc-card.is-cur.is-pinged {
  border-color: var(--ok);
  box-shadow:
    0 0 0 2px color-mix(in srgb, var(--ok) 40%, transparent),
    var(--shadow-pop);
}
.tc-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.tc-card__title-wrap {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.tc-card__title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.tc-card__title {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 700;
  color: var(--text-1);
}
.tc-card__scope {
  font-size: 12px;
  color: var(--text-3);
}
.tc-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}
.tc-badge.is-rec {
  color: var(--brand);
  border: 1px solid color-mix(in srgb, var(--brand) 48%, transparent);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
}
.tc-badge.is-cur {
  color: var(--ok);
  border: 1px solid color-mix(in srgb, var(--ok) 48%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, var(--surface-sunken));
}
.tc-card__match {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  flex-shrink: 0;
  line-height: 1;
}
.tc-card__match strong {
  font-size: var(--fs-28);
  font-weight: 700;
  color: var(--brand);
}
.tc-card.is-cur .tc-card__match strong {
  color: var(--ok);
}
.tc-card__match small {
  margin-top: 3px;
  font-size: 11px;
  color: var(--text-3);
}
.tc-card__metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
@media (max-width: 560px) {
  .tc-card__metrics { grid-template-columns: 1fr; }
}
.tc-metric {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.tc-metric span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11px;
  color: var(--text-3);
}
.tc-metric b {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.tc-metric b small {
  font-size: 12px;
  font-weight: 400;
  color: var(--text-3);
}
.tc-metric__bar {
  display: block;
  width: 100%;
  height: 4px;
  margin-top: 3px;
  border-radius: 999px;
  background: var(--line);
  overflow: hidden;
}
.tc-metric__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--brand);
  transition: width var(--dur-2) var(--ease);
}
.tc-card.is-cur .tc-metric__bar i {
  background: var(--ok);
}
.tc-card__skills {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.tc-skill-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
}
.tc-skill-row__label {
  flex-shrink: 0;
  width: 52px;
  padding-top: 3px;
  font-size: 11px;
  color: var(--text-3);
}
.tc-skill-row__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  min-width: 0;
  flex: 1;
}
.tc-skill-row__none {
  padding-top: 3px;
  font-size: 12px;
  color: var(--text-3);
}
.tc-card__foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
.tc-card__sprint-note {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--text-2);
}
.tc-card__sprint-icon {
  flex-shrink: 0;
  color: var(--gap);
}
.tc-card__sprint-note b.is-ok {
  color: var(--ok);
}
</style>
