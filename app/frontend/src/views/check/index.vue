<script setup lang="ts">
/**
 * S2 技能体检（签名页）。
 * 上：技能档案编辑（目标类别 / 地区档 / 学历 + 技能芯片，自动补全，熟练/了解切换）；「从简历/课程文本识别」弹窗。
 * 下：体检结果 —— 中央大号匹配度仪表（数字滚动）+ 可投岗位 + θ 滑块（改了重算）、双层雷达（我=青实心，市场=靛描边）、
 *     优势清单、缺口 Top10 琥珀卡片（可解锁岗位对比条）、解读文字打字机效果（标注大模型 / 模板）、「生成学习路线」。
 * 档案有未保存改动时「开始体检」先保存再体检（学习路线与岗位匹配都读已保存的档案）。
 */
import { computed, defineAsyncComponent, nextTick, onMounted, reactive, ref, watch, type Component } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NSlider, useDialog, useMessage } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import {
  AlertTriangle,
  ArrowRight,
  Bot,
  Compass,
  FileSearch,
  Layers,
  Route,
  Save,
  SlidersHorizontal,
  Sparkles,
  Stethoscope,
  Target,
} from 'lucide-vue-next';
import type { Diagnosis, ExtractedSkill, Gap, Profile, ProfileSkill, ProfileTarget } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import GaugeRing from '@/components/common/GaugeRing.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import BaseChart from '@/components/charts/BaseChart.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import { meVsMarketRadar } from '@/components/job/meVsMarketRadar';
import { regionLabel } from '@/components/job/labels';
import ProfileEditor, { isPresetKey, PRESET_LABELS, type EditSkill, type PresetKey } from './components/ProfileEditor.vue';
import ExtractDialog from './components/ExtractDialog.vue';
import GapCard from './components/GapCard.vue';
import TypewriterText from './components/TypewriterText.vue';
import TrackCompassPanel from './components/TrackCompassPanel.vue';
import WhatIfSimulator from './components/WhatIfSimulator.vue';
import GoldenStacksPanel from './components/GoldenStacksPanel.vue';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { formatNumber, formatPercent } from '@/utils/format';

const JobDetailDrawer = defineAsyncComponent(() => import('@/components/job/JobDetailDrawer.vue'));

type CheckView = 'diag' | 'tracks' | 'simulate' | 'stacks';
const checkTabs: { key: CheckView; code: string; label: string; icon: Component }[] = [
  { key: 'diag', code: 'C1', label: '缺口诊断', icon: Stethoscope },
  { key: 'tracks', code: 'C2', label: '全赛道罗盘', icon: Compass },
  { key: 'simulate', code: 'C3', label: '薪资模拟器', icon: SlidersHorizontal },
  { key: 'stacks', code: 'C4', label: '黄金技术栈', icon: Layers },
];

const route = useRoute();
const router = useRouter();
const dialog = useDialog();
const message = useMessage();
const career = useCareerStore();
const dims = useDimsStore();
const editorRef = ref<InstanceType<typeof ProfileEditor> | null>(null);

// ---------- 档案 ----------
const loading = ref(true);
const loadError = ref('');
const skills = ref<EditSkill[]>([]);
const target = reactive<ProfileTarget>({ category: '', regionScope: 'ALL', educationLevel: '本科' });
const savedSnap = ref('');
const saving = ref(false);
const extractOpen = ref(false);

const snap = () => JSON.stringify({ s: skills.value.map((s) => [s.skillId, s.level]), t: [target.category, target.regionScope, target.educationLevel] });
const dirty = computed(() => !loading.value && snap() !== savedSnap.value);
const owned = computed(() => new Set(skills.value.map((s) => s.skillId)));
const profileSkills = computed<ProfileSkill[]>(() => skills.value.map(({ skillId, level }) => ({ skillId, level })));
const ready = computed(() => Boolean(target.category && target.educationLevel && skills.value.length));

// ---------- 多视图分段导航 & 抽屉 ----------
const activeView = ref<CheckView>('diag');
const visitedViews = reactive<Record<CheckView, boolean>>({
  diag: true,
  tracks: false,
  simulate: false,
  stacks: false,
});
const simPresetIds = ref<string[]>([]);
const drawerOpen = ref(false);
const drawerJobId = ref<string | null>(null);

function isCheckView(v: unknown): v is CheckView {
  return v === 'diag' || v === 'tracks' || v === 'simulate' || v === 'stacks';
}

function setView(key: CheckView) {
  activeView.value = key;
  const nextQueryView = key === 'diag' ? undefined : key;
  const rawCur = Array.isArray(route.query.view) ? route.query.view[0] : route.query.view;
  const curQueryView = rawCur || undefined;
  if (curQueryView !== nextQueryView) {
    void router.replace({ query: { ...route.query, view: nextQueryView } });
  }
}

