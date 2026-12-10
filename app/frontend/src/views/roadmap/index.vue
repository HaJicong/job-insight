<script setup lang="ts">
/**
 * S3 学习路线（签名页）。
 * 周数滑块（2–24）+ 每周学时滑块（4–40）→ createPlan（防抖 400ms），拖动时线路图实时重排（站点平滑移动）。
 * 左：自研 SVG 地铁线路图（MetroRoute）；右：可投岗位增长曲线（ECharts，按阶段着底色，与线路图、阶段卡联动高亮）。
 * 下：阶段卡片（市场理由、学时、可投变化），勾选完成调用 togglePlanItem（完成的技能以「了解」加入档案）。
 * 进入时先 getCurrentPlan；没有路线（或路线目标与档案不一致）时按档案目标生成；没有档案 / 没有缺口给出明确引导。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NCheckbox, NSlider, useMessage } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import type { EChartsOption, LineSeriesOption } from 'echarts';
import { AlertTriangle, CalendarRange, Clock3, Flag, Route, Stethoscope, Target, TrendingUp } from 'lucide-vue-next';
import { createPlan, getCurrentPlan, getProfile, togglePlanItem } from '@/api/career';
import type { LearningPlan, Profile } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import MetroRoute from './components/MetroRoute.vue';
import { regionLabel } from '@/components/job/labels';
import { useDimsStore } from '@/stores/dims';
import { alpha, cssVar } from '@/theme/cssVar';
import { echarts } from '@/theme/echarts';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent } from '@/utils/format';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const dims = useDimsStore();

const loading = ref(true);
const loadError = ref('');
const profile = ref<Profile | null>(null);
const plan = ref<LearningPlan | null>(null);
const planning = ref(false);
const weeks = ref(8);
const hoursPerWeek = ref(12);
const togglingId = ref<number | null>(null);
const activeStage = ref<number | null>(null);

const theta = computed(() => {
  const t = Number(route.query.theta);
  return Number.isFinite(t) && t >= 0.3 && t <= 0.9 ? t : undefined;
});
const profileReady = computed(() => Boolean(profile.value?.target?.category && profile.value.target.educationLevel && profile.value.skills.length));
const targetText = computed(() => {
  const t = profile.value?.target;
  if (!t?.category) return '';
  return `${dims.categoryName(t.category)} · ${regionLabel(t.regionScope)} · ${t.educationLevel}`;
});

let seq = 0;
async function generate() {
  const t = profile.value?.target;
  if (!t || !profileReady.value) return;
  const my = ++seq;
  planning.value = true;
  try {
    const p = await createPlan({
      category: t.category,
      regionScope: t.regionScope,
      educationLevel: t.educationLevel,
      theta: theta.value,
      weeks: weeks.value,
      hoursPerWeek: hoursPerWeek.value,
    });
    if (my === seq) plan.value = p;
  } catch (e) {
    if (my === seq) message.error((e as Error).message);
  } finally {
    if (my === seq) planning.value = false;
  }
}
const regenerate = useDebounceFn(generate, 400);

/** 滑块变化 → 防抖重排（初始化赋值、与当前路线参数相同时不触发，避免无谓覆盖已勾选的进度） */
let ready = false;
watch([weeks, hoursPerWeek], ([w, h]) => {
  if (!ready || (plan.value && plan.value.weeks === w && plan.value.hoursPerWeek === h)) return;
  void regenerate();
});

async function load() {
  loading.value = true;
  loadError.value = '';
  try {
    const [p, cur] = await Promise.all([getProfile(), getCurrentPlan(), dims.loadDims().catch(() => null)]);
    profile.value = p;
    // 后端在路线上附带了生成时的目标（契约外字段）；与档案目标不一致说明档案改过，按新目标重排
    const meta = cur as (LearningPlan & { category?: string; regionScope?: string; educationLevel?: string }) | null;
    const stale = Boolean(meta?.category && p.target && (meta.category !== p.target.category || meta.regionScope !== p.target.regionScope || meta.educationLevel !== p.target.educationLevel));
    if (cur) {
      weeks.value = cur.weeks;
      hoursPerWeek.value = cur.hoursPerWeek;
    }
    plan.value = stale ? null : cur;
    if ((!cur || stale || theta.value != null) && profileReady.value) await generate();
  } catch (e) {
    loadError.value = (e as Error).message;
  } finally {
    loading.value = false;
    ready = true;
  }
}

