<script setup lang="ts">
/**
 * 驾驶舱：我的求职总览。
 * - 问候 + 目标（来自档案）；中央群体匹配度仪表（用档案调 diagnose）；「下一步最值得学」= 缺口第一名。
 * - KPI：当前可投岗位、档案技能数、路线进度（getCurrentPlan）、市场中位薪资（overview）。
 * - 我 vs 市场迷你雷达；五步导航快捷卡（带各步状态）；市场要闻（overview KPI + AI 新兴技能渗透趋势）。
 * - 档案为空时引导去技能体检。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, NTooltip } from 'naive-ui';
import type { EChartsOption } from 'echarts';
import { ArrowRight, BarChart3, BookmarkCheck, BookOpenCheck, Briefcase, ChevronRight, Compass, Database, FileText, GitCompareArrows, IdCard, MonitorPlay, Radar, Route, ScanSearch, Server, Sparkles, Stethoscope, Target, Wallet, Zap } from 'lucide-vue-next';
import { getEmergingTrend, getOverview } from '@/api/market';
import type { BookmarkItem, BookmarkStatus, Diagnosis, EmergingTrend, LearningPlan, Overview, Profile } from '@/api/types';
import GlassCard from '@/components/common/GlassCard.vue';
import GaugeRing from '@/components/common/GaugeRing.vue';
import KpiTile from '@/components/common/KpiTile.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import LetterPullup from '@/components/effects/LetterPullup.vue';
import { meVsMarketRadar } from '@/components/job/meVsMarketRadar';
import { emergingGroupLabel, regionLabel } from '@/components/job/labels';
import { useAuthStore } from '@/stores/auth';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { useShortlistStore } from '@/stores/shortlist';
import { cssVar } from '@/theme/cssVar';
import { colorOfL1 } from '@/theme/skillColors';
import { formatCompact, formatNumber, formatPercent } from '@/utils/format';
import CareerReportModal from './components/CareerReportModal.vue';

const router = useRouter();
const auth = useAuthStore();
const career = useCareerStore();
const dims = useDimsStore();
const shortlist = useShortlistStore();

const reportOpen = ref(false);

const loading = ref(true);
const diagLoading = ref(false);
const profile = ref<Profile | null>(null);
const plan = ref<LearningPlan | null>(null);
const overview = ref<Overview | null>(null);
const trend = ref<EmergingTrend[]>([]);
const diag = ref<Diagnosis | null>(null);
const diagError = ref('');

const profileReady = computed(() => Boolean(profile.value?.target?.category && profile.value.target.educationLevel && profile.value.skills.length));
const hasSkills = computed(() => Boolean(profile.value?.skills.length));

const quickPresets = [
  { key: 'bigdata', label: '大数据开发应届生', accent: 'var(--l1-bigdata)', icon: Database },
  { key: 'llm', label: 'AI 大模型应用工程师', accent: 'var(--l1-llm)', icon: Sparkles },
  { key: 'backend', label: 'Java 后端开发应届生', accent: 'var(--l1-backend)', icon: Server },
  { key: 'analyst', label: '商业数据分析师', accent: 'var(--l1-analysis)', icon: BarChart3 },
] as const;

/** 待体检幽灵仪表的 270° 刻度 */
const ghostTicks = Array.from({ length: 31 }, (_, i) => {
  const a = ((135 + i * 9) * Math.PI) / 180;
  const major = i % 5 === 0;
  const r1 = 96;
  const r2 = major ? 89 : 92;
  return { x1: 100 + r1 * Math.cos(a), y1: 100 + r1 * Math.sin(a), x2: 100 + r2 * Math.cos(a), y2: 100 + r2 * Math.sin(a), major };
});

const greeting = computed(() => {
  const h = new Date().getHours();
  const word = h < 5 ? '夜深了' : h < 11 ? '早上好' : h < 13 ? '中午好' : h < 18 ? '下午好' : '晚上好';
  return `${word}，${auth.displayName || '同学'}`;
});
const targetText = computed(() => {
  const t = profile.value?.target;
  if (!t?.category) return '';
  return `${dims.categoryName(t.category)} · ${regionLabel(t.regionScope)} · ${t.educationLevel}`;
});

let alive = true;
onBeforeUnmount(() => {
  alive = false;
});

async function runCockpitDiagnose(p: Profile) {
  const t = p.target;
  if (!alive || !t?.category || !t.educationLevel || !p.skills.length) return;
  diagLoading.value = true;
  diagError.value = '';
  try {
    const d = await career.diagnoseCached({
      category: t.category,
      regionScope: t.regionScope,
      educationLevel: t.educationLevel,
    });
    if (!alive) return;
    diag.value = d;
  } catch (e) {
    if (!alive) return;
    diagError.value = (e as Error).message;
  } finally {
    if (alive) diagLoading.value = false;
  }
}

onMounted(() => {
  const profileTask = career
    .loadProfile()
    .then((p) => {
      if (!alive) return;
      profile.value = p;
      if (p.skills.length && p.target?.category && p.target.educationLevel) {
        void runCockpitDiagnose(p);
      }
    })
    .catch(() => undefined);

  const planTask = career
    .loadCurrentPlan()
    .then((cur) => {
      if (alive) plan.value = cur;
    })
    .catch(() => undefined);

  const ovTask = getOverview()
    .then((ov) => {
      if (alive) overview.value = ov;
    })
    .catch(() => undefined);

  const trTask = getEmergingTrend()
    .then((tr) => {
      if (alive) trend.value = tr;
    })
    .catch(() => undefined);

  const dimsTask = dims.loadDims().catch(() => undefined);

  // 备选池并行预热，不阻塞首屏主数据渲染
  void shortlist.ensureLoaded().catch(() => undefined);

  void Promise.all([profileTask, planTask, ovTask, trTask, dimsTask]).finally(() => {
    if (alive) loading.value = false;
  });
});

// ---------- KPI ----------
const kpi = (key: string) => overview.value?.kpis.find((k) => k.key === key) ?? null;
const planItems = computed(() => plan.value?.stages.flatMap((s) => s.items) ?? []);
const planDone = computed(() => planItems.value.filter((i) => i.done).length);
const proficientCnt = computed(() => profile.value?.skills.filter((s) => s.level === 'proficient').length ?? 0);
const next = computed(() => diag.value?.gaps[0] ?? null);