watch(activeView, (v, old) => {
  visitedViews[v] = true;
  if (old === 'simulate' && v !== 'simulate') simPresetIds.value = [];
  if ((v === 'diag' || v === 'simulate') && !loading.value && !loadError.value && ready.value && !diag.value && !diagnosing.value) {
    void runDiagnose();
  }
});

function onSegKeydown(e: KeyboardEvent, idx: number) {
  let nextIdx = -1;
  if (e.key === 'ArrowRight') nextIdx = (idx + 1) % checkTabs.length;
  else if (e.key === 'ArrowLeft') nextIdx = (idx - 1 + checkTabs.length) % checkTabs.length;
  else if (e.key === 'Home') nextIdx = 0;
  else if (e.key === 'End') nextIdx = checkTabs.length - 1;
  if (nextIdx < 0) return;
  e.preventDefault();
  setView(checkTabs[nextIdx].key);
  const buttons = (e.currentTarget as HTMLElement | null)?.parentElement?.querySelectorAll<HTMLButtonElement>('[role="tab"]');
  buttons?.[nextIdx]?.focus();
}

function openJobDetail(jobId: string) {
  drawerJobId.value = jobId;
  drawerOpen.value = true;
}

function onSimulateStack(skillIds: string[]) {
  simPresetIds.value = [...skillIds];
  setView('simulate');
}

function applyProfile(p: Profile) {
  skills.value = p.skills.map((s) => ({ skillId: s.skillId, skillName: s.skillName, level: s.level, categoryL1: s.categoryL1, categoryL1Cn: s.categoryL1Cn }));
  if (p.target) {
    target.category = p.target.category || '';
    target.regionScope = p.target.regionScope || 'ALL';
    target.educationLevel = p.target.educationLevel || '本科';
  }
  savedSnap.value = snap();
}

async function load(force = false) {
  loading.value = true;
  loadError.value = '';
  try {
    const [p] = await Promise.all([career.loadProfile(force), dims.loadDims().catch(() => null)]);
    applyProfile(p);
  } catch (e) {
    loadError.value = (e as Error).message;
  } finally {
    loading.value = false;
  }
}

async function save(silent = false) {
  if (!target.category || !target.educationLevel) {
    message.warning('请先选择目标岗位类别与学历');
    return false;
  }
  saving.value = true;
  try {
    const p = await career.saveProfileAndSync({ skills: skills.value.map(({ skillId, level }) => ({ skillId, level })), target: { ...target } });
    applyProfile(p);
    if (!silent) message.success('档案已保存');
    return true;
  } catch (e) {
    message.error((e as Error).message);
    return false;
  } finally {
    saving.value = false;
  }
}

/** 识别结果并入档案：已有的更新熟练度，新的追加，然后保存 */
async function onMerge(list: ExtractedSkill[]) {
  if (!list.length) return;
  await dims.loadSkills().catch(() => null);
  const next = [...skills.value];
  for (const x of list) {
    const i = next.findIndex((s) => s.skillId === x.skillId);
    if (i >= 0) next[i] = { ...next[i], level: x.level };
    else {
      const meta = dims.skillById.get(x.skillId);
      next.push({ skillId: x.skillId, skillName: x.skillName, level: x.level, categoryL1: meta?.categoryL1 ?? null, categoryL1Cn: meta?.categoryL1Cn ?? null });
    }
  }
  skills.value = next;
  if (await save(true)) message.success(`已并入 ${list.length} 项技能并保存档案`);
}

// ---------- 体检 ----------
const diag = ref<Diagnosis | null>(null);
const diagnosing = ref(false);
const diagError = ref('');
const theta = ref(0.6);
let seq = 0;

async function runDiagnose(force = false) {
  if (!ready.value) {
    message.warning(skills.value.length ? '请先选择目标岗位类别与学历' : '先添加至少 1 项技能');
    return;
  }
  if (dirty.value && !(await save(true))) return;
  const my = ++seq;
  diagnosing.value = true;
  diagError.value = '';
  try {
    const d = await career.diagnoseCached(
      { category: target.category, regionScope: target.regionScope, educationLevel: target.educationLevel, theta: theta.value },
      force,
    );
    if (my === seq) diag.value = d;
  } catch (e) {
    if (my === seq) {
      diagError.value = (e as Error).message;
      message.error(diagError.value);
    }
  } finally {
    if (my === seq) diagnosing.value = false;
  }
}

const rediagnose = useDebounceFn(() => diag.value && runDiagnose(), 400);
watch(theta, () => void rediagnose());

const radarOption = computed(() => (diag.value ? meVsMarketRadar(diag.value.radar) : {}));
const strengthMax = computed(() => Math.max(0.0001, ...(diag.value?.strengths ?? []).map((s) => s.weight)));
const gapScale = computed(() => (diag.value ? diag.value.eligible + Math.max(0, ...diag.value.gaps.map((g) => g.unlock)) : 0));
const groupText = computed(() => (diag.value ? `${diag.value.group.categoryCn} · ${regionLabel(diag.value.group.regionScope)}` : ''));
const thetaMarks = { 0.3: '0.3', 0.6: '0.6', 0.9: '0.9' };

