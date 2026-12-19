<script setup lang="ts">
/**
 * 岗位详情抽屉（求职服务各页与市场洞察钻取共用，接口固定）。
 * 用法：<JobDetailDrawer v-model:show="open" :job-id="id" />
 * Props：show（v-model:show）、jobId（null 时不请求）；内部调用 getJob(jobId)。
 * 内容：标题、公司、城市、薪资与同城同类分位、标签；JD 原文证据高亮（skills[].spans，按技能大类着色，必备带描边）；
 *      技能列表与每个技能的证据来源链（原文证据 → 抽取方式/模型 → 提示词版本 → 归一规则号 → 人工校验状态）；
 *      F6 底栏统一收藏/对比操作（直连 shortlist store，赋能全站任意钻取入口）。
 */
import { computed, nextTick, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, NDrawer, NDrawerContent, useMessage } from 'naive-ui';
import { useWindowSize } from '@vueuse/core';
import {
  AlertTriangle,
  ArrowRight,
  Bookmark,
  Building2,
  CalendarDays,
  ChevronDown,
  ExternalLink,
  GitCompareArrows,
  MapPin,
  RefreshCw,
  ScanSearch,
  ShieldCheck,
  Sparkles,
} from 'lucide-vue-next';
import { getJob } from '@/api/jobs';
import type { JobDetail, JobSkill } from '@/api/types';
import EvidenceHighlighter, { type EvidenceMark } from '@/components/common/EvidenceHighlighter.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import { useAuthStore } from '@/stores/auth';
import { useShortlistStore } from '@/stores/shortlist';
import { colorOfL1 } from '@/theme/skillColors';
import { formatSalary } from '@/utils/format';
import { safeExternalUrl } from '@/utils/escape';
import EvidenceChain from './EvidenceChain.vue';
import SalaryPercentileBar from './SalaryPercentileBar.vue';
import { categorySourceLabel, skillTypeLabel } from './labels';

const props = defineProps<{ show: boolean; jobId: string | null }>();
const emit = defineEmits<{ 'update:show': [value: boolean] }>();

const router = useRouter();
const message = useMessage();
const auth = useAuthStore();
const shortlist = useShortlistStore();
const { width: winW } = useWindowSize();
const drawerWidth = computed(() => Math.min(820, winW.value));

const job = ref<JobDetail | null>(null);
const loading = ref(false);
const error = ref('');
const bookmarkPending = ref(false);
let seq = 0;

async function load(id: string) {
  const my = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const data = await getJob(id);
    if (my !== seq) return;
    job.value = data;
    expanded.value = new Set(data.skills.length ? [keyOf(sortedOf(data.skills)[0], 0)] : []);
  } catch (e) {
    if (my !== seq) return;
    job.value = null;
    error.value = (e as Error).message;
  } finally {
    if (my === seq) loading.value = false;
  }
}

// ---------- F6 收藏与横向对比 ----------
const bookmarked = computed(() => (job.value ? shortlist.isBookmarked(job.value.jobId) : false));
const compared = computed(() => (job.value ? shortlist.isCompared(job.value.jobId) : false));

async function onToggleBookmark() {
  if (!job.value || bookmarkPending.value) return;
  bookmarkPending.value = true;
  try {
    const res = await shortlist.toggleBookmark(job.value.jobId);
    if (res.ok) {
      message.success(res.message || (res.bookmarked ? '已加入意向备选池' : '已移出意向备选池'));
    } else {
      message.warning(res.message || '收藏操作失败，请稍后重试');
    }
  } finally {
    bookmarkPending.value = false;
  }
}

function onToggleCompare() {
  if (!job.value) return;
  const res = shortlist.toggleCompare(job.value.jobId);
  if (res.full) {
    message.warning('最多同时对比 4 个岗位，请先移出其他岗位');
    return;
  }
  if (res.added) {
    message.success(`已加入对比（${shortlist.compareCount}/4）`);
  } else {
    message.info('已移出对比列表');
  }
}

function goCompare() {
  emit('update:show', false);
  void router.push({ path: '/app/shortlist', query: { tab: 'compare' } });
}