// ---------- 五步导航 ----------
type Tone = 'ok' | 'brand' | 'gap' | 'muted';
const steps = computed(() => {
  const d = diag.value;
  const jobCnt = kpi('job_cnt')?.value;
  const planTotal = planItems.value.length;
  return [
    { no: '01 · S6', title: '看市场', service: '六维洞察', desc: '六维看岗位分布、技能热度、薪资与 AI 新兴趋势', icon: Radar, to: '/app/insight', status: jobCnt != null ? `${formatCompact(jobCnt)} 个岗位在库` : '六维分析', tone: 'brand' as Tone },
    { no: '02 · S1', title: '读岗位', service: 'JD 透镜', desc: '抽出必备 / 加分技能，标出原文证据与市场价值', icon: ScanSearch, to: '/app/lens', status: '粘贴 JD 即解析', tone: 'brand' as Tone },
    {
      no: '03 · S2',
      title: '诊断自己',
      service: '技能体检',
      desc: '对照目标岗位群，算匹配度、可投岗位与关键缺口',
      icon: Stethoscope,
      to: '/app/check',
      status: d ? `匹配度 ${formatPercent(d.match, 0)}` : diagError.value ? '体检失败，去重试' : profileReady.value ? '体检中…' : '待建立档案',
      tone: (d ? 'ok' : 'gap') as Tone,
    },
    {
      no: '04 · S3',
      title: '规划路线',
      service: '学习路线',
      desc: '按「可解锁 × 权重 ÷ 成本」排出分阶段学习路线',
      icon: Route,
      to: '/app/roadmap',
      status: plan.value ? (planTotal && planDone.value === planTotal ? '路线已全部完成' : `进度 ${planDone.value} / ${planTotal}`) : '尚未生成',
      tone: (plan.value ? (planTotal && planDone.value === planTotal ? 'ok' : 'brand') : 'gap') as Tone,
    },
    {
      no: '05 · S4',
      title: '精准投递',
      service: '岗位匹配',
      desc: '逐岗算匹配分，标出学历、经验门槛与薪资分位',
      icon: Target,
      to: '/app/jobs',
      status: d ? `当前可投 ${formatNumber(d.eligible)} 个` : '体检后可用',
      tone: (d ? (d.eligible > 0 ? 'ok' : 'gap') : 'muted') as Tone,
    },
  ];
});

// ---------- 雷达 ----------
const radarOption = computed(() => (diag.value ? meVsMarketRadar(diag.value.radar, { mini: true }) : {}));

// ---------- 意向备选池 & 投递漏斗 ----------
const funnelStages: Array<{ key: BookmarkStatus; label: string; tone: 'brand' | 'violet' | 'gap' | 'ok' }> = [
  { key: 'saved', label: '已收藏', tone: 'brand' },
  { key: 'applied', label: '已投递', tone: 'violet' },
  { key: 'interview', label: '面试中', tone: 'gap' },
  { key: 'offer', label: '已拿 Offer', tone: 'ok' },
];

const bookmarkStatusLabel: Record<BookmarkStatus, string> = {
  saved: '已收藏',
  applied: '已投递',
  interview: '面试中',
  offer: '已拿 Offer',
};

const recentBookmarks = computed<BookmarkItem[]>(() => {
  const active = shortlist.items.filter((it) => it.available !== false);
  const list = active.length ? active : shortlist.items;
  return [...list]
    .sort((a, b) => (b.updatedAt || b.createdAt || '').localeCompare(a.updatedAt || a.createdAt || ''))
    .slice(0, 3);
});

const funnelSubtitle = computed(() => {
  const total = shortlist.counts.all;
  if (!total) return '追踪收藏、投递、面试与 Offer 进度';
  return `共收藏 ${formatNumber(total)} 个意向岗位${shortlist.compareCount ? ` · 已勾选 ${shortlist.compareCount}/4 项对比` : ''}`;
});

function bookmarkMatchTone(item: BookmarkItem): 'is-ok' | 'is-gap' | 'is-risk' | 'is-muted' {
  if (item.eduOk === false) return 'is-risk';
  if (item.matchScore == null) return 'is-muted';
  return item.matchScore >= 0.6 ? 'is-ok' : 'is-gap';
}

// ---------- 市场要闻 ----------
const newsKpis = computed(() =>
  [
    { key: 'job_cnt', label: '在库岗位', fmt: (v: number) => formatNumber(v), unit: '个' },
    { key: 'company_cnt', label: '招聘企业', fmt: (v: number) => formatNumber(v), unit: '家' },
    { key: 'city_cnt', label: '覆盖城市', fmt: (v: number) => formatNumber(v), unit: '座' },
    { key: 'fresh_ratio', label: '应届友好占比', fmt: (v: number) => formatPercent(v, 1), unit: '' },
    { key: 'ai_ratio', label: 'AI 相关岗位占比', fmt: (v: number) => formatPercent(v, 1), unit: '' },
    { key: 'llm_ratio', label: '大模型相关占比', fmt: (v: number) => formatPercent(v, 1), unit: '' },
  ]
    .map((k) => ({ ...k, kpi: kpi(k.key) }))
    .filter((k) => k.kpi?.value != null),
);
const postedRange = computed(() => kpi('posted_range')?.text ?? '');

const groupColor = (g: string) =>
  ({ ai_core: colorOfL1('ai_ml'), llm_app: colorOfL1('llm'), ai_tool: cssVar('--brand'), bigdata_base: colorOfL1('bigdata') })[g] ?? colorOfL1(null);

/** 技能组整体（skillId = _ALL_）按窗口排好的序列 */
const groups = computed(() => {
  const rows = trend.value.filter((r) => r.skillId === '_ALL_');
  const windows = [...new Map(rows.map((r) => [r.windowId, { id: r.windowId, label: r.windowLabel || r.windowId, sort: r.sortNo ?? 0 }])).values()].sort((a, b) => a.sort - b.sort);
  const byGroup = new Map<string, EmergingTrend[]>();
  for (const r of rows) byGroup.set(r.emergingGroup, [...(byGroup.get(r.emergingGroup) ?? []), r]);
  const series = [...byGroup.entries()].map(([g, list]) => ({
    group: g,
    name: emergingGroupLabel[g] ?? g,
    values: windows.map((w) => list.find((x) => x.windowId === w.id) ?? null),
  }));
  return { windows, series };
});

/** 头条：对比首尾窗口，只写数据里有的数（单位：百分点） */
const headlines = computed(() =>
  groups.value.series
    .filter((s) => s.group !== 'bigdata_base')
    .map((s) => {
      const first = s.values.find((v) => v?.pen != null);
      const last = [...s.values].reverse().find((v) => v?.pen != null);
      if (!first || !last || first === last) return null;
      return { name: s.name, color: groupColor(s.group), from: first.pen!, to: last.pen!, delta: (last.pen! - first.pen!) * 100, n: last.nJobs };
    })
    .filter((x): x is NonNullable<typeof x> => x != null)
    .sort((a, b) => b.delta - a.delta),
);

