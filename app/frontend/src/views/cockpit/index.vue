<script setup lang="ts">
/**
 * 驾驶舱：我的求职总览。
 * - 问候 + 目标（来自档案）；中央群体匹配度仪表（用档案调 diagnose）；「下一步最值得学」= 缺口第一名。
 * - KPI：当前可投岗位、档案技能数、路线进度（getCurrentPlan）、市场中位薪资（overview）。
 * - 我 vs 市场迷你雷达；五步导航快捷卡（带各步状态）；市场要闻（overview KPI + AI 新兴技能渗透趋势）。
 * - 档案为空时引导去技能体检。
 */
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { NButton } from 'naive-ui';
import type { EChartsOption } from 'echarts';
import { ArrowRight, BookOpenCheck, Briefcase, ChevronRight, Compass, IdCard, Radar, Route, ScanSearch, Sparkles, Stethoscope, Target, Wallet } from 'lucide-vue-next';
import { diagnose, getCurrentPlan, getProfile } from '@/api/career';
import { getEmergingTrend, getOverview } from '@/api/market';
import type { Diagnosis, EmergingTrend, LearningPlan, Overview, Profile } from '@/api/types';
import GlassCard from '@/components/common/GlassCard.vue';
import GaugeRing from '@/components/common/GaugeRing.vue';
import KpiTile from '@/components/common/KpiTile.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import LetterPullup from '@/components/effects/LetterPullup.vue';
import { meVsMarketRadar } from '@/components/job/meVsMarketRadar';
import { emergingGroupLabel, regionLabel } from '@/components/job/labels';
import { useAuthStore } from '@/stores/auth';
import { useDimsStore } from '@/stores/dims';
import { cssVar } from '@/theme/cssVar';
import { colorOfL1 } from '@/theme/skillColors';
import { formatCompact, formatNumber, formatPercent } from '@/utils/format';

const router = useRouter();
const auth = useAuthStore();
const dims = useDimsStore();

const loading = ref(true);
const diagLoading = ref(false);
const profile = ref<Profile | null>(null);
const plan = ref<LearningPlan | null>(null);
const overview = ref<Overview | null>(null);
const trend = ref<EmergingTrend[]>([]);
const diag = ref<Diagnosis | null>(null);
const diagError = ref('');

const profileReady = computed(() => Boolean(profile.value?.target?.category && profile.value.target.educationLevel && profile.value.skills.length));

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