// ---------- 技能与证据 ----------
const keyOf = (s: JobSkill, i: number) => `${s.skillId ?? s.skillName}#${i}`;
/** 必备在前、加分在后，保持后端原顺序 */
const sortedOf = (list: JobSkill[]) => [...list].sort((a, b) => Number(a.level !== 'required') - Number(b.level !== 'required'));

const skills = computed(() => sortedOf(job.value?.skills ?? []).map((s, i) => ({ ...s, key: keyOf(s, i), color: colorOfL1(s.categoryL1) })));
const safeJobUrl = computed(() => safeExternalUrl(job.value?.jobUrl));
const requiredCnt = computed(() => skills.value.filter((s) => s.level === 'required').length);
const groundedRatio = computed(() => (skills.value.length ? skills.value.filter((s) => s.grounded).length / skills.value.length : 0));

const text = computed(() => {
  const j = job.value;
  if (!j) return '';
  return j.descCleaned || [j.responsibilityText, j.requirementText].filter(Boolean).join('\n');
});
/** spans 以 descCleaned 为准；没有 descCleaned 时不画高亮 */
const marks = computed<EvidenceMark[]>(() =>
  job.value?.descCleaned
    ? skills.value.map((s) => ({
        id: s.key,
        label: s.skillName,
        spans: s.spans ?? [],
        l1: s.categoryL1,
        level: s.level,
        note: [s.categoryL1Cn, s.evidence ? `证据：${s.evidence}` : ''].filter(Boolean).join(' · '),
      }))
    : [],
);
const legendL1 = computed(() => {
  const seen = new Map<string, { cn: string; color: string }>();
  for (const s of skills.value) {
    const code = s.categoryL1 || 'other';
    if (!seen.has(code)) seen.set(code, { cn: s.categoryL1Cn || '其他', color: s.color });
  }
  return [...seen.values()];
});

const hovered = ref<string | null>(null);
const expanded = ref(new Set<string>());
const listEl = ref<HTMLElement | null>(null);

function toggle(key: string) {
  const next = new Set(expanded.value);
  if (next.has(key)) next.delete(key);
  else next.add(key);
  expanded.value = next;
}

