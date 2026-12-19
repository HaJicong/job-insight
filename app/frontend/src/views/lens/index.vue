<script setup lang="ts">
/**
 * S1 JD 透镜（签名页）。
 * 流程：左侧粘贴 JD（或从岗位库随机取一条 / 两个示例）→「解析」→ 扫描线掠过原文 → 原文按技能大类逐段点亮
 *      → 右侧「必备 / 加分」两栏技能卡交错飞入（TransitionGroup，FLIP 移动）→ 底部相似岗位 Top5（点开详情抽屉）。
 * 联动：悬停技能卡高亮原文片段；悬停原文片段高亮并定位对应技能卡。
 * 顶部角标：解析方式（大模型 / 规则降级 + 原因）、是否命中缓存、耗时、今日配额。
 * 路由参数 ?jobId= 时自动载入该岗位原文并解析（岗位详情抽屉「用 JD 透镜重新解析」）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NInput, useMessage } from 'naive-ui';
import { ArrowLeft, ArrowRight, ArrowUpRight, CheckCircle2, ChevronDown, Clock3, Cpu, Database, FileText, Gauge, History, Layers, Lock, PenLine, Route, ScanSearch, Shuffle, Sparkles, Star } from 'lucide-vue-next';
import { listJdHistory, parseJd } from '@/api/jd';
import { getJob, searchJobs } from '@/api/jobs';
import { ApiError } from '@/api/http';
import type { JdFitSummary, JdHaveSkill, JdHistoryItem, JdParseResult, LensSkill, Proficiency } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import EvidenceHighlighter, { type EvidenceMark } from '@/components/common/EvidenceHighlighter.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import ScanLine from '@/components/effects/ScanLine.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import JobDetailDrawer from '@/components/job/JobDetailDrawer.vue';
import LensSkillCard from './components/LensSkillCard.vue';
import JdFitAdvicePanel from './components/JdFitAdvicePanel.vue';
import { lensExamples } from './examples';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { useShortlistStore } from '@/stores/shortlist';
import { colorOfL1 } from '@/theme/skillColors';
import { formatDateTime, formatNumber, formatPercent } from '@/utils/format';
import { prefersReducedMotion } from '@/utils/motion';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const career = useCareerStore();
const dims = useDimsStore();
const shortlist = useShortlistStore();
void dims.loadSkills().catch(() => undefined); // 共现技能着色用，失败不影响主流程

const minLen = 20;
const maxLen = 6000;
const parseLimit = 1500;

// ---------- 输入 ----------
const text = ref('');
const title = ref('');
/** 原文来自岗位库时记录来源，便于点开详情 */
const source = ref<{ jobId: string; label: string } | null>(null);
const picking = ref(false);
const len = computed(() => text.value.trim().length);
const canParse = computed(() => len.value >= minLen && len.value <= maxLen);

let parseSeq = 0;
let pickSeq = 0;

function useExample(i: number) {
  parseSeq += 1;
  const ex = lensExamples[i];
  text.value = ex.text;
  title.value = ex.title;
  source.value = null;
  phase.value = 'edit';
  showCards.value = false;
  result.value = null;
  hovered.value = null;
  resultHistoryOpen.value = false;
}

let totalJobs = 0;
/** 从岗位库随机取一条：先取总数，再随机页取一条，最后拉详情拿 descCleaned */
async function pickRandom() {
  const myPick = ++pickSeq;
  const myParse = ++parseSeq;
  picking.value = true;
  try {
    if (!totalJobs) totalJobs = (await searchJobs({ page: 1, size: 1 })).total;
    if (myParse !== parseSeq) return;
    if (!totalJobs) {
      message.warning('岗位库暂无数据');
      return;
    }
    for (let attempt = 0; attempt < 3; attempt++) {
      const page = 1 + Math.floor(Math.random() * totalJobs);
      const brief = (await searchJobs({ page, size: 1 })).items[0];
      if (myParse !== parseSeq) return;
      if (!brief) continue;
      const detail = await getJob(brief.jobId);
      if (myParse !== parseSeq) return;
      const body = detail.descCleaned || [detail.responsibilityText, detail.requirementText].filter(Boolean).join('\n');
      if (body.trim().length < minLen) continue;
      text.value = body;
      title.value = detail.jobTitle;
      source.value = { jobId: detail.jobId, label: `${detail.jobTitle} · ${detail.companyName} · ${detail.city}` };
      phase.value = 'edit';
      showCards.value = false;
      result.value = null;
      hovered.value = null;
      resultHistoryOpen.value = false;
      return;
    }
    message.warning('连续取到的岗位原文过短，请再试一次');
  } catch (e) {
    if (myParse !== parseSeq) return;
    message.error((e as Error).message);
  } finally {
    if (myPick === pickSeq) picking.value = false;
  }
}

async function loadJob(jobId: string, autoParse: boolean) {
  const myPick = ++pickSeq;
  const myParse = ++parseSeq;
  picking.value = true;
  try {
    const detail = await getJob(jobId);
    if (myParse !== parseSeq) return;
    text.value = detail.descCleaned || [detail.responsibilityText, detail.requirementText].filter(Boolean).join('\n');
    title.value = detail.jobTitle;
    source.value = { jobId: detail.jobId, label: `${detail.jobTitle} · ${detail.companyName} · ${detail.city}` };
    phase.value = 'edit';
    showCards.value = false;
    result.value = null;
    hovered.value = null;
    resultHistoryOpen.value = false;
    if (myPick === pickSeq) picking.value = false;
    if (autoParse && canParse.value) await parse();
  } catch (e) {
    if (myParse !== parseSeq) return;
    message.error((e as Error).message);
  } finally {
    if (myPick === pickSeq) picking.value = false;
  }
}

// ---------- 解析 ----------
type Phase = 'edit' | 'scanning' | 'result';
const phase = ref<Phase>('edit');
const scanStep = ref(0);
const scanStages = [
  '① 岗位职责与要求清洗分句',
  '② 技能词元抽取与原文 Span 锚定',
  '③ 全市场渗透率与薪资溢价对齐',
];
const parseGuideSteps = [
  {
    icon: FileText,
    title: '① 粘贴或抽样 JD',
    desc: '粘贴任意岗位职责，或一键抽样真实在库 JD',
  },
  {
    icon: Layers,
    title: '② 词典 + 别名双擎抽取',
    desc: '23 大类词表 + 别名匹配，区分必备与加分技能',
  },
  {
    icon: Sparkles,
    title: '③ 原文证据与市场溢价',
    desc: '双向悬停定位原文句段，关联渗透率与薪资溢价',
  },
] as const;
type LensResultView = JdParseResult & {
  historyReplay?: boolean;
  historyId?: number;
  historyCreatedAt?: string;
};
const result = ref<LensResultView | null>(null);
const lastQuota = ref<{ used: number; limit: number }>({ used: 0, limit: 30 });
const showCards = ref(false);
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