onMounted(async () => {
  const [p, cur, ov, tr] = await Promise.allSettled([getProfile(), getCurrentPlan(), getOverview(), getEmergingTrend(), dims.loadDims()]);
  if (p.status === 'fulfilled') profile.value = p.value;
  if (cur.status === 'fulfilled') plan.value = cur.value;
  if (ov.status === 'fulfilled') overview.value = ov.value;
  if (tr.status === 'fulfilled') trend.value = tr.value;
  loading.value = false;
  if (profileReady.value && profile.value) {
    diagLoading.value = true;
    try {
      const t = profile.value.target;
      diag.value = await diagnose({ category: t.category, regionScope: t.regionScope, educationLevel: t.educationLevel });
    } catch (e) {
      diagError.value = (e as Error).message;
    } finally {
      diagLoading.value = false;
    }
  }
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
    { no: '01', title: '看市场', service: 'S6 市场洞察', desc: '六维看岗位分布、技能热度、薪资与 AI 新兴趋势', icon: Radar, to: '/app/insight', status: jobCnt != null ? `${formatCompact(jobCnt)} 个岗位在库` : '六维分析', tone: 'brand' as Tone },
    { no: '02', title: '读岗位', service: 'S1 JD 透镜', desc: '抽出必备 / 加分技能，标出原文证据与市场价值', icon: ScanSearch, to: '/app/lens', status: '粘贴 JD 即解析', tone: 'brand' as Tone },
    {
      no: '03',
      title: '诊断自己',
      service: 'S2 技能体检',
      desc: '对照目标岗位群，算匹配度、可投岗位与关键缺口',
      icon: Stethoscope,
      to: '/app/check',
      status: d ? `匹配度 ${formatPercent(d.match, 0)}` : diagError.value ? '体检失败，去重试' : profileReady.value ? '体检中…' : '待建立档案',
      tone: (d ? 'ok' : 'gap') as Tone,
    },
    {
      no: '04',
      title: '规划路线',
      service: 'S3 学习路线',
      desc: '按「可解锁 × 权重 ÷ 成本」排出分阶段学习路线',
      icon: Route,
      to: '/app/roadmap',
      status: plan.value ? (planTotal && planDone.value === planTotal ? '路线已全部完成' : `进度 ${planDone.value} / ${planTotal}`) : '尚未生成',
      tone: (plan.value ? (planTotal && planDone.value === planTotal ? 'ok' : 'brand') : 'gap') as Tone,
    },
    {
      no: '05',
      title: '精准投递',
      service: 'S4 岗位匹配',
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
      <div class="cp__hero-grid">
        <div class="cp__hello">
          <p class="eyebrow">Cockpit · 我的求职驾驶舱</p>
          <LetterPullup as="h1" :text="greeting" class="cp__greet" :delay="45" />
          <p v-if="targetText" class="cp__target"><Compass :size="15" />目标：<b>{{ targetText }}</b></p>
          <p v-else-if="!loading" class="cp__target is-empty"><Compass :size="15" />还没有设定求职目标</p>
          <div v-if="profile?.skills.length" class="cp__chips">
            <SkillChip v-for="s in profile.skills.slice(0, 8)" :key="s.skillId" :name="s.skillName" :l1="s.categoryL1" :status="s.level === 'proficient' ? 'have' : 'neutral'" size="sm" />
            <span v-if="profile.skills.length > 8" class="cp__more">+{{ profile.skills.length - 8 }}</span>
          </div>
          <div class="cp__hero-actions">
            <n-button v-if="!profileReady && !loading" type="primary" @click="router.push('/app/check')">
              <template #icon><Stethoscope :size="16" /></template>
              去技能体检，建立档案
            </n-button>
            <n-button v-else secondary @click="router.push('/app/check')">
              <template #icon><IdCard :size="16" /></template>
              编辑技能档案
            </n-button>
          </div>
        </div>

        <div class="cp__gauge">
          <SkeletonBlock v-if="loading || diagLoading" circle :height="210" />
          <GaugeRing v-else :value="diag?.match ?? null" :size="210" :thickness="14" label="群体匹配度" :sublabel="diag ? `${diag.group.categoryCn} · 样本 ${formatNumber(diag.group.nGroup)}` : '完成体检后显示'" />
        </div>

        <div class="cp__next">
          <p class="cp__next-k"><Sparkles :size="14" />下一步最值得学</p>
          <SkeletonBlock v-if="loading || diagLoading" :lines="3" :height="16" />
          <template v-else-if="next && diag">
            <p class="cp__next-line">
              再学 <b class="cp__next-skill" :style="{ color: colorOfL1(next.categoryL1) }">{{ next.skillName }}</b>，可投岗位
              <b class="cp__next-num num">+{{ formatNumber(next.unlock) }}</b><span class="cp__next-pct num">（+{{ formatPercent(next.unlockPct, 1) }}）</span>
            </p>
            <p class="cp__next-sub">
              {{ formatPercent(next.pen, 1) }} 的目标岗位要求 · 约 {{ next.learnCost * 15 }} 学时 · 可投 {{ formatNumber(diag.eligible) }} → {{ formatNumber(diag.eligible + next.unlock) }}
            </p>
            <p class="cp__next-note">+P% = 新增可投 ÷ 目标群 {{ formatNumber(diag.totalInGroup) }} 个岗位</p>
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
          <template v-if="diag" #footer>目标群共 {{ formatNumber(diag.totalInGroup) }} 个</template>
        </KpiTile>
      </GlassCard>
      <GlassCard padding="sm" hoverable>
        <KpiTile label="档案技能数" :value="profile ? profile.skills.length : null" unit="项" :icon="IdCard" tone="brand" :loading="loading" hint="技能档案中的技能数，熟练按 1、了解按 0.5 参与匹配">
          <template v-if="profile" #footer>熟练 {{ proficientCnt }} · 了解 {{ profile.skills.length - proficientCnt }}</template>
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
          <template #footer>{{ plan ? `已完成 ${planDone} / ${planItems.length} 项技能` : '尚未生成学习路线' }}</template>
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
          <template v-if="kpi('salary_coverage')?.value != null" #footer>薪资覆盖率 {{ formatPercent(kpi('salary_coverage')?.value, 1) }}</template>
        </KpiTile>
      </GlassCard>
    </div>

    <div class="cp__mid">
      <!-- 雷达 -->
      <GlassCard class="cp__radar" title="我 vs 目标市场" subtitle="按技能大类的权重覆盖">
        <template #extra>
          <span class="cp__legend"><i class="is-me" />我<i class="is-mk" />市场</span>
        </template>
        <BaseChart v-if="profileReady" :option="radarOption" :height="250" :loading="loading || diagLoading" :empty="!diagLoading && !diag?.radar.length" :empty-text="diagError ? '体检计算失败' : '暂无雷达维度'" :empty-description="diagError" />
        <EmptyState v-else-if="!loading" compact :icon="Stethoscope" title="还没有技能档案" description="体检后显示你和目标市场在各技能大类上的差距">
          <n-button size="small" @click="router.push('/app/check')">去体检</n-button>
        </EmptyState>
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

    <!-- 市场要闻 -->
    <GlassCard class="cp__news" title="市场要闻" :subtitle="overview?.batch.dt ? `数据批次 ${overview.batch.dt}${postedRange ? ` · 岗位发布于 ${postedRange}` : ''}` : ''">
      <template #extra>
        <n-button quaternary size="small" @click="router.push('/app/insight')">六维分析<template #icon><ArrowRight :size="14" /></template></n-button>
      </template>
      <div class="cp__news-grid">
        <div class="cp__news-left">
          <ul v-if="newsKpis.length" class="news-kpis">
            <li v-for="k in newsKpis" :key="k.key" :title="k.kpi?.text || ''">
              <span>{{ k.label }}</span>
              <b class="num">{{ k.fmt(k.kpi!.value!) }}<small v-if="k.unit">{{ k.unit }}</small></b>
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
  margin-top: 6px;
}
.cp__gauge {
  display: grid;
  place-items: center;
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
.cp__next-line {
  margin: 0;
  font-size: var(--fs-16);
  line-height: 30px;
  color: var(--text-1);
}
.cp__next-skill {
  font-size: var(--fs-20);
  text-shadow: 0 0 14px currentColor;
}
.cp__next-num {
  font-family: var(--font-num-cond);
  font-size: var(--fs-28);
  color: var(--gap);
  text-shadow: 0 0 16px color-mix(in srgb, var(--gap) 55%, transparent);
}
.cp__next-pct {
  font-size: var(--fs-14);
  color: var(--gap);
}
.cp__next-sub {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.cp__next-note {
  margin: 0;
  font-size: 11px;
  color: var(--text-3);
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
  gap: var(--gutter);
}
@media (max-width: 1100px) {
  .cp__kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 520px) {
  .cp__kpis { grid-template-columns: 1fr; }
}
/* 雷达 + 五步（五步卡片随雷达卡等高拉伸，状态徽标沉底） */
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
  font-size: 11px;
  color: var(--text-3);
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
  top: 46px;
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
  padding: 14px 10px 16px;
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
  left: 10px;
  font-family: var(--font-num-cond);
  font-size: var(--fs-12);
  color: var(--text-3);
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
  font-size: 11px;
  color: var(--text-3);
}
.step__desc {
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
  font-size: 11px;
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
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  border: 1px solid var(--line);
  cursor: help;
}
.news-kpis span {
  font-size: 11px;
  color: var(--text-3);
}
.news-kpis b {
  font-size: var(--fs-20);
  font-weight: 600;
  color: var(--text-1);
}
.news-kpis small {
  margin-left: 2px;
  font-size: 11px;
  font-weight: 400;
  color: var(--text-3);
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
  color: var(--text-3);
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
}
</style>
