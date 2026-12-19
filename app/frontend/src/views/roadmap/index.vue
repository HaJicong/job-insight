<script setup lang="ts">
/**
 * S3 学习路线（签名页）。
 * 周数滑块（2–24）+ 每周学时滑块（4–40）→ createPlan（防抖 400ms），拖动时线路图实时重排（站点平滑移动）。
 * 左：自研 SVG 地铁线路图（MetroRoute）；右：可投岗位增长曲线（ECharts，按阶段着底色，与线路图、阶段卡联动高亮）。
 * 下：阶段卡片（市场理由、学时、可投变化），勾选完成调用 togglePlanItem（完成的技能以「了解」加入档案）。
 * 进入时先 getCurrentPlan；没有路线（或路线目标与档案不一致）时按档案目标生成；没有档案 / 没有缺口给出明确引导。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NCheckbox, NSlider, useMessage } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import type { EChartsOption, LineSeriesOption } from 'echarts';
import {
  AlertTriangle,
  Award,
  BarChart3,
  BookOpen,
  CalendarRange,
  Check,
  ChevronDown,
  ChevronRight,
  Clock3,
  Crosshair,
  Database,
  Flag,
  Layers,
  Loader2,
  RotateCcw,
  Route,
  Server,
  Sparkles,
  Stethoscope,
  Target,
  TrendingUp,
  Zap,
} from 'lucide-vue-next';
import type { LearningPlan, PlanItem, Proficiency, Profile, ProfileSkill } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import MetroRoute from './components/MetroRoute.vue';
import SkillSprintDrawer from './components/SkillSprintDrawer.vue';
import GoldenStacksPanel from '@/views/check/components/GoldenStacksPanel.vue';
import { regionLabel } from '@/components/job/labels';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { alpha, cssVar } from '@/theme/cssVar';
import { echarts } from '@/theme/echarts';
import { themeMode } from '@/theme/mode';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent } from '@/utils/format';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const career = useCareerStore();
const dims = useDimsStore();

const loading = ref(true);
const loadError = ref('');
const profile = ref<Profile | null>(null);
const plan = ref<LearningPlan | null>(null);
const planning = ref(false);
const weeks = ref(8);
const hoursPerWeek = ref(12);
const togglingId = ref<number | null>(null);
const promotingSkillId = ref<string | null>(null);
const activeStage = ref<number | null>(null);
const stacksOpen = ref(true);

function parseFocusQuery(raw: unknown): string[] {
  const val = Array.isArray(raw) ? raw[0] : raw;
  if (typeof val !== 'string' || !val.trim()) return [];
  const out: string[] = [];
  const seen = new Set<string>();
  for (const part of val.split(',')) {
    const id = part.trim();
    if (!id || seen.has(id)) continue;
    seen.add(id);
    out.push(id);
    if (out.length >= 10) break;
  }
  return out;
}

const focusSkillIds = ref<string[]>(parseFocusQuery(route.query.focusSkills));

interface GuideTarget {
  skillId: string;
  skillName: string;
  done: boolean;
  profileLevel: Proficiency | null;
}
const guideOpen = ref(false);
const guideTarget = ref<GuideTarget | null>(null);

const theta = computed(() => {
  const t = Number(route.query.theta);
  return Number.isFinite(t) && t >= 0.3 && t <= 0.9 ? t : undefined;
});
const profileReady = computed(() => Boolean(profile.value?.target?.category && profile.value.target.educationLevel && profile.value.skills.length));
const profileSkills = computed<ProfileSkill[]>(() => (profile.value?.skills ?? []).map(({ skillId, level }) => ({ skillId, level })));

function onSimulateStack(skillIds: string[]) {
  const query: Record<string, string> = { view: 'simulate' };
  if (skillIds.length) query.simSkills = skillIds.slice(0, 5).join(',');
  void router.push({ path: '/app/check', query });
}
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
    const p = await career.createPlanAndSync({
      category: t.category,
      regionScope: t.regionScope,
      educationLevel: t.educationLevel,
      theta: theta.value,
      weeks: weeks.value,
      hoursPerWeek: hoursPerWeek.value,
      focusSkillIds: focusSkillIds.value.length ? [...focusSkillIds.value] : undefined,
    });
    if (my === seq) {
      plan.value = p;
      if (p.focusSkillIds !== undefined) {
        focusSkillIds.value = [...p.focusSkillIds];
      }
    }
  } catch (e) {
    if (my === seq) message.error((e as Error).message);
  } finally {
    if (my === seq) planning.value = false;
  }
}
const regenerate = useDebounceFn(generate, 400);

async function clearFocusSprint() {
  focusSkillIds.value = [];
  if (route.query.focusSkills !== undefined) {
    const nextQuery = { ...route.query };
    delete nextQuery.focusSkills;
    await router.replace({ query: nextQuery });
  }
  if (profileReady.value) await generate();
}

/** 滑块变化 → 防抖重排（初始化赋值、与当前路线参数相同时不触发，避免无谓覆盖已勾选的进度） */
let ready = false;
watch([weeks, hoursPerWeek], ([w, h]) => {
  if (!ready || (plan.value && plan.value.weeks === w && plan.value.hoursPerWeek === h)) return;
  void regenerate();
});

