<script setup lang="ts">
/**
 * F1 个人契合度诊断 + 按需简历改写与面试突击建议面板。
 * Part A：个人契合度诊断卡（未建档引导 / 已建档仪表盘、语义结论、三行紧凑技能芯片、路线排期与按需建议入口）。
 * Part B：按需生成建议展开区（仅在用户主动点击按钮后调用 POST /api/jd/advice，切换 JD 或档案变动时自动重置）。
 */
import { computed, ref, watch } from 'vue';
import { NButton, useMessage } from 'naive-ui';
import {
  ChevronDown,
  Cpu,
  Layers,
  Loader2,
  PenLine,
  Plus,
  Route,
  Sparkles,
  Stethoscope,
  Target,
} from 'lucide-vue-next';
import { ApiError } from '@/api/http';
import { fetchJdAdvice } from '@/api/jd';
import type { JdAdviceRes, JdFitSummary, LensSkill } from '@/api/types';
import GlassCard from '@/components/common/GlassCard.vue';
import GaugeRing from '@/components/common/GaugeRing.vue';
import SegmentedRail, { type SegmentedTabItem } from '@/components/common/SegmentedRail.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';

const props = withDefaults(
  defineProps<{
    fit: JdFitSummary;
    title?: string;
    category?: string;
    skills: LensSkill[];
    addingSkillId?: string | null;
    hideRoadmapCta?: boolean;
  }>(),
  { title: undefined, category: undefined, addingSkillId: null, hideRoadmapCta: false },
);

const emit = defineEmits<{
  addSkill: [skill: { skillId: string; skillName: string; categoryL1?: string | null }];
  goCheck: [];
  goRoadmap: [];
}>();

const message = useMessage();

// ---------- Part A: 诊断视觉映射 ----------
const verdictTone = computed<'ok' | 'gap' | 'risk' | 'neutral'>(() => {
  if (!props.fit.hasProfile || props.fit.matchScore == null) return 'neutral';
  if (props.fit.verdict === 'strong') return 'ok';
  if (props.fit.verdict === 'reach') return 'gap';
  return 'risk';
});

const cardTone = computed<'default' | 'ok' | 'gap' | 'risk'>(() => {
  if (!props.fit.hasProfile || props.fit.matchScore == null) return 'default';
  if (props.fit.verdict === 'strong') return 'ok';
  if (props.fit.verdict === 'reach') return 'gap';
  return 'risk';
});

const gaugeColors = computed<[string, string]>(() => {
  if (!props.fit.hasProfile || props.fit.matchScore == null) return ['var(--line-strong)', 'var(--line-strong)'];
  if (props.fit.verdict === 'strong') return ['var(--ok)', 'var(--brand)'];
  if (props.fit.verdict === 'reach') return ['var(--gap)', 'var(--brand)'];
  return ['var(--risk)', 'var(--gap)'];
});

// ---------- Part A: 技能芯片行默认上限（6 项 + 展开/收起） ----------
const CHIP_CAP = 6;
const expandedRows = ref<{ have: boolean; req: boolean; pref: boolean }>({
  have: false,
  req: false,
  pref: false,
});

const visibleHaveSkills = computed(() =>
  expandedRows.value.have ? props.fit.haveSkills : props.fit.haveSkills.slice(0, CHIP_CAP),
);
const visibleMissingRequired = computed(() =>
  expandedRows.value.req ? props.fit.missingRequired : props.fit.missingRequired.slice(0, CHIP_CAP),
);
const visibleMissingPreferred = computed(() =>
  expandedRows.value.pref ? props.fit.missingPreferred : props.fit.missingPreferred.slice(0, CHIP_CAP),
);

const jdSkillSig = computed(() =>
  props.skills.map((s) => `${s.skillId ?? s.name}:${s.level}`).join('|'),
);
watch(jdSkillSig, () => {
  expandedRows.value = { have: false, req: false, pref: false };
});

