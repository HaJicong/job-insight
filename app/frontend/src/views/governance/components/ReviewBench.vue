<script setup lang="ts">
/**
 * 校验工作台（S7 tab 1）：选择 / 新建抽样轮次 → 左侧 JD 原文按技能高亮 → 右侧逐条判定
 * ✓ 正确 / ✗ 错误 / ✎ 改为… / ＋ 补漏（键盘 1–4，↑↓ 切换，Enter 提交）→ 提交后自动取下一条，
 * 顶部进度、实时精度与 Wilson 95% 区间随之滚动；本轮完成播放收尾动画；可导出 pull_review 降级读取的 zip。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { NButton, NInputNumber, NInput, NPopover, NSelect, NTooltip, useMessage } from 'naive-ui';
import { ArrowRight, Check, ChevronDown, ClipboardCheck, Download, FileText, Keyboard, PartyPopper, Pencil, Plus, RefreshCw, Sparkles, Trash2, X } from 'lucide-vue-next';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import EvidenceHighlighter, { type EvidenceMark } from '@/components/common/EvidenceHighlighter.vue';
import { createReviewRound, exportReview, getNextReview, listReviewRounds, submitReview } from '@/api/admin';
import type { JobSkill, ReviewItem, ReviewNext, ReviewRecordResult, ReviewRound, SkillLevel } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { commandPaletteOpen } from '@/utils/commandPalette';
import { formatPercent } from '@/utils/format';
import PrecisionMeter from './PrecisionMeter.vue';
import SkillPicker from './SkillPicker.vue';

/** 后端轮次与提交结果还带召回与区间（见 contract_samples），契约类型之外的可选字段 */
type RoundRow = ReviewRound & { recall?: number | null; ciLow?: number | null; ciHigh?: number | null };
type RecordResult = ReviewRecordResult & { recall?: number | null };
type Verdict = { verdict: 'confirmed' | 'rejected' | 'corrected'; correctedSkillId?: string };
interface Added {
  key: number;
  value: string;
  level: SkillLevel;
}

const message = useMessage();
const dims = useDimsStore();
const benchRef = ref<HTMLElement | null>(null);

const rounds = ref<RoundRow[]>([]);
const roundsLoading = ref(true);
const roundId = ref<string | null>(null);
const next = ref<ReviewNext | null>(null);
const nextLoading = ref(false);
const stats = ref<{ precision: number | null; ciLow: number | null; ciHigh: number | null; recall: number | null }>({
  precision: null,
  ciLow: null,
  ciHigh: null,
  recall: null,
});
const pulse = ref(0);
const verdicts = ref<Record<number, Verdict>>({});
const focus = ref(0);
const editing = ref<'correct' | 'add' | null>(null);
const added = ref<Added[]>([]);
const addValue = ref<string | null>(null);
const submitting = ref(false);
const exporting = ref(false);
const loopOpen = ref(false);
/** 刚刚在本页做完这一轮：播放收尾动画 */
const justFinished = ref(false);

const job = computed(() => next.value?.job ?? null);
const progress = computed(() => next.value?.progress ?? { done: 0, total: 0 });
/** 只能对有 skillId 的技能下判定（契约：confirmed / rejected / corrected 需要 skillId） */
const skills = computed<JobSkill[]>(() => (job.value?.skills ?? []).filter((s) => s.skillId));
const decidedCount = computed(() => skills.value.filter((_, i) => verdicts.value[i]).length);
const allDecided = computed(() => skills.value.length > 0 && decidedCount.value === skills.value.length);
const canSubmit = computed(() => Boolean(job.value) && (allDecided.value || (skills.value.length === 0 && added.value.length > 0)) && !submitting.value);
const provenance = computed(() => {
  const s = job.value?.skills.find((x) => x.model || x.promptVersion);
  return s ? [s.model, s.promptVersion].filter(Boolean).join(' · ') : '';
});

const marks = computed<EvidenceMark[]>(() =>
  skills.value.map((s, i) => ({
    id: `s${i}`,
    label: s.skillName,
    spans: s.spans ?? [],
    l1: s.categoryL1,
    level: s.level,
    note: [s.categoryL1Cn, verdictText(verdicts.value[i])].filter(Boolean).join(' · '),
  })),
);