watch(
  () => route.query.focusSkills,
  (raw) => {
    if (!ready) return;
    const next = parseFocusQuery(raw);
    if (next.join(',') === focusSkillIds.value.join(',')) return;
    focusSkillIds.value = next;
    if (profileReady.value) void generate();
  },
);

watch(
  () => [career.profile, career.plan] as const,
  ([nextProfile, nextPlan]) => {
    if (!ready || loading.value || planning.value || togglingId.value != null) return;
    if (nextProfile && nextProfile !== profile.value) profile.value = nextProfile;
    if (nextPlan && nextPlan !== plan.value) {
      plan.value = nextPlan;
      weeks.value = nextPlan.weeks;
      hoursPerWeek.value = nextPlan.hoursPerWeek;
      if (nextPlan.focusSkillIds !== undefined) {
        focusSkillIds.value = [...nextPlan.focusSkillIds];
      }
    }
  },
);

async function load(force = false) {
  ready = false;
  loading.value = true;
  loadError.value = '';
  const queryFocus = parseFocusQuery(route.query.focusSkills);
  try {
    const [p, cur] = await Promise.all([
      career.loadProfile(force),
      career.loadCurrentPlan(force),
      dims.loadDims().catch(() => null),
      dims.loadSkills().catch(() => null),
    ]);
    profile.value = p;
    // 后端在路线上附带了生成时的目标（契约外字段）；与档案目标不一致说明档案改过，按新目标重排
    const meta = cur as (LearningPlan & { category?: string; regionScope?: string; educationLevel?: string }) | null;
    const stale = Boolean(meta?.category && p.target && (meta.category !== p.target.category || meta.regionScope !== p.target.regionScope || meta.educationLevel !== p.target.educationLevel));
    if (cur) {
      weeks.value = cur.weeks;
      hoursPerWeek.value = cur.hoursPerWeek;
    }
    if (queryFocus.length) {
      focusSkillIds.value = queryFocus;
    } else if (!stale && cur?.focusSkillIds?.length) {
      focusSkillIds.value = [...cur.focusSkillIds];
    } else {
      focusSkillIds.value = [];
    }
    plan.value = stale ? null : cur;
    if ((!cur || stale || theta.value != null || queryFocus.length > 0) && profileReady.value) await generate();
  } catch (e) {
    loadError.value = (e as Error).message;
  } finally {
    loading.value = false;
    await nextTick();
    ready = true;
  }
}

function itemProfileLevel(it: PlanItem): Proficiency | null {
  if (it.profileLevel !== undefined) return it.profileLevel;
  return profile.value?.skills.find((s) => s.skillId === it.skillId)?.level ?? null;
}