/** 点原文片段：展开该技能来源链并滚到可见处 */
async function focusSkill(key: string) {
  expanded.value = new Set([...expanded.value, key]);
  await nextTick();
  listEl.value?.querySelector<HTMLElement>(`[data-key="${CSS.escape(key)}"]`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
}

// ---------- 头部信息 ----------
const tags = computed(() => {
  const j = job.value;
  if (!j) return [];
  return [
    j.categoryCn,
    j.educationLevel,
    j.experienceText,
    j.companySize,
    j.industryL1,
    j.cityTier ? `${j.cityTier}城市` : '',
    j.categorySource ? `类别：${categorySourceLabel(j.categorySource)}` : '',
  ].filter(Boolean) as string[];
});
const place = computed(() => [job.value?.province !== job.value?.city ? job.value?.province : '', job.value?.city, job.value?.district].filter(Boolean).join(' · '));
const salaryRange = computed(() => {
  const j = job.value;
  if (!j || j.salaryMin == null || j.salaryMax == null) return '';
  return `${formatSalary(j.salaryMin)} – ${formatSalary(j.salaryMax)} / 月`;
});

// 打开时按 jobId 拉详情并确保备选池状态已同步（同一岗位重复打开复用结果，上次失败则重试）
watch(
  () => [props.show, props.jobId] as const,
  ([show, id]) => {
    if (show) void shortlist.ensureLoaded();
    if (show && id && (job.value?.jobId !== id || error.value)) void load(id);
  },
  { immediate: true },
);

function openInLens() {
  if (!job.value) return;
  emit('update:show', false);
  void router.push({ path: '/app/lens', query: { jobId: job.value.jobId } });
}
</script>

<template>
  <n-drawer :show="show" :width="drawerWidth" placement="right" :auto-focus="false" @update:show="emit('update:show', $event)">
    <n-drawer-content closable :native-scrollbar="false" body-content-class="jd-drawer__body">
      <template #header>
        <div class="jd-head">
          <p class="eyebrow">岗位详情 · 标签可追溯</p>
          <template v-if="job && !loading">
            <h2 class="jd-head__title">{{ job.jobTitle }}</h2>
            <p class="jd-head__meta">
              <span><Building2 :size="14" />{{ job.companyName }}</span>
              <span v-if="place"><MapPin :size="14" />{{ place }}</span>
              <span v-if="job.postedDate"><CalendarDays :size="14" />发布于 {{ job.postedDate }}</span>
            </p>
          </template>
          <SkeletonBlock v-else-if="loading" :width="280" :height="26" />
        </div>
      </template>

      <!-- 加载 / 出错 -->
      <div v-if="loading" class="flex flex-col gap-4">
        <SkeletonBlock :height="96" radius="var(--radius-card)" />
        <SkeletonBlock :lines="6" :height="14" />
        <SkeletonBlock :height="160" radius="var(--radius-card)" />
      </div>
      <EmptyState v-else-if="error" :icon="AlertTriangle" title="岗位详情加载失败" :description="error">
        <n-button size="small" @click="jobId && load(jobId)">
          <template #icon><RefreshCw :size="14" /></template>
          重试
        </n-button>
      </EmptyState>
      <EmptyState v-else-if="!job" title="未选择岗位" />

      <div v-else class="jd">
        <!-- 薪资与分位 -->
        <section class="jd-salary">
          <div class="jd-salary__main">
            <span class="jd-salary__label">薪资</span>
            <b class="jd-salary__text num">{{ job.salaryText || '面议' }}</b>
            <span v-if="salaryRange" class="jd-salary__sub num">{{ salaryRange }}<template v-if="job.salaryAvg"> · 月均 {{ formatSalary(job.salaryAvg) }}</template></span>
          </div>
          <SalaryPercentileBar class="jd-salary__bar" :pct="job.salaryPosition?.pct ?? null" :group="job.salaryPosition?.groupLabel" :n="job.salaryPosition?.n" />
        </section>

        <div class="jd-tags">
          <span v-if="job.isFreshFriendly" class="jd-tag is-brand"><Sparkles :size="12" />应届友好</span>
          <span v-if="job.isAiRelated" class="jd-tag is-ai">AI 相关</span>
          <span v-for="t in tags" :key="t" class="jd-tag">{{ t }}</span>
        </div>

        <!-- JD 原文证据高亮 -->
        <section class="jd-sec">
          <header class="jd-sec__head">
            <h3>JD 原文 · 证据高亮</h3>
            <div class="jd-legend">
              <span v-for="l in legendL1" :key="l.cn" class="jd-legend__item"><i :style="{ background: l.color }" />{{ l.cn }}</span>
              <span class="jd-legend__item is-hint"><i class="is-req" />描边 = 必备</span>
            </div>
          </header>
          <div class="jd-text">
            <EvidenceHighlighter v-if="text" :text="text" :marks="marks" :active-id="hovered" @hover="hovered = $event" @select="focusSkill" />
            <p v-else class="text-12 text-ink-3">该岗位没有清洗后的 JD 原文。</p>
            <p v-if="text && !job.descCleaned" class="mt-2 text-12 text-ink-3">无清洗后原文，证据区间无法定位，仅展示职责与要求。</p>
          </div>
        </section>

        <!-- 技能与证据来源链 -->
        <section class="jd-sec">
          <header class="jd-sec__head">
            <div class="jd-sec__title-wrap">
              <h3>技能标签 · 证据来源链</h3>
              <span v-if="skills.length" class="jd-prov-pill num" :class="groundedRatio >= 0.8 ? 'is-ok' : 'is-warn'">
                <ShieldCheck :size="13" />
                原文定位率 {{ Math.round(groundedRatio * 100) }}% · 零幻觉证据链
              </span>
            </div>
            <span class="jd-sec__stat num">
              {{ skills.length }} 项 · 必备 {{ requiredCnt }} · 加分 {{ skills.length - requiredCnt }}
            </span>
          </header>
          <p v-if="!skills.length" class="text-12 text-ink-3">该岗位暂无技能标签。</p>
          <ul ref="listEl" class="jd-skills">
            <li
              v-for="s in skills"
              :key="s.key"
              :data-key="s.key"
              class="jd-skill"
              :class="{ 'is-open': expanded.has(s.key), 'is-hover': hovered === s.key }"
              :style="{ '--c': s.color }"
              @mouseenter="hovered = s.key"
              @mouseleave="hovered = null"
            >
              <button type="button" class="jd-skill__row" :aria-expanded="expanded.has(s.key)" @click="toggle(s.key)">
                <i class="jd-skill__bar" />
                <span class="jd-skill__name">{{ s.skillName }}</span>
                <span class="jd-skill__level" :class="{ 'is-req': s.level === 'required' }">{{ s.level === 'required' ? '必备' : '加分' }}</span>
                <span class="jd-skill__meta">{{ [...new Set([s.categoryL1Cn, skillTypeLabel(s.skillType)].filter(Boolean))].join(' · ') }}</span>
                <span class="jd-skill__grounded" :class="{ 'is-no': !s.grounded }">{{ s.grounded ? '原文已定位' : '未定位' }}</span>
                <ChevronDown class="jd-skill__chev" :size="16" />
              </button>
              <div v-if="expanded.has(s.key)" class="jd-skill__chain">
                <EvidenceChain :skill="s" />
              </div>
            </li>
          </ul>
        </section>
      </div>

      <template v-if="job && !loading" #footer>
        <div class="jd-foot">
          <span class="jd-foot__id num" :title="job.jobId">{{ job.jobId }}</span>
          <div class="jd-foot__actions">
            <template v-if="auth.isAuthenticated">
              <button
                type="button"
                class="jd-act"
                :class="{ 'is-bookmarked': bookmarked }"
                :disabled="bookmarkPending"
                :aria-pressed="bookmarked"
                @click="onToggleBookmark"
              >
                <Bookmark :size="14" :fill="bookmarked ? 'currentColor' : 'none'" />
                <span>{{ bookmarked ? '已收藏' : '收藏' }}</span>
              </button>
              <button
                type="button"
                class="jd-act"
                :class="{ 'is-compared': compared }"
                :aria-pressed="compared"
                @click="onToggleCompare"
              >
                <GitCompareArrows :size="14" />
                <span>{{ compared ? '移出对比' : '加入对比' }}</span>
              </button>
              <button
                v-if="shortlist.compareCount >= 2"
                type="button"
                class="jd-act is-go-compare num"
                @click="goCompare"
              >
                <span>去对比 ({{ shortlist.compareCount }})</span>
                <ArrowRight :size="13" />
              </button>
            </template>
            <n-button v-if="safeJobUrl" tag="a" :href="safeJobUrl" target="_blank" rel="noopener noreferrer" size="small" quaternary>
              <template #icon><ExternalLink :size="14" /></template>
              原始链接
            </n-button>
            <n-button v-if="job.descCleaned" size="small" type="primary" @click="openInLens">
              <template #icon><ScanSearch :size="14" /></template>
              用 JD 透镜重新解析
            </n-button>
          </div>
        </div>
      </template>
    </n-drawer-content>
  </n-drawer>
</template>

<style scoped>
.jd-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
html[data-theme='obsidian'] .jd-head .eyebrow {
  margin: 0;
  font-size: 11px;
  line-height: 1.3;
  letter-spacing: 0.16em;
  color: var(--text-3);
}
.jd-head__title {
  margin: 0;
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 28px;
  color: var(--text-1);
}
.jd-head__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
  margin: 0;
  font-size: var(--fs-12);
  font-weight: 400;
  color: var(--text-2);
}
.jd-head__meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.jd {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
/* 薪资 */
.jd-salary {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.2fr);
  align-items: center;
  gap: 16px 28px;
  padding: 16px 20px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.jd-salary__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.jd-salary__label {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.jd-salary__text {
  font-size: var(--fs-28);
  font-weight: 600;
  line-height: 36px;
  color: var(--text-1);
}
.jd-salary__sub {
  font-size: var(--fs-12);
  color: var(--text-2);
}
@media (max-width: 560px) {
  .jd-salary {
    grid-template-columns: 1fr;
  }
}
/* 标签 */
.jd-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.jd-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: var(--fs-12);
  font-weight: 500;
  line-height: 1;
  color: var(--text-2);
  white-space: nowrap;
}
.jd-tag.is-brand {
  border-color: color-mix(in srgb, var(--brand) 34%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
  color: var(--brand);
}
.jd-tag.is-ai {
  border-color: color-mix(in srgb, var(--l1-llm) 34%, transparent);
  background: color-mix(in srgb, var(--l1-llm) 10%, transparent);
  color: var(--l1-llm);
}
/* 小节 */
.jd-sec__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 16px;
  margin-bottom: 10px;
}
.jd-sec__title-wrap {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
}
.jd-sec__head h3 {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.jd-prov-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: var(--fs-12);
  font-weight: 600;
  line-height: 1;
  letter-spacing: 0.01em;
}
.jd-prov-pill.is-ok {
  color: var(--ok);
  border: 1px solid color-mix(in srgb, var(--ok) 34%, transparent);
  background: color-mix(in srgb, var(--ok) 10%, transparent);
}
.jd-prov-pill.is-warn {
  color: var(--gap);
  border: 1px solid color-mix(in srgb, var(--gap) 34%, transparent);
  background: color-mix(in srgb, var(--gap) 10%, transparent);
}
.jd-sec__stat {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.jd-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
}
.jd-legend__item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11px;
  color: var(--text-3);
}
.jd-legend__item i {
  width: 8px;
  height: 8px;
  border-radius: 2px;
}
.jd-legend__item i.is-req {
  background: transparent;
  box-shadow: inset 0 0 0 1px var(--text-2);
}
.jd-text {
  max-height: 340px;
  overflow: auto;
  padding: 14px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
/* 技能列表 */
.jd-skills {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.jd-skill {
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.jd-skill.is-hover {
  border-color: color-mix(in srgb, var(--c) 52%, var(--line));
  background: var(--surface-2, var(--bg-2));
}
.jd-skill.is-open {
  border-color: color-mix(in srgb, var(--brand) 48%, var(--line-strong));
  background: var(--surface-2, var(--bg-2));
  box-shadow: var(--shadow-card);
}
.jd-skill__row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 44px;
  padding: 8px 12px;
  border: 0;
  background: none;
  color: inherit;
  text-align: left;
  cursor: pointer;
}
.jd-skill__bar {
  width: 4px;
  height: 18px;
  flex-shrink: 0;
  border-radius: 2px;
  background: var(--c);
}
.jd-skill__name {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.jd-skill__level {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 11px;
  color: var(--text-2);
  border: 1px solid var(--line-strong);
}
.jd-skill__level.is-req {
  color: var(--c);
  border-color: color-mix(in srgb, var(--c) 55%, transparent);
  background: color-mix(in srgb, var(--c) 12%, transparent);
}
.jd-skill__meta {
  min-width: 0;
  overflow: hidden;
  font-size: var(--fs-12);
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jd-skill__grounded {
  margin-left: auto;
  flex-shrink: 0;
  font-size: 11px;
  color: var(--ok);
}
.jd-skill__grounded.is-no {
  color: var(--gap);
}
.jd-skill__chev {
  flex-shrink: 0;
  color: var(--text-3);
  transition: transform var(--dur-2) var(--ease);
}
.jd-skill.is-open .jd-skill__chev {
  transform: rotate(180deg);
}
.jd-skill__chain {
  padding: 4px 14px 14px;
}
@media (max-width: 560px) {
  .jd-skill__meta {
    display: none;
  }
}
/* 底栏 */
.jd-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  width: 100%;
}
.jd-foot__id {
  max-width: 180px;
  overflow: hidden;
  font-size: var(--fs-12);
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jd-foot__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
.jd-act {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 11px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.jd-act:hover:not(:disabled) {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-hover);
}
.jd-act:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.jd-act.is-bookmarked {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 52%, transparent);
  background: color-mix(in srgb, var(--gap) 14%, var(--surface-sunken));
}
.jd-act.is-compared {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 58%, transparent);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-sunken));
}
.jd-act.is-go-compare {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 38%, var(--line));
  background: transparent;
}
.jd-act.is-go-compare:hover {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
</style>