// ---------- Part B: 按需建议 ----------
type AdviceTab = 'resume' | 'interview';
const loadingAdvice = ref(false);
const advice = ref<JdAdviceRes | null>(null);
const adviceOpen = ref(false);
const adviceTab = ref<AdviceTab>('resume');
const expandedQuestions = ref<Set<number>>(new Set([0]));
let adviceSeq = 0;

const adviceTabs = computed<SegmentedTabItem[]>(() => {
  const a = advice.value;
  if (!a) return [];
  return [
    {
      key: 'resume',
      label: '简历改写',
      badge: a.resumeTips.length,
      disabled: !a.resumeTips.length,
    },
    {
      key: 'interview',
      label: '面试突击',
      badge: a.interviewQuestions.length,
      disabled: !a.interviewQuestions.length,
    },
  ];
});

const effectiveAdviceTab = computed<AdviceTab | null>(() => {
  const a = advice.value;
  if (!a) return null;
  const hasResume = a.resumeTips.length > 0;
  const hasInterview = a.interviewQuestions.length > 0;
  if (!hasResume && !hasInterview) return null;
  if (adviceTab.value === 'resume' && !hasResume) return 'interview';
  if (adviceTab.value === 'interview' && !hasInterview) return 'resume';
  return adviceTab.value;
});

function onSwitchAdviceTab(key: string) {
  if (key === 'resume' || key === 'interview') adviceTab.value = key;
}

function resetAdvice() {
  adviceSeq += 1;
  loadingAdvice.value = false;
  advice.value = null;
  adviceOpen.value = false;
  adviceTab.value = 'resume';
  expandedQuestions.value = new Set([0]);
}

watch(
  [() => props.fit, () => props.skills],
  () => {
    resetAdvice();
  },
);

function toggleQuestion(index: number) {
  const next = new Set(expandedQuestions.value);
  if (next.has(index)) next.delete(index);
  else next.add(index);
  expandedQuestions.value = next;
}

async function onGenerateAdvice() {
  if (loadingAdvice.value) return;
  if (!props.skills.length) {
    message.warning('当前 JD 暂无已识别技能，无法生成针对性建议');
    return;
  }
  const mySeq = ++adviceSeq;
  loadingAdvice.value = true;
  adviceOpen.value = true;
  try {
    const mapped = props.skills.slice(0, 60).map((s) => ({
      skillId: s.skillId ?? null,
      name: s.name,
      level: s.level,
      evidence: s.evidence || null,
    }));
    const res = await fetchJdAdvice({
      title: props.title?.trim() || undefined,
      category: props.category?.trim() || undefined,
      skills: mapped,
    });
    if (mySeq !== adviceSeq) return;
    advice.value = res;
    adviceTab.value = res.resumeTips.length ? 'resume' : 'interview';
    expandedQuestions.value = new Set(res.interviewQuestions.length ? [0] : []);
  } catch (e: unknown) {
    if (mySeq !== adviceSeq) return;
    if (!advice.value) adviceOpen.value = false;
    if (e instanceof ApiError) {
      if (e.status === 429) {
        message.warning('今日建议生成配额已用完，请稍后再试');
        return;
      }
      if (e.status === 404) {
        message.warning('后端尚未升级 v0.4 建议接口');
        return;
      }
    }
    message.error(e instanceof Error ? e.message : '生成建议失败，请稍后重试');
  } finally {
    if (mySeq === adviceSeq) loadingAdvice.value = false;
  }
}
</script>