const trendOption = computed<EChartsOption>(() => {
  const { windows, series } = groups.value;
  return {
    grid: { left: 4, right: 12, top: 36, bottom: 4, containLabel: true },
    legend: { type: 'scroll', top: 0, left: 0, right: 0 },
    tooltip: {
      trigger: 'axis',
      valueFormatter: (v) => (typeof v === 'number' ? `${v.toFixed(1)}%` : '—'),
    },
    xAxis: { type: 'category', data: windows.map((w) => w.label), boundaryGap: true, axisLabel: { fontSize: 11, interval: 0, formatter: (v: string) => v.replace('～', '\n～') } },
    yAxis: { type: 'value', axisLabel: { formatter: '{value}%' } },
    series: series.map((s) => ({
      type: 'line',
      name: s.name,
      data: s.values.map((v) => (v?.pen != null ? +(v.pen * 100).toFixed(2) : null)),
      showSymbol: true,
      symbolSize: 6,
      smooth: 0.3,
      lineStyle: { width: s.group === 'bigdata_base' ? 1.5 : 2.5, type: s.group === 'bigdata_base' ? 'dashed' : 'solid', color: groupColor(s.group) },
      itemStyle: { color: groupColor(s.group) },
    })),
  };
});
</script>

<template>
  <div class="cp">
    <!-- 首屏：问候 + 仪表 + 下一步 -->
    <GlassCard class="cp__hero" tone="brand" glow padding="lg">
      <svg class="cp__watermark" viewBox="0 0 200 200" aria-hidden="true">
        <circle cx="100" cy="100" r="92" fill="none" stroke="currentColor" stroke-width="0.8" stroke-dasharray="3 5" />
        <circle cx="100" cy="100" r="68" fill="none" stroke="currentColor" stroke-width="0.8" />
        <path d="M100 14 L108 100 L100 186 L92 100 Z" fill="currentColor" opacity="0.35" />
        <path d="M14 100 L100 92 L186 100 L100 108 Z" fill="currentColor" opacity="0.2" />
      </svg>
      <div class="cp__hero-grid">
        <div class="cp__hello">
          <p class="eyebrow">HUB · 我的求职驾驶舱</p>
          <LetterPullup as="h1" :text="greeting" class="cp__greet" :delay="45" />
          <p v-if="targetText" class="cp__target"><Compass :size="15" />目标：<b>{{ targetText }}</b></p>
          <p v-else-if="!loading" class="cp__target is-empty"><Compass :size="15" />还没有设定求职目标</p>
          <div v-if="profile?.skills.length" class="cp__chips">
            <SkillChip v-for="s in profile.skills.slice(0, 8)" :key="s.skillId" :name="s.skillName" :l1="s.categoryL1" :status="s.level === 'proficient' ? 'have' : 'neutral'" size="sm" />
            <span v-if="profile.skills.length > 8" class="cp__more">+{{ profile.skills.length - 8 }}</span>
          </div>
          <div class="cp__hero-actions">
            <n-button v-if="!hasSkills && !loading" type="primary" @click="router.push('/app/check?preset=bigdata')">
              <template #icon><Zap :size="16" /></template>
              一键载入典型画像
            </n-button>
            <n-button v-else-if="!profileReady && !loading" type="primary" @click="router.push('/app/check')">
              <template #icon><Stethoscope :size="16" /></template>
              去技能体检，建立档案
            </n-button>
            <n-button v-else secondary @click="router.push('/app/check')">
              <template #icon><IdCard :size="16" /></template>
              编辑技能档案
            </n-button>
            <n-button secondary @click="reportOpen = true">
              <template #icon><FileText :size="16" /></template>
              诊断报告
            </n-button>
            <n-button secondary tag="a" href="/screen" target="_blank" rel="noopener">
              <template #icon><MonitorPlay :size="16" /></template>
              3D 数据大屏
            </n-button>
          </div>
        </div>

        <div class="cp__gauge" :class="{ 'is-ghost': !loading && !diagLoading && !diag }">
          <SkeletonBlock v-if="loading || diagLoading" circle :height="210" />
          <GaugeRing v-else-if="diag" :value="diag.match" :size="210" :thickness="14" label="群体匹配度" :sublabel="`${diag.group.categoryCn} · 样本 ${formatNumber(diag.group.nGroup)}`" />
          <div v-else class="cp__ghost-gauge" role="img" aria-label="群体匹配度 待体检，载入画像后生成匹配度">
            <svg viewBox="0 0 200 200" class="cp__ghost-svg" aria-hidden="true">
              <g class="cp__ghost-ticks">
                <line v-for="(t, i) in ghostTicks" :key="i" :x1="t.x1" :y1="t.y1" :x2="t.x2" :y2="t.y2" :class="{ 'is-major': t.major }" />
              </g>
              <circle cx="100" cy="100" r="81" class="cp__ghost-track" />
              <circle cx="100" cy="100" r="65" class="cp__ghost-inner" />
            </svg>
            <div class="cp__ghost-center">
              <span class="cp__ghost-tag">群体匹配度</span>
              <b class="cp__ghost-title">{{ diagError ? '待重试' : '待体检' }}</b>
              <span class="cp__ghost-sub">{{ diagError ? '体检失败，请重新检测' : '载入画像后生成匹配度' }}</span>
            </div>
          </div>
        </div>

        <div class="cp__next">
          <p class="cp__next-k"><Sparkles :size="14" />下一步最值得学</p>
          <SkeletonBlock v-if="loading || diagLoading" :lines="3" :height="16" />
          <template v-else-if="next && diag">
            <div class="cp__next-head">
              <div class="cp__next-skill-wrap">
                <i class="cp__next-dot" :style="{ background: colorOfL1(next.categoryL1) }" aria-hidden="true" />
                <b class="cp__next-skill" :style="{ color: colorOfL1(next.categoryL1) }" :title="next.skillName">{{ next.skillName }}</b>
              </div>
              <n-tooltip placement="top" :style="{ maxWidth: '280px' }">
                <template #trigger>
                  <span class="cp__next-pill" tabindex="0">
                    <b class="cp__next-num num-cond">+{{ formatNumber(next.unlock) }} 岗</b>
                    <span class="cp__next-pct num">+{{ formatPercent(next.unlockPct, 1) }}</span>
                  </span>
                </template>
                +{{ formatPercent(next.unlockPct, 1) }} = 新增可投 {{ formatNumber(next.unlock) }} ÷ 目标群 {{ formatNumber(diag.totalInGroup) }} 个岗位
              </n-tooltip>
            </div>
            <p class="cp__next-sub num">
              <span>{{ formatPercent(next.pen, 1) }} 目标岗要求</span>
              <span aria-hidden="true">·</span>
              <span>约 {{ next.learnCost * 15 }}h</span>
              <span aria-hidden="true">·</span>
              <span class="cp__next-range">可投 {{ formatNumber(diag.eligible) }} → {{ formatNumber(diag.eligible + next.unlock) }}</span>
            </p>
            <div class="cp__next-actions">
              <n-button type="primary" size="small" @click="router.push('/app/roadmap')">
                排进学习路线<template #icon><ArrowRight :size="14" /></template>
              </n-button>
              <n-button quaternary size="small" @click="router.push('/app/check')">全部缺口</n-button>
            </div>
          </template>
          <template v-else-if="diag">
            <p class="cp__next-line">目标岗位群的高权重技能你都已具备</p>
            <n-button size="small" type="primary" @click="router.push('/app/jobs')">直接去岗位匹配</n-button>
          </template>
          <p v-else-if="diagError" class="cp__next-sub">体检计算失败：{{ diagError }}</p>
          <p v-else class="cp__next-sub">完成技能体检后，这里会告诉你先学什么、学完能多投多少岗位。</p>
        </div>
      </div>
    </GlassCard>

    <!-- KPI -->
    <div class="cp__kpis">
      <GlassCard padding="sm" hoverable>
        <KpiTile label="当前可投岗位" :value="diag?.eligible ?? null" unit="个" :icon="Briefcase" tone="ok" :loading="loading || diagLoading" hint="目标岗位群中，岗位匹配度 ≥ θ（0.6）且学历达标的岗位数">
          <template #footer>
            <span class="cp__kpi-sub num">{{ diag ? `目标群共 ${formatNumber(diag.totalInGroup)} 个` : '完成体检后生成' }}</span>
          </template>
        </KpiTile>
      </GlassCard>
      <GlassCard padding="sm" hoverable>
        <KpiTile label="档案技能数" :value="profile ? profile.skills.length : null" unit="项" :icon="IdCard" tone="brand" :loading="loading" hint="技能档案中的技能数，熟练按 1、了解按 0.5 参与匹配">
          <template #footer>
            <span class="cp__kpi-sub num">{{ profile && profile.skills.length ? `熟练 ${proficientCnt} · 了解 ${profile.skills.length - proficientCnt}` : '载入画像后统计' }}</span>
          </template>
        </KpiTile>
      </GlassCard>
      <GlassCard padding="sm" hoverable>
        <KpiTile
          label="路线进度"
          :value="plan && planItems.length ? (planDone / planItems.length) * 100 : null"
          unit="%"
          :icon="BookOpenCheck"
          tone="violet"
          :loading="loading"
          hint="当前学习路线中已勾选完成的技能占比"
        >
          <template #footer>
            <span class="cp__kpi-sub num">{{ plan && planItems.length ? `已完成 ${planDone} / ${planItems.length} 项技能` : profileReady ? '尚未生成学习路线' : '完成体检后生成' }}</span>
          </template>
        </KpiTile>
      </GlassCard>
      <GlassCard padding="sm" hoverable>
        <KpiTile
          label="市场月薪中位数"
          :value="kpi('salary_median')?.value ?? null"
          unit="元/月"
          :icon="Wallet"
          tone="gap"
          :loading="loading"
          hint="全部有效薪资岗位的月薪中位数（元/月，精确分位）"
        >
          <template #footer>
            <span class="cp__kpi-sub num">{{ kpi('salary_coverage')?.value != null ? `薪资覆盖率 ${formatPercent(kpi('salary_coverage')?.value, 1)}` : '全库有效薪资口径' }}</span>
          </template>
        </KpiTile>
      </GlassCard>
    </div>

    <div class="cp__mid">
      <!-- 雷达 -->
      <GlassCard class="cp__radar" title="我 vs 目标市场" subtitle="按技能大类的权重覆盖">
        <template #extra>
          <span v-if="profileReady" class="cp__legend"><i class="is-me" />我<i class="is-mk" />市场</span>
        </template>
        <BaseChart v-if="profileReady" :option="radarOption" :height="250" :loading="loading || diagLoading" :empty="!diagLoading && !diag?.radar.length" :empty-text="diagError ? '体检计算失败' : '暂无雷达维度'" :empty-description="diagError" />
        <div v-else-if="!loading" class="cp__radar-empty" role="status">
          <div class="cp__radar-empty-head">
            <span class="cp__radar-empty-icon"><Stethoscope :size="18" /></span>
            <div>
              <p class="cp__radar-empty-title">还没有技能档案</p>
              <p class="cp__radar-empty-desc">选一个典型应届画像，立即生成你与目标市场的双层雷达</p>
            </div>
          </div>
          <div class="cp__preset-grid">
            <RouterLink
              v-for="p in quickPresets"
              :key="p.key"
              :to="`/app/check?preset=${p.key}`"
              class="cp__preset"
              :style="{ '--p-c': p.accent }"
            >
              <span class="cp__preset-icon"><component :is="p.icon" :size="14" /></span>
              <span class="cp__preset-name">{{ p.label }}</span>
              <ChevronRight :size="14" class="cp__preset-go" />
            </RouterLink>
          </div>
          <div class="cp__radar-empty-foot">
            <n-button size="small" quaternary @click="router.push('/app/check')">
              手动建立技能档案
              <template #icon><ArrowRight :size="14" /></template>
            </n-button>
          </div>
        </div>
        <SkeletonBlock v-else :height="250" />
      </GlassCard>

      <!-- 五步导航 -->
      <GlassCard class="cp__steps" title="五步求职导航" subtitle="看市场 → 读岗位 → 诊断自己 → 规划路线 → 精准投递">
        <ol class="steps">
          <li v-for="(s, i) in steps" :key="s.no" :style="{ '--i': i }">
            <RouterLink :to="s.to" class="step" :data-tone="s.tone">
              <span class="step__no num">{{ s.no }}</span>
              <span class="step__icon"><component :is="s.icon" :size="20" :stroke-width="1.8" /></span>
              <b class="step__title">{{ s.title }}</b>
              <span class="step__svc">{{ s.service }}</span>
              <span class="step__desc">{{ s.desc }}</span>
              <span class="step__status">{{ s.status }}</span>
              <ChevronRight class="step__go" :size="16" />
            </RouterLink>
          </li>
        </ol>
      </GlassCard>
    </div>

    <!-- 意向备选池 & 投递漏斗 -->
    <GlassCard class="cp__funnel" title="意向备选池 & 投递漏斗" :subtitle="funnelSubtitle">
      <template #extra>
        <n-button v-if="shortlist.counts.all >= 2" secondary size="small" @click="router.push('/app/shortlist?tab=compare')">
          <template #icon><GitCompareArrows :size="14" /></template>
          去横向对比
        </n-button>
        <n-button quaternary size="small" @click="router.push('/app/shortlist')">
          备选池<template #icon><ArrowRight :size="14" /></template>
        </n-button>
      </template>

      <div class="cp__funnel-grid">
        <div class="funnel-stages" aria-label="投递状态漏斗">
          <template v-for="(st, idx) in funnelStages" :key="st.key">
            <RouterLink to="/app/shortlist" class="funnel-pill" :data-tone="st.tone">
              <b class="funnel-pill__num num">{{ formatNumber(shortlist.counts[st.key]) }}</b>
              <span class="funnel-pill__label"><i aria-hidden="true" />{{ st.label }}</span>
            </RouterLink>
            <ChevronRight v-if="idx < funnelStages.length - 1" :size="13" class="funnel-arrow" aria-hidden="true" />
          </template>
        </div>

        <div class="funnel-recent">
          <SkeletonBlock v-if="shortlist.loading && !shortlist.loaded" :lines="3" :height="22" />
          <ul v-else-if="recentBookmarks.length" class="funnel-list">
            <li v-for="bm in recentBookmarks" :key="bm.jobId">
              <RouterLink to="/app/shortlist" class="funnel-row">
                <div class="funnel-row__main">
                  <b class="funnel-row__title" :title="bm.jobTitle || bm.jobId">{{ bm.jobTitle || bm.jobId }}</b>
                  <span class="funnel-row__meta">
                    {{ bm.companyName || '未知企业' }} · {{ bm.city || '未知城市' }}
                    <template v-if="bm.salaryText"> · {{ bm.salaryText }}</template>
                  </span>
                </div>
                <div class="funnel-row__badges">
                  <span v-if="bm.matchScore != null" class="funnel-badge num" :class="bookmarkMatchTone(bm)">
                    {{ formatPercent(bm.matchScore, 0) }}
                  </span>
                  <span class="funnel-status" :data-status="bm.status">
                    {{ bookmarkStatusLabel[bm.status] ?? bm.status }}
                  </span>
                </div>
              </RouterLink>
            </li>
          </ul>
          <div v-else class="funnel-empty">
            <span class="funnel-empty__icon"><BookmarkCheck :size="16" /></span>
            <p class="funnel-empty__text">暂未收藏意向岗位，收藏后可在这里追踪投递进展或一键横向对比。</p>
            <n-button size="small" secondary @click="router.push('/app/jobs')">
              <template #icon><Target :size="14" /></template>
              去岗位匹配挑选意向岗
            </n-button>
          </div>
        </div>
      </div>
    </GlassCard>

    <!-- 市场要闻 -->
    <GlassCard class="cp__news" title="市场要闻" :subtitle="overview?.batch.dt ? `数据批次 ${overview.batch.dt}${postedRange ? ` · 岗位发布于 ${postedRange}` : ''}` : ''">
      <template #extra>
        <n-button quaternary size="small" @click="router.push('/app/insight')">六维分析<template #icon><ArrowRight :size="14" /></template></n-button>
      </template>
      <div class="cp__news-grid">
        <div class="cp__news-left">
          <ul v-if="newsKpis.length" class="news-kpis">
            <li v-for="k in newsKpis" :key="k.key">
              <n-tooltip v-if="k.kpi?.text" placement="top" :style="{ maxWidth: '280px' }">
                <template #trigger>
                  <div class="news-kpi has-tip" tabindex="0">
                    <span>{{ k.label }}</span>
                    <b class="num">{{ k.fmt(k.kpi!.value!) }}<small v-if="k.unit">{{ k.unit }}</small></b>
                  </div>
                </template>
                {{ k.kpi.text }}
              </n-tooltip>
              <div v-else class="news-kpi">
                <span>{{ k.label }}</span>
                <b class="num">{{ k.fmt(k.kpi!.value!) }}<small v-if="k.unit">{{ k.unit }}</small></b>
              </div>
            </li>
          </ul>
          <SkeletonBlock v-else-if="loading" :lines="3" :height="20" />
          <p v-else class="text-12 text-ink-3">市场指标暂不可用。</p>

          <ul v-if="headlines.length" class="headlines">
            <li v-for="h in headlines" :key="h.name" :style="{ '--c': h.color }">
              <i />
              <span>
                <b>{{ h.name }}</b>技能渗透率 {{ formatPercent(h.from, 1) }} → <b class="num">{{ formatPercent(h.to, 1) }}</b>
                <em class="num" :class="{ 'is-down': h.delta < 0 }">{{ h.delta >= 0 ? '+' : '' }}{{ h.delta.toFixed(1) }} 个百分点</em>
              </span>
            </li>
          </ul>
        </div>
        <div class="cp__news-chart">
          <p class="cp__chart-title">AI 新兴技能渗透率 · 按岗位发布时间窗口</p>
          <BaseChart :option="trendOption" :height="240" :loading="loading" :empty="!loading && !groups.series.length" empty-text="暂无趋势数据" />
        </div>
      </div>
    </GlassCard>

    <CareerReportModal v-model:show="reportOpen" />
  </div>
