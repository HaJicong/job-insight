<script setup lang="ts">
/**
 * S1 JD 透镜（签名页）。
 * 流程：左侧粘贴 JD（或从岗位库随机取一条 / 两个示例）→「解析」→ 扫描线掠过原文 → 原文按技能大类逐段点亮
 *      → 右侧「必备 / 加分」两栏技能卡交错飞入（TransitionGroup，FLIP 移动）→ 底部相似岗位 Top5（点开详情抽屉）。
 * 联动：悬停技能卡高亮原文片段；悬停原文片段高亮并定位对应技能卡。
 * 顶部角标：解析方式（大模型 / 规则降级 + 原因）、是否命中缓存、耗时、今日配额。
 * 路由参数 ?jobId= 时自动载入该岗位原文并解析（岗位详情抽屉「用 JD 透镜重新解析」）。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { NButton, NInput, useMessage } from 'naive-ui';
import { AlertTriangle, ArrowUpRight, Clock3, Cpu, Database, FileText, Gauge, PenLine, ScanSearch, Shuffle, Sparkles } from 'lucide-vue-next';
import { parseJd } from '@/api/jd';
import { getJob, searchJobs } from '@/api/jobs';
import { ApiError } from '@/api/http';
import type { JdParseResult, LensSkill } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import GlassCard from '@/components/common/GlassCard.vue';
import EvidenceHighlighter, { type EvidenceMark } from '@/components/common/EvidenceHighlighter.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import ScanLine from '@/components/effects/ScanLine.vue';
import CountUpNumber from '@/components/effects/CountUpNumber.vue';
import JobDetailDrawer from '@/components/job/JobDetailDrawer.vue';
import LensSkillCard from './components/LensSkillCard.vue';
import { lensExamples } from './examples';
import { useDimsStore } from '@/stores/dims';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent } from '@/utils/format';
import { prefersReducedMotion } from '@/utils/motion';

const route = useRoute();
const message = useMessage();
const dims = useDimsStore();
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

function useExample(i: number) {
  const ex = lensExamples[i];
  text.value = ex.text;
  title.value = ex.title;
  source.value = null;
  phase.value = 'edit';
}

let totalJobs = 0;
/** 从岗位库随机取一条：先取总数，再随机页取一条，最后拉详情拿 descCleaned */
async function pickRandom() {
  picking.value = true;
  try {
    if (!totalJobs) totalJobs = (await searchJobs({ page: 1, size: 1 })).total;
    if (!totalJobs) {
      message.warning('岗位库暂无数据');
      return;
    }
    for (let attempt = 0; attempt < 3; attempt++) {
      const page = 1 + Math.floor(Math.random() * totalJobs);
      const brief = (await searchJobs({ page, size: 1 })).items[0];
      if (!brief) continue;
      const detail = await getJob(brief.jobId);
      const body = detail.descCleaned || [detail.responsibilityText, detail.requirementText].filter(Boolean).join('\n');
      if (body.trim().length < minLen) continue;
      text.value = body;
      title.value = detail.jobTitle;
      source.value = { jobId: detail.jobId, label: `${detail.jobTitle} · ${detail.companyName} · ${detail.city}` };
      phase.value = 'edit';
      return;
    }
    message.warning('连续取到的岗位原文过短，请再试一次');
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    picking.value = false;
  }
}

async function loadJob(jobId: string, autoParse: boolean) {
  picking.value = true;
  try {
    const detail = await getJob(jobId);
    text.value = detail.descCleaned || [detail.responsibilityText, detail.requirementText].filter(Boolean).join('\n');
    title.value = detail.jobTitle;
    source.value = { jobId: detail.jobId, label: `${detail.jobTitle} · ${detail.companyName} · ${detail.city}` };
    phase.value = 'edit';
    if (autoParse && canParse.value) await parse();
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    picking.value = false;
  }
}

// ---------- 解析 ----------
type Phase = 'edit' | 'scanning' | 'result';
const phase = ref<Phase>('edit');
const result = ref<JdParseResult | null>(null);
const showCards = ref(false);
const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

async function parse() {
  if (!canParse.value) {
    message.warning(len.value < minLen ? `JD 至少 ${minLen} 个字` : `JD 不能超过 ${maxLen} 字`);
    return;
  }
  const reduced = prefersReducedMotion();
  phase.value = 'scanning';
  showCards.value = false;
  result.value = null;
  hovered.value = null;
  try {
    // 扫描线至少完整掠过一遍（命中缓存时接口只要几十毫秒）
    const [r] = await Promise.all([parseJd({ text: text.value.trim(), title: title.value.trim() || undefined }), sleep(reduced ? 0 : 1400)]);
    result.value = r;
    phase.value = 'result';
    await sleep(reduced ? 0 : 280);
    showCards.value = true;
  } catch (e) {
    phase.value = 'edit';
    if (e instanceof ApiError && e.status === 429) message.error('今日解析配额已用完（每人每日 30 次，命中缓存不计次），明天再来或换用已解析过的文本');
    else message.error((e as Error).message);
  }
}