function syncPlanAfterPromote(skillId: string) {
  if (career.plan) {
    plan.value = career.plan;
  } else if (plan.value) {
    plan.value = {
      ...plan.value,
      stages: plan.value.stages.map((s) => ({
        ...s,
        items: s.items.map((it) => (it.skillId === skillId ? { ...it, profileLevel: 'proficient' } : it)),
      })),
    };
  }
  if (guideTarget.value?.skillId === skillId) {
    guideTarget.value = { ...guideTarget.value, profileLevel: 'proficient' };
  }
}

async function promoteItem(it: PlanItem) {
  if (promotingSkillId.value) return;
  promotingSkillId.value = it.skillId;
  try {
    const updatedProfile = await career.promoteSkillAndSync(it.skillId);
    profile.value = updatedProfile;
    syncPlanAfterPromote(it.skillId);
    message.success(`已将「${it.skillName}」晋升为熟练掌握（权重 1.0）`);
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    promotingSkillId.value = null;
  }
}

function openGuide(it: PlanItem) {
  guideTarget.value = {
    skillId: it.skillId,
    skillName: it.skillName,
    done: it.done,
    profileLevel: itemProfileLevel(it),
  };
  guideOpen.value = true;
}

async function onSkillPromoted(skillId: string) {
  if (career.profile) profile.value = career.profile;
  syncPlanAfterPromote(skillId);
  const targetItem = plan.value?.stages.flatMap((s) => s.items).find((it) => it.skillId === skillId);
  if (targetItem && !targetItem.done && targetItem.itemId != null) {
    const itemId = targetItem.itemId;
    togglingId.value = itemId;
    try {
      plan.value = await career.togglePlanItemAndSync(itemId);
      if (guideTarget.value?.skillId === skillId) {
        guideTarget.value = { ...guideTarget.value, done: true, profileLevel: 'proficient' };
      }
      const myProfileSeq = ++profileSeq;
      void career
        .loadProfile(true)
        .then((p) => {
          if (myProfileSeq === profileSeq) profile.value = p;
        })
        .catch(() => undefined);
    } catch {
      // 晋升已写入档案，若自动勾选失败不阻塞抽屉关闭，用户仍可手动勾选
    } finally {
      if (togglingId.value === itemId) togglingId.value = null;
    }
  }
}

let profileSeq = 0;

async function toggle(it: PlanItem) {
  const itemId = it.itemId;
  if (itemId == null) return;
  const wasDone = it.done;
  const prevLevel = itemProfileLevel(it);
  togglingId.value = itemId;
  try {
    plan.value = await career.togglePlanItemAndSync(itemId);
    if (!wasDone) {
      message.success(
        prevLevel === 'proficient'
          ? `已完成「${it.skillName}」（档案已为熟练掌握）`
          : `已完成「${it.skillName}」，已以「了解」加入技能档案`,
      );
      const myProfileSeq = ++profileSeq;
      void career
        .loadProfile(true)
        .then((p) => {
          if (myProfileSeq === profileSeq) profile.value = p;
        })
        .catch(() => undefined);
    }
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    togglingId.value = null;
  }
}

// ---------- 汇总 ----------
const items = computed(() => plan.value?.stages.flatMap((s) => s.items) ?? []);
const focusSkillChips = computed(() =>
  focusSkillIds.value.map((id) => {
    const fromDict = dims.skillById.get(id);
    const fromPlan = items.value.find((it) => it.skillId === id);
    const fromProfile = profile.value?.skills.find((s) => s.skillId === id);
    return {
      skillId: id,
      skillName: fromDict?.skillName ?? fromPlan?.skillName ?? fromProfile?.skillName ?? id,
      categoryL1: fromDict?.categoryL1 ?? fromPlan?.categoryL1 ?? fromProfile?.categoryL1 ?? null,
    };
  }),
);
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