// ---------- 最近解析记录（v0.5） ----------
const history = ref<JdHistoryItem[]>([]);
const historyExpanded = ref(true);
const resultHistoryOpen = ref(false);
let alive = true;
onBeforeUnmount(() => {
  alive = false;
});

async function loadHistory() {
  try {
    const items = await listJdHistory(8);
    if (alive) history.value = items;
  } catch {
    // 静默忽略，不阻塞主流程
  }
}

function formatShortTime(iso?: string | null): string {
  if (!iso) return '';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  const diffMs = Date.now() - d.getTime();
  const diffMin = Math.floor(diffMs / 60_000);
  if (diffMs >= 0 && diffMin < 1) return '刚刚';
  if (diffMs >= 0 && diffMin < 60) return `${diffMin}分钟前`;
  if (diffMs >= 0 && diffMin < 24 * 60) return `${Math.floor(diffMin / 60)}小时前`;
  const p = (n: number) => String(n).padStart(2, '0');
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

function historyScoreTone(fit?: JdFitSummary | null): 'ok' | 'gap' | 'risk' | 'neutral' {
  if (!fit?.hasProfile || fit.matchScore == null) return 'neutral';
  if (fit.verdict === 'strong') return 'ok';
  if (fit.verdict === 'reach') return 'gap';
  return 'risk';
}

function openHistoryItem(item: JdHistoryItem) {
  parseSeq += 1;
  hovered.value = null;
  source.value = null;
  resultHistoryOpen.value = false;
  result.value = {
    hash: `history:${item.id}`,
    cached: true,
    method: item.method,
    text: '',
    category: item.category ?? undefined,
    categoryCn: item.categoryCn ?? undefined,
    skills: item.skills ?? [],
    fit: item.fit,
    similarJobs: [],
    quota: lastQuota.value,
    elapsedMs: item.elapsedMs ?? 0,
    historyReplay: true,
    historyId: item.id,
    historyCreatedAt: item.createdAt,
  };
  phase.value = 'result';
  showCards.value = true;
}

async function parse() {
  if (!canParse.value) {
    message.warning(len.value < minLen ? `JD 至少 ${minLen} 个字` : `JD 不能超过 ${maxLen} 字`);
    return;
  }
  const my = ++parseSeq;
  const reduced = prefersReducedMotion();
  phase.value = 'scanning';
  scanStep.value = 1;
  showCards.value = false;
  result.value = null;
  hovered.value = null;
  resultHistoryOpen.value = false;
  const t1 = reduced ? 0 : window.setTimeout(() => {
    if (my === parseSeq) scanStep.value = 2;
  }, 450);
  const t2 = reduced ? 0 : window.setTimeout(() => {
    if (my === parseSeq) scanStep.value = 3;
  }, 950);
  try {
    // 扫描线至少完整掠过一遍（命中缓存时接口只要几十毫秒）
    const [r] = await Promise.all([parseJd({ text: text.value.trim(), title: title.value.trim() || undefined }), sleep(reduced ? 0 : 1400)]);
    if (my !== parseSeq) return;
    lastQuota.value = r.quota;
    result.value = r;
    phase.value = 'result';
    void loadHistory();
    await sleep(reduced ? 0 : 280);
    if (my !== parseSeq || phase.value !== 'result') return;
    showCards.value = true;
  } catch (e) {
    if (my !== parseSeq) return;
    phase.value = 'edit';
    if (e instanceof ApiError && e.status === 429) message.error('今日解析配额已用完（每人每日 30 次，命中缓存不计次），明天再来或换用已解析过的文本');
    else message.error((e as Error).message);
  } finally {
    if (t1) clearTimeout(t1);
    if (t2) clearTimeout(t2);
  }
}

function edit() {
  parseSeq += 1;
  phase.value = 'edit';
  showCards.value = false;
  result.value = null;
  hovered.value = null;
  resultHistoryOpen.value = false;
}

// ---------- 结果加工 ----------
const keyOf = (s: LensSkill, i: number) => `${s.skillId ?? 'new'}:${s.name}:${i}`;

/**
 * 高亮区间：后端 spans 是整句证据，多个技能常共用一句（如「基于 Hive、Spark 完成…」）。
 * 在证据句内再定位技能原写法 / 标准名，让每个技能各自点亮；找不到时退回整句证据。
 */
function termSpans(body: string, lowerBody: string, s: LensSkill): [number, number][] {
  const terms = [s.raw, s.name].filter((t): t is string => Boolean(t && t.trim()));
  const out: [number, number][] = [];
  const spans = s.spans?.length ? s.spans : [[0, body.length] as [number, number]];
  for (const [a, b] of spans) {
    const seg = lowerBody.slice(a, b);
    const hit = terms.map((t) => ({ t, i: seg.indexOf(t.toLowerCase()) })).find((x) => x.i >= 0);
    if (hit) out.push([a + hit.i, a + hit.i + hit.t.length]);
    else if (s.spans?.length) out.push([a, b]);
  }
  return out;
}

const skills = computed(() => (result.value?.skills ?? []).map((s, i) => ({ ...s, key: keyOf(s, i) })));
const required = computed(() => skills.value.filter((s) => s.level === 'required'));
const preferred = computed(() => skills.value.filter((s) => s.level !== 'required'));
/** 两组数量相近时左右两栏并排；悬殊时（规则模式常见：必备 11 / 加分 1）上下分组、组内两列，避免一栏过长一栏空 */
const split = computed(() => {
  if (!showCards.value) return true;
  const a = required.value.length;
  const b = preferred.value.length;
  return Math.min(a, b) >= 2 && Math.max(a, b) <= Math.min(a, b) * 2.5;
});
const newCnt = computed(() => skills.value.filter((s) => !s.known).length);
const penMax = computed(() => Math.max(0, ...skills.value.map((s) => s.market?.pen ?? 0)));

let cachedMarksHash = '';
let cachedMarksText = '';
let cachedMarks: EvidenceMark[] = [];

const marks = computed<EvidenceMark[]>(() => {
  const r = result.value;
  if (!r) {
    cachedMarksHash = '';
    cachedMarksText = '';
    cachedMarks = [];
    return cachedMarks;
  }
  const body = r.text ?? '';
  if (!body) {
    cachedMarksHash = r.hash;
    cachedMarksText = '';
    cachedMarks = [];
    return cachedMarks;
  }
  if (r.hash && r.hash === cachedMarksHash && body === cachedMarksText) {
    return cachedMarks;
  }
  const lowerBody = body.toLowerCase();
  const next = r.skills.map((s, i) => ({
    id: keyOf(s, i),
    label: s.name,
    spans: termSpans(body, lowerBody, s),
    l1: s.known ? s.categoryL1 : null,
    level: s.level,
    note: s.known ? [s.categoryL1Cn, s.market ? `全市场渗透率 ${formatPercent(s.market.pen, 1)}` : ''].filter(Boolean).join(' · ') : '新技能 · 已进入治理候选队列',
  }));
  cachedMarksHash = r.hash;
  cachedMarksText = body;
  cachedMarks = next;
  return next;
});

/** 技能大类构成条 */
const composition = computed(() => {
  const m = new Map<string, { cn: string; n: number; color: string }>();
  for (const s of skills.value) {
    const code = s.known ? s.categoryL1 || 'other' : 'new';
    const cur = m.get(code) ?? { cn: s.known ? s.categoryL1Cn || '其他' : '新技能', n: 0, color: colorOfL1(s.known ? s.categoryL1 : null) };
    cur.n += 1;
    m.set(code, cur);
  }
  return [...m.values()].sort((a, b) => b.n - a.n);
});

// ---------- 联动 ----------
const hovered = ref<string | null>(null);
const outEl = ref<HTMLElement | null>(null);

async function onMarkHover(id: string | null) {
  hovered.value = id;
  if (!id) return;
  await nextTick();
  const card = outEl.value?.querySelector<HTMLElement>(`[data-key="${CSS.escape(id)}"]`);
  if (!card) return;
  const r = card.getBoundingClientRect();
  if (r.top < 72 || r.bottom > window.innerHeight) card.scrollIntoView({ behavior: prefersReducedMotion() ? 'auto' : 'smooth', block: 'nearest' });
}

// ---------- 个人档案快捷并入（F1） ----------
type AddSkillInput = { skillId?: string | null; skillName?: string; name?: string; categoryL1?: string | null };
const addingSkillId = ref<string | null>(null);

function applySkillAdded(skillId: string, skillName: string, categoryL1: string | null | undefined, level: Proficiency) {
  const r = result.value;
  if (!r) return;
  const nextSkills = r.skills.map((s) => (s.skillId === skillId && !s.userLevel ? { ...s, userLevel: level } : s));
  let nextFit: JdFitSummary | undefined = r.fit;
  if (r.fit) {
    const missReq = r.fit.missingRequired.filter((m) => m.skillId !== skillId);
    const missPref = r.fit.missingPreferred.filter((m) => m.skillId !== skillId);
    const wasReq = missReq.length !== r.fit.missingRequired.length;
    const wasPref = missPref.length !== r.fit.missingPreferred.length;
    const alreadyInHave = r.fit.haveSkills.some((h) => h.skillId === skillId);
    let haveSkills: JdHaveSkill[] = r.fit.haveSkills;
    if (!alreadyInHave && (wasReq || wasPref)) {
      const entry: JdHaveSkill = {
        skillId,
        skillName,
        categoryL1: categoryL1 ?? null,
        jdLevel: wasReq ? 'required' : 'preferred',
        userLevel: level,
      };
      haveSkills = [...r.fit.haveSkills, entry].sort((a, b) => {
        const reqDiff = Number(a.jdLevel !== 'required') - Number(b.jdLevel !== 'required');
        if (reqDiff !== 0) return reqDiff;
        return Number(a.userLevel !== 'proficient') - Number(b.userLevel !== 'proficient');
      });
    }
    const requiredHave = haveSkills.filter((h) => h.jdLevel === 'required').length;
    const preferredHave = haveSkills.filter((h) => h.jdLevel === 'preferred').length;
    const totalW = r.fit.requiredTotal * 1.0 + r.fit.preferredTotal * 0.5;
    const gotW = haveSkills.reduce(
      (sum, h) => sum + (h.jdLevel === 'required' ? 1.0 : 0.5) * (h.userLevel === 'proficient' ? 1.0 : 0.7),
      0,
    );
    const matchScore = totalW > 0 ? Math.round((gotW / totalW) * 10000) / 10000 : null;
    let verdict: JdFitSummary['verdict'] = r.fit.verdict;
    let verdictLabel: string = r.fit.verdictLabel;
    if (matchScore != null) {
      if (matchScore >= 0.75) {
        verdict = 'strong';
        verdictLabel = '高度匹配，建议直接投递';
      } else if (matchScore >= 0.45) {
        verdict = 'reach';
        verdictLabel =
          missReq.length === 0
            ? '冲刺可投（补齐加分技能可进一步提升把握）'
            : `冲刺可投（补齐 ${missReq.length} 项必备即可稳投）`;
      } else {
        verdict = 'gap';
        verdictLabel = '缺口较大（建议先补齐核心必备技能）';
      }
    }
    nextFit = {
      ...r.fit,
      hasProfile: true,
      matchScore,
      requiredHave,
      preferredHave,
      verdict,
      verdictLabel,
      haveSkills,
      missingRequired: missReq,
      missingPreferred: missPref,
    };
  }
  result.value = { ...r, skills: nextSkills, fit: nextFit };
}

async function onAddSkill(payload: AddSkillInput) {
  const skillId = payload.skillId?.trim();
  if (!skillId || addingSkillId.value) return;
  const skillName = payload.skillName || payload.name || skillId;
  const targetHash = result.value?.hash;
  addingSkillId.value = skillId;
  try {
    const profile = await career.loadProfile();
    const existing = profile.skills.find((s) => s.skillId === skillId);
    if (existing) {
      if (result.value?.hash === targetHash) {
        applySkillAdded(skillId, existing.skillName || skillName, existing.categoryL1 ?? payload.categoryL1, existing.level);
      }
      message.info(`「${skillName}」已在你的技能档案中，已同步状态`);
      return;
    }
    await career.saveProfileAndSync({
      skills: [
        ...profile.skills.map(({ skillId: id, level }) => ({ skillId: id, level })),
        { skillId, level: 'familiar' },
      ],
      target: profile.target,
    });
    if (result.value?.hash === targetHash) {
      applySkillAdded(skillId, skillName, payload.categoryL1, 'familiar');
    }
    void loadHistory();
    message.success(`已将「${skillName}」以「了解」加入个人技能档案`);
  } catch (e: unknown) {
    message.error(e instanceof Error ? e.message : '加入个人档案失败，请稍后重试');
  } finally {
    addingSkillId.value = null;
  }
}

// ---------- 相似岗位 / 抽屉 / 备选池 ----------
const drawer = ref(false);
const drawerJob = ref<string | null>(null);
const togglingBookmarkId = ref<string | null>(null);

function openJob(jobId: string) {
  drawerJob.value = jobId;
  drawer.value = true;
}

async function onToggleBookmark(jobId: string) {
  if (togglingBookmarkId.value) return;
  togglingBookmarkId.value = jobId;
  try {
    const res = await shortlist.toggleBookmark(jobId);
    if (res.ok) message.success(res.message || (res.bookmarked ? '已加入意向备选池' : '已移出意向备选池'));
    else message.warning(res.message || '收藏操作失败，请稍后重试');
  } finally {
    togglingBookmarkId.value = null;
  }
}

const methodBadge = computed(() => {
  const r = result.value;
  if (!r) return null;
  if (r.method === 'llm') return { tone: 'brand', icon: Cpu, text: `大模型深度解析${r.model ? ` · ${r.model}` : ''}`, sub: r.promptVersion ? `提示词 ${r.promptVersion}` : '' };
  return { tone: 'violet', icon: Layers, text: '词典+别名双擎解析', sub: '23 大类标准词表 + 别名最长匹配' };
});
const quotaRatio = computed(() => (result.value ? Math.min(result.value.quota.used / Math.max(result.value.quota.limit, 1), 1) : 0));

const missingRequired = computed(() => result.value?.fit?.missingRequired ?? []);
const missingRequiredIds = computed(() =>
  missingRequired.value.map((m) => m.skillId).filter((id): id is string => Boolean(id)),
);
const missingRequiredPreview = computed(() =>
  missingRequired.value
    .slice(0, 3)
    .map((m) => m.skillName)
    .join(' · '),
);
function goTargetedSprint() {
  const ids = missingRequiredIds.value.slice(0, 6);
  if (!ids.length) {
    void router.push('/app/roadmap');
    return;
  }
  void router.push({
    path: '/app/roadmap',
    query: { focusSkills: ids.join(',') },
  });
}

onMounted(() => {
  void shortlist.ensureLoaded();
  void loadHistory();
  const id = route.query.jobId;
  if (typeof id === 'string' && id) void loadJob(id, true);
});
watch(
  () => route.query.jobId,
  (id, old) => {
    if (typeof id === 'string' && id && id !== old) void loadJob(id, true);
  },
);
</script>

<template>
  <div class="lens">
    <PageHeader eyebrow="S1 · JD Lens" title="JD 透镜" description="粘贴任意岗位描述：抽取必备与加分技能、在原文标出证据，并给出每项技能的全市场渗透率与薪资溢价。">
      <template #meta>
        <template v-if="phase === 'result' && result && methodBadge">
          <span v-if="result.historyReplay" class="badge" data-tone="brand"><History :size="13" />历史结构化回放</span>
          <span class="badge" :data-tone="methodBadge.tone"><component :is="methodBadge.icon" :size="13" />{{ methodBadge.text }}</span>
          <span v-if="methodBadge.sub && !result.historyReplay" class="badge-text">{{ methodBadge.sub }}</span>
          <span v-if="result.cached && !result.historyReplay" class="badge" data-tone="ok"><Database :size="13" />缓存命中 · 不计配额</span>
          <span v-if="!result.historyReplay || result.elapsedMs > 0" class="badge"><Clock3 :size="13" /><span class="num">{{ formatNumber(result.elapsedMs) }} ms</span></span>
          <span v-if="!result.historyReplay" class="badge" :data-tone="quotaRatio >= 0.9 ? 'gap' : undefined">
            <Gauge :size="13" />今日配额 <span class="num">{{ result.quota.used }} / {{ result.quota.limit }}</span>
            <i class="badge__bar"><i :style="{ width: `${quotaRatio * 100}%` }" /></i>
          </span>
        </template>
        <span v-else class="badge-text">每人每日 30 次，命中缓存不计次；超过 1,500 字的部分不参与解析</span>
      </template>
    </PageHeader>

    <div class="lens__grid">
      <!-- 左：原文 -->
      <GlassCard class="lens__src" tone="brand" padding="none" :glow="phase === 'scanning'">
        <template #title>
          <h3 class="lens__src-title">
            <History v-if="phase === 'result' && result?.historyReplay" :size="16" />
            <FileText v-else :size="16" />
            {{ phase === 'result' && result?.historyReplay ? '历史结构化回放' : '岗位原文' }}
          </h3>
        </template>
        <template #extra>
          <div v-if="phase === 'result'" class="lens__src-extra">
            <button
              v-if="history.length"
              type="button"
              class="lens__hist-pill"
              :class="{ 'is-open': resultHistoryOpen }"
              :aria-expanded="resultHistoryOpen"
              @click="resultHistoryOpen = !resultHistoryOpen"
            >
              <History :size="13" />
              <span>历史记录</span>
              <b class="num">{{ history.length }}</b>
            </button>
            <n-button size="small" secondary @click="edit">
              <template #icon><PenLine :size="14" /></template>
              {{ result?.historyReplay ? '解析新 JD' : '编辑原文' }}
            </n-button>
          </div>
          <span v-else class="lens__count num" :class="{ 'is-warn': len > parseLimit }">{{ formatNumber(len) }} 字</span>
        </template>

        <div class="lens__src-body">
          <button v-if="source" type="button" class="lens__source" @click="openJob(source.jobId)">
            <span>来自岗位库：{{ source.label }}</span>
            <ArrowUpRight :size="14" />
          </button>

          <!-- 结果态快捷历史切换条 -->
          <div v-if="phase === 'result' && resultHistoryOpen && history.length" class="lens__hist-drawer">
            <div class="lens__hist-list">
              <button
                v-for="item in history"
                :key="item.id"
                type="button"
                class="lens__hist-item"
                :class="{ 'is-active': result?.historyReplay && result.historyId === item.id }"
                @click="openHistoryItem(item)"
              >
                <div class="lens__hist-top">
                  <b class="lens__hist-cat">{{ item.categoryCn || '通用岗位' }}</b>
                  <span class="lens__hist-score num" :data-tone="historyScoreTone(item.fit)">
                    {{ item.fit?.hasProfile && item.fit.matchScore != null ? `${Math.round(item.fit.matchScore * 100)}%` : '未建档' }}
                  </span>
                  <span class="lens__hist-time">{{ formatShortTime(item.createdAt) }}</span>
                </div>
                <span class="lens__hist-skills">{{ item.topSkills.slice(0, 3).join(' · ') || `识别 ${item.skillCount} 项技能` }}</span>
              </button>
            </div>
          </div>

          <!-- 编辑态 -->
          <template v-if="phase === 'edit'">
            <n-input v-model:value="title" placeholder="岗位名称（可选，如：数据开发工程师）" :maxlength="80" clearable />
            <n-input
              v-model:value="text"
              type="textarea"
              class="lens__textarea"
              placeholder="在这里粘贴岗位职责与任职要求（20–6000 字）……"
              :maxlength="maxLen"
              :autosize="{ minRows: 12, maxRows: 22 }"
            />
            <p v-if="len > parseLimit" class="lens__hint">已超过 {{ formatNumber(parseLimit) }} 字：规范化后只解析前 {{ formatNumber(parseLimit) }} 字。</p>
            <div class="lens__actions">
              <n-button type="primary" :disabled="!canParse" @click="parse">
                <template #icon><ScanSearch :size="16" /></template>
                解析
              </n-button>
              <n-button secondary :loading="picking" @click="pickRandom">
                <template #icon><Shuffle :size="15" /></template>
                从岗位库随机取一条
              </n-button>
            </div>
            <div class="lens__examples">
              <span>示例：</span>
              <button v-for="(ex, i) in lensExamples" :key="ex.key" type="button" class="lens__example" @click="useExample(i)">
                <Sparkles :size="12" />{{ ex.label }}
              </button>
            </div>

            <!-- 最近解析记录 -->
            <section v-if="history.length" class="lens__history" aria-label="最近解析记录">
              <button
                type="button"
                class="lens__hist-head"
                :aria-expanded="historyExpanded"
                @click="historyExpanded = !historyExpanded"
              >
                <span class="lens__hist-title">
                  <History :size="13" />
                  <span>最近解析记录</span>
                  <em class="num">{{ history.length }}</em>
                </span>
                <ChevronDown :size="14" class="lens__hist-chevron" :class="{ 'is-open': historyExpanded }" />
              </button>
              <div v-if="historyExpanded" class="lens__hist-list">
                <button
                  v-for="item in history"
                  :key="item.id"
                  type="button"
                  class="lens__hist-item"
                  @click="openHistoryItem(item)"
                >
                  <div class="lens__hist-top">
                    <b class="lens__hist-cat">{{ item.categoryCn || '通用岗位' }}</b>
                    <span class="lens__hist-score num" :data-tone="historyScoreTone(item.fit)">
                      {{ item.fit?.hasProfile && item.fit.matchScore != null ? `${Math.round(item.fit.matchScore * 100)}%` : '未建档' }}
                    </span>
                    <span class="lens__hist-time">{{ formatShortTime(item.createdAt) }}</span>
                  </div>
                  <span class="lens__hist-skills">{{ item.topSkills.slice(0, 3).join(' · ') || `识别 ${item.skillCount} 项技能` }}</span>
                </button>
              </div>
            </section>
          </template>

          <!-- 扫描 / 结果态 -->
          <div v-else class="lens__paper">
            <ScanLine :active="phase === 'scanning'" loop :duration="1400" />
            <div v-if="phase === 'scanning'" class="lens__telemetry" role="status" aria-live="polite">
              <div v-for="(st, idx) in scanStages" :key="st" class="lens__tel-step" :class="{ 'is-done': scanStep > idx + 1, 'is-active': scanStep === idx + 1 }">
                <CheckCircle2 v-if="scanStep >= idx + 1" :size="14" />
                <i v-else class="lens__tel-dot" />
                <span>{{ st }}</span>
              </div>
            </div>
            <div v-if="phase === 'result' && result?.historyReplay" class="lens__replay">
              <div class="lens__replay-head">
                <span class="lens__replay-icon"><Lock :size="16" /></span>
                <div class="lens__replay-titles">
                  <b>结构化回放 · 原文已脱敏不落库</b>
                  <span v-if="result.historyCreatedAt" class="num">{{ formatDateTime(result.historyCreatedAt) }}</span>
                </div>
              </div>
              <p class="lens__replay-desc">来自历史结构化回放（系统不保存 JD 原文，保护隐私），右侧可直接查看实时匹配诊断并生成 AI 建议。</p>
              <div class="lens__replay-meta">
                <span>归类 <b>{{ result.categoryCn || '通用岗位' }}</b></span>
                <span>识别 <b class="num">{{ skills.length }}</b> 项技能</span>
                <span>必备 <b class="num">{{ required.length }}</b> · 加分 <b class="num">{{ preferred.length }}</b></span>
              </div>
              <div class="lens__replay-foot">
                <n-button size="small" secondary @click="edit">
                  <template #icon><PenLine :size="13" /></template>
                  粘贴新的 JD 解析
                </n-button>
              </div>
            </div>
            <EvidenceHighlighter
              v-else-if="phase === 'result' && result"
              :text="result.text"
              :marks="marks"
              :stagger="60"
              :active-id="hovered"
              @hover="onMarkHover"
            />
            <div v-else class="lens__raw">{{ text.trim() }}</div>
          </div>
        </div>
      </GlassCard>

      <!-- 右：技能卡 -->
      <div ref="outEl" class="lens__out">
        <div class="lens__summary glass" :class="{ 'is-idle': phase !== 'result' || !result }">
          <div class="lens__summary-main">
            <span class="lens__summary-k">识别技能</span>
            <b v-if="phase === 'result' && result" class="lens__summary-v">
              <CountUpNumber :value="skills.length" :duration="900" />
            </b>
            <span v-else class="lens__idle-badge" :class="{ 'is-scanning': phase === 'scanning' }">
              <ScanSearch :size="14" />
              {{ phase === 'scanning' ? '解析中' : '待解析' }}
            </span>
          </div>
          <div class="lens__summary-split">
            <template v-if="phase === 'result' && result">
              <span><i class="dot is-req" />必备 <b class="num">{{ required.length }}</b></span>
              <span><i class="dot" />加分 <b class="num">{{ preferred.length }}</b></span>
              <span><i class="dot is-new" />新技能 <b class="num">{{ newCnt }}</b></span>
              <span v-if="result.categoryCn" class="lens__cat">归类：{{ result.categoryCn }}</span>
            </template>
            <template v-else>
              <span><i class="dot is-req" />必备技能</span>
              <span><i class="dot" />加分技能</span>
              <span><i class="dot is-new" />新技能入候选</span>
            </template>
          </div>
          <div v-if="phase === 'result' && result && composition.length" class="lens__compo">
            <div class="lens__compo-bar">
              <i v-for="c in composition" :key="c.cn" :style="{ flex: c.n, background: c.color }" :title="`${c.cn} ${c.n} 项`" />
            </div>
            <div class="lens__compo-legend">
              <span v-for="c in composition" :key="c.cn"><i :style="{ background: c.color }" />{{ c.cn }} <b class="num">{{ c.n }}</b></span>
            </div>
          </div>
          <p v-else-if="phase === 'scanning'" class="lens__summary-tip">正在抽取技能并定位原文证据……</p>
          <p v-else class="lens__summary-tip">解析完成后，这里会汇总技能大类构成，并按「必备 / 加分」展开详情卡。</p>
        </div>

        <!-- F1：个人契合度诊断 + 按需简历/面试建议（仅当后端返回 result.fit 时渲染） -->
        <JdFitAdvicePanel
          v-if="phase === 'result' && result?.fit"
          :fit="result.fit"
          :title="result.historyReplay ? (result.categoryCn || undefined) : (title.trim() || undefined)"
          :category="result.category"
          :skills="result.skills"
          :adding-skill-id="addingSkillId"
          :hide-roadmap-cta="missingRequiredIds.length > 0"
          @add-skill="onAddSkill"
          @go-check="router.push('/app/check')"
          @go-roadmap="router.push('/app/roadmap')"
        />

        <!-- 定向冲刺入口：把本 JD 必备缺口带入 S3 学习路线置顶排期 -->
        <div v-if="phase === 'result' && result?.fit?.hasProfile && missingRequiredIds.length" class="lens__sprint-bar">
          <div class="lens__sprint-info">
            <span class="lens__sprint-icon"><Route :size="14" /></span>
            <div class="lens__sprint-copy">
              <b>针对本 JD 的 <em class="num">{{ missingRequiredIds.length }}</em> 项必备缺口定向冲刺</b>
              <span v-if="missingRequiredPreview">优先排期：{{ missingRequiredPreview }}<template v-if="missingRequired.length > 3"> 等</template></span>
            </div>
          </div>
          <n-button size="small" type="warning" secondary @click="goTargetedSprint">
            <template #icon><Route :size="14" /></template>
            缺口技能生成冲刺路线
          </n-button>
        </div>

        <!-- 解析前：三步解析说明条 + 2 张幽灵技能卡剪影 -->
        <template v-if="phase === 'edit' && !showCards">
          <div class="lens__howto glass">
            <ol class="lens__howto-steps">
              <li v-for="(st, idx) in parseGuideSteps" :key="st.title" class="lens__howto-step">
                <div class="lens__howto-head">
                  <span class="lens__howto-icon"><component :is="st.icon" :size="15" /></span>
                  <b>{{ st.title }}</b>
                </div>
                <p>{{ st.desc }}</p>
                <ArrowRight v-if="idx < parseGuideSteps.length - 1" :size="14" class="lens__howto-arrow" aria-hidden="true" />
              </li>
            </ol>
            <p class="lens__howto-tip">
              <ArrowLeft :size="14" />
              <span>点左侧「示例」或「从岗位库随机取一条」立即体验</span>
            </p>
          </div>

          <div class="lens__ghost-cols" aria-hidden="true">
            <section
              v-for="col in [
                { key: 'required', label: '必备技能', tag: '必备 · 权重 1.0', bar: '78%' },
                { key: 'preferred', label: '加分技能', tag: '加分 · 权重 0.5', bar: '54%' },
              ]"
              :key="col.key"
              class="lens__col"
            >
              <header class="lens__col-head" :data-kind="col.key">
                <span>{{ col.label }}</span>
                <span class="lens__col-idle">待解析</span>
              </header>
              <div class="lens__ghost-card" :data-kind="col.key">
                <div class="lens__ghost-top">
                  <span class="lens__ghost-chip"><i /><b></b></span>
                  <span class="lens__ghost-tag">{{ col.tag }}</span>
                </div>
                <div class="lens__ghost-metric">
                  <span class="lens__ghost-label">全市场渗透率 & 薪资溢价</span>
                  <span class="lens__ghost-track"><i :style="{ width: col.bar }" /></span>
                </div>
                <div class="lens__ghost-quote">
                  <span style="width: 88%" />
                  <span style="width: 64%" />
                </div>
              </div>
            </section>
          </div>
        </template>

        <div v-else class="lens__cols" :class="{ 'is-split': split }">
          <section v-for="col in [{ key: 'required', label: '必备技能', list: required }, { key: 'preferred', label: '加分技能', list: preferred }]" :key="col.key" class="lens__col">
            <header class="lens__col-head" :data-kind="col.key">
              <span>{{ col.label }}</span>
              <b class="num">{{ result ? col.list.length : '' }}</b>
            </header>
            <TransitionGroup name="fly" tag="div" class="lens__cards">
              <LensSkillCard
                v-for="(s, i) in showCards ? col.list : []"
                :key="s.key"
                :data-key="s.key"
                :skill="s"
                :pen-max="penMax"
                :active="hovered === s.key"
                :has-profile="Boolean(result?.fit?.hasProfile)"
                :adding-id="addingSkillId"
                :style="{ '--i': i }"
                @hover="hovered = $event ? s.key : hovered === s.key ? null : hovered"
                @add-skill="onAddSkill"
              />
            </TransitionGroup>
            <!-- 扫描中骨架 -->
            <template v-if="!showCards">
              <div v-for="n in 2" :key="n" class="lens__slot is-loading">
                <SkeletonBlock :lines="3" :height="12" />
              </div>
            </template>
            <p v-else-if="!col.list.length" class="lens__col-empty">这段 JD 中没有{{ col.key === 'required' ? '必备' : '加分' }}技能。</p>
          </section>
        </div>
      </div>
    </div>

    <!-- 相似岗位 -->
    <GlassCard v-if="phase === 'result' && result && !result.historyReplay" class="mt-gutter" title="相似岗位 Top 5" subtitle="按技能集合 Jaccard 相似度在岗位库中检索；点击查看详情与证据来源链">
      <ol v-if="result.similarJobs.length" class="similar">
        <li v-for="(j, i) in result.similarJobs.slice(0, 5)" :key="j.jobId" class="similar__item" :style="{ '--i': i }">
          <div
            class="similar__btn"
            role="button"
            tabindex="0"
            @click="openJob(j.jobId)"
            @keydown.enter.prevent="openJob(j.jobId)"
            @keydown.space.prevent="openJob(j.jobId)"
          >
            <span class="similar__rank num">{{ String(i + 1).padStart(2, '0') }}</span>
            <span class="similar__main">
              <b class="similar__title">{{ j.jobTitle }}</b>
              <span class="similar__sub">{{ j.companyName }} · {{ j.city }}</span>
            </span>
            <span class="similar__salary num">{{ j.salaryText || '面议' }}</span>
            <span class="similar__jac">
              <span class="similar__jac-k">相似度</span>
              <span class="similar__jac-bar"><i :style="{ width: `${j.jaccard * 100}%` }" /></span>
              <b class="num">{{ formatPercent(j.jaccard, 0) }}</b>
            </span>
            <button
              type="button"
              class="similar__star"
              :class="{ 'is-saved': shortlist.isBookmarked(j.jobId) }"
              :disabled="togglingBookmarkId === j.jobId"
              :aria-pressed="shortlist.isBookmarked(j.jobId)"
              :aria-label="shortlist.isBookmarked(j.jobId) ? '移出意向备选池' : '加入意向备选池'"
              :title="shortlist.isBookmarked(j.jobId) ? '已收藏，点击移出备选池' : '收藏到意向备选池'"
              @click.stop="onToggleBookmark(j.jobId)"
              @keydown.stop
            >
              <Star :size="15" :fill="shortlist.isBookmarked(j.jobId) ? 'currentColor' : 'none'" />
            </button>
          </div>
        </li>
      </ol>
      <p v-else class="text-12 text-ink-3">岗位库中没有技能集合相近的岗位。</p>
    </GlassCard>

    <JobDetailDrawer v-model:show="drawer" :job-id="drawerJob" />
  </div>