function verdictText(v?: Verdict): string {
  if (!v) return '';
  if (v.verdict === 'confirmed') return '已判正确';
  if (v.verdict === 'rejected') return '已判错误';
  return `改为 ${skillName(v.correctedSkillId)}`;
}
const skillName = (id?: string | null) => (id ? (dims.skillById.get(id)?.skillName ?? id) : '');
const skillL1 = (id?: string | null) => (id ? (dims.skillById.get(id)?.categoryL1 ?? null) : null);

const roundOptions = computed(() =>
  rounds.value.map((r) => ({ label: `${r.name} · ${r.done}/${r.sampleSize}`, value: r.roundId })),
);

async function loadRounds(select?: string) {
  roundsLoading.value = true;
  try {
    rounds.value = await listReviewRounds();
    const target = select ?? roundId.value ?? rounds.value.find((r) => r.done < r.sampleSize)?.roundId ?? rounds.value[0]?.roundId ?? null;
    if (target && target !== roundId.value) roundId.value = target;
  } catch (e) {
    message.error(`轮次加载失败：${(e as Error).message}`);
  } finally {
    roundsLoading.value = false;
  }
}

function resetJudgement() {
  verdicts.value = {};
  added.value = [];
  focus.value = 0;
  editing.value = null;
  addValue.value = null;
}

async function loadNext() {
  if (!roundId.value) return;
  const rid = roundId.value;
  nextLoading.value = true;
  try {
    const r = await getNextReview(rid);
    if (rid !== roundId.value) return;
    next.value = r;
    resetJudgement();
  } catch (e) {
    message.error(`取下一条失败：${(e as Error).message}`);
  } finally {
    nextLoading.value = false;
  }
}

watch(roundId, (id) => {
  next.value = null;
  justFinished.value = false;
  const r = rounds.value.find((x) => x.roundId === id);
  stats.value = { precision: r?.precision ?? null, ciLow: r?.ciLow ?? null, ciHigh: r?.ciHigh ?? null, recall: r?.recall ?? null };
  void loadNext();
});

onMounted(() => {
  void loadRounds();
  void dims.loadSkills().catch(() => undefined);
  window.addEventListener('keydown', onKey);
});
onBeforeUnmount(() => window.removeEventListener('keydown', onKey));

// ---------------------------------------------------------------- 判定
function nextUndecided(from: number): number {
  const n = skills.value.length;
  for (let k = 1; k <= n; k++) {
    const i = (from + k) % n;
    if (!verdicts.value[i]) return i;
  }
  return from;
}

function judge(i: number, v: Verdict) {
  verdicts.value = { ...verdicts.value, [i]: v };
  if (editing.value) releaseFocus();
  editing.value = null;
  focus.value = nextUndecided(i);
}

function startCorrect(i: number) {
  focus.value = i;
  editing.value = 'correct';
}

function onCorrected(id: string | null) {
  if (!id) return;
  if (id === skills.value[focus.value]?.skillId) {
    message.warning('改为的技能与原技能相同，请直接判「正确」');
    return;
  }
  judge(focus.value, { verdict: 'corrected', correctedSkillId: id });
}

function addMissing(v: string | null) {
  if (!v) return;
  const exists = added.value.some((a) => a.value === v) || skills.value.some((s) => s.skillId === v);
  if (exists) message.warning('这个技能已经在列表里了');
  else added.value.push({ key: Date.now(), value: v, level: 'required' });
  addValue.value = null;
  editing.value = null;
  releaseFocus();
}

function confirmRest() {
  const all: Record<number, Verdict> = { ...verdicts.value };
  skills.value.forEach((_, i) => (all[i] ??= { verdict: 'confirmed' }));
  verdicts.value = all;
  editing.value = null;
}

/** 选择器选定后让出焦点，数字快捷键立即可用 */
function releaseFocus() {
  (document.activeElement as HTMLElement | null)?.blur?.();
}

function onKey(e: KeyboardEvent) {
  if (commandPaletteOpen.value || createOpen.value) return;
  if (benchRef.value && !benchRef.value.getClientRects().length) return;
  if (!job.value || submitting.value) return;
  const t = e.target as HTMLElement | null;
  if (t && (t.closest('input, textarea, [contenteditable="true"], .n-base-selection') || t.isContentEditable)) {
    if (e.key === 'Escape') editing.value = null;
    return;
  }
  if (e.ctrlKey || e.metaKey || e.altKey) {
    if (e.key === 'Enter' && canSubmit.value) void submit();
    return;
  }
  const n = skills.value.length;
  switch (e.key) {
    case '1':
      if (n) judge(focus.value, { verdict: 'confirmed' });
      break;
    case '2':
      if (n) judge(focus.value, { verdict: 'rejected' });
      break;
    case '3':
      if (n) startCorrect(focus.value);
      break;
    case '4':
      editing.value = 'add';
      break;
    case 'ArrowDown':
    case 'j':
      if (n) focus.value = (focus.value + 1) % n;
      break;
    case 'ArrowUp':
    case 'k':
      if (n) focus.value = (focus.value - 1 + n) % n;
      break;
    case 'Enter':
      if (canSubmit.value) void submit();
      break;
    case 'Escape':
      editing.value = null;
      break;
    default:
      return;
  }
  e.preventDefault();
}