async function toggle(itemId: number | undefined, name: string, done: boolean) {
  if (itemId == null) return;
  togglingId.value = itemId;
  try {
    plan.value = await togglePlanItem(itemId);
    if (!done) message.success(`已完成「${name}」，已以「了解」加入技能档案`);
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    togglingId.value = null;
  }
}

// ---------- 汇总 ----------
const items = computed(() => plan.value?.stages.flatMap((s) => s.items) ?? []);
const doneCnt = computed(() => items.value.filter((i) => i.done).length);
const totalHours = computed(() => plan.value?.stages.reduce((a, s) => a + s.hours, 0) ?? 0);
const finalEligible = computed(() => {
  const p = plan.value;
  if (!p) return null;
  return p.stages.length ? p.stages[p.stages.length - 1].eligibleAfter : p.baseline;
});
const gain = computed(() => (plan.value && finalEligible.value != null ? finalEligible.value - plan.value.baseline : 0));

/** 阶段在曲线上的周区间：上一阶段结束 → 本阶段结束 */
const stageRanges = computed(() => {
  const out: { index: number; from: number; to: number }[] = [];
  let prev = 0;
  for (const s of plan.value?.stages ?? []) {
    out.push({ index: s.index, from: prev, to: s.weekTo });
    prev = s.weekTo;
  }
  return out;
});
const stageOfWeek = (w: number) => stageRanges.value.find((r) => w > r.from && w <= r.to)?.index ?? null;

const curveOption = computed<EChartsOption>(() => {
  const p = plan.value;
  if (!p) return {};
  const brand = cssVar('--brand');
  const ok = cssVar('--ok');
  const text3 = cssVar('--text-3');
  const colors = new Map(p.stages.map((s) => [s.index, colorOfL1(s.items[0]?.categoryL1)]));
  const active = activeStage.value;
  const areas = stageRanges.value.map((r) => [
    {
      xAxis: r.from,
      name: `阶段 ${r.index}`,
      itemStyle: { color: alpha(colors.get(r.index) ?? brand, active === r.index ? 0.2 : active == null ? 0.06 : 0.025) },
      label: { show: active === r.index, color: colors.get(r.index), fontSize: 11, position: 'insideTop' as const },
    },
    { xAxis: r.to },
  ]);
  const activeStageObj = p.stages.find((s) => s.index === active);
  return {
    grid: { left: 4, right: 18, top: 34, bottom: 4, containLabel: true },
    tooltip: {
      trigger: 'axis',
      formatter: (ps: unknown) => {
        const [x] = ps as { value: [number, number] }[];
        const [w, v] = x.value;
        const st = stageOfWeek(w);
        return `<b>${w === 0 ? '现在' : `第 ${w} 周末`}</b>${st ? ` · 阶段 ${st}` : ''}<br/>可投岗位 <b>${formatNumber(v)}</b>（较现在 +${formatNumber(v - p.baseline)}）`;
      },
    },
    xAxis: {
      type: 'value',
      min: 0,
      max: p.weeks,
      interval: p.weeks <= 12 ? 1 : 2,
      name: '周',
      nameGap: 6,
      axisLabel: { formatter: (v: number) => (v === 0 ? '现在' : String(v)) },
      splitLine: { show: false },
    },
    yAxis: { type: 'value', min: 0, name: '可投岗位', nameTextStyle: { color: text3, align: 'left' } },
    series: [
      {
        type: 'line',
        data: p.curve.map((c) => [c.week, c.eligible]),
        showSymbol: true,
        symbolSize: 6,
        lineStyle: {
          width: 3,
          color: new echarts.graphic.LinearGradient(0, 0, 1, 0, [
            { offset: 0, color: brand },
            { offset: 1, color: ok },
          ]),
          shadowBlur: 12,
          shadowColor: alpha(brand, 0.5),
        },
        itemStyle: { color: brand, borderColor: cssVar('--bg-0'), borderWidth: 1.5 },
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: alpha(brand, 0.32) },
            { offset: 1, color: alpha(brand, 0) },
          ]),
        },
        markArea: { silent: true, data: areas as never },
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { color: alpha(text3, 0.8), type: 'dashed' },
          label: { formatter: `当前 ${p.baseline}`, color: text3, fontSize: 11, position: 'insideEndTop' },
          data: [{ yAxis: p.baseline }],
        },
        markPoint: (activeStageObj
          ? {
              symbol: 'pin',
              symbolSize: 44,
              itemStyle: { color: colors.get(activeStageObj.index) },
              label: { color: cssVar('--bg-0'), fontSize: 11, fontWeight: 600 },
              data: [{ coord: [activeStageObj.weekTo, activeStageObj.eligibleAfter], value: activeStageObj.eligibleAfter }],
            }
          : { data: [] }) as LineSeriesOption['markPoint'],
      },
    ],
  };
});