function toRoadmap() {
  toRoadmapWithTheta(theta.value);
}

function toRoadmapWithTheta(t: number) {
  void router.push({ path: '/app/roadmap', query: t !== 0.6 ? { theta: String(t) } : undefined });
}

async function onSwitchTrack(categoryCode: string) {
  if (!categoryCode || saving.value || diagnosing.value) return;
  const prev = target.category;
  target.category = categoryCode;
  const ok = await save(true);
  if (!ok) {
    target.category = prev;
    return;
  }
  message.success(`已切换目标赛道为「${dims.categoryName(categoryCode)}」，正在重新体检…`);
  setView('diag');
  await runDiagnose();
}

function applyRouteViewQuery() {
  const rawView = Array.isArray(route.query.view) ? route.query.view[0] : route.query.view;
  if (isCheckView(rawView)) activeView.value = rawView;
  else if (!rawView) activeView.value = 'diag';
  const rawSkills = Array.isArray(route.query.simSkills) ? route.query.simSkills[0] : route.query.simSkills;
  if (typeof rawSkills === 'string' && rawSkills.trim()) {
    const ids = rawSkills
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    if (ids.length) {
      simPresetIds.value = ids;
      activeView.value = 'simulate';
    }
    void router.replace({ query: { ...route.query, view: ids.length ? 'simulate' : route.query.view, simSkills: undefined } });
  }
}

async function onPreset(label: string) {
  if (saving.value || diagnosing.value) return;
  await nextTick();
  if (!ready.value) {
    message.warning(skills.value.length ? '请先选择目标岗位类别与学历' : '先添加至少 1 项技能');
    return;
  }
  const ok = await save(true);
  if (!ok) return;
  message.success(`已载入「${label}」预设画像，正在生成体检报告…`);
  await runDiagnose();
}

async function onTryAddGap(g: Gap) {
  if (owned.value.has(g.skillId) || diagnosing.value || saving.value) return;
  const prev = [...skills.value];
  skills.value = [
    ...prev,
    { skillId: g.skillId, skillName: g.skillName, level: 'proficient', categoryL1: g.categoryL1, categoryL1Cn: g.categoryL1Cn },
  ];
  const ok = await save(true);
  if (!ok) {
    skills.value = prev;
    return;
  }
  message.success(`已将「${g.skillName}」并入档案（熟练），正在重算匹配度…`);
  await runDiagnose();
}

async function handlePresetQuery(raw: unknown) {
  const keyStr = Array.isArray(raw) ? raw[0] : raw;
  if (!keyStr) return;
  void router.replace({ query: { ...route.query, preset: undefined } });
  if (!isPresetKey(keyStr)) return;
  const key: PresetKey = keyStr;
  await nextTick();
  const label = PRESET_LABELS[key];
  editorRef.value?.highlightPreset(key);

  if (!skills.value.length) {
    const clearHighlight = () => {
      editorRef.value?.highlightPreset(null);
    };
    dialog.info({
      title: '载入典型应届画像',
      content: `确认载入「${label}」预设画像并立即生成技能体检报告？该操作将保存至你的个人技能档案。`,
      positiveText: '确认载入并体检',
      negativeText: '取消',
      maskClosable: true,
      onPositiveClick: async () => {
        await editorRef.value?.applyPresetByKey(key);
      },
      onNegativeClick: clearHighlight,
      onClose: clearHighlight,
      onMaskClick: clearHighlight,
      onEsc: clearHighlight,
    });
  } else {
    message.info(`已高亮「${label}」预设画像；你当前已有技能档案，如需替换请手动点击上方预设胶囊。`);
  }
}

watch(
  () => route.query.preset,
  (val) => {
    if (!loading.value && !loadError.value && val) {
      void handlePresetQuery(val);
    }
  },
);

watch(
  () => [route.query.view, route.query.simSkills],
  () => {
    if (!loading.value && !loadError.value) applyRouteViewQuery();
  },
);

onMounted(async () => {
  await load();
  if (!loadError.value) {
    applyRouteViewQuery();
    visitedViews[activeView.value] = true;
    if (route.query.preset) {
      await handlePresetQuery(route.query.preset);
    }
    if (ready.value && (activeView.value === 'diag' || activeView.value === 'simulate')) {
      void runDiagnose();
    }
  }
});
</script>