<template>
  <GlassCard
    class="fit-panel"
    :tone="cardTone"
    title="个人契合度诊断"
    subtitle="结合你的个人技能档案与本 JD 必备/加分权重即时测算"
  >
    <template v-if="!fit.hasProfile || fit.matchScore == null" #extra>
      <span v-if="fit.hasProfile && fit.matchScore == null" class="fit-panel__tag" data-tone="neutral">未识别标准技能</span>
      <span v-else class="fit-panel__tag" data-tone="neutral">未建档</span>
    </template>

    <!-- Part A1: 空档案引导 -->
    <div v-if="!fit.hasProfile" class="fit-empty">
      <div class="fit-gauge is-compact">
        <GaugeRing
          :value="null"
          :size="112"
          :thickness="9"
          label="待建档"
          :colors="gaugeColors"
        />
      </div>
      <div class="fit-empty__body">
        <p class="fit-empty__title">还没有个人技能档案，建档后可即时诊断与本 JD 的契合度</p>
        <p class="fit-empty__sub">
          本 JD 共识别必备 <b class="num">{{ fit.requiredTotal }}</b> 项 · 加分 <b class="num">{{ fit.preferredTotal }}</b> 项。完成技能建档后即可查看命中率、必备缺口学时及针对性简历与面试建议。
        </p>
        <div class="fit-actions">
          <n-button type="primary" size="small" @click="emit('goCheck')">
            <template #icon><Stethoscope :size="14" /></template>
            去技能体检建档
          </n-button>
        </div>
      </div>
    </div>

    <!-- Part A2: 已建档契合度诊断 -->
    <div v-else class="fit-main">
      <div class="fit-gauge">
        <GaugeRing
          :value="fit.matchScore"
          :size="136"
          :thickness="10"
          label="JD 契合度"
          :colors="gaugeColors"
        />
      </div>

      <div class="fit-body">
        <div class="fit-head">
          <span class="fit-verdict" :data-tone="verdictTone">
            <i class="fit-verdict__dot" />
            <span>{{ fit.verdictLabel }}</span>
          </span>
          <div class="fit-stats">
            <span class="fit-stat">
              必备命中 <b class="num">{{ fit.requiredHave }} / {{ fit.requiredTotal }}</b>
            </span>
            <span class="fit-stat-sep" aria-hidden="true">·</span>
            <span class="fit-stat">
              加分命中 <b class="num">{{ fit.preferredHave }} / {{ fit.preferredTotal }}</b>
            </span>
          </div>
        </div>

        <!-- 三行紧凑技能芯片 -->
        <div class="fit-rows">
          <!-- 已掌握 -->
          <div class="fit-row">
            <span class="fit-row__k">
              已掌握 <em class="num">{{ fit.haveSkills.length }}</em>
            </span>
            <div class="fit-chips">
              <span
                v-for="s in visibleHaveSkills"
                :key="s.skillId"
                class="fit-chip is-have"
              >
                <i class="fit-chip__dot" />
                <span class="fit-chip__name">{{ s.skillName }}</span>
                <span class="fit-chip__lv">{{ s.userLevel === 'proficient' ? '熟练' : '了解' }}</span>
              </span>
              <button
                v-if="fit.haveSkills.length > CHIP_CAP"
                type="button"
                class="fit-chip__more num"
                @click="expandedRows.have = !expandedRows.have"
              >
                {{ expandedRows.have ? '收起' : `+${fit.haveSkills.length - CHIP_CAP} 展开` }}
              </button>
              <span v-if="!fit.haveSkills.length" class="fit-row__empty">暂无已掌握项</span>
            </div>
          </div>

          <!-- 必备缺口 -->
          <div class="fit-row">
            <span class="fit-row__k">
              必备缺口 <em class="num">{{ fit.missingRequired.length }}</em>
            </span>
            <div class="fit-chips">
              <span
                v-for="s in visibleMissingRequired"
                :key="s.skillId"
                class="fit-chip is-missing-req"
              >
                <span class="fit-chip__name">{{ s.skillName }}</span>
                <span class="fit-chip__hours num">{{ s.learnCost * 15 }}h</span>
                <button
                  type="button"
                  class="fit-chip__add"
                  title="并入档案（了解）"
                  :aria-label="`将 ${s.skillName} 并入个人档案`"
                  :disabled="addingSkillId === s.skillId"
                  @click="emit('addSkill', { skillId: s.skillId, skillName: s.skillName, categoryL1: s.categoryL1 })"
                >
                  <Loader2 v-if="addingSkillId === s.skillId" :size="10" class="fit-spin" />
                  <Plus v-else :size="11" :stroke-width="2.6" />
                </button>
              </span>
              <button
                v-if="fit.missingRequired.length > CHIP_CAP"
                type="button"
                class="fit-chip__more num"
                @click="expandedRows.req = !expandedRows.req"
              >
                {{ expandedRows.req ? '收起' : `+${fit.missingRequired.length - CHIP_CAP} 展开` }}
              </button>
              <template v-if="!fit.missingRequired.length">
                <span v-if="fit.requiredTotal > 0" class="fit-row__empty is-ok">必备技能已全部覆盖</span>
                <span v-else class="fit-row__empty">该 JD 未识别到必备技能</span>
              </template>
            </div>
          </div>

          <!-- 加分缺口 -->
          <div class="fit-row">
            <span class="fit-row__k">
              加分缺口 <em class="num">{{ fit.missingPreferred.length }}</em>
            </span>
            <div class="fit-chips">
              <span
                v-for="s in visibleMissingPreferred"
                :key="s.skillId"
                class="fit-chip is-missing-pref"
              >
                <span class="fit-chip__name">{{ s.skillName }}</span>
                <button
                  type="button"
                  class="fit-chip__add"
                  title="并入档案（了解）"
                  :aria-label="`将 ${s.skillName} 并入个人档案`"
                  :disabled="addingSkillId === s.skillId"
                  @click="emit('addSkill', { skillId: s.skillId, skillName: s.skillName, categoryL1: s.categoryL1 })"
                >
                  <Loader2 v-if="addingSkillId === s.skillId" :size="10" class="fit-spin" />
                  <Plus v-else :size="11" :stroke-width="2.6" />
                </button>
              </span>
              <button
                v-if="fit.missingPreferred.length > CHIP_CAP"
                type="button"
                class="fit-chip__more num"
                @click="expandedRows.pref = !expandedRows.pref"
              >
                {{ expandedRows.pref ? '收起' : `+${fit.missingPreferred.length - CHIP_CAP} 展开` }}
              </button>
              <span v-if="!fit.missingPreferred.length" class="fit-row__empty">无加分缺口</span>
            </div>
          </div>
        </div>

        <!-- 操作行 -->
        <div class="fit-actions">
          <n-button
            type="primary"
            size="small"
            :loading="loadingAdvice"
            :disabled="!skills.length"
            @click="onGenerateAdvice"
          >
            <template #icon><Sparkles :size="14" /></template>
            {{ advice ? '重新生成简历 & 面试建议' : '生成简历改写 & 面试突击建议' }}
          </n-button>
          <n-button v-if="!hideRoadmapCta" secondary size="small" @click="emit('goRoadmap')">
            <template #icon><Route :size="14" /></template>
            去学习路线排期
          </n-button>
          <button
            v-if="advice"
            type="button"
            class="fit-toggle"
            :aria-expanded="adviceOpen"
            @click="adviceOpen = !adviceOpen"
          >
            <span>{{ adviceOpen ? '收起建议' : '展开建议' }}</span>
            <ChevronDown :size="14" class="fit-toggle__icon" :class="{ 'is-open': adviceOpen }" />
          </button>
        </div>
      </div>
    </div>

    <!-- Part B: 按需简历改写 & 面试突击建议展开区 -->
    <div v-if="loadingAdvice || (advice && adviceOpen)" class="advice">
      <div class="advice__head">
        <h4 class="advice__title">
          <PenLine :size="14" />
          <span>简历改写 &amp; 面试突击建议</span>
        </h4>
        <span v-if="advice" class="advice__method" :data-method="advice.method">
          <Cpu v-if="advice.method === 'llm'" :size="12" />
          <Layers v-else :size="12" />
          {{ advice.method === 'llm' ? 'AI 定制建议' : '规则引擎建议' }}
        </span>
      </div>

      <!-- 加载骨架 -->
      <div v-if="loadingAdvice && !advice" class="advice__loading">
        <p class="advice__loading-tip">正在结合你的个人技能档案与 JD 证据生成定制建议……</p>
        <SkeletonBlock :lines="3" :height="12" />
        <div class="advice__loading-grid">
          <SkeletonBlock :height="76" radius="var(--radius-ctl)" />
          <SkeletonBlock :height="76" radius="var(--radius-ctl)" />
        </div>
      </div>

      <!-- 建议内容 -->
      <template v-else-if="advice">
        <p v-if="advice.summary" class="advice__summary">{{ advice.summary }}</p>

        <!-- 2-tab 切换：简历改写 | 面试突击（任一为空时自动回退另一项） -->
        <div v-if="effectiveAdviceTab" class="advice__tabs">
          <SegmentedRail
            :model-value="effectiveAdviceTab"
            :items="adviceTabs"
            size="sm"
            id-prefix="jd-advice-tab"
            panel-prefix="jd-advice-panel"
            aria-label="简历改写与面试突击切换"
            @update:model-value="onSwitchAdviceTab"
          />
        </div>

        <!-- 简历改写建议：2 列网格 -->
        <section
          v-if="effectiveAdviceTab === 'resume' && advice.resumeTips.length"
          id="jd-advice-panel-resume"
          role="tabpanel"
          aria-labelledby="jd-advice-tab-resume"
          class="advice__sec"
        >
          <div class="advice__tips">
            <article v-for="(item, idx) in advice.resumeTips" :key="`${item.skill}-${idx}`" class="advice__tip-card">
              <div class="advice__tip-skill">
                <i class="advice__tip-dot" />
                <b>{{ item.skill }}</b>
              </div>
              <p class="advice__tip-text">{{ item.tip }}</p>
            </article>
          </div>
        </section>

        <!-- 高频面试突击题：编号手风琴 -->
        <section
          v-else-if="effectiveAdviceTab === 'interview' && advice.interviewQuestions.length"
          id="jd-advice-panel-interview"
          role="tabpanel"
          aria-labelledby="jd-advice-tab-interview"
          class="advice__sec"
        >
          <ol class="advice__qs">
            <li
              v-for="(q, idx) in advice.interviewQuestions"
              :key="`${q.skill}-${idx}`"
              class="advice__q"
              :class="{ 'is-open': expandedQuestions.has(idx) }"
            >
              <button
                type="button"
                class="advice__q-trigger"
                :aria-expanded="expandedQuestions.has(idx)"
                @click="toggleQuestion(idx)"
              >
                <span class="advice__q-idx num-cond">{{ String(idx + 1).padStart(2, '0') }}</span>
                <span class="advice__q-main">
                  <span class="advice__q-skill">{{ q.skill }}</span>
                  <span class="advice__q-text">{{ q.question }}</span>
                </span>
                <ChevronDown :size="15" class="advice__q-arrow" />
              </button>
              <div v-if="q.focus && expandedQuestions.has(idx)" class="advice__q-focus">
                <span class="advice__q-focus-k">考察重点</span>
                <p>{{ q.focus }}</p>
              </div>
            </li>
          </ol>
        </section>

        <!-- 补齐行动计划：琥珀色左条提示卡 -->
        <section v-if="advice.actionPlan" class="advice__plan">
          <div class="advice__plan-head">
            <Target :size="14" />
            <span>补齐行动计划</span>
          </div>
          <p class="advice__plan-text">{{ advice.actionPlan }}</p>
        </section>
      </template>
    </div>
  </GlassCard>
