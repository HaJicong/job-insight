<script setup lang="ts">
/**
 * S2 技能体检（签名页）。
 * 上：技能档案编辑（目标类别 / 地区档 / 学历 + 技能芯片，自动补全，熟练/了解切换）；「从简历/课程文本识别」弹窗。
 * 下：体检结果 —— 中央大号匹配度仪表（数字滚动）+ 可投岗位 + θ 滑块（改了重算）、双层雷达（我=青实心，市场=靛描边）、
 *     优势清单、缺口 Top10 琥珀卡片（可解锁岗位对比条）、解读文字打字机效果（标注大模型 / 模板）、「生成学习路线」。
 * 档案有未保存改动时「开始体检」先保存再体检（学习路线与岗位匹配都读已保存的档案）。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, NSlider, useMessage } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import { AlertTriangle, ArrowRight, Bot, FileSearch, Route, Save, Stethoscope, Target } from 'lucide-vue-next';
import { diagnose, getProfile, saveProfile } from '@/api/career';
import type { Diagnosis, ExtractedSkill, Profile, ProfileTarget } from '@/api/types';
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
import ProfileEditor, { type EditSkill } from './components/ProfileEditor.vue';
import ExtractDialog from './components/ExtractDialog.vue';
import GapCard from './components/GapCard.vue';
import TypewriterText from './components/TypewriterText.vue';
import { useDimsStore } from '@/stores/dims';
import { formatNumber, formatPercent } from '@/utils/format';

const router = useRouter();
const message = useMessage();
const dims = useDimsStore();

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
const ready = computed(() => Boolean(target.category && target.educationLevel && skills.value.length));

function applyProfile(p: Profile) {
  skills.value = p.skills.map((s) => ({ skillId: s.skillId, skillName: s.skillName, level: s.level, categoryL1: s.categoryL1, categoryL1Cn: s.categoryL1Cn }));
  if (p.target) {
    target.category = p.target.category || '';
    target.regionScope = p.target.regionScope || 'ALL';
    target.educationLevel = p.target.educationLevel || '本科';
  }
  savedSnap.value = snap();
}

async function load() {
  loading.value = true;
  loadError.value = '';
  try {
    const [p] = await Promise.all([getProfile(), dims.loadDims().catch(() => null)]);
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
    const p = await saveProfile({ skills: skills.value.map(({ skillId, level }) => ({ skillId, level })), target: { ...target } });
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

async function runDiagnose() {
  if (!ready.value) {
    message.warning(skills.value.length ? '请先选择目标岗位类别与学历' : '先添加至少 1 项技能');
    return;
  }
  if (dirty.value && !(await save(true))) return;
  const my = ++seq;
  diagnosing.value = true;
  diagError.value = '';
  try {
    const d = await diagnose({ category: target.category, regionScope: target.regionScope, educationLevel: target.educationLevel, theta: theta.value });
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
  void router.push({ path: '/app/roadmap', query: theta.value !== 0.6 ? { theta: String(theta.value) } : undefined });
}

onMounted(async () => {
  await load();
  if (ready.value) void runDiagnose();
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
        <n-button type="primary" :loading="diagnosing" :disabled="loading" @click="runDiagnose">
          <template #icon><Stethoscope :size="16" /></template>
          {{ dirty ? '保存并体检' : '开始体检' }}
        </n-button>
      </template>
    </PageHeader>

    <!-- 档案 -->
    <GlassCard class="ck__profile" padding="lg">
      <SkeletonBlock v-if="loading" :lines="4" :height="18" />
      <EmptyState v-else-if="loadError" :icon="AlertTriangle" title="档案加载失败" :description="loadError">
        <n-button size="small" @click="load">重试</n-button>
      </EmptyState>
      <ProfileEditor v-else v-model:skills="skills" v-model:target="target" />
      <p v-if="dirty" class="ck__dirty"><i />档案有未保存的改动</p>
    </GlassCard>

    <!-- 体检结果 -->
    <EmptyState
      v-if="!loading && !loadError && !diag && !diagnosing"
      class="ck__empty"
      :icon="diagError && ready ? AlertTriangle : Target"
      :title="!ready ? '先完善档案' : diagError ? '体检计算失败' : '准备好了，开始体检'"
      :description="!ready ? '选择目标岗位类别与学历，并至少添加 1 项技能' : diagError || '按目标岗位群计算匹配度、可投岗位与缺口 Top10'"
    >
      <n-button v-if="ready" type="primary" @click="runDiagnose">{{ diagError ? '重新体检' : '开始体检' }}</n-button>
    </EmptyState>

    <div v-else-if="!loading && !loadError" class="ck__results" :class="{ 'is-busy': diagnosing && diag }">
      <!-- 仪表 -->
      <GlassCard class="ck__gauge" tone="brand" glow>
        <div class="ck__gauge-body">
          <SkeletonBlock v-if="!diag" circle :height="220" />
          <GaugeRing v-else :value="diag.match" :size="220" :thickness="14" label="群体匹配度" :sublabel="groupText" />
          <div class="ck__elig">
            <span class="ck__elig-k">当前可投岗位</span>
            <div class="ck__elig-v">
              <CountUpNumber :value="diag?.eligible ?? null" class="ck__elig-num" />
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
          <GapCard v-for="(g, i) in diag.gaps" :key="g.skillId" :gap="g" :rank="i + 1" :eligible="diag.eligible" :scale-max="gapScale" :total="diag.totalInGroup" />
        </div>
        <EmptyState v-else compact title="没有明显缺口" description="目标岗位群的高权重技能你都已具备，可以去岗位匹配直接投递" />
      </GlassCard>
    </div>

    <ExtractDialog v-model:show="extractOpen" :owned="owned" @merge="onMerge" />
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
  font-size: 11px;
  color: var(--gap);
}
.ck__dirty i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--gap);
  box-shadow: 0 0 8px var(--gap);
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
.ck__elig {
  display: flex;
  flex-direction: column;
  align-items: center;
}
.ck__elig-k {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.ck__elig-v {
  display: flex;
  align-items: baseline;
  gap: 6px;
  color: var(--text-3);
}
.ck__elig-num {
  font-family: var(--font-num-cond);
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 44px;
  color: var(--ok);
  text-shadow: 0 0 18px color-mix(in srgb, var(--ok) 40%, transparent);
}
.ck__elig-sub {
  font-size: 11px;
  color: var(--text-3);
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
  font-size: 11px;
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
  font-size: 11px;
  line-height: 18px;
  color: var(--text-3);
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
  background: rgba(120, 160, 255, 0.08);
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
  font-size: 11px;
  color: var(--text-3);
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
  font-size: 11px;
  color: var(--text-3);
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
  font-size: 11px;
  color: var(--text-3);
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