function onChartHover(e: { componentType?: string; dataIndex?: number }) {
  if (e.componentType !== 'series' || e.dataIndex == null || !plan.value) return;
  activeStage.value = stageOfWeek(plan.value.curve[e.dataIndex]?.week ?? 0);
}

const stagesEl = ref<HTMLElement | null>(null);
function pickStage(index: number) {
  activeStage.value = index;
  stagesEl.value?.querySelector<HTMLElement>(`[data-stage="${index}"]`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}

const weekMarks = { 2: '2', 8: '8', 16: '16', 24: '24' };
const hourMarks = { 4: '4', 12: '12', 20: '20', 40: '40' };

onMounted(load);
</script>

<template>
  <div class="rm">
    <PageHeader eyebrow="S3 · Roadmap" title="学习路线" description="按「可解锁岗位 × 市场权重 ÷ 学习成本」与前置依赖排出分阶段路线，每学完一段重算一次可投岗位。">
      <template #meta>
        <span v-if="targetText" class="rm__target"><Target :size="13" />目标：{{ targetText }}</span>
        <span v-if="theta != null" class="rm__target">θ = {{ theta.toFixed(2) }}</span>
        <span v-if="plan?.createdAt" class="text-12 text-ink-3">路线生成于 {{ plan.createdAt.replace('T', ' ').slice(0, 16) }}</span>
      </template>
      <template #actions>
        <n-button secondary @click="router.push('/app/check')">
          <template #icon><Stethoscope :size="16" /></template>
          回到技能体检
        </n-button>
      </template>
    </PageHeader>

    <SkeletonBlock v-if="loading" :height="420" radius="var(--radius-card)" />
    <EmptyState v-else-if="loadError" :icon="AlertTriangle" title="路线加载失败" :description="loadError">
      <n-button size="small" @click="load">重试</n-button>
    </EmptyState>
    <GlassCard v-else-if="!profileReady" class="rm__guide">
      <EmptyState :icon="Stethoscope" title="先建立技能档案" description="学习路线从技能体检的缺口出发：先选择目标方向、学历并添加已掌握的技能。">
        <n-button type="primary" @click="router.push('/app/check')">去技能体检</n-button>
      </EmptyState>
    </GlassCard>

    <template v-else>
      <!-- 参数与汇总 -->
      <GlassCard class="rm__ctrl" padding="lg">
        <div class="rm__ctrl-grid">
          <div class="rm__slider">
            <div class="rm__slider-head">
              <span><CalendarRange :size="14" />学习周数</span>
              <b class="num">{{ weeks }} 周</b>
            </div>
            <n-slider v-model:value="weeks" :min="2" :max="24" :step="1" :marks="weekMarks" :tooltip="false" />
          </div>
          <div class="rm__slider">
            <div class="rm__slider-head">
              <span><Clock3 :size="14" />每周学时</span>
              <b class="num">{{ hoursPerWeek }} 小时</b>
            </div>
            <n-slider v-model:value="hoursPerWeek" :min="4" :max="40" :step="1" :marks="hourMarks" :tooltip="false" />
          </div>
          <div class="rm__kpis">
            <div class="rm__kpi">
              <span>可投岗位</span>
              <b class="num">
                {{ plan ? formatNumber(plan.baseline) : '—' }}<i>→</i><CountUpNumber :value="finalEligible" class="rm__kpi-hi" />
              </b>
              <small v-if="plan" class="num">+{{ formatNumber(gain) }}（占目标群 {{ formatPercent(plan.total ? gain / plan.total : null, 1) }}）</small>
            </div>
            <div class="rm__kpi">
              <span>总学时</span>
              <b class="num"><CountUpNumber :value="plan ? totalHours : null" /><i>h</i></b>
              <small>每项技能 = 学习成本 × 15 学时</small>
            </div>
            <div class="rm__kpi">
              <span>完成进度</span>
              <b class="num">{{ doneCnt }}<i>/</i>{{ items.length }}</b>
              <small class="rm__progress"><i :style="{ width: `${items.length ? (doneCnt / items.length) * 100 : 0}%` }" /></small>
            </div>
          </div>
        </div>
        <p class="rm__note">
          <span v-if="planning" class="rm__planning"><i />正在重排路线……</span>
          调整参数会重新生成并覆盖当前路线；已勾选完成的技能已经写入档案，不会再排进新路线。
        </p>
      </GlassCard>

      <EmptyState v-if="!plan && planning" :icon="Route" title="正在为你生成路线" description="按缺口优先级与前置依赖排阶段，并逐阶段重算可投岗位" />
      <GlassCard v-else-if="plan && !plan.stages.length" class="rm__guide">
        <EmptyState :icon="Flag" title="这段时间里排不出路线" :description="`在 ${weeks} 周 × 每周 ${hoursPerWeek} 小时内装不下任何一项缺口技能，或者目标岗位群已没有明显缺口。可以加大周数 / 学时，或回到体检确认缺口。`">
          <n-button secondary @click="router.push('/app/check')">查看体检缺口</n-button>
          <n-button type="primary" @click="router.push('/app/jobs')">直接去岗位匹配</n-button>
        </EmptyState>
      </GlassCard>

      <template v-else-if="plan">
        <div class="rm__main" :class="{ 'is-busy': planning }">
          <GlassCard class="rm__metro" tone="brand" title="路线图" subtitle="站点 = 技能（颜色 = 技能大类），每个阶段一段线路；实心带勾 = 已完成；细虚线 = 前置依赖">
            <MetroRoute :plan="plan" :active-stage="activeStage" @hover-stage="activeStage = $event" @pick-stage="pickStage" />
          </GlassCard>
          <GlassCard class="rm__curve" title="可投岗位增长" subtitle="每周末的可投岗位数（岗位匹配度 ≥ θ 且学历达标）">
            <template #extra><TrendingUp :size="16" class="text-ok" /></template>
            <BaseChart :option="curveOption" :height="360" @mouseover="onChartHover" @globalout="activeStage = null" />
          </GlassCard>
        </div>

        <!-- 阶段卡片 -->
        <div ref="stagesEl" class="rm__stages">
          <article
            v-for="(s, si) in plan.stages"
            :key="`${s.index}-${s.items.map((i) => i.skillId).join(',')}`"
            class="rm-stage"
            :data-stage="s.index"
            :class="{ 'is-active': activeStage === s.index }"
            :style="{ '--c': colorOfL1(s.items[0]?.categoryL1), '--i': si }"
            @mouseenter="activeStage = s.index"
            @mouseleave="activeStage = null"
          >
            <header class="rm-stage__head">
              <span class="rm-stage__no num">{{ String(s.index).padStart(2, '0') }}</span>
              <div class="min-w-0">
                <b>阶段 {{ s.index }}</b>
                <span class="num">第 {{ s.weekFrom === s.weekTo ? s.weekTo : `${s.weekFrom}–${s.weekTo}` }} 周 · {{ s.hours }} 学时</span>
              </div>
              <span class="rm-stage__gain num">
                <small>可投</small>{{ formatNumber(si === 0 ? plan.baseline : plan.stages[si - 1].eligibleAfter) }} → <b>{{ formatNumber(s.eligibleAfter) }}</b>
              </span>
            </header>
            <p class="rm-stage__reason">{{ s.reason }}</p>
            <ul class="rm-stage__items">
              <li v-for="it in s.items" :key="it.skillId" :class="{ 'is-done': it.done }">
                <n-checkbox
                  :checked="it.done"
                  :disabled="it.itemId == null || togglingId != null"
                  :aria-label="`标记 ${it.skillName} 完成`"
                  @update:checked="toggle(it.itemId, it.skillName, it.done)"
                />
                <SkillChip :name="it.skillName" :l1="it.categoryL1" :status="it.done ? 'have' : 'neutral'" size="sm" />
                <span class="rm-stage__hours num">{{ it.hours }} 学时</span>
                <span v-if="it.prereqs.length" class="rm-stage__pre">前置：{{ it.prereqs.join('、') }}</span>
              </li>
            </ul>
          </article>
        </div>
      </template>
    </template>
  </div>
</template>

<style scoped>
.rm__target {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 26px;
  padding: 3px 10px;
  line-height: 18px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  font-size: var(--fs-12);
  color: var(--text-2);
}
.rm__guide { margin-top: 8px; }
.rm__ctrl { margin-bottom: var(--gutter); }
.rm__ctrl-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) minmax(0, 1.5fr);
  align-items: center;
  gap: 20px 36px;
}
@media (max-width: 1180px) {
  .rm__ctrl-grid { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
  .rm__kpis { grid-column: 1 / -1; }
}
@media (max-width: 640px) {
  .rm__ctrl-grid { grid-template-columns: 1fr; }
}
.rm__slider-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 4px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.rm__slider-head span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.rm__slider-head b {
  font-size: var(--fs-20);
  color: var(--brand);
  text-shadow: var(--text-glow);
}
.rm__kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 16px;
  padding-left: 28px;
  border-left: 1px solid var(--line);
}
@media (max-width: 1180px) {
  .rm__kpis { padding-left: 0; border-left: 0; }
}
.rm__kpi {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.rm__kpi > span {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.rm__kpi b {
  display: flex;
  align-items: baseline;
  gap: 4px;
  font-family: var(--font-num-cond);
  font-size: var(--fs-28);
  font-weight: 600;
  line-height: 34px;
  color: var(--text-1);
  white-space: nowrap;
}
.rm__kpi b i {
  font-style: normal;
  font-size: var(--fs-16);
  color: var(--text-3);
}
.rm__kpi-hi {
  color: var(--ok);
  text-shadow: 0 0 16px color-mix(in srgb, var(--ok) 45%, transparent);
}
.rm__kpi small {
  font-size: 11px;
  color: var(--text-3);
}
.rm__progress {
  display: block;
  height: 6px;
  margin-top: 6px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.1);
  overflow: hidden;
}
.rm__progress i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--brand), var(--ok));
  transition: width var(--dur-3) var(--ease);
}
.rm__note {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 14px;
  margin: 16px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.rm__planning {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--brand);
}
.rm__planning i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
  animation: pulse 1s ease-in-out infinite;
}
.rm__main {
  display: grid;
  grid-template-columns: minmax(0, 8fr) minmax(320px, 4fr);
  align-items: stretch;
  gap: var(--gutter);
  transition: opacity var(--dur-2) var(--ease);
}
.rm__main.is-busy { opacity: 0.85; }
/* 线路图卡与曲线卡等高，线路在卡内垂直居中 */
.rm__metro {
  display: flex;
  flex-direction: column;
}
.rm__metro :deep(.glass-card__body) {
  display: flex;
  flex: 1;
  flex-direction: column;
  justify-content: center;
}
@media (max-width: 1180px) {
  .rm__main { grid-template-columns: 1fr; }
}
.rm__stages {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 16px;
  margin-top: var(--gutter);
}
@media (max-width: 640px) {
  .rm__stages { grid-template-columns: 1fr; }
}
.rm-stage {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  box-shadow: var(--shadow-card);
  animation: rise 460ms var(--ease) both;
  animation-delay: calc(var(--i) * 60ms);
  transition:
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.rm-stage::before {
  content: '';
  position: absolute;
  left: 18px;
  right: 18px;
  top: 0;
  height: 2px;
  border-radius: 0 0 2px 2px;
  background: var(--c);
  box-shadow: 0 0 10px var(--c);
}
.rm-stage.is-active {
  border-color: color-mix(in srgb, var(--c) 55%, transparent);
  box-shadow: var(--shadow-card), 0 0 26px -6px color-mix(in srgb, var(--c) 60%, transparent);
}
.rm-stage__head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.rm-stage__no {
  font-family: var(--font-num-cond);
  font-size: var(--fs-28);
  font-weight: 600;
  line-height: 1;
  color: var(--c);
  text-shadow: 0 0 14px color-mix(in srgb, var(--c) 50%, transparent);
}
.rm-stage__head div {
  display: flex;
  flex-direction: column;
}
.rm-stage__head b {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.rm-stage__head span {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.rm-stage__gain {
  margin-left: auto;
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.rm-stage__gain small {
  margin-right: 4px;
  color: var(--text-3);
}
.rm-stage__gain b {
  font-size: var(--fs-16);
  color: var(--ok);
}
.rm-stage__reason {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 20px;
  color: var(--text-2);
}
.rm-stage__items {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 10px 0 0;
  border-top: 1px dashed var(--line);
  list-style: none;
}
.rm-stage__items li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.rm-stage__hours {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.rm-stage__pre {
  font-size: 11px;
  color: var(--text-3);
}
.rm-stage__items li.is-done .rm-stage__hours { text-decoration: line-through; }
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
}
@keyframes pulse {
  50% { opacity: 0.3; }
}
</style>