</template>

<style scoped>
.fit-panel__tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-2);
  white-space: nowrap;
}
.fit-panel__tag[data-tone='ok'] {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 40%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, transparent);
}
.fit-panel__tag[data-tone='gap'] {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 42%, var(--line));
  background: color-mix(in srgb, var(--gap) 10%, transparent);
}
.fit-panel__tag[data-tone='risk'] {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 42%, var(--line));
  background: color-mix(in srgb, var(--risk) 10%, transparent);
}

/* 仪表字号适配 136px / 112px 尺寸 */
.fit-gauge {
  display: flex;
  justify-content: center;
  flex-shrink: 0;
}
.fit-gauge :deep(.gauge__value) {
  font-size: 32px;
  text-shadow: none;
  font-variant-numeric: tabular-nums;
}
.fit-gauge :deep(.gauge__pct) {
  font-size: 15px;
}
.fit-gauge :deep(.gauge__label) {
  margin-top: 4px;
  font-size: 11px;
}
.fit-gauge.is-compact :deep(.gauge__value) {
  font-size: 26px;
}

/* 空档案态 */
.fit-empty {
  display: flex;
  align-items: center;
  gap: 20px;
}
.fit-empty__body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.fit-empty__title {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.fit-empty__sub {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 1.6;
  color: var(--text-2);
}
.fit-empty__sub b {
  color: var(--text-1);
}

/* 已建档诊断主体 */
.fit-main {
  display: grid;
  grid-template-columns: 140px minmax(0, 1fr);
  align-items: start;
  gap: 18px;
}
@media (max-width: 680px) {
  .fit-empty {
    flex-direction: column;
    align-items: flex-start;
  }
  .fit-main {
    grid-template-columns: 1fr;
  }
  .fit-gauge {
    justify-content: flex-start;
  }
}

.fit-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.fit-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 14px;
}
.fit-verdict {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 4px 11px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--text-1);
}
.fit-verdict__dot {
  width: 7px;
  height: 7px;
  flex-shrink: 0;
  border-radius: 50%;
  background: currentColor;
}
.fit-verdict[data-tone='ok'] {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 40%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, var(--surface-sunken));
}
.fit-verdict[data-tone='gap'] {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 42%, var(--line));
  background: color-mix(in srgb, var(--gap) 10%, var(--surface-sunken));
}
.fit-verdict[data-tone='risk'] {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 42%, var(--line));
  background: color-mix(in srgb, var(--risk) 10%, var(--surface-sunken));
}
.fit-stats {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.fit-stat b {
  margin-left: 3px;
  font-size: 13px;
  color: var(--text-1);
}
.fit-stat-sep {
  color: var(--text-3);
}

/* 三行紧凑技能芯片 */
.fit-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.fit-row {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr);
  align-items: start;
  gap: 8px;
}
@media (max-width: 520px) {
  .fit-row {
    grid-template-columns: 1fr;
    gap: 5px;
  }
}
.fit-row__k {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding-top: 3px;
  font-size: 11.5px;
  color: var(--text-3);
  white-space: nowrap;
}
.fit-row__k em {
  font-style: normal;
  font-weight: 600;
  color: var(--text-2);
}
.fit-row__empty {
  padding-top: 3px;
  font-size: 12px;
  color: var(--text-3);
}
.fit-row__empty.is-ok {
  color: var(--ok);
}
.fit-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.fit-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 24px;
  padding: 2px 8px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 12px;
  line-height: 1.2;
  color: var(--text-1);
}
.fit-chip.is-have {
  border-color: color-mix(in srgb, var(--ok) 30%, var(--line));
  background: color-mix(in srgb, var(--ok) 7%, var(--surface-sunken));
}
.fit-chip__dot {
  width: 6px;
  height: 6px;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--ok);
}
.fit-chip__lv {
  font-size: 11px;
  color: var(--text-3);
}
.fit-chip.is-missing-req {
  border-color: color-mix(in srgb, var(--gap) 38%, var(--line));
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-sunken));
}
.fit-chip.is-missing-pref {
  border-color: var(--line);
  background: var(--surface-2, var(--bg-2));
  color: var(--text-2);
}
.fit-chip__hours {
  padding: 1px 5px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--gap) 16%, transparent);
  font-size: 11px;
  font-weight: 600;
  color: var(--gap);
}
.fit-chip__add {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  width: 18px;
  height: 18px;
  padding: 0;
  border-radius: 4px;
  border: 1px solid var(--line-strong);
  background: var(--surface-1, var(--surface));
  color: var(--text-2);
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.fit-chip__add:hover:not(:disabled) {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 55%, var(--line-strong));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-1, var(--surface)));
}
.fit-chip__add:disabled {
  opacity: 0.55;
  cursor: wait;
}
.fit-chip__more {
  display: inline-flex;
  align-items: center;
  height: 24px;
  padding: 0 8px;
  border-radius: var(--radius-sm);
  border: 1px dashed var(--line-strong);
  background: transparent;
  font-size: 11.5px;
  font-weight: 500;
  color: var(--text-2);
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.fit-chip__more:hover {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 52%, var(--line-strong));
  background: color-mix(in srgb, var(--brand) 8%, transparent);
}
.fit-spin {
  animation: fit-spin 900ms linear infinite;
}
@keyframes fit-spin {
  to { transform: rotate(360deg); }
}