// 打开改名 / 补漏选择器后自动聚焦
watch(editing, async (v) => {
  if (!v) return;
  await nextTick();
  document.querySelector<HTMLInputElement>(`.bench [data-picker="${v}"] input`)?.focus();
});

// 键盘切换时把当前技能滚进视野
watch(focus, async (i) => {
  await nextTick();
  document.querySelector(`.bench [data-skill="${i}"]`)?.scrollIntoView({ block: 'nearest' });
});

async function submit() {
  if (!job.value || !roundId.value || !canSubmit.value) return;
  const items: ReviewItem[] = [
    ...skills.value.map((s, i) => {
      const v = verdicts.value[i];
      return {
        skillId: s.skillId,
        verdict: v.verdict,
        correctedSkillId: v.verdict === 'corrected' ? v.correctedSkillId : undefined,
        level: s.level,
        evidence: s.evidence,
      };
    }),
    ...added.value.map((a) =>
      dims.skillById.has(a.value)
        ? { skillId: a.value, verdict: 'added' as const, level: a.level }
        : { skillName: a.value, verdict: 'added' as const, level: a.level },
    ),
  ];
  submitting.value = true;
  try {
    const r = (await submitReview({ roundId: roundId.value, jobId: job.value.jobId, items })) as RecordResult;
    stats.value = { precision: r.precision, ciLow: r.ciLow, ciHigh: r.ciHigh, recall: r.recall ?? null };
    pulse.value += 1;
    const row = rounds.value.find((x) => x.roundId === roundId.value);
    if (row) Object.assign(row, { done: r.progress.done, precision: r.precision, ciLow: r.ciLow, ciHigh: r.ciHigh, recall: r.recall ?? null });
    message.success(`已提交 · 精度 ${formatPercent(r.precision)}`);
    await loadNext();
    if (next.value && !next.value.job) justFinished.value = true;
  } catch (e) {
    message.error(`提交失败：${(e as Error).message}`);
  } finally {
    submitting.value = false;
  }
}

// ---------------------------------------------------------------- 轮次与导出
const createOpen = ref(false);
const newName = ref('');
const newSize = ref<number | null>(30);
const creating = ref(false);

watch(createOpen, (open) => {
  if (open) newName.value = `第 ${rounds.value.length + 1} 轮抽样校验`;
});

async function createRound() {
  const name = newName.value.trim();
  const size = newSize.value ?? 0;
  if (!name || size < 10 || size > 200) {
    message.warning('轮次名称必填，样本量 10–200');
    return;
  }
  creating.value = true;
  try {
    const r = await createReviewRound({ name, sampleSize: size });
    createOpen.value = false;
    message.success(`已抽样 ${r.sampleSize} 个岗位`);
    await loadRounds(r.roundId);
  } catch (e) {
    message.error(`新建失败：${(e as Error).message}`);
  } finally {
    creating.value = false;
  }
}

async function doExport() {
  exporting.value = true;
  try {
    const { blob, filename } = await exportReview();
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename === 'download' ? 'review_export.zip' : filename;
    a.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 2000);
    message.success(`已导出 ${a.download}：数仓 pull_review 节点在云端库不可达时降级读取这个包`, { duration: 5000 });
  } catch (e) {
    message.error(`导出失败：${(e as Error).message}`);
  } finally {
    exporting.value = false;
  }
}

const levelOptions = [
  { label: '必备', value: 'required' },
  { label: '加分', value: 'preferred' },
];
</script>