</template>

<style scoped>
.cp {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
/* 首屏 */
.cp__hero {
  overflow: hidden;
}
.cp__watermark {
  position: absolute;
  right: 26%;
  top: 50%;
  width: 340px;
  height: 340px;
  transform: translateY(-50%);
  color: var(--brand);
  opacity: 0.1;
  pointer-events: none;
  animation: cp-spin 90s linear infinite;
}
@keyframes cp-spin {
  to { transform: translateY(-50%) rotate(360deg); }
}
.cp__hero::after {
  content: '';
  position: absolute;
  right: -120px;
  top: -160px;
  width: 520px;
  height: 520px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(124, 140, 255, 0.16), transparent 65%);
  pointer-events: none;
}
.cp__hero-grid {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) auto minmax(0, 1fr);
  align-items: center;
  gap: 24px 40px;
}
@media (max-width: 1180px) {
  .cp__hero-grid { grid-template-columns: minmax(0, 1fr) auto; }
  .cp__next { grid-column: 1 / -1; }
}
@media (max-width: 720px) {
  .cp__hero-grid { grid-template-columns: 1fr; justify-items: stretch; }
  .cp__gauge { justify-self: center; }
}
.cp__hello {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.cp__greet {
  margin: 0;
  font-size: var(--fs-28);
  font-weight: 700;
  line-height: 36px;
  color: var(--text-1);
}
.cp__target {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: var(--fs-14);
  color: var(--text-2);
}
.cp__target b { color: var(--text-1); font-weight: 600; }
.cp__target svg { color: var(--brand); }
.cp__target.is-empty { color: var(--gap); }
.cp__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.cp__more {
  align-self: center;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cp__hero-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 6px;
}
.cp__gauge {
  position: relative;
  display: grid;
  place-items: center;
  padding: 10px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(45, 212, 230, 0.12), transparent 68%);
  box-shadow: inset 0 0 0 1px rgba(45, 212, 230, 0.16);
}
.cp__gauge.is-ghost {
  background: radial-gradient(circle, rgba(45, 212, 230, 0.08), rgba(124, 140, 255, 0.04) 52%, transparent 72%);
  box-shadow: inset 0 0 0 1px rgba(130, 175, 255, 0.22);
}
.cp__ghost-gauge {
  position: relative;
  width: 210px;
  height: 210px;
  flex-shrink: 0;
}
.cp__ghost-svg {
  width: 100%;
  height: 100%;
  overflow: visible;
}
.cp__ghost-ticks line {
  stroke: rgba(130, 175, 255, 0.22);
  stroke-width: 1;
}
.cp__ghost-ticks line.is-major {
  stroke: rgba(130, 175, 255, 0.42);
  stroke-width: 1.5;
}
.cp__ghost-track {
  fill: none;
  stroke: rgba(45, 212, 230, 0.34);
  stroke-width: 10;
  stroke-dasharray: 8 7;
  stroke-linecap: round;
}
.cp__ghost-inner {
  fill: none;
  stroke: rgba(124, 140, 255, 0.24);
  stroke-width: 1;
  stroke-dasharray: 3 5;
}
.cp__ghost-center {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  padding: 0 26px;
  text-align: center;
}
.cp__ghost-tag {
  font-size: 12px;
  color: var(--text-2);
  letter-spacing: 0.04em;
}
.cp__ghost-title {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.2;
  letter-spacing: 0.06em;
  color: var(--text-1);
  text-shadow: 0 0 18px rgba(45, 212, 230, 0.32);
}
.cp__ghost-sub {
  font-size: 12.5px;
  line-height: 1.4;
  color: var(--text-2);
}
.cp__next {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 18px 20px;
  border-radius: var(--radius-card);
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: linear-gradient(140deg, color-mix(in srgb, var(--gap) 12%, transparent), transparent 70%);
  box-shadow: var(--glow-gap);
}
.cp__next-k {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: var(--fs-12);
  font-weight: 600;
  letter-spacing: 0.08em;
  color: var(--gap);
}
.cp__next-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  min-width: 0;
}
.cp__next-skill-wrap {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1 1 auto;
}
.cp__next-dot {
  width: 8px;
  height: 8px;
  flex-shrink: 0;
  border-radius: 50%;
}
.cp__next-line {
  margin: 0;
  font-size: var(--fs-14);
  line-height: 1.5;
  color: var(--text-1);
}
.cp__next-skill {
  overflow: hidden;
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 1.25;
  text-overflow: ellipsis;
  white-space: nowrap;
  text-shadow: 0 0 14px currentColor;
}
.cp__next-pill {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  flex-shrink: 0;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  border: 1px solid color-mix(in srgb, var(--gap) 44%, var(--line));
  background: color-mix(in srgb, var(--gap) 12%, var(--surface-sunken));
  white-space: nowrap;
}
.cp__next-num {
  font-family: var(--font-num-cond);
  font-size: 16px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--gap);
  text-shadow: 0 0 12px color-mix(in srgb, var(--gap) 45%, transparent);
}
.cp__next-pct {
  font-size: 11.5px;
  font-weight: 600;
  color: color-mix(in srgb, var(--gap) 86%, var(--text-1));
}
.cp__next-sub {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 2px 5px;
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--text-2);
}
.cp__next-range {
  white-space: nowrap;
}
.cp__next-actions {
  display: flex;
  gap: 8px;
  margin-top: 4px;
}
/* KPI */
.cp__kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  align-items: stretch;
  gap: var(--gutter);
}
.cp__kpi-sub {
  font-size: 12.5px;
  line-height: 1.4;
  color: var(--text-2);
}
@media (max-width: 1100px) {
  .cp__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 520px) {
  .cp__kpis { grid-template-columns: 1fr; }
}
/* 雷达 + 五步（五步卡片随雷达卡等高拉伸，状态徽标沉底） */
.cp__radar {
  display: flex;
  flex-direction: column;
}
.cp__radar :deep(.glass-card__body) {
  display: flex;
  flex: 1;
  flex-direction: column;
  justify-content: center;
}
.cp__radar-empty {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 6px 2px 2px;
}
.cp__radar-empty-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.cp__radar-empty-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, var(--bg-1));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 38%, transparent);
}
.cp__radar-empty-title {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.cp__radar-empty-desc {
  margin: 2px 0 0;
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--text-2);
}
.cp__preset-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
@media (max-width: 480px) {
  .cp__preset-grid { grid-template-columns: 1fr; }
}
.cp__preset {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 8px 10px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--p-c) 38%, var(--line));
  background: linear-gradient(135deg, color-mix(in srgb, var(--p-c) 14%, transparent), rgba(11, 19, 37, 0.72) 72%);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.1);
  color: var(--text-1);
  text-decoration: none;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.cp__preset:hover {
  transform: translateY(-1.5px);
  border-color: color-mix(in srgb, var(--p-c) 76%, #fff);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.16),
    0 0 18px -4px color-mix(in srgb, var(--p-c) 55%, transparent);
}
.cp__preset-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  color: var(--p-c);
  background: color-mix(in srgb, var(--p-c) 18%, var(--bg-1));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--p-c) 45%, transparent);
}
.cp__preset-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-size: 12px;
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cp__preset-go {
  flex-shrink: 0;
  color: var(--text-2);
  opacity: 0.7;
  transition: transform var(--dur-1) var(--ease), opacity var(--dur-1) var(--ease);
}
.cp__preset:hover .cp__preset-go {
  transform: translateX(2px);
  opacity: 1;
  color: var(--p-c);
}
.cp__radar-empty-foot {
  display: flex;
  justify-content: flex-end;
}
.cp__steps {
  display: flex;
  flex-direction: column;
}
.cp__steps :deep(.glass-card__body) {
  display: flex;
  flex: 1;
  flex-direction: column;
}
.steps { flex: 1; }
.cp__mid {
  display: grid;
  grid-template-columns: minmax(0, 4fr) minmax(0, 8fr);
  gap: var(--gutter);
}
@media (max-width: 1180px) {
  .cp__mid { grid-template-columns: 1fr; }
}
.cp__legend {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-2);
}
.cp__legend i {
  width: 10px;
  height: 10px;
  border-radius: 3px;
}
.cp__legend i.is-me { background: color-mix(in srgb, var(--brand) 60%, transparent); box-shadow: inset 0 0 0 1.5px var(--brand); }
.cp__legend i.is-mk { margin-left: 8px; box-shadow: inset 0 0 0 1.5px var(--brand-2); }
.steps {
  position: relative;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}