function edit() {
  phase.value = 'edit';
  showCards.value = false;
}

// ---------- 结果加工 ----------
const keyOf = (s: LensSkill, i: number) => `${s.skillId ?? 'new'}:${s.name}:${i}`;

/**
 * 高亮区间：后端 spans 是整句证据，多个技能常共用一句（如「基于 Hive、Spark 完成…」）。
 * 在证据句内再定位技能原写法 / 标准名，让每个技能各自点亮；找不到时退回整句证据。
 */
function termSpans(body: string, s: LensSkill): [number, number][] {
  const terms = [s.raw, s.name].filter((t): t is string => Boolean(t && t.trim()));
  const lower = body.toLowerCase();
  const out: [number, number][] = [];
  const spans = s.spans?.length ? s.spans : [[0, body.length] as [number, number]];
  for (const [a, b] of spans) {
    const seg = lower.slice(a, b);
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

const marks = computed<EvidenceMark[]>(() => {
  const body = result.value?.text ?? '';
  return skills.value.map((s) => ({
    id: s.key,
    label: s.name,
    spans: termSpans(body, s),
    l1: s.known ? s.categoryL1 : null,
    level: s.level,
    note: s.known ? [s.categoryL1Cn, s.market ? `全市场渗透率 ${formatPercent(s.market.pen, 1)}` : ''].filter(Boolean).join(' · ') : '新技能 · 已进入治理候选队列',
  }));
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

// ---------- 相似岗位 / 抽屉 ----------
const drawer = ref(false);
const drawerJob = ref<string | null>(null);
function openJob(jobId: string) {
  drawerJob.value = jobId;
  drawer.value = true;
}

const methodBadge = computed(() => {
  const r = result.value;
  if (!r) return null;
  if (r.method === 'llm') return { tone: 'brand', icon: Cpu, text: `大模型解析${r.model ? ` · ${r.model}` : ''}`, sub: r.promptVersion ? `提示词 ${r.promptVersion}` : '' };
  return { tone: 'gap', icon: AlertTriangle, text: '规则降级', sub: r.degradedReason ? `原因：${r.degradedReason}` : '字典 + 别名最长匹配' };
});
const quotaRatio = computed(() => (result.value ? Math.min(result.value.quota.used / Math.max(result.value.quota.limit, 1), 1) : 0));

onMounted(() => {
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
        <template v-if="result && methodBadge">
          <span class="badge" :data-tone="methodBadge.tone"><component :is="methodBadge.icon" :size="13" />{{ methodBadge.text }}</span>
          <span v-if="methodBadge.sub" class="badge-text">{{ methodBadge.sub }}</span>
          <span v-if="result.cached" class="badge" data-tone="ok"><Database :size="13" />缓存命中 · 不计配额</span>
          <span class="badge"><Clock3 :size="13" /><span class="num">{{ formatNumber(result.elapsedMs) }} ms</span></span>
          <span class="badge" :data-tone="quotaRatio >= 0.9 ? 'gap' : undefined">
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
          <h3 class="lens__src-title"><FileText :size="16" />岗位原文</h3>
        </template>
        <template #extra>
          <n-button v-if="phase === 'result'" size="small" secondary @click="edit">
            <template #icon><PenLine :size="14" /></template>
            编辑原文
          </n-button>
          <span v-else class="lens__count num" :class="{ 'is-warn': len > parseLimit }">{{ formatNumber(len) }} 字</span>
        </template>

        <div class="lens__src-body">
          <button v-if="source" type="button" class="lens__source" @click="openJob(source.jobId)">
            <span>来自岗位库：{{ source.label }}</span>
            <ArrowUpRight :size="14" />
          </button>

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
          </template>

          <!-- 扫描 / 结果态 -->
          <div v-else class="lens__paper">
            <ScanLine :active="phase === 'scanning'" loop :duration="1400" />
            <EvidenceHighlighter
              v-if="phase === 'result' && result"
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
        <div class="lens__summary glass" :class="{ 'is-idle': !result }">
          <div class="lens__summary-main">
            <span class="lens__summary-k">识别技能</span>
            <b class="lens__summary-v">
              <CountUpNumber v-if="result" :value="skills.length" :duration="900" />
              <template v-else>—</template>
            </b>
          </div>
          <div class="lens__summary-split">
            <span><i class="dot is-req" />必备 <b class="num">{{ result ? required.length : '—' }}</b></span>
            <span><i class="dot" />加分 <b class="num">{{ result ? preferred.length : '—' }}</b></span>
            <span><i class="dot is-new" />新技能 <b class="num">{{ result ? newCnt : '—' }}</b></span>
            <span v-if="result?.categoryCn" class="lens__cat">归类：{{ result.categoryCn }}</span>
          </div>
          <div v-if="result && composition.length" class="lens__compo">
            <div class="lens__compo-bar">
              <i v-for="c in composition" :key="c.cn" :style="{ flex: c.n, background: c.color }" :title="`${c.cn} ${c.n} 项`" />
            </div>
            <div class="lens__compo-legend">
              <span v-for="c in composition" :key="c.cn"><i :style="{ background: c.color }" />{{ c.cn }} {{ c.n }}</span>
            </div>
          </div>
          <p v-else-if="phase === 'scanning'" class="lens__summary-tip">正在抽取技能并定位原文证据……</p>
          <p v-else class="lens__summary-tip">解析后，技能会按「必备 / 加分」飞入下方卡槽。</p>
        </div>

        <div class="lens__cols" :class="{ 'is-split': split }">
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
                :style="{ '--i': i }"
                @hover="hovered = $event ? s.key : hovered === s.key ? null : hovered"
              />
            </TransitionGroup>
            <!-- 卡槽：解析前虚线槽位，扫描中骨架 -->
            <template v-if="!showCards">
              <div v-for="n in 3" :key="n" class="lens__slot" :class="{ 'is-loading': phase === 'scanning' }">
                <SkeletonBlock v-if="phase === 'scanning'" :lines="3" :height="12" />
              </div>
            </template>
            <p v-else-if="!col.list.length" class="lens__col-empty">这段 JD 中没有{{ col.key === 'required' ? '必备' : '加分' }}技能。</p>
          </section>
        </div>
      </div>
    </div>

    <!-- 相似岗位 -->
    <GlassCard v-if="result" class="mt-gutter" title="相似岗位 Top 5" subtitle="按技能集合 Jaccard 相似度在岗位库中检索；点击查看详情与证据来源链">
      <ol v-if="result.similarJobs.length" class="similar">
        <li v-for="(j, i) in result.similarJobs.slice(0, 5)" :key="j.jobId" class="similar__item" :style="{ '--i': i }">
          <button type="button" class="similar__btn" @click="openJob(j.jobId)">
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
          </button>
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
  background: rgba(120, 160, 255, 0.06);
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.badge[data-tone='brand'] { color: var(--brand); border-color: color-mix(in srgb, var(--brand) 45%, transparent); background: color-mix(in srgb, var(--brand) 10%, transparent); }
.badge[data-tone='gap'] { color: var(--gap); border-color: color-mix(in srgb, var(--gap) 45%, transparent); background: color-mix(in srgb, var(--gap) 10%, transparent); }
.badge[data-tone='ok'] { color: var(--ok); border-color: color-mix(in srgb, var(--ok) 40%, transparent); background: color-mix(in srgb, var(--ok) 8%, transparent); }
.badge__bar {
  display: inline-block;
  width: 40px;
  height: 4px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.15);
  overflow: hidden;
}
.badge__bar i {
  display: block;
  height: 100%;
  background: var(--grad-brand);
}
.badge-text {
  font-size: var(--fs-12);
  color: var(--text-3);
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
  color: var(--text-3);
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
}
.lens__summary-k {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.lens__summary-v {
  font-family: var(--font-num-cond);
  font-size: var(--fs-40);
  font-weight: 600;
  line-height: 44px;
  color: var(--text-1);
  text-shadow: var(--text-glow);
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
.dot.is-req { background: var(--brand); box-shadow: 0 0 8px var(--brand); }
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
  font-size: var(--fs-12);
  color: var(--text-3);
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
  font-size: 11px;
  color: var(--text-3);
}
.lens__compo-legend i {
  display: inline-block;
  width: 8px;
  height: 8px;
  margin-right: 5px;
  border-radius: 2px;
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
  box-shadow: 0 0 8px var(--brand);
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
  background: rgba(17, 26, 46, 0.25);
}
.lens__slot.is-loading { border-style: solid; border-color: var(--line); }
.lens__col-empty {
  margin: 0;
  padding: 16px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line);
  font-size: var(--fs-12);
  color: var(--text-3);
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
  grid-template-columns: 36px minmax(0, 1fr) 110px minmax(120px, 220px);
  align-items: center;
  gap: 16px;
  width: 100%;
  padding: 10px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: rgba(17, 26, 46, 0.45);
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.similar__btn:hover {
  border-color: color-mix(in srgb, var(--brand) 50%, transparent);
  background: var(--surface-hover);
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
  color: var(--text-3);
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
.similar__jac-k { color: var(--text-3); }
.similar__jac-bar {
  flex: 1;
  height: 4px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.12);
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
    grid-template-columns: 28px minmax(0, 1fr) auto;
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
</style>