<template>
  <div class="ck">
    <PageHeader eyebrow="S2 · Skill Check" title="技能体检" description="对照目标岗位群的技能权重算出匹配度，找出缺口，并计算每个缺口学会后可以多投多少个岗位。">
      <template #actions>
        <n-button secondary @click="extractOpen = true">
          <template #icon><FileSearch :size="16" /></template>
          从简历 / 课程文本识别
        </n-button>
        <n-button secondary :disabled="!dirty" :loading="saving" @click="save()">
          <template #icon><Save :size="16" /></template>
          保存档案
        </n-button>
        <n-button type="primary" :loading="diagnosing" :disabled="loading" @click="runDiagnose(true)">
          <template #icon><Stethoscope :size="16" /></template>
          {{ dirty ? '保存并体检' : '开始体检' }}
        </n-button>
      </template>
    </PageHeader>

    <!-- 档案 -->
    <GlassCard class="ck__profile" padding="lg">
      <SkeletonBlock v-if="loading" :lines="4" :height="18" />
      <EmptyState v-else-if="loadError" :icon="AlertTriangle" title="档案加载失败" :description="loadError">
        <n-button size="small" @click="load(true)">重试</n-button>
      </EmptyState>
      <ProfileEditor v-else ref="editorRef" v-model:skills="skills" v-model:target="target" :busy="saving || diagnosing" @apply-preset="onPreset" />
      <p v-if="dirty" class="ck__dirty"><i />档案有未保存的改动</p>
    </GlassCard>

    <!-- 46px 紧凑 Obsidian 分段分析栏 -->
    <div v-if="!loading && !loadError && (ready || diag)" class="ck__seg-wrap">
      <div class="seg-rail" role="tablist" aria-label="技能体检分析视图">
        <button
          v-for="(tab, idx) in checkTabs"
          :key="tab.key"
          type="button"
          role="tab"
          class="seg-tab"
          :class="{ 'is-active': activeView === tab.key }"
          :aria-selected="activeView === tab.key"
          :tabindex="activeView === tab.key ? 0 : -1"
          @click="setView(tab.key)"
          @keydown="onSegKeydown($event, idx)"
        >
          <span class="seg-tab__code">{{ tab.code }}</span>
          <component :is="tab.icon" :size="14" class="seg-tab__icon" />
          <span class="seg-tab__label">{{ tab.label }}</span>
        </button>
      </div>
    </div>

    <!-- 体检结果：空档案幽灵报告预览 -->
    <div v-if="!loading && !loadError && !diag && !diagnosing && !ready" class="ck__ghost-wrap">
      <div class="ck__ghost-grid" aria-hidden="true">
        <div class="ck-ghost-card">
          <div class="ck-ghost-card__head">
            <span class="ck-ghost-bar" style="width: 84px" />
            <span class="ck-ghost-bar is-sm" style="width: 56px" />
          </div>
          <div class="ck-ghost-gauge">
            <svg viewBox="0 0 180 180" class="ck-ghost-gauge__svg">
              <circle cx="90" cy="90" r="70" class="ck-ghost-gauge__track" />
              <circle cx="90" cy="90" r="54" class="ck-ghost-gauge__inner" />
            </svg>
            <div class="ck-ghost-gauge__center">
              <span class="num">--%</span>
              <small>群体匹配度</small>
            </div>
          </div>
          <div class="ck-ghost-bars">
            <span class="ck-ghost-bar" style="width: 72%" />
            <span class="ck-ghost-bar is-sm" style="width: 92%" />
          </div>
        </div>

        <div class="ck-ghost-card">
          <div class="ck-ghost-card__head">
            <span class="ck-ghost-title">我 vs 目标市场</span>
            <span class="ck-ghost-bar is-sm" style="width: 68px" />
          </div>
          <div class="ck-ghost-radar">
            <svg viewBox="0 0 220 200" class="ck-ghost-radar__svg">
              <polygon points="110,18 182,59 182,141 110,182 38,141 38,59" class="ck-ghost-radar__web" />
              <polygon points="110,46 158,73 158,127 110,154 62,127 62,73" class="ck-ghost-radar__web" />
              <polygon points="110,74 134,88 134,112 110,126 86,112 86,88" class="ck-ghost-radar__web" />
              <line x1="110" y1="18" x2="110" y2="182" class="ck-ghost-radar__axis" />
              <line x1="38" y1="59" x2="182" y2="141" class="ck-ghost-radar__axis" />
              <line x1="182" y1="59" x2="38" y2="141" class="ck-ghost-radar__axis" />
              <polygon points="110,32 168,68 164,132 110,164 56,128 62,70" class="ck-ghost-radar__mk" />
              <polygon points="110,56 146,84 138,122 110,136 78,118 82,78" class="ck-ghost-radar__me" />
            </svg>
          </div>
        </div>

        <div class="ck-ghost-card is-gap">
          <div class="ck-ghost-card__head">
            <span class="ck-ghost-title">缺口 Top 10</span>
            <span class="ck-ghost-pill">按收益排序</span>
          </div>
          <div class="ck-ghost-gaps">
            <div v-for="rank in ['01', '02', '03']" :key="rank" class="ck-ghost-gap">
              <span class="ck-ghost-gap__rank num">{{ rank }}</span>
              <div class="ck-ghost-gap__body">
                <span class="ck-ghost-bar" :style="{ width: rank === '01' ? '66%' : rank === '02' ? '58%' : '50%' }" />
                <span class="ck-ghost-track"><i :style="{ width: rank === '01' ? '76%' : rank === '02' ? '62%' : '48%' }" /></span>
              </div>
              <span class="ck-ghost-gap__plus num">+??</span>
            </div>
          </div>
        </div>
      </div>

      <div class="ck__ghost-overlay" role="status">
        <div class="ck__ghost-pill">
          <p class="ck__ghost-pill-main">
            <Sparkles :size="16" class="ck__ghost-pill-icon" />
            <span>↑ 选一个典型应届画像，3 秒生成完整体检报告（含匹配度仪表、双层雷达与 Top 10 缺口）</span>
          </p>
          <p class="ck__ghost-pill-sub">也可在上方手动选择岗位类别与技能，或点击右上角「从简历 / 课程文本识别」</p>
        </div>
      </div>
    </div>

    <template v-else-if="!loading && !loadError">
      <!-- C2 全赛道罗盘 -->
      <TrackCompassPanel
        v-if="visitedViews.tracks"
        v-show="activeView === 'tracks'"
        :region-scope="target.regionScope"
        :education-level="target.educationLevel"
        :theta="theta"
        :skills="profileSkills"
        :current-category="target.category"
        :ready="ready"
        @switch-track="onSwitchTrack"
      />

      <!-- C3 薪资模拟器 -->
      <WhatIfSimulator
        v-if="visitedViews.simulate"
        v-show="activeView === 'simulate'"
        :category="target.category"
        :region-scope="target.regionScope"
        :education-level="target.educationLevel"
        :theta="theta"
        :skills="profileSkills"
        :gaps="diag?.gaps ?? []"
        :ready="ready"
        :preset-add-ids="simPresetIds"
        @open-job="openJobDetail"
        @go-roadmap="toRoadmapWithTheta"
      />

      <!-- C4 黄金技术栈 -->
      <GoldenStacksPanel
        v-if="visitedViews.stacks"
        v-show="activeView === 'stacks'"
        :category="target.category"
        :region-scope="target.regionScope"
        :education-level="target.educationLevel"
        :theta="theta"
        :skills="profileSkills"
        :ready="ready"
        @simulate-stack="onSimulateStack"
      />

      <!-- C1 缺口诊断 -->
      <div v-if="visitedViews.diag" v-show="activeView === 'diag'">
        <EmptyState
          v-if="!diag && !diagnosing"
          class="ck__empty"
          :icon="diagError ? AlertTriangle : Target"
          :title="diagError ? '体检计算失败' : '准备好了，开始体检'"
          :description="diagError || '按目标岗位群计算匹配度、可投岗位与缺口 Top10'"
        >
          <n-button type="primary" @click="runDiagnose(true)">{{ diagError ? '重新体检' : '开始体检' }}</n-button>
        </EmptyState>

        <div v-else class="ck__results" :class="{ 'is-busy': diagnosing && diag }">
        <!-- 仪表 -->
        <GlassCard class="ck__gauge" tone="brand">
          <div class="ck__gauge-body">
            <div class="ck__gauge-stage">
              <SkeletonBlock v-if="!diag" circle :height="220" />
              <GaugeRing v-else :value="diag.match" :size="220" :thickness="14" :threshold="theta" label="群体匹配度" :sublabel="groupText" />
            </div>
            <div class="ck__elig">
              <span class="ck__elig-k">当前可投岗位</span>
              <div class="ck__elig-v">
                <CountUpNumber :value="diag?.eligible ?? null" class="ck__elig-num num-cond" />
                <span class="num">/ {{ diag ? formatNumber(diag.totalInGroup) : '—' }}</span>
              </div>
              <span class="ck__elig-sub">岗位匹配度 ≥ θ 且学历达标</span>
            </div>
            <div class="ck__theta">
              <div class="ck__theta-head">
                <span>匹配阈值 θ</span>
                <b class="num">{{ theta.toFixed(2) }}</b>
              </div>
              <n-slider v-model:value="theta" :min="0.3" :max="0.9" :step="0.05" :marks="thetaMarks" :tooltip="false" />
            </div>
            <p v-if="diag?.group.fallback" class="ck__fallback">
              <AlertTriangle :size="13" />该地区档样本不足，已回退到全国口径（n = {{ formatNumber(diag.group.nGroup) }}）
            </p>
          </div>
        </GlassCard>

        <!-- 雷达 -->
        <GlassCard class="ck__radar" title="我 vs 目标市场" subtitle="按技能大类聚合的权重覆盖（0–100%）">
          <BaseChart :option="radarOption" :height="320" :loading="!diag" :empty="!!diag && !diag.radar.length" empty-text="暂无雷达维度" />
        </GlassCard>

        <!-- 优势 -->
        <GlassCard class="ck__strengths" tone="ok" title="优势清单" subtitle="你已具备、且目标岗位群看重的技能">
          <SkeletonBlock v-if="!diag" :lines="5" :height="14" />
          <ul v-else-if="diag.strengths.length" class="ck__str-list">
            <li v-for="(s, i) in diag.strengths" :key="s.skillId" class="ck__str" :style="{ '--i': i }">
              <SkillChip :name="s.skillName" :l1="s.categoryL1" status="have" size="sm" />
              <span class="ck__str-bar"><i :style="{ width: `${(s.weight / strengthMax) * 100}%` }" /></span>
              <span class="ck__str-pen num" :title="`目标群中 ${formatPercent(s.pen, 1)} 的岗位要求该技能`">{{ formatPercent(s.pen, 0) }} 岗位要求</span>
            </li>
          </ul>
          <p v-else class="text-12 text-ink-3">档案中的技能都不在目标岗位群的前 40 项权重技能里。</p>
          <p v-if="diag?.strengths.length" class="ck__str-note">条长 = 该技能在目标岗位群中的权重（相对第一名）；百分比 = 目标群中要求它的岗位占比。熟练计 1、了解计 0.5 计入匹配度。</p>
        </GlassCard>

        <!-- 解读 -->
        <GlassCard class="ck__summary" padding="lg">
          <div class="ck__summary-body">
            <span class="ck__summary-icon"><Bot :size="20" /></span>
            <div class="min-w-0 flex-1">
              <div class="ck__summary-head">
                <h3>体检解读</h3>
                <span v-if="diag" class="ck__method" :data-llm="diag.summary.method === 'llm'">
                  {{ diag.summary.method === 'llm' ? '大模型撰写 · 只复述计算结果' : '模板生成' }}
                </span>
              </div>
              <SkeletonBlock v-if="!diag" :lines="3" :height="14" />
              <TypewriterText v-else :text="diag.summary.text" class="ck__summary-text" />
            </div>
            <div class="ck__summary-cta">
              <n-button type="primary" size="large" :disabled="!diag" @click="toRoadmap">
                <template #icon><Route :size="18" /></template>
                生成学习路线
              </n-button>
              <n-button quaternary :disabled="!diag" @click="router.push('/app/jobs')">
                看可投岗位<template #icon><ArrowRight :size="14" /></template>
              </n-button>
            </div>
          </div>
        </GlassCard>

        <!-- 缺口 -->
        <GlassCard class="ck__gaps" tone="gap" title="缺口 Top 10" subtitle="优先级 = 可解锁岗位数 × 市场权重 ÷ 学习成本；条形：青色为当前可投，琥珀为学会该技能后新增">
          <template #extra>
            <span class="ck__gap-legend"><i class="is-base" />当前可投<i class="is-plus" />学会后新增</span>
          </template>
          <div v-if="!diag" class="ck__gap-grid">
            <SkeletonBlock v-for="n in 4" :key="n" :height="120" radius="var(--radius-ctl)" />
          </div>
          <div v-else-if="diag.gaps.length" class="ck__gap-grid">
            <GapCard
              v-for="(g, i) in diag.gaps"
              :key="g.skillId"
              :gap="g"
              :rank="i + 1"
              :eligible="diag.eligible"
              :scale-max="gapScale"
              :total="diag.totalInGroup"
              :added="owned.has(g.skillId)"
              :busy="diagnosing || saving"
              @try-add="onTryAddGap"
            />
          </div>
          <EmptyState v-else compact title="没有明显缺口" description="目标岗位群的高权重技能你都已具备，可以去岗位匹配直接投递" />
        </GlassCard>
      </div>
      </div>
    </template>

    <ExtractDialog v-model:show="extractOpen" :owned="owned" @merge="onMerge" />
    <JobDetailDrawer v-model:show="drawerOpen" :job-id="drawerJobId" />
  </div>