/* 串联航线 */
.steps::before {
  content: '';
  position: absolute;
  left: 10%;
  right: 10%;
  top: 58px;
  height: 2px;
  background: linear-gradient(90deg, var(--brand), var(--brand-2), var(--ok));
  opacity: 0.35;
}
@media (max-width: 900px) {
  .steps { grid-template-columns: 1fr; }
  .steps::before { display: none; }
}
.steps li {
  animation: rise 460ms var(--ease) both;
  animation-delay: calc(var(--i) * 70ms);
}
.step {
  --tone: var(--brand);
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  height: 100%;
  padding: 36px 10px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: rgba(11, 18, 34, 0.55);
  text-align: center;
  text-decoration: none;
  color: inherit;
  transition:
    transform var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.step[data-tone='ok'] { --tone: var(--ok); }
.step[data-tone='gap'] { --tone: var(--gap); }
.step[data-tone='muted'] { --tone: var(--text-3); }
.step:hover {
  transform: translateY(-3px);
  border-color: color-mix(in srgb, var(--tone) 55%, transparent);
  box-shadow: 0 0 24px -8px var(--tone);
}
.step__no {
  position: absolute;
  top: 8px;
  left: 8px;
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--tone) 32%, var(--line));
  background: color-mix(in srgb, var(--tone) 10%, rgba(11, 19, 37, 0.78));
  font-family: var(--font-num-cond);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.04em;
  line-height: 16px;
  color: var(--text-2);
}
.step__icon {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  margin-bottom: 6px;
  border-radius: 50%;
  color: var(--tone);
  background: var(--bg-1);
  box-shadow: inset 0 0 0 1.5px color-mix(in srgb, var(--tone) 60%, transparent), 0 0 16px -2px color-mix(in srgb, var(--tone) 45%, transparent);
}
.step__title {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.step__svc {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--text-2);
}
.step__desc {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin-bottom: 12px;
  padding: 0 4px;
  font-size: var(--fs-12);
  line-height: 20px;
  color: var(--text-2);
}
.step__status {
  margin-top: auto;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 12px;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 12%, transparent);
}
.step__go {
  position: absolute;
  top: 10px;
  right: 8px;
  color: var(--text-3);
  opacity: 0;
  transition: opacity var(--dur-1) var(--ease);
}
.step:hover .step__go { opacity: 1; }
@media (max-width: 900px) {
  .step {
    flex-direction: row;
    gap: 10px;
    padding: 10px 12px;
    text-align: left;
  }
  .step__no { position: static; }
  .step__icon { width: 34px; height: 34px; margin: 0; }
  .step__svc,
  .step__desc { display: none; }
  .step__title,
  .step__status { white-space: nowrap; }
  .step__status { margin: 0 0 0 auto; }
  .step__go { position: static; opacity: 1; }
}
/* 意向备选池 & 投递漏斗 */
.cp__funnel-grid {
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
  align-items: center;
  gap: 16px 24px;
}
@media (max-width: 1080px) {
  .cp__funnel-grid { grid-template-columns: 1fr; }
}
.funnel-stages {
  display: flex;
  align-items: center;
  gap: 6px;
}
.funnel-arrow {
  flex-shrink: 0;
  color: var(--text-3);
  opacity: 0.65;
}
.funnel-pill {
  --tone: var(--brand);
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 10px 8px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  text-decoration: none;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background-color var(--dur-1) var(--ease);
}
.funnel-pill[data-tone='violet'] { --tone: var(--brand-2); }
.funnel-pill[data-tone='gap'] { --tone: var(--gap); }
.funnel-pill[data-tone='ok'] { --tone: var(--ok); }
.funnel-pill:hover {
  transform: translateY(-1.5px);
  border-color: color-mix(in srgb, var(--tone) 52%, var(--line-strong));
  background: var(--surface-hover);
}
.funnel-pill__num {
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 24px;
  color: var(--tone);
}
.funnel-pill__label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-2);
  white-space: nowrap;
}
.funnel-pill__label i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--tone);
}
@media (max-width: 560px) {
  .funnel-stages {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px;
  }
  .funnel-arrow { display: none; }
}
.funnel-recent {
  min-width: 0;
}
.funnel-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.funnel-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 11px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  text-decoration: none;
  transition:
    border-color var(--dur-1) var(--ease),
    background-color var(--dur-1) var(--ease);
}
.funnel-row:hover {
  border-color: var(--line-strong);
  background: var(--surface-hover);
}
.funnel-row__main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.funnel-row__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.funnel-row__meta {
  font-size: 12px;
  color: var(--text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.funnel-row__badges {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.funnel-badge {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
}
.funnel-badge.is-ok {
  color: var(--ok);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
}
.funnel-badge.is-gap {
  color: var(--gap);
  background: color-mix(in srgb, var(--gap) 14%, transparent);
}
.funnel-badge.is-risk {
  color: var(--risk);
  background: color-mix(in srgb, var(--risk) 14%, transparent);
}
.funnel-badge.is-muted {
  color: var(--text-3);
  background: var(--surface-2, var(--bg-2));
}
.funnel-status {
  --st: var(--brand);
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--st) 32%, var(--line));
  background: color-mix(in srgb, var(--st) 10%, transparent);
  font-size: 11px;
  font-weight: 500;
  color: var(--st);
  white-space: nowrap;
}
.funnel-status[data-status='applied'] { --st: var(--brand-2); }
.funnel-status[data-status='interview'] { --st: var(--gap); }
.funnel-status[data-status='offer'] { --st: var(--ok); }
.funnel-empty {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 12px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line);
  background: var(--surface-sunken);
}
.funnel-empty__icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-1, var(--surface)));
  border: 1px solid color-mix(in srgb, var(--brand) 30%, var(--line));
}
.funnel-empty__text {
  flex: 1;
  min-width: 180px;
  margin: 0;
  font-size: 12.5px;
  line-height: 1.45;
  color: var(--text-2);
}