const curveChart = ref<InstanceType<typeof BaseChart> | null>(null);

function buildStageHighlight(p: LearningPlan, active: number | null) {
  const brand = cssVar('--brand');
  const colors = new Map(p.stages.map((s) => [s.index, colorOfL1(s.items[0]?.categoryL1)]));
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
  const markPoint = (
    activeStageObj
      ? {
          symbol: 'pin',
          symbolSize: 44,
          itemStyle: { color: colors.get(activeStageObj.index) },
          label: { color: cssVar('--bg-0'), fontSize: 11, fontWeight: 600 },
          data: [{ coord: [activeStageObj.weekTo, activeStageObj.eligibleAfter], value: activeStageObj.eligibleAfter }],
        }
      : { data: [] }
  ) as LineSeriesOption['markPoint'];
  return {
    markArea: { silent: true, data: areas as never },
    markPoint,
  };
}

function syncCurveHighlight(active: number | null) {
  const p = plan.value;
  const inst = curveChart.value?.getInstance();
  if (!p || !inst) return;
  const { markArea, markPoint } = buildStageHighlight(p, active);
  inst.setOption({ series: [{ id: 'curve', markArea, markPoint }] }, false);
}

const curveOption = computed<EChartsOption>(() => {
  void themeMode.value;
  const p = plan.value;
  if (!p) return {};
  const brand = cssVar('--brand');
  const ok = cssVar('--ok');
  const text3 = cssVar('--text-3');
  const { markArea, markPoint } = buildStageHighlight(p, null);
  return {
    grid: { left: 4, right: 18, top: 34, bottom: 4, containLabel: true },
    tooltip: {
      trigger: 'axis',
      formatter: (ps: unknown) => {
        const arr = Array.isArray(ps) ? ps : [ps];
        const x = arr[0] as { value?: unknown } | undefined;
        if (!x || !Array.isArray(x.value)) return '';
        const [w, v] = x.value as [number, number];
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
        id: 'curve',
        type: 'line',
        data: p.curve.map((c) => [c.week, c.eligible]),
        showSymbol: true,
        symbolSize: 6,
        lineStyle: {
          width: 2.5,
          color: new echarts.graphic.LinearGradient(0, 0, 1, 0, [
            { offset: 0, color: brand },
            { offset: 1, color: ok },
          ]),
        },
        itemStyle: { color: brand, borderColor: cssVar('--bg-0'), borderWidth: 1.5 },
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: alpha(brand, 0.22) },
            { offset: 1, color: alpha(brand, 0) },
          ]),
        },
        markArea,
        markLine: {
          silent: true,
          symbol: 'none',
          lineStyle: { color: alpha(text3, 0.8), type: 'dashed' },
          label: { formatter: `当前 ${p.baseline}`, color: text3, fontSize: 11, position: 'insideEndTop' },
          data: [{ yAxis: p.baseline }],
        },
        markPoint,
      },
    ],
  };
});

watch(activeStage, (active) => {
  syncCurveHighlight(active);
});