<template>
  <div ref="benchRef" class="bench">
    <!-- 顶部：轮次 + 进度精度 + 治理回流闭环状态带 -->
    <GlassCard tone="brand" padding="md" class="bench__top">
      <div class="bench__bar">
        <div class="bench__round">
          <ClipboardCheck :size="18" class="text-brand" />
          <n-select v-model:value="roundId" :options="roundOptions" :loading="roundsLoading" placeholder="选择校验轮次" class="bench__select" />
          <n-popover v-model:show="createOpen" trigger="click" placement="bottom-start" :style="{ width: '300px' }">
            <template #trigger>
              <n-button secondary>
                <template #icon><Plus :size="16" /></template>
                新建轮次
              </n-button>
            </template>
            <div class="create">
              <p class="create__title">按 hash 从有技能的岗位中抽样</p>
              <n-input v-model:value="newName" placeholder="轮次名称" :maxlength="100" />
              <n-input-number v-model:value="newSize" :min="10" :max="200" :step="10" placeholder="样本量 10–200">
                <template #suffix>个岗位</template>
              </n-input-number>
              <n-button type="primary" block :loading="creating" @click="createRound">开始抽样</n-button>
            </div>
          </n-popover>
        </div>
        <div class="bench__actions">
          <button
            type="button"
            class="loop-toggle"
            :class="{ 'is-open': loopOpen }"
            :aria-expanded="loopOpen"
            aria-controls="review-loop-strip"
            @click="loopOpen = !loopOpen"
          >
            <RefreshCw :size="13" />
            <span>闭环流程说明</span>
            <ChevronDown :size="13" class="loop-toggle__chev" />
          </button>
          <n-tooltip placement="bottom" :style="{ maxWidth: '320px' }">
            <template #trigger>
              <n-button secondary :loading="exporting" @click="doExport">
                <template #icon><Download :size="16" /></template>
                导出校验结果
              </n-button>
            </template>
            下载 zip（review_record / gov_alias / gov_skill 三个 JSON Lines），是数仓 pull_review 节点读不到云端库时的降级输入。
          </n-tooltip>
        </div>
      </div>
      <PrecisionMeter
        v-if="roundId"
        class="mt-4"
        :done="progress.done"
        :total="progress.total || (rounds.find((r) => r.roundId === roundId)?.sampleSize ?? 0)"
        :precision="stats.precision"
        :ci-low="stats.ciLow"
        :ci-high="stats.ciHigh"
        :recall="stats.recall"
        :pulse="pulse"
      />
      <!-- 治理回流闭环状态带（默认折叠，让出首屏工作区高度） -->
      <div v-if="loopOpen" id="review-loop-strip" class="loop-strip" aria-label="治理回流闭环流水线">
        <span class="loop-strip__badge"><RefreshCw :size="12" />治理回流闭环</span>
        <ol class="loop-strip__steps">
          <li class="loop-step is-live">
            <span class="loop-step__text">① 人工逐条裁决 (✓/✗/✎/+)</span>
          </li>
          <ArrowRight :size="12" class="loop-strip__arrow" aria-hidden="true" />
          <li class="loop-step">
            <span class="loop-step__text">② 写入 MySQL 审计表</span>
          </li>
          <ArrowRight :size="12" class="loop-strip__arrow" aria-hidden="true" />
          <li class="loop-step">
            <span class="loop-step__text">③ Azkaban <code>pull_review</code> 拉取</span>
          </li>
          <ArrowRight :size="12" class="loop-strip__arrow" aria-hidden="true" />
          <li class="loop-step is-zero">
            <span class="loop-step__text">④ Hive DWD 影子表重归一</span>
            <em class="loop-step__tag">0 大模型 Token 消耗</em>
          </li>
        </ol>
      </div>
    </GlassCard>

    <EmptyState v-if="!roundsLoading && !rounds.length" title="还没有校验轮次" description="新建一轮：从有技能的岗位中按 hash 抽样，逐条人工判定大模型的抽取结果">
      <n-button type="primary" @click="createOpen = true">新建第一轮</n-button>
    </EmptyState>

    <div v-else-if="nextLoading && !job" class="bench__grid">
      <SkeletonBlock :height="420" radius="var(--radius-card)" />
      <SkeletonBlock :height="420" radius="var(--radius-card)" />
    </div>

    <!-- 本轮完成 -->
    <GlassCard v-else-if="next && !job" tone="ok" glow class="finish" :class="{ 'is-celebrate': justFinished }">
      <div class="finish__burst" aria-hidden="true"><i v-for="n in 14" :key="n" :style="{ '--k': n }" /></div>
      <div class="finish__icon"><PartyPopper :size="34" :stroke-width="1.6" /></div>
      <h3 class="finish__title">本轮校验完成</h3>
      <p class="finish__desc">
        {{ progress.done }} / {{ progress.total }} 个岗位全部判定。精度
        <b class="num">{{ formatPercent(stats.precision) }}</b>
        <template v-if="stats.ciLow != null">（95% CI {{ formatPercent(stats.ciLow) }} – {{ formatPercent(stats.ciHigh) }}）</template>
        <template v-if="stats.recall != null">，召回 <b class="num">{{ formatPercent(stats.recall) }}</b></template>。
      </p>
      <p class="finish__hint">结果写入 llm_review_record；Azkaban review_feedback Flow 会拉回 Hive，只重跑归一及下游，不调大模型。</p>
      <div class="finish__actions">
        <n-button type="primary" :loading="exporting" @click="doExport">
          <template #icon><Download :size="16" /></template>
          导出校验结果
        </n-button>
        <n-button secondary @click="createOpen = true">新建下一轮</n-button>
      </div>
    </GlassCard>

    <div v-else-if="job" class="bench__grid">
      <!-- 左：JD 原文 -->
      <GlassCard padding="lg" class="jd">
        <template #title>
          <div class="jd__head">
            <FileText :size="18" class="text-brand" />
            <div class="min-w-0">
              <h3 class="jd__title">{{ job.jobTitle }}</h3>
              <p class="jd__meta">
                <span>{{ job.companyName }}</span>
                <span>{{ job.city }}</span>
                <span>{{ job.categoryCn }}</span>
                <span>{{ job.educationLevel }}</span>
                <span v-if="job.experienceText">{{ job.experienceText }}</span>
                <span v-if="job.salaryText" class="text-gap">{{ job.salaryText }}</span>
              </p>
            </div>
          </div>
        </template>
        <template #extra>
          <span class="jd__id num">{{ job.jobId }}</span>
        </template>
        <EvidenceHighlighter
          :key="job.jobId"
          :text="job.descCleaned || [job.responsibilityText, job.requirementText].filter(Boolean).join('\n')"
          :marks="marks"
          :active-id="`s${focus}`"
          class="jd__text"
          @select="(id: string) => (focus = Number(id.slice(1)))"
        />
        <template #footer>
          <span class="jd__prov"><Sparkles :size="12" />抽取来源：{{ provenance || '—' }} · 高亮为模型给出的原文证据</span>
        </template>
      </GlassCard>

      <!-- 右：逐条判定 -->
      <GlassCard padding="md" class="judge">
        <template #title>
          <h3 class="glass-title">逐条判定 <small class="num">{{ decidedCount }} / {{ skills.length }}</small></h3>
        </template>
        <template #extra>
          <n-button size="small" quaternary :disabled="allDecided || !skills.length" @click="confirmRest">剩余全部 ✓</n-button>
        </template>

        <ol class="skills">
          <li
            v-for="(s, i) in skills"
            :key="`${job.jobId}-${i}`"
            class="sk"
            :class="[{ 'is-focus': focus === i }, verdicts[i] ? `is-${verdicts[i].verdict}` : '']"
            :data-skill="i"
            @click="focus = i"
          >
            <div class="sk__row">
              <div class="sk__info">
                <span class="sk__idx num">{{ i + 1 }}</span>
                <SkillChip :name="s.skillName" :l1="s.categoryL1" :level="s.level" size="sm" />
                <span class="sk__level">{{ s.level === 'required' ? '必备' : '加分' }}</span>
                <span v-if="!s.grounded" class="sk__warn">未对齐</span>
                <span v-if="verdicts[i]?.verdict === 'confirmed'" class="sk__verdict is-ok">✓ 正确</span>
                <span v-else-if="verdicts[i]?.verdict === 'rejected'" class="sk__verdict is-bad">✗ 错误</span>
                <span v-else-if="verdicts[i]?.verdict === 'corrected'" class="sk__verdict is-fix">✎ 改名</span>
                <span v-else-if="focus === i" class="sk__verdict is-focus">聚焦</span>
              </div>
              <div class="sk__btns" role="group" :aria-label="`判定 ${s.skillName}`">
                <button
                  type="button"
                  class="vb is-ok"
                  :class="{ 'is-on': verdicts[i]?.verdict === 'confirmed' }"
                  title="判为正确（快捷键 1）"
                  aria-label="判为正确（快捷键 1）"
                  @click.stop="judge(i, { verdict: 'confirmed' })"
                >
                  <Check :size="13" :stroke-width="2.3" /><span class="vb__key num">1</span>
                </button>
                <button
                  type="button"
                  class="vb is-bad"
                  :class="{ 'is-on': verdicts[i]?.verdict === 'rejected' }"
                  title="判为错误（快捷键 2）"
                  aria-label="判为错误（快捷键 2）"
                  @click.stop="judge(i, { verdict: 'rejected' })"
                >
                  <X :size="13" :stroke-width="2.3" /><span class="vb__key num">2</span>
                </button>
                <button
                  type="button"
                  class="vb is-fix"
                  :class="{ 'is-on': verdicts[i]?.verdict === 'corrected' }"
                  title="改为其他标准技能（快捷键 3）"
                  aria-label="改为其他标准技能（快捷键 3）"
                  @click.stop="startCorrect(i)"
                >
                  <Pencil :size="12" :stroke-width="2.1" /><span class="vb__key num">3</span>
                </button>
              </div>
            </div>
            <p v-if="s.evidence" class="sk__ev">“{{ s.evidence }}”</p>
            <div v-if="verdicts[i]?.verdict === 'corrected'" class="sk__fix">
              改为
              <SkillChip :name="skillName(verdicts[i].correctedSkillId)" :l1="skillL1(verdicts[i].correctedSkillId)" size="sm" />
            </div>
            <div v-if="editing === 'correct' && focus === i" class="sk__picker" data-picker="correct" @click.stop>
              <SkillPicker size="small" placeholder="搜索正确的技能，回车选定（Esc 取消）" @update:value="onCorrected" />
            </div>
          </li>
        </ol>
        <EmptyState v-if="!skills.length" compact title="这个岗位没有可判定的技能" description="可以补漏后提交" />

        <!-- 补漏 -->
        <div class="added">
          <div class="added__head">
            <span>补漏（模型漏抽的技能）</span>
            <n-button size="tiny" secondary @click="editing = editing === 'add' ? null : 'add'">
              <template #icon><Plus :size="12" /></template>
              补漏 <kbd>4</kbd>
            </n-button>
          </div>
          <div v-if="editing === 'add'" class="sk__picker" data-picker="add">
            <SkillPicker v-model:value="addValue" size="small" allow-create placeholder="搜索字典技能，或输入新写法后回车" @update:value="addMissing" />
          </div>
          <ul v-if="added.length" class="added__list">
            <li v-for="(a, k) in added" :key="a.key">
              <SkillChip :name="skillName(a.value) || a.value" :l1="skillL1(a.value)" :status="dims.skillById.has(a.value) ? 'neutral' : 'new'" size="sm" />
              <n-select v-model:value="a.level" :options="levelOptions" size="tiny" class="added__level" />
              <button type="button" class="added__del" aria-label="移除" @click="added.splice(k, 1)"><Trash2 :size="13" /></button>
            </li>
          </ul>
        </div>

        <template #footer>
          <div class="judge__foot">
            <span class="keys"><Keyboard :size="13" /><kbd>1</kbd>正确 <kbd>2</kbd>错误 <kbd>3</kbd>改为 <kbd>4</kbd>补漏 <kbd>↑↓</kbd>切换 <kbd>Enter</kbd>提交</span>
            <n-button type="primary" :disabled="!canSubmit" :loading="submitting" @click="submit">提交并下一条</n-button>
          </div>
        </template>
      </GlassCard>
    </div>
  </div>