/* 市场要闻 */
.cp__news-grid {
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
  gap: 24px 32px;
}
@media (max-width: 1100px) {
  .cp__news-grid { grid-template-columns: 1fr; }
}
.news-kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px 16px;
  margin: 0;
  padding: 0;
  list-style: none;
}
@media (max-width: 520px) {
  .news-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
.news-kpis li {
  min-width: 0;
}
.news-kpi {
  display: flex;
  flex-direction: column;
  gap: 2px;
  height: 100%;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  border: 1px solid var(--line);
  transition: border-color var(--dur-1) var(--ease);
}
.news-kpi.has-tip:hover,
.news-kpi.has-tip:focus-visible {
  border-color: var(--line-strong);
  outline: none;
}
.news-kpi span {
  font-size: 12px;
  color: var(--text-2);
}
.news-kpi b {
  font-size: var(--fs-20);
  font-weight: 600;
  color: var(--text-1);
}
.news-kpi small {
  margin-left: 2px;
  font-size: 12px;
  font-weight: 400;
  color: var(--text-2);
}
.headlines {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 18px 0 0;
  padding: 0;
  list-style: none;
}
.headlines li {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: var(--fs-12);
  line-height: 20px;
  color: var(--text-2);
}
.headlines li i {
  flex-shrink: 0;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 8px var(--c);
  transform: translateY(-1px);
}
.headlines b {
  margin: 0 2px;
  color: var(--text-1);
}
.headlines em {
  margin-left: 6px;
  font-style: normal;
  font-weight: 600;
  color: var(--ok);
}
.headlines em.is-down { color: var(--risk); }
.cp__chart-title {
  margin: 0 0 4px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
}

/* ========== Round 4: Obsidian Cockpit Precision Instrument Overrides ========== */

/* Tier 0 — Hero (sole focal ambient zone on page) */
html[data-theme='obsidian'] .cp__hero.glass-card,
html[data-theme='obsidian'] .cp__hero.glass-card.is-glow {
  background: linear-gradient(180deg, var(--surface-2), var(--surface-1));
  border: 1px solid rgba(255, 255, 255, 0.11);
  box-shadow:
    0 20px 52px -12px rgba(0, 0, 0, 0.65),
    inset 0 1px 0 rgba(255, 255, 255, 0.07);
}
html[data-theme='obsidian'] .cp__hero.grad-border::before {
  display: none;
}
html[data-theme='obsidian'] .cp__hero::after {
  display: none;
}
html[data-theme='obsidian'] .cp__watermark {
  opacity: 0.035;
  animation: none;
}
html[data-theme='obsidian'] .cp__gauge {
  background: radial-gradient(circle, rgba(45, 212, 230, 0.05), transparent 66%);
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.09);
}
html[data-theme='obsidian'] .cp__gauge.is-ghost {
  background: radial-gradient(circle, rgba(255, 255, 255, 0.03), transparent 68%);
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.09);
}
html[data-theme='obsidian'] .cp__ghost-ticks line {
  stroke: rgba(255, 255, 255, 0.14);
}
html[data-theme='obsidian'] .cp__ghost-ticks line.is-major {
  stroke: rgba(255, 255, 255, 0.3);
}
html[data-theme='obsidian'] .cp__ghost-track {
  stroke: rgba(45, 212, 230, 0.28);
}
html[data-theme='obsidian'] .cp__ghost-inner {
  stroke: rgba(255, 255, 255, 0.1);
}
html[data-theme='obsidian'] .cp__ghost-title {
  text-shadow: none;
}
html[data-theme='obsidian'] .cp__next {
  background: var(--surface-sunken);
  border: 1px solid var(--line);
  border-left: 2px solid var(--gap);
  box-shadow: none;
}
html[data-theme='obsidian'] .cp__next-skill,
html[data-theme='obsidian'] .cp__next-num {
  text-shadow: none;
}