/* 操作行 */
.fit-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
  padding-top: 2px;
}
.fit-toggle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  padding: 4px 8px;
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
  background: none;
  font-size: 12px;
  color: var(--text-2);
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.fit-toggle:hover {
  color: var(--text-1);
  border-color: var(--line);
}
.fit-toggle__icon {
  transition: transform var(--dur-1) var(--ease);
}
.fit-toggle__icon.is-open {
  transform: rotate(180deg);
}

/* Part B: 按需建议区 */
.advice {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 16px;
  padding-top: 16px;
  border-top: 1px solid var(--line);
}
.advice__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.advice__title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.advice__title svg {
  color: var(--brand);
}
.advice__method {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--line-strong);
  background: var(--surface-sunken);
  font-size: 11px;
  font-weight: 600;
  color: var(--text-2);
}
.advice__method[data-method='llm'] {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 40%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-sunken));
}

.advice__loading {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.advice__loading-tip {
  margin: 0;
  font-size: 12.5px;
  color: var(--text-2);
}
.advice__loading-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
@media (max-width: 680px) {
  .advice__loading-grid {
    grid-template-columns: 1fr;
  }
}

.advice__summary {
  margin: 0;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--text-1);
}

.advice__tabs {
  display: flex;
  align-items: center;
}
.advice__sec {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

/* 简历改写 2 列网格 */
.advice__tips {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
@media (max-width: 680px) {
  .advice__tips {
    grid-template-columns: 1fr;
  }
}
.advice__tip-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.advice__tip-skill {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--text-1);
}
.advice__tip-dot {
  width: 6px;
  height: 6px;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--brand);
}
.advice__tip-text {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--text-2);
}