</template>

<style scoped>
.lens__grid {
  display: grid;
  grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
  align-items: start;
  gap: var(--gutter);
}
@media (max-width: 1180px) {
  .lens__grid { grid-template-columns: 1fr; }
}
/* 徽标 */
.badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-2, var(--bg-2));
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.badge[data-tone='brand'] { color: var(--brand); border-color: color-mix(in srgb, var(--brand) 45%, transparent); background: color-mix(in srgb, var(--brand) 10%, transparent); }
.badge[data-tone='violet'] { color: var(--brand-2); border-color: color-mix(in srgb, var(--brand-2) 48%, transparent); background: color-mix(in srgb, var(--brand-2) 12%, transparent); }
.badge[data-tone='gap'] { color: var(--gap); border-color: color-mix(in srgb, var(--gap) 45%, transparent); background: color-mix(in srgb, var(--gap) 10%, transparent); }
.badge[data-tone='ok'] { color: var(--ok); border-color: color-mix(in srgb, var(--ok) 40%, transparent); background: color-mix(in srgb, var(--ok) 8%, transparent); }
.lens__telemetry {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 12px;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 7%, var(--surface-1, var(--surface)));
}
.lens__tel-step {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--text-3);
  transition: color 0.2s;
}
.lens__tel-step.is-active {
  color: var(--brand);
  font-weight: 600;
}
.lens__tel-step.is-done {
  color: var(--ok);
}
.lens__tel-dot {
  width: 6px;
  height: 6px;
  margin: 0 4px;
  border-radius: 50%;
  background: var(--text-3);
}
.badge__bar {
  display: inline-block;
  width: 40px;
  height: 4px;
  border-radius: 999px;
  background: var(--line);
  overflow: hidden;
}
.badge__bar i {
  display: block;
  height: 100%;
  background: var(--grad-brand);
}
.badge-text {
  font-size: var(--fs-12);
  color: var(--text-2);
}
/* 左侧原文 */
.lens__src {
  position: sticky;
  top: calc(var(--topbar-h) + 16px);
}
@media (max-width: 1180px) {
  .lens__src { position: relative; top: 0; }
}
.lens__src-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.lens__count {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.lens__count.is-warn { color: var(--gap); }
.lens__src-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 20px 20px;
}
.lens__source {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 30%, transparent);
  background: color-mix(in srgb, var(--brand) 6%, transparent);
  font-size: var(--fs-12);
  color: var(--text-2);
  text-align: left;
  cursor: pointer;
}
.lens__source span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lens__source:hover { color: var(--text-1); border-color: var(--brand); }
.lens__textarea :deep(textarea) {
  font-size: var(--fs-14);
  line-height: 1.8;
}
.lens__hint {
  margin: -4px 0 0;
  font-size: var(--fs-12);
  color: var(--gap);
}
.lens__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.lens__examples {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.lens__example {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px dashed var(--line-strong);
  background: none;
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.lens__example:hover { color: var(--brand); border-color: var(--brand); }
.lens__src-extra {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.lens__hist-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.lens__hist-pill b {
  font-size: 11px;
  color: var(--brand);
}
.lens__hist-pill:hover,
.lens__hist-pill.is-open {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 48%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-sunken));
}
.lens__history {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 2px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.lens__hist-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
}
.lens__hist-head:hover {
  color: var(--text-1);
}
.lens__hist-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
}
.lens__hist-title em {
  font-style: normal;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--surface-2, var(--bg-2));
  border: 1px solid var(--line);
  font-size: 11px;
  color: var(--text-3);
}
.lens__hist-chevron {
  color: var(--text-3);
  transition: transform var(--dur-1) var(--ease);
}
.lens__hist-chevron.is-open {
  transform: rotate(180deg);
}
.lens__hist-drawer {
  padding: 8px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.lens__hist-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 216px;
  overflow-y: auto;
}
.lens__hist-item {
  display: flex;
  flex-direction: column;
  gap: 3px;
  width: 100%;
  padding: 7px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.lens__hist-item:hover {
  border-color: color-mix(in srgb, var(--brand) 48%, var(--line-strong));
  background: var(--surface-hover);
}
.lens__hist-item.is-active {
  border-color: color-mix(in srgb, var(--brand) 60%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
}
.lens__hist-top {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}
.lens__hist-cat {
  overflow: hidden;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lens__hist-score {
  flex-shrink: 0;
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11px;
  font-weight: 600;
  line-height: 18px;
  color: var(--text-2);
}
.lens__hist-score[data-tone='ok'] {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 42%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, var(--surface-sunken));
}
.lens__hist-score[data-tone='gap'] {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 42%, var(--line));
  background: color-mix(in srgb, var(--gap) 10%, var(--surface-sunken));
}
.lens__hist-score[data-tone='risk'] {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 42%, var(--line));
  background: color-mix(in srgb, var(--risk) 10%, var(--surface-sunken));
}
.lens__hist-time {
  margin-left: auto;
  flex-shrink: 0;
  font-size: 11px;
  color: var(--text-3);
}
.lens__hist-skills {
  overflow: hidden;
  font-size: 11.5px;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lens__replay {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 6px 2px;
}
.lens__replay-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.lens__replay-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
  color: var(--brand);
}
.lens__replay-titles {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.lens__replay-titles b {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-1);
}
.lens__replay-titles span {
  font-size: 11.5px;
  color: var(--text-3);
}
.lens__replay-desc {
  margin: 0;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--text-2);
}
.lens__replay-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.lens__replay-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 9px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  font-size: 12px;
  color: var(--text-2);
}
.lens__replay-meta b {
  color: var(--text-1);
}
.lens__replay-foot {
  padding-top: 4px;
}
.lens__sprint-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  padding: 10px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 38%, var(--line));
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-1, var(--surface)));
}
.lens__sprint-info {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.lens__sprint-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 42%, transparent);
  background: color-mix(in srgb, var(--gap) 14%, var(--surface-sunken));
  color: var(--gap);
}
.lens__sprint-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.lens__sprint-copy b {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-1);
}
.lens__sprint-copy em {
  font-style: normal;
  color: var(--gap);
}
.lens__sprint-copy span {
  overflow: hidden;
  font-size: 11.5px;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lens__paper {
  position: relative;
  max-height: calc(100vh - 250px);
  min-height: 280px;
  overflow: auto;
  padding: 16px 18px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.lens__raw {
  white-space: pre-wrap;
  word-break: break-word;
  font-size: var(--fs-14);
  line-height: 1.9;
  color: var(--text-3);
}
/* 右侧 */
.lens__out {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.lens__summary {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: center;
  gap: 10px 24px;
  padding: 16px 20px;
}
.lens__summary-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.lens__summary-k {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.lens__summary-v {
  font-family: var(--font-num-cond);
  font-variant-numeric: tabular-nums;
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 44px;
  color: var(--text-1);
}
.lens__idle-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 38%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-2, var(--bg-2)));
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--brand);
  white-space: nowrap;
}
.lens__idle-badge.is-scanning {
  border-color: color-mix(in srgb, var(--ok) 50%, var(--line-strong));
  color: var(--ok);
}
.lens__summary-split {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 20px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.lens__summary-split b {
  margin-left: 2px;
  font-size: var(--fs-16);
  color: var(--text-1);
}
.dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-right: 6px;
  border-radius: 50%;
  background: var(--brand-2);
}
.dot.is-req { background: var(--brand); }
.dot.is-new { background: var(--l1-other); }
.lens__cat {
  padding: 2px 10px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  color: var(--text-1);
}
.lens__compo,
.lens__summary-tip {
  grid-column: 1 / -1;
}
.lens__summary-tip {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.5;
  color: var(--text-2);
}
.lens__compo-bar {
  display: flex;
  gap: 2px;
  height: 8px;
  border-radius: 999px;
  overflow: hidden;
}
.lens__compo-bar i {
  min-width: 6px;
  animation: grow 700ms var(--ease-out-expo) both;
  transform-origin: left;
}
.lens__compo-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--text-2);
}
.lens__compo-legend i {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-right: 5px;
  border-radius: 2px;
}
/* 解析前：三步说明条 + 2 张幽灵卡 */
.lens__howto {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px 18px;
  border: 1px solid var(--line);
}
.lens__howto-steps {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}
@media (max-width: 820px) {
  .lens__howto-steps { grid-template-columns: 1fr; }
}
.lens__howto-step {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.lens__howto-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.lens__howto-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-ctl);
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, var(--bg-1));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 36%, transparent);
}
.lens__howto-head b {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--text-1);
}
.lens__howto-step p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text-2);
}
.lens__howto-arrow {
  position: absolute;
  top: 50%;
  right: -13px;
  z-index: 1;
  transform: translateY(-50%);
  color: var(--brand);
  opacity: 0.7;
}
@media (max-width: 820px) {
  .lens__howto-arrow { display: none; }
}
.lens__howto-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  padding: 9px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 28%, var(--line));
  background: color-mix(in srgb, var(--brand) 7%, var(--surface-sunken));
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-1);
}
.lens__howto-tip svg {
  flex-shrink: 0;
  color: var(--brand);
}
.lens__ghost-cols {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
@media (max-width: 760px) {
  .lens__ghost-cols { grid-template-columns: 1fr; }
}
.lens__col-idle {
  margin-left: auto;
  font-size: 12px;
  font-weight: 500;
  color: var(--text-3);
}
.lens__ghost-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line-strong);
  background: var(--surface-1, var(--surface));
  opacity: 0.55;
  pointer-events: none;
  user-select: none;
}
.lens__ghost-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.lens__ghost-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 26px;
  padding: 0 12px 0 9px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