/* Tier 1 — Radar Empty Presets & Steps (.cp__mid) */
html[data-theme='obsidian'] .cp__radar-empty-icon {
  background: var(--surface-2);
  box-shadow: inset 0 0 0 1px var(--line);
}
html[data-theme='obsidian'] .cp__preset {
  background: var(--surface-2);
  border: 1px solid var(--line);
  box-shadow: none;
  transition:
    transform var(--dur-1) var(--ease),
    background-color var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
html[data-theme='obsidian'] .cp__preset:hover {
  background: var(--surface-hover);
  border-color: color-mix(in srgb, var(--p-c) 50%, var(--line-strong));
  box-shadow: none;
}
html[data-theme='obsidian'] .steps::before {
  height: 1px;
  background: var(--line);
  opacity: 1;
}
html[data-theme='obsidian'] .step {
  background: var(--surface-2);
  border: 1px solid var(--line);
  transition:
    transform var(--dur-2) var(--ease),
    background-color var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
html[data-theme='obsidian'] .step:hover {
  transform: translateY(-2px);
  background: var(--surface-hover);
  border-color: var(--line-strong);
  box-shadow: 0 10px 24px rgba(0, 0, 0, 0.36);
}
html[data-theme='obsidian'] .step__no {
  background: var(--surface-sunken);
  border-color: var(--line);
  color: var(--text-3);
}
html[data-theme='obsidian'] .step__icon {
  background: var(--surface-1);
  border: 1px solid color-mix(in srgb, var(--tone) 34%, var(--line));
  box-shadow: none;
}

/* Tier 2 — Funnel & Market News (.cp__funnel, .cp__news) */
html[data-theme='obsidian'] .funnel-pill,
html[data-theme='obsidian'] .funnel-row,
html[data-theme='obsidian'] .funnel-empty {
  background: var(--surface-sunken);
  border-color: var(--line);
}
html[data-theme='obsidian'] .funnel-pill:hover,
html[data-theme='obsidian'] .funnel-row:hover {
  background: var(--surface-hover);
}
html[data-theme='obsidian'] .news-kpi {
  background: var(--surface-sunken);
  border-color: var(--line);
}
html[data-theme='obsidian'] .headlines li i {
  width: 7px;
  height: 7px;
  box-shadow: none;
}
</style>