/* 高频面试题手风琴 */
.advice__qs {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.advice__q {
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  overflow: hidden;
  transition: border-color var(--dur-1) var(--ease);
}
.advice__q.is-open {
  border-color: var(--line-strong);
}
.advice__q-trigger {
  display: grid;
  grid-template-columns: 26px minmax(0, 1fr) 18px;
  align-items: start;
  gap: 10px;
  width: 100%;
  padding: 11px 13px;
  border: none;
  background: transparent;
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.advice__q-trigger:hover {
  background: var(--surface-hover);
}
.advice__q-idx {
  font-size: 16px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--brand);
}
.advice__q-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.advice__q-skill {
  display: inline-flex;
  align-self: flex-start;
  padding: 1px 7px;
  border-radius: 4px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11px;
  font-weight: 600;
  color: var(--text-2);
}
.advice__q-text {
  font-size: 13px;
  line-height: 1.55;
  color: var(--text-1);
}
.advice__q-arrow {
  margin-top: 2px;
  color: var(--text-3);
  transition: transform var(--dur-1) var(--ease);
}
.advice__q.is-open .advice__q-arrow {
  transform: rotate(180deg);
  color: var(--text-1);
}
.advice__q-focus {
  padding: 10px 13px 12px 49px;
  border-top: 1px solid var(--line);
  background: var(--surface-sunken);
}
.advice__q-focus-k {
  display: inline-block;
  margin-bottom: 3px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--brand);
}
.advice__q-focus p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--text-2);
}

/* 补齐行动计划：琥珀左条卡 */
.advice__plan {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 32%, var(--line));
  border-left: 3px solid var(--gap);
  background: color-mix(in srgb, var(--gap) 6%, var(--surface-sunken));
}
.advice__plan-head {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--gap);
}
.advice__plan-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.65;
  color: var(--text-1);
}
</style>