.lens__ghost-card[data-kind='preferred'] .lens__ghost-chip {
  border-color: color-mix(in srgb, var(--brand-2) 38%, var(--line));
  background: color-mix(in srgb, var(--brand-2) 10%, transparent);
}
.lens__ghost-chip i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--brand);
}
.lens__ghost-card[data-kind='preferred'] .lens__ghost-chip i {
  background: var(--brand-2);
}
.lens__ghost-chip b {
  display: block;
  width: 58px;
  height: 8px;
  border-radius: 999px;
  background: var(--line-strong);
}
.lens__ghost-tag {
  font-size: 12px;
  color: var(--text-2);
}
.lens__ghost-metric {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.lens__ghost-label {
  font-size: 12px;
  color: var(--text-3);
}
.lens__ghost-track {
  display: block;
  height: 6px;
  border-radius: 999px;
  background: var(--line);
  overflow: hidden;
}
.lens__ghost-track i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: color-mix(in srgb, var(--brand) 48%, transparent);
}
.lens__ghost-quote {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding-top: 8px;
  border-top: 1px dashed var(--line);
}
.lens__ghost-quote span {
  display: block;
  height: 8px;
  border-radius: 999px;
  background: var(--line);
}
.lens__cols {
  display: grid;
  grid-template-columns: 1fr;
  gap: 20px 16px;
}
.lens__cols.is-split {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
}
.lens__cols:not(.is-split) .lens__cards {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
@media (max-width: 760px) {
  .lens__cols.is-split { grid-template-columns: 1fr; }
  .lens__cols:not(.is-split) .lens__cards { grid-template-columns: 1fr; }
}
.lens__col {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.lens__col-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--line);
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.lens__col-head::before {
  content: '';
  width: 4px;
  height: 14px;
  border-radius: 2px;
  background: var(--brand-2);
}
.lens__col-head[data-kind='required']::before {
  background: var(--brand);
}
.lens__col-head b {
  margin-left: auto;
  font-size: var(--fs-16);
  color: var(--text-2);
}
.lens__cards {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.lens__slot {
  min-height: 128px;
  padding: 16px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line-strong);
  background: var(--surface-1, var(--surface));
}
.lens__slot.is-loading { border-style: solid; border-color: var(--line); }
.lens__col-empty {
  margin: 0;
  padding: 16px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line);
  font-size: var(--fs-12);
  color: var(--text-2);
  text-align: center;
}
/* 技能卡飞入：从原文方向（左）带模糊滑入，按序交错；位置变化走 FLIP */
.fly-enter-active {
  transition:
    opacity 520ms var(--ease),
    transform 640ms var(--ease-out-expo),
    filter 520ms var(--ease);
  transition-delay: calc(var(--i) * 80ms);
}
.fly-enter-from {
  opacity: 0;
  transform: translateX(-56px) scale(0.94);
  filter: blur(6px);
}
.fly-move {
  transition: transform var(--dur-3) var(--ease);
}
.fly-leave-active {
  transition: opacity var(--dur-1) var(--ease);
}
.fly-leave-to {
  opacity: 0;
}
/* 相似岗位 */
.similar {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.similar__item {
  animation: rise 420ms var(--ease) both;
  animation-delay: calc(var(--i) * 60ms);
}
.similar__btn {
  display: grid;
  grid-template-columns: 36px minmax(0, 1fr) 110px minmax(120px, 220px) 32px;
  align-items: center;
  gap: 16px;
  width: 100%;
  padding: 10px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.similar__btn:hover {
  border-color: color-mix(in srgb, var(--brand) 50%, var(--line-strong));
  background: var(--surface-hover);
}
.similar__star {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-3);
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.similar__star:hover:not(:disabled) {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 45%, var(--line-strong));
}
.similar__star.is-saved {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 50%, var(--line));
  background: color-mix(in srgb, var(--gap) 12%, var(--surface-sunken));
}
.similar__star:disabled {
  opacity: 0.55;
  cursor: wait;
}
.similar__rank {
  font-family: var(--font-num-cond);
  font-size: var(--fs-20);
  color: var(--text-3);
}
.similar__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.similar__title {
  overflow: hidden;
  font-size: var(--fs-14);
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.similar__sub {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.similar__salary {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.similar__jac {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.similar__jac-k { color: var(--text-2); }
.similar__jac-bar {
  flex: 1;
  height: 4px;
  border-radius: 999px;
  background: var(--line);
  overflow: hidden;
}
.similar__jac-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--grad-brand);
}
@media (max-width: 760px) {
  .similar__btn {
    grid-template-columns: 28px minmax(0, 1fr) auto 32px;
    gap: 6px 12px;
  }
  .similar__jac { grid-column: 2 / -1; }
}
@keyframes grow {
  from { transform: scaleX(0); }
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
}

/* ========== Obsidian Lens Precision Overrides ========== */
html[data-theme='obsidian'] .badge {
  height: 24px;
  padding: 0 9px;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1;
}
html[data-theme='obsidian'] .badge:not([data-tone]) {
  background: var(--surface-sunken);
  border-color: var(--line);
}
html[data-theme='obsidian'] .badge__bar i,
html[data-theme='obsidian'] .similar__jac-bar i {
  background: var(--brand);
}
html[data-theme='obsidian'] .badge[data-tone='gap'] .badge__bar i {
  background: var(--gap);
}
</style>