</template>

<style scoped>
.bench {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
.bench__bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.bench__round {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.bench__select { width: 340px; }
.bench__actions {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.loop-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 11px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.loop-toggle:hover,
.loop-toggle.is-open {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-2, var(--surface-hover));
}
.loop-toggle__chev {
  color: var(--text-3);
  transition: transform var(--dur-2) var(--ease);
}
.loop-toggle.is-open .loop-toggle__chev {
  transform: rotate(180deg);
  color: var(--brand);
}
/* 治理回流闭环状态带 */
.loop-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin-top: 14px;
  padding: 9px 14px;
  border: 1px solid color-mix(in srgb, var(--brand) 30%, var(--line));
  border-radius: var(--radius-ctl);
  background: linear-gradient(
    90deg,
    color-mix(in srgb, var(--brand) 8%, var(--surface-sunken)),
    var(--surface-sunken) 48%,
    color-mix(in srgb, var(--ok) 8%, var(--surface-sunken))
  );
  box-shadow: var(--specular-top);
}
.loop-strip__badge {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 55%, transparent);
  background: color-mix(in srgb, var(--brand) 15%, transparent);
  color: var(--brand);
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.03em;
}
.loop-strip__steps {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  margin: 0;
  padding: 0;
  list-style: none;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.loop-step {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.loop-step.is-live .loop-step__text {
  color: var(--text-1);
  font-weight: 600;
}
.loop-step code {
  padding: 1px 5px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--brand-2) 15%, transparent);
  color: var(--brand-2);
  font-family: var(--font-mono);
  font-size: 11px;
}
.loop-step.is-zero .loop-step__text {
  color: var(--text-1);
  font-weight: 600;
}
.loop-step__tag {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 55%, transparent);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
  color: var(--ok);
  font-size: 11px;
  font-weight: 600;
  font-style: normal;
}
.loop-strip__arrow {
  flex-shrink: 0;
  color: color-mix(in srgb, var(--brand) 70%, var(--text-3));
}
.create {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 4px 0;
}
.create__title {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.bench__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 1fr);
  gap: var(--gutter);
  align-items: start;
}
@media (max-width: 1100px) {
  .bench__grid { grid-template-columns: 1fr; }
}
.jd { position: sticky; top: calc(var(--topbar-h) + 16px); }
.jd__head {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}
.jd__head svg { margin-top: 4px; flex-shrink: 0; }
.jd__title {
  margin: 0;
  font-size: var(--fs-20);
  font-weight: 600;
  color: var(--text-1);
}
.jd__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin: 4px 0 0;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.jd__id {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.jd__text {
  max-height: 460px;
  overflow-y: auto;
  padding-right: 6px;
}
.jd__prov {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.glass-title {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.glass-title small {
  margin-left: 6px;
  font-size: var(--fs-12);
  font-weight: 400;
  color: var(--brand);
}
.skills {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 440px;
  margin: 0;
  padding: 2px;
  overflow-y: auto;
  list-style: none;
}
.sk {
  --c: transparent;
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  cursor: pointer;
  transition: border-color var(--dur-1) var(--ease), box-shadow var(--dur-1) var(--ease), background var(--dur-2) var(--ease);
}
.sk::before {
  content: '';
  position: absolute;
  left: -1px;
  top: 8px;
  bottom: 8px;
  width: 3px;
  border-radius: 2px;
  background: var(--c);
}
.sk.is-focus {
  --c: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 78%, transparent);
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 11%, var(--surface-sunken)), var(--surface-sunken) 68%);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--brand) 38%, transparent);
}
.sk.is-confirmed { --c: var(--ok); background: color-mix(in srgb, var(--ok) 7%, var(--surface-sunken)); }
.sk.is-rejected { --c: var(--risk); background: color-mix(in srgb, var(--risk) 7%, var(--surface-sunken)); }
.sk.is-corrected { --c: var(--gap); background: color-mix(in srgb, var(--gap) 7%, var(--surface-sunken)); }
.sk.is-focus.is-confirmed {
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 12%, transparent), color-mix(in srgb, var(--ok) 9%, var(--surface-sunken)) 65%);
}
.sk.is-focus.is-rejected {
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 12%, transparent), color-mix(in srgb, var(--risk) 9%, var(--surface-sunken)) 65%);
}
.sk.is-focus.is-corrected {
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 12%, transparent), color-mix(in srgb, var(--gap) 9%, var(--surface-sunken)) 65%);
}
.sk__row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.sk__info {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  overflow: hidden;
}
.sk__info :deep(.chip) {
  min-width: 0;
}
.sk__idx {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 21px;
  height: 21px;
  border-radius: 6px;
  background: var(--surface-2, var(--bg-2));
  font-size: 11px;
  font-weight: 600;
  color: var(--text-3);
}
.sk.is-focus .sk__idx {
  color: var(--text-on-brand);
  background: var(--brand);
}
.sk__level {
  flex-shrink: 0;
  white-space: nowrap;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.sk__warn {
  flex-shrink: 0;
  white-space: nowrap;
  padding: 0 6px;
  border-radius: 4px;
  font-size: 11px;
  color: var(--gap);
  background: color-mix(in srgb, var(--gap) 14%, transparent);
}
.sk__verdict {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}
.sk__verdict.is-ok {
  border: 1px solid color-mix(in srgb, var(--ok) 52%, transparent);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
  color: var(--ok);
}
.sk__verdict.is-bad {
  border: 1px solid color-mix(in srgb, var(--risk) 52%, transparent);
  background: color-mix(in srgb, var(--risk) 14%, transparent);
  color: var(--risk);
}
.sk__verdict.is-fix {
  border: 1px solid color-mix(in srgb, var(--gap) 52%, transparent);
  background: color-mix(in srgb, var(--gap) 14%, transparent);
  color: var(--gap);
}
.sk__verdict.is-focus {
  border: 1px solid color-mix(in srgb, var(--brand) 55%, transparent);
  background: color-mix(in srgb, var(--brand) 14%, transparent);
  color: var(--brand);
}
.sk__btns {
  display: flex;
  gap: 4px;
  flex-shrink: 0;
}
.vb {
  --v: var(--text-2);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  height: 26px;
  min-width: 40px;
  padding: 0 8px;
  border: 1px solid var(--line);
  border-radius: 7px;
  background: transparent;
  color: var(--text-2);
  font-size: var(--fs-12);
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition: all var(--dur-1) var(--ease);
}
.vb__key {
  font-size: 11px;
  font-weight: 600;
  opacity: 0.72;
}
.vb.is-on .vb__key {
  opacity: 0.95;
}
.vb.is-ok { --v: var(--ok); }
.vb.is-bad { --v: var(--risk); }
.vb.is-fix { --v: var(--gap); }
.vb:hover {
  color: var(--v);
  border-color: color-mix(in srgb, var(--v) 60%, transparent);
}
.vb.is-on {
  color: var(--bg-0);
  border-color: var(--v);
  background: var(--v);
  animation: tick 260ms var(--ease);
}
@keyframes tick {
  50% { transform: scale(1.1); }
}
.sk__ev {
  margin: 0 0 0 28px;
  font-size: var(--fs-12);
  color: var(--text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sk__fix {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: 28px;
  font-size: var(--fs-12);
  color: var(--gap);
}
.sk__picker { margin-left: 28px; }
.added {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
}
.added .sk__picker { margin-left: 0; }
.added__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.added__list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.added__list li {
  display: flex;
  align-items: center;
  gap: 8px;
}
.added__level { width: 84px; }
.added__del {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border: 0;
  border-radius: 6px;
  background: none;
  color: var(--text-3);
  cursor: pointer;
}
.added__del:hover { color: var(--risk); }
kbd {
  display: inline-grid;
  place-items: center;
  min-width: 18px;
  height: 18px;
  padding: 0 4px;
  margin: 0 2px 0 6px;
  border: 1px solid var(--line-strong);
  border-bottom-width: 2px;
  border-radius: 4px;
  font-family: var(--font-num);
  font-size: 11px;
  color: var(--text-2);
}
.judge__foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.keys {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.keys svg { margin-right: 2px; }
/* 本轮完成 */
.finish {
  position: relative;
  align-items: center;
  overflow: hidden;
  text-align: center;
}
.finish :deep(.glass-card__body) {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 44px 24px;
}
.finish__icon {
  position: relative;
  z-index: 1;
  display: grid;
  place-items: center;
  width: 76px;
  height: 76px;
  border-radius: 50%;
  color: var(--ok);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--ok) 45%, transparent);
}
.finish.is-celebrate .finish__icon { animation: bounce-in 700ms var(--ease-out-expo) both; }
@keyframes bounce-in {
  from { transform: scale(0.3) rotate(-30deg); opacity: 0; }
}
.finish__burst {
  position: absolute;
  top: 82px;
  left: 50%;
  width: 0;
  height: 0;
}
.finish__burst i {
  position: absolute;
  width: 4px;
  height: 14px;
  border-radius: 2px;
  background: var(--grad-brand);
  opacity: 0;
  transform: rotate(calc(var(--k) * 360deg / 14)) translateY(-40px);
}
.finish.is-celebrate .finish__burst i { animation: burst 900ms var(--ease-out-expo) 150ms both; }
.finish__burst i:nth-child(even) { background: var(--ok); }
@keyframes burst {
  0% { opacity: 1; transform: rotate(calc(var(--k) * 360deg / 14)) translateY(-30px) scaleY(0.4); }
  60% { opacity: 1; }
  100% { opacity: 0; transform: rotate(calc(var(--k) * 360deg / 14)) translateY(-110px) scaleY(1); }
}
.finish__title {
  margin: 18px 0 6px;
  font-size: var(--fs-28);
  font-weight: 700;
  color: var(--text-1);
}
.finish__desc {
  margin: 0;
  color: var(--text-2);
}
.finish__desc b { color: var(--ok); }
.finish__hint {
  margin: 8px 0 20px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.finish__actions {
  display: flex;
  gap: 10px;
}
</style>