</template>

<style scoped>
.ck__profile {
  position: relative;
  margin-bottom: var(--gutter);
}
.ck__dirty {
  position: absolute;
  right: 24px;
  bottom: 12px;
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 12px;
  color: var(--gap);
}
.ck__dirty i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--gap);
}
/* 46px 紧凑 Obsidian 分段栏 */
.ck__seg-wrap {
  margin-bottom: var(--gutter);
}
.seg-rail {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 4px;
  padding: 4px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.seg-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  min-width: 0;
  height: 36px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--text-2);
  font-size: var(--fs-14);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.seg-tab::after {
  content: '';
  position: absolute;
  left: 16px;
  right: 16px;
  bottom: 0;
  height: 2px;
  border-radius: 999px;
  background: var(--brand);
  opacity: 0;
  transform: scaleX(0.45);
  transition:
    opacity var(--dur-1) var(--ease),
    transform var(--dur-2) var(--ease);
  pointer-events: none;
}
.seg-tab:hover {
  color: var(--text-1);
  background: color-mix(in srgb, var(--surface-2, var(--bg-2)) 55%, transparent);
}
.seg-tab:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: -2px;
}
.seg-tab.is-active {
  background: var(--surface-2, var(--bg-2));
  border-color: var(--line);
  color: var(--text-1);
  font-weight: 600;
  box-shadow: var(--specular-top);
}
.seg-tab.is-active::after {
  opacity: 1;
  transform: scaleX(1);
}
.seg-tab__code {
  font-family: var(--font-mono);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.seg-tab:hover .seg-tab__code,
.seg-tab.is-active .seg-tab__code {
  color: var(--brand);
}
.seg-tab__icon {
  flex-shrink: 0;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.seg-tab:hover .seg-tab__icon,
.seg-tab.is-active .seg-tab__icon {
  color: var(--brand);
}
.seg-tab__label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
@media (max-width: 760px) {
  .seg-rail {
    display: flex;
    overflow-x: auto;
    scrollbar-width: none;
  }
  .seg-rail::-webkit-scrollbar {
    display: none;
  }
  .seg-tab {
    flex: 0 0 auto;
    padding: 0 14px;
  }
}
.ck__ghost-wrap {
  position: relative;
}
.ck__ghost-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--gutter);
  opacity: 0.48;
  pointer-events: none;
  user-select: none;
}
@media (max-width: 1120px) {
  .ck__ghost-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .ck-ghost-card.is-gap { grid-column: 1 / -1; }
}
@media (max-width: 720px) {
  .ck__ghost-grid { grid-template-columns: 1fr; }
}
.ck-ghost-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 20px 22px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
}
.ck-ghost-card.is-gap {
  border-color: color-mix(in srgb, var(--gap) 32%, var(--line));
}
.ck-ghost-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.ck-ghost-title {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-2);
}
.ck-ghost-pill {
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--gap) 35%, transparent);
  background: color-mix(in srgb, var(--gap) 10%, transparent);
  font-size: 12px;
  color: var(--gap);
}
.ck-ghost-bar {
  display: block;
  height: 10px;
  border-radius: 999px;
  background: var(--line-strong);
}
.ck-ghost-bar.is-sm {
  height: 7px;
  background: var(--line);
}
.ck-ghost-gauge {
  position: relative;
  width: 164px;
  height: 164px;
  margin: 4px auto;
}
.ck-ghost-gauge__svg {
  width: 100%;
  height: 100%;
}
.ck-ghost-gauge__track {
  fill: none;
  stroke: color-mix(in srgb, var(--brand) 36%, transparent);
  stroke-width: 10;
  stroke-dasharray: 8 6;
  stroke-linecap: round;
}
.ck-ghost-gauge__inner {
  fill: none;
  stroke: var(--line);
  stroke-width: 1;
  stroke-dasharray: 3 4;
}
.ck-ghost-gauge__center {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
}
.ck-ghost-gauge__center span {
  font-family: var(--font-num-cond);
  font-size: 32px;
  font-weight: 600;
  line-height: 1;
  color: var(--text-2);
}
.ck-ghost-gauge__center small {
  font-size: 12px;
  color: var(--text-3);
}
.ck-ghost-bars {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  margin-top: auto;
}
.ck-ghost-radar {
  display: grid;
  place-items: center;
  flex: 1;
}
.ck-ghost-radar__svg {
  width: 100%;
  max-width: 210px;
  height: 190px;
}
.ck-ghost-radar__web {
  fill: none;
  stroke: var(--line-strong);
  stroke-width: 1;
}
.ck-ghost-radar__axis {
  stroke: var(--line);
  stroke-width: 1;
}
.ck-ghost-radar__mk {
  fill: color-mix(in srgb, var(--brand-2) 12%, transparent);
  stroke: color-mix(in srgb, var(--brand-2) 52%, transparent);
  stroke-width: 1.5;
}
.ck-ghost-radar__me {
  fill: color-mix(in srgb, var(--brand) 16%, transparent);
  stroke: color-mix(in srgb, var(--brand) 58%, transparent);
  stroke-width: 1.5;
}
.ck-ghost-gaps {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: auto 0;
}
.ck-ghost-gap {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 24%, var(--line));
  background: var(--surface-sunken);
}
.ck-ghost-gap__rank {
  font-family: var(--font-num-cond);
  font-size: var(--fs-20);
  font-weight: 600;
  color: var(--gap);
}
.ck-ghost-gap__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 7px;
  min-width: 0;
}
.ck-ghost-track {
  display: block;
  height: 6px;
  border-radius: 999px;
  background: var(--surface-2, var(--bg-2));
  overflow: hidden;
}
.ck-ghost-track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 55%, transparent), color-mix(in srgb, var(--gap) 65%, transparent));
}
.ck-ghost-gap__plus {
  padding: 2px 8px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--gap) 16%, transparent);
  font-family: var(--font-num-cond);
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--gap);
}
.ck__ghost-overlay {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 20px;
}
.ck__ghost-pill {
  max-width: 680px;
  padding: 16px 24px;
  border-radius: 18px;
  border: 1px solid color-mix(in srgb, var(--brand) 48%, var(--line-strong));
  background: var(--surface-strong);
  box-shadow: var(--shadow-pop);
  text-align: center;
}
.ck__ghost-pill-main {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.55;
  color: var(--text-1);
}
.ck__ghost-pill-icon {
  flex-shrink: 0;
  color: var(--brand);
}
.ck__ghost-pill-sub {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--text-2);
}
.ck__empty {
  border-radius: var(--radius-card);
  border: 1px dashed var(--line-strong);
}
.ck__results {
  display: grid;
  grid-template-columns: repeat(12, minmax(0, 1fr));
  gap: var(--gutter);
  transition: opacity var(--dur-2) var(--ease);
}
.ck__results.is-busy { opacity: 0.72; }
.ck__gauge { grid-column: span 4; }
.ck__radar { grid-column: span 4; }
.ck__strengths { grid-column: span 4; }
.ck__summary,
.ck__gaps { grid-column: 1 / -1; }
@media (max-width: 1280px) {
  .ck__gauge,
  .ck__radar { grid-column: span 6; }
  .ck__strengths { grid-column: 1 / -1; }
}
@media (max-width: 760px) {
  .ck__gauge,
  .ck__radar { grid-column: 1 / -1; }
}
/* 仪表卡 */
.ck__gauge-body {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
}
.ck__gauge-stage {
  position: relative;
  display: grid;
  place-items: center;
  width: 232px;
  height: 232px;
}
.ck__elig {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.ck__elig-k {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.ck__elig-v {
  display: flex;
  align-items: baseline;
  gap: 6px;
  color: var(--text-2);
}
.ck__elig-num {
  font-family: var(--font-num-cond);
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 44px;
  color: var(--ok);
}
.ck__elig-sub {
  font-size: 12px;
  color: var(--text-2);
}
.ck__theta {
  width: 100%;
  padding: 10px 14px 4px;
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  border: 1px solid var(--line);
}
.ck__theta-head {
  display: flex;
  justify-content: space-between;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.ck__theta-head b {
  font-size: var(--fs-14);
  color: var(--gap);
}
.ck__fallback {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 12px;
  color: var(--gap);
}
/* 优势（列表随卡片等高均匀铺开，口径说明沉底） */
.ck__strengths {
  display: flex;
  flex-direction: column;
}
.ck__strengths :deep(.glass-card__body) {
  display: flex;
  flex: 1;
  flex-direction: column;
}
.ck__str-note {
  margin: 16px 0 0;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
  font-size: 12px;
  line-height: 19px;
  color: var(--text-2);
}
.ck__str-list {
  display: flex;
  flex: 1;
  flex-direction: column;
  justify-content: space-around;
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.ck__str {
  display: grid;
  grid-template-columns: minmax(0, 120px) minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  animation: rise 420ms var(--ease) both;
  animation-delay: calc(var(--i) * 50ms);
}
.ck__str-bar {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}
.ck__str-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, color-mix(in srgb, var(--ok) 35%, transparent), var(--ok));
  transform-origin: left;
  animation: grow 800ms var(--ease-out-expo) both;
}
.ck__str-pen {
  font-size: 12px;
  color: var(--text-2);
  white-space: nowrap;
}
/* 解读 */
.ck__summary-body {
  display: flex;
  align-items: center;
  gap: 20px;
}
@media (max-width: 900px) {
  .ck__summary-body { flex-direction: column; align-items: stretch; }
}
.ck__summary-icon {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  color: var(--brand);
  background: var(--grad-brand-soft);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 35%, transparent);
}
.ck__summary-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}
.ck__summary-head h3 {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.ck__method {
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  font-size: 12px;
  color: var(--text-2);
}
.ck__method[data-llm='true'] {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 45%, transparent);
}
.ck__summary-text {
  font-size: var(--fs-14);
  line-height: 1.85;
  color: var(--text-2);
}
.ck__summary-cta {
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
  gap: 6px;
}
/* 缺口 */
.ck__gap-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
@media (max-width: 900px) {
  .ck__gap-grid { grid-template-columns: 1fr; }
}
.ck__gap-legend {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-2);
}
.ck__gap-legend i {
  width: 12px;
  height: 6px;
  border-radius: 3px;
}
.ck__gap-legend i.is-base { background: var(--brand); }
.ck__gap-legend i.is-plus { margin-left: 8px; background: var(--gap); }
@media (max-width: 640px) {
  .ck__gap-legend { display: none; }
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
}
@keyframes grow {
  from { transform: scaleX(0); }
}
</style>