watch(curveOption, () => {
  if (activeStage.value != null) {
    void nextTick(() => syncCurveHighlight(activeStage.value));
  }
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

const quickPresets = [
  { key: 'bigdata', label: '大数据开发应届生', tagline: 'SQL · Spark · Hive · Flink', accent: 'var(--l1-bigdata)', icon: Database },
  { key: 'llm', label: 'AI 大模型应用工程师', tagline: 'Python · PyTorch · LangChain · RAG', accent: 'var(--l1-llm)', icon: Sparkles },
  { key: 'backend', label: 'Java 后端开发应届生', tagline: 'Java · Spring Boot · MySQL · Redis', accent: 'var(--l1-backend)', icon: Server },
  { key: 'analyst', label: '商业数据分析师', tagline: 'SQL · Python · Tableau · Pandas', accent: 'var(--l1-analysis)', icon: BarChart3 },
] as const;

const scenarios = [
  { key: 'sprint', label: '4 周 · 突击冲刺', meta: '20h/周', weeks: 4, hoursPerWeek: 20 },
  { key: 'standard', label: '8 周 · 标准备战', meta: '12h/周', weeks: 8, hoursPerWeek: 12 },
  { key: 'deep', label: '16 周 · 扎实进阶', meta: '8h/周', weeks: 16, hoursPerWeek: 8 },
] as const;

function applyScenario(s: (typeof scenarios)[number]) {
  weeks.value = s.weeks;
  hoursPerWeek.value = s.hoursPerWeek;
}

onMounted(() => {
  void load();
});
</script>

<template>
  <div class="rm">
    <PageHeader eyebrow="S3 · Roadmap" title="学习路线" description="按「可解锁岗位 × 市场权重 ÷ 学习成本」与前置依赖排出分阶段路线，每学完一段重算一次可投岗位。">
      <template #meta>
        <span v-if="targetText" class="rm__target"><Target :size="13" />目标：{{ targetText }}</span>
        <span v-if="theta != null" class="rm__target num">θ = {{ theta.toFixed(2) }}</span>
        <span v-if="plan?.createdAt" class="text-12 text-ink-3 num">路线生成于 {{ plan.createdAt.replace('T', ' ').slice(0, 16) }}</span>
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
      <n-button size="small" @click="load(true)">重试</n-button>
    </EmptyState>
    <GlassCard v-else-if="!profileReady" class="rm__guide" tone="brand" padding="lg">
      <div class="rm__guide-body">
        <div class="rm__guide-head">
          <span class="rm__guide-icon"><Stethoscope :size="22" /></span>
          <div class="rm__guide-copy">
            <h2>先建立技能档案</h2>
            <p>学习路线从技能体检的缺口出发：先载入典型画像或手动完善技能档案，再按收益排序生成分阶段路线。</p>
          </div>
          <n-button type="primary" class="rm__guide-cta" @click="router.push('/app/check')">
            <template #icon><Stethoscope :size="16" /></template>
            去技能体检
          </n-button>
        </div>
        <div class="rm__preset-grid">
          <RouterLink
            v-for="p in quickPresets"
            :key="p.key"
            :to="`/app/check?preset=${p.key}`"
            class="rm__preset"
            :style="{ '--p-c': p.accent }"
          >
            <span class="rm__preset-icon"><component :is="p.icon" :size="16" /></span>
            <span class="rm__preset-text">
              <span class="rm__preset-name">{{ p.label }}</span>
              <span class="rm__preset-tags">{{ p.tagline }}</span>
            </span>
            <ChevronRight :size="15" class="rm__preset-go" />
          </RouterLink>
        </div>
      </div>
    </GlassCard>

    <template v-else>
      <!-- 参数与汇总 -->
      <GlassCard class="rm__ctrl" padding="lg">
        <div class="rm__scenarios" role="group" aria-label="备考情景快选">
          <span class="rm__scenarios-label"><Zap :size="13" />情景快选</span>
          <div class="rm__scenarios-list">
            <button
              v-for="sc in scenarios"
              :key="sc.key"
              type="button"
              class="rm__scenario"
              :class="{ 'is-active': weeks === sc.weeks && hoursPerWeek === sc.hoursPerWeek }"
              @click="applyScenario(sc)"
            >
              <span>{{ sc.label }}</span>
              <small class="num">{{ sc.meta }}</small>
            </button>
          </div>
        </div>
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

      <!-- 定向冲刺优先技能条 -->
      <div v-if="focusSkillIds.length" class="rm__focus-bar" role="status">
        <div class="rm__focus-main">
          <span class="rm__focus-label"><Crosshair :size="14" />定向冲刺优先技能：</span>
          <div class="rm__focus-chips">
            <span
              v-for="sk in focusSkillChips"
              :key="sk.skillId"
              class="rm__focus-chip"
              :style="{ '--fc': colorOfL1(sk.categoryL1) }"
            >
              <i aria-hidden="true" />{{ sk.skillName }}
            </span>
          </div>
        </div>
        <n-button size="tiny" quaternary :disabled="planning" @click="clearFocusSprint">
          <template #icon><RotateCcw :size="12" /></template>
          恢复默认全局排课
        </n-button>
      </div>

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
            <BaseChart ref="curveChart" :option="curveOption" :height="360" @mouseover="onChartHover" @globalout="activeStage = null" />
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
                  @update:checked="toggle(it)"
                />
                <SkillChip :name="it.skillName" :l1="it.categoryL1" :status="it.done ? 'have' : 'neutral'" size="sm" />
                <span class="rm-stage__hours num">{{ it.hours }} 学时</span>
                <span v-if="itemProfileLevel(it) === 'proficient'" class="rm-stage__prof-tag">
                  <Award :size="11" />已熟练
                </span>
                <span v-else-if="it.done" class="rm-stage__done-tag">
                  <Check :size="11" :stroke-width="3" />已完成
                </span>
                <span v-if="it.prereqs.length" class="rm-stage__pre">前置：{{ it.prereqs.join('、') }}</span>
                <span class="rm-stage__acts">
                  <button
                    v-if="it.done && itemProfileLevel(it) !== 'proficient'"
                    type="button"
                    class="rm-stage__act is-promote"
                    :disabled="promotingSkillId != null"
                    @click="promoteItem(it)"
                  >
                    <Loader2 v-if="promotingSkillId === it.skillId" :size="11" class="rm-spin" />
                    <Award v-else :size="11" />
                    <span>晋升熟练</span>
                  </button>
                  <button
                    type="button"
                    class="rm-stage__act"
                    @click="openGuide(it)"
                  >
                    <BookOpen :size="11" />
                    <span>实战指南</span>
                  </button>
                </span>
              </li>
            </ul>
          </article>
        </div>

        <!-- F4 黄金技术栈协同参考（可折叠紧凑面板） -->
        <GlassCard v-if="profile?.target" class="rm__stacks" padding="md">
          <button
            type="button"
            class="rm__stacks-toggle"
            :aria-expanded="stacksOpen"
            @click="stacksOpen = !stacksOpen"
          >
            <span class="rm__stacks-title">
              <Layers :size="15" />
              <b>黄金技术栈协同参考</b>
              <small>Louvain 社区 × 共现 Lift，辅助判断组合技能的协同溢价</small>
            </span>
            <ChevronDown :size="16" class="rm__stacks-chev" :class="{ 'is-open': stacksOpen }" />
          </button>
          <div v-if="stacksOpen" class="rm__stacks-body">
            <GoldenStacksPanel
              :category="profile.target.category"
              :region-scope="profile.target.regionScope"
              :education-level="profile.target.educationLevel"
              :theta="theta"
              :skills="profileSkills"
              :ready="profileReady"
              compact
              @simulate-stack="onSimulateStack"
            />
          </div>
        </GlassCard>
      </template>
    </template>

    <SkillSprintDrawer
      v-model:show="guideOpen"
      :skill-id="guideTarget?.skillId ?? null"
      :skill-name="guideTarget?.skillName"
      :category="profile?.target?.category"
      :done="guideTarget?.done"
      :profile-level="guideTarget?.profileLevel ?? null"
      @promoted="onSkillPromoted"
    />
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
.rm__guide-body {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.rm__guide-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
@media (max-width: 760px) {
  .rm__guide-head { flex-direction: column; }
}
.rm__guide-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 46px;
  height: 46px;
  border-radius: var(--radius-ctl);
  color: var(--brand);
  background: var(--grad-brand-soft);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 42%, transparent);
}
.rm__guide-copy {
  flex: 1;
  min-width: 0;
}
.rm__guide-copy h2 {
  margin: 0 0 6px;
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--text-1);
}
.rm__guide-copy p {
  margin: 0;
  max-width: 680px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--text-2);
}
.rm__guide-cta {
  flex-shrink: 0;
  align-self: center;
}
@media (max-width: 760px) {
  .rm__guide-cta { align-self: flex-start; }
}
.rm__preset-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 1180px) {
  .rm__preset-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 580px) {
  .rm__preset-grid { grid-template-columns: 1fr; }
}
.rm__preset {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 10px 14px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  color: var(--text-1);
  text-decoration: none;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.rm__preset:hover {
  transform: translateY(-1px);
  border-color: var(--p-c);
  background: var(--surface-2, var(--bg-2));
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--p-c) 36%, transparent);
}
.rm__preset-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  border: 1px solid color-mix(in srgb, var(--p-c) 42%, transparent);
  color: var(--p-c);
  background: color-mix(in srgb, var(--p-c) 12%, var(--surface-sunken));
}
.rm__preset-text {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}
.rm__preset-name {
  overflow: hidden;
  font-size: 12.5px;
  font-weight: 600;
  line-height: 18px;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rm__preset-tags {
  overflow: hidden;
  font-size: 12px;
  line-height: 16px;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rm__preset-go {
  flex-shrink: 0;
  color: var(--text-2);
  opacity: 0.75;
  transition: transform var(--dur-1) var(--ease), color var(--dur-1) var(--ease);
}
.rm__preset:hover .rm__preset-go {
  transform: translateX(2px);
  color: var(--p-c);
  opacity: 1;
}
.rm__ctrl { margin-bottom: var(--gutter); }
.rm__scenarios {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  margin-bottom: 16px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--line);
}
.rm__scenarios-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.05em;
  color: var(--brand);
}
.rm__scenarios-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.rm__scenario {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 30px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-sunken);
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-2);
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.rm__scenario small {
  font-size: 12px;
  color: var(--text-3);
}
.rm__scenario:hover {
  border-color: color-mix(in srgb, var(--brand) 60%, var(--line-strong));
  background: var(--surface-2, var(--bg-2));
  color: var(--text-1);
}
.rm__scenario.is-active {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-2, var(--bg-2)));
  color: var(--text-1);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--brand) 36%, transparent);
}
.rm__scenario.is-active small {
  color: var(--brand);
}
.rm__ctrl-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) minmax(0, 1.85fr);
  align-items: center;
  gap: 20px 30px;
}
@media (max-width: 1220px) {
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
}
.rm__kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  padding-left: 24px;
  border-left: 1px solid var(--line);
}
@media (max-width: 1220px) {
  .rm__kpis { padding-left: 0; border-left: 0; }
}
@media (max-width: 680px) {
  .rm__kpis { grid-template-columns: 1fr; }
}
.rm__kpi {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.rm__kpi > span {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-2);
}
.rm__kpi b {
  display: flex;
  align-items: baseline;
  gap: 4px;
  font-family: var(--font-num-cond);
  font-size: clamp(22px, 1.8vw, 28px);
  font-weight: 600;
  line-height: 1.25;
  color: var(--text-1);
  white-space: nowrap;
}
.rm__kpi b i {
  font-style: normal;
  font-size: var(--fs-16);
  color: var(--text-2);
}
.rm__kpi-hi {
  color: var(--ok);
}
.rm__kpi small {
  font-size: 12px;
  line-height: 1.4;
  color: var(--text-2);
}
.rm__progress {
  display: block;
  height: 6px;
  margin-top: 6px;
  border-radius: 999px;
  background: var(--surface-2, var(--bg-2));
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
  color: var(--text-2);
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
.rm__focus-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 14px;
  margin-bottom: var(--gutter);
  padding: 10px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 38%, var(--line));
  background: color-mix(in srgb, var(--brand) 8%, var(--surface-1, var(--surface)));
}
.rm__focus-main {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  min-width: 0;
}
.rm__focus-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--brand);
  white-space: nowrap;
}
.rm__focus-chips {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.rm__focus-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 23px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--fc, var(--brand)) 40%, var(--line));
  background: var(--surface-sunken);
  font-size: 12px;
  font-weight: 500;
  color: var(--text-1);
}
.rm__focus-chip i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--fc, var(--brand));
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
  padding: 16px 18px 16px 21px;
  border-radius: var(--radius-card);
  border: 1px solid color-mix(in srgb, var(--c) 26%, var(--line));
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  overflow: hidden;
  animation: rise 460ms var(--ease) both;
  animation-delay: calc(var(--i) * 60ms);
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.rm-stage::before {
  content: '';
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--c);
}
.rm-stage.is-active {
  border-color: var(--c);
  background: var(--surface-2, var(--bg-2));
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--c) 38%, transparent), var(--shadow-card);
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
  color: var(--text-2);
}
.rm-stage__gain {
  margin-left: auto;
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.rm-stage__gain small {
  margin-right: 4px;
  color: var(--text-2);
}
.rm-stage__gain b {
  font-size: var(--fs-16);
  color: var(--ok);
}
.rm-stage__reason {
  margin: 0;
  font-size: 12.5px;
  line-height: 20px;
  color: var(--text-2);
}
.rm-stage__items {
  display: flex;
  flex-direction: column;
  gap: 6px;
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
  padding: 4px 6px;
  margin: 0 -6px;
  border-radius: var(--radius-sm);
  transition:
    opacity var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease);
}
.rm-stage__items li.is-done {
  background: color-mix(in srgb, var(--ok) 7%, transparent);
}
.rm-stage__hours {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.rm-stage__done-tag,
.rm-stage__prof-tag {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 45%, transparent);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
  font-size: 11.5px;
  font-weight: 500;
  color: var(--ok);
}
.rm-stage__prof-tag {
  font-weight: 600;
}
.rm-stage__pre {
  font-size: 12px;
  color: var(--text-2);
}
.rm-stage__items li.is-done .rm-stage__hours,
.rm-stage__items li.is-done .rm-stage__pre {
  opacity: 0.7;
  text-decoration: line-through;
}
.rm-stage__acts {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
}
.rm-stage__act {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 23px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: 11.5px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.rm-stage__act:hover:not(:disabled) {
  border-color: color-mix(in srgb, var(--brand) 52%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
  color: var(--brand);
}
.rm-stage__act.is-promote {
  border-color: color-mix(in srgb, var(--ok) 44%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, var(--surface-sunken));
  color: var(--ok);
}
.rm-stage__act.is-promote:hover:not(:disabled) {
  border-color: var(--ok);
  background: color-mix(in srgb, var(--ok) 18%, var(--surface-sunken));
  color: var(--ok);
}
.rm-stage__act:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.rm-spin {
  animation: rm-spin 900ms linear infinite;
}
/* F4 黄金技术栈折叠参考区 */
.rm__stacks {
  margin-top: var(--gutter);
}
.rm__stacks-toggle {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  padding: 2px 0;
  border: 0;
  background: transparent;
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
}
.rm__stacks-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 10px;
  color: var(--brand);
}
.rm__stacks-title b {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.rm__stacks-title small {
  font-size: 12px;
  color: var(--text-3);
}
.rm__stacks-chev {
  flex-shrink: 0;
  color: var(--text-3);
  transition: transform var(--dur-2) var(--ease);
}
.rm__stacks-chev.is-open {
  transform: rotate(180deg);
}
.rm__stacks-body {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid var(--line);
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
}
@keyframes pulse {
  50% { opacity: 0.3; }
}
@keyframes rm-spin {
  to { transform: rotate(360deg); }
}

/* ========== Obsidian Roadmap Precision Overrides ========== */
html[data-theme='obsidian'] .rm__progress i {
  background: var(--brand);
}
</style>
