<script setup lang="ts">
/**
 * 技能实战冲刺指南抽屉（/app/roadmap 阶段项点击「实战指南」呼出）。
 * 按 (skillId, category) 本地缓存 getSkillSprintGuide 结果，二次打开零延迟；
 * 展示市场指标、核心考点、2 周练手项目与可复制简历句、面试自测题及真实招聘 JD 原文依据，
 * 并支持在底栏一键将该技能晋升为「熟练掌握（权重 1.0）」。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { NButton, NDrawer, NDrawerContent, useMessage } from 'naive-ui';
import {
  AlertTriangle,
  Award,
  BookOpen,
  Check,
  CheckCircle2,
  ChevronDown,
  Clock3,
  Copy,
  FileText,
  HelpCircle,
  Link2,
  RefreshCw,
  Rocket,
  Sparkles,
  Target,
} from 'lucide-vue-next';
import { getSkillSprintGuide } from '@/api/career';
import type { Proficiency, SkillSprintGuide } from '@/api/types';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import { useCareerStore } from '@/stores/career';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSignedPercent } from '@/utils/format';

const show = defineModel<boolean>('show', { default: false });

const props = defineProps<{
  skillId: string | null;
  skillName?: string;
  category?: string;
  done?: boolean;
  profileLevel?: Proficiency | null;
}>();

const emit = defineEmits<{
  promoted: [skillId: string];
}>();

const message = useMessage();
const career = useCareerStore();

/** 组件实例级缓存：key = `${skillId}|${category || 'ALL'}` */
const guideCache = new Map<string, SkillSprintGuide>();

const guide = ref<SkillSprintGuide | null>(null);
const loading = ref(false);
const error = ref('');
const promoting = ref(false);
const expandedChecks = ref<Set<number>>(new Set());
const copied = ref(false);

let seq = 0;
let copyTimer: ReturnType<typeof setTimeout> | null = null;

const cacheKeyOf = (skillId: string, category?: string) => `${skillId}|${category || 'ALL'}`;

const displayName = computed(() => guide.value?.skillName || props.skillName || props.skillId || '技能实战指南');
const accentColor = computed(() => colorOfL1(guide.value?.categoryL1));
const evidenceList = computed(() => (guide.value?.evidences ?? []).slice(0, 8));

const isProficient = computed(() => {
  if (props.profileLevel === 'proficient') return true;
  if (!props.skillId) return false;
  return Boolean(career.profile?.skills.some((s) => s.skillId === props.skillId && s.level === 'proficient'));
});

async function loadGuide(force = false) {
  const id = props.skillId;
  if (!id) {
    guide.value = null;
    error.value = '';
    loading.value = false;
    return;
  }
  const cat = props.category || undefined;
  const key = cacheKeyOf(id, cat);
  if (!force) {
    const cached = guideCache.get(key);
    if (cached) {
      seq += 1;
      guide.value = cached;
      error.value = '';
      loading.value = false;
      return;
    }
  }
  const my = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const data = await getSkillSprintGuide(id, cat);
    if (my !== seq) return;
    guideCache.set(key, data);
    guide.value = data;
  } catch (e) {
    if (my !== seq) return;
    guide.value = null;
    error.value = e instanceof Error ? e.message : '实战指南加载失败，请稍后重试';
  } finally {
    if (my === seq) loading.value = false;
  }
}

watch(
  () => [show.value, props.skillId, props.category] as const,
  ([visible, id]) => {
    if (!visible || !id) return;
    expandedChecks.value = new Set();
    copied.value = false;
    void loadGuide(false);
  },
  { immediate: true },
);

function toggleCheck(idx: number) {
  const next = new Set(expandedChecks.value);
  if (next.has(idx)) next.delete(idx);
  else next.add(idx);
  expandedChecks.value = next;
}

async function copyResumeBullet() {
  const text = guide.value?.miniProject?.resumeBullet?.trim();
  if (!text) return;
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
    } else {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    copied.value = true;
    message.success('简历句已复制到剪贴板');
    if (copyTimer) clearTimeout(copyTimer);
    copyTimer = setTimeout(() => {
      copied.value = false;
    }, 2000);
  } catch {
    message.error('复制失败，请手动选中文本复制');
  }
}

async function handlePromote() {
  const id = props.skillId;
  if (!id || promoting.value || isProficient.value) return;
  promoting.value = true;
  try {
    await career.promoteSkillAndSync(id);
    message.success(`已将「${displayName.value}」晋升为熟练掌握（权重 1.0）`);
    emit('promoted', id);
  } catch (e) {
    message.error(e instanceof Error ? e.message : '晋升熟练掌握失败');
  } finally {
    promoting.value = false;
  }
}

onBeforeUnmount(() => {
  if (copyTimer) clearTimeout(copyTimer);
});
</script>

<template>
  <n-drawer v-model:show="show" width="min(540px, 94vw)" placement="right" :auto-focus="false">
    <n-drawer-content closable :native-scrollbar="false">
      <template #header>
        <div class="sgd-head" :style="{ '--sg-c': accentColor }">
          <p class="eyebrow">
            实战指南
            <template v-if="guide?.categoryCn"> · {{ guide.categoryCn }}</template>
          </p>
          <div class="sgd-head__row">
            <i class="sgd-head__dot" aria-hidden="true" />
            <h2 class="sgd-head__title">{{ displayName }}</h2>
            <span
              v-if="guide && !loading"
              class="sgd-badge"
              :class="guide.method === 'llm' ? 'is-llm' : 'is-rule'"
            >
              <Sparkles v-if="guide.method === 'llm'" :size="11" />
              <BookOpen v-else :size="11" />
              {{ guide.method === 'llm' ? 'AI 证据驱动指南' : '规则实战指南' }}
            </span>
          </div>
        </div>
      </template>

      <!-- 加载 / 错误 / 空 -->
      <div v-if="loading" class="sgd-skeleton">
        <SkeletonBlock :height="76" radius="var(--radius-ctl)" />
        <SkeletonBlock :lines="4" :height="14" />
        <SkeletonBlock :height="148" radius="var(--radius-card)" />
        <SkeletonBlock :height="112" radius="var(--radius-ctl)" />
      </div>

      <EmptyState v-else-if="error" :icon="AlertTriangle" title="实战指南加载失败" :description="error">
        <n-button size="small" @click="loadGuide(true)">
          <template #icon><RefreshCw :size="14" /></template>
          重试
        </n-button>
      </EmptyState>

      <EmptyState v-else-if="!guide" :icon="BookOpen" title="未选择技能" description="在学习路线中点击任意技能的「实战指南」即可查看。" />

      <div v-else class="sgd" :style="{ '--sg-c': accentColor }">
        <!-- 1. 头部元数据条：学时 + 市场指标 + 前置/协同 -->
        <section class="sgd-meta">
          <div class="sgd-meta__stats num">
            <span class="sgd-stat">
              <Clock3 :size="12" />
              <b>{{ guide.hours }}</b> 学时
            </span>
            <template v-if="guide.market">
              <span class="sgd-stat">
                <b>{{ formatNumber(guide.market.jobCnt) }}</b> 岗
              </span>
              <span class="sgd-stat">
                渗透率 <b>{{ formatPercent(guide.market.pen, 1) }}</b>
              </span>
              <span class="sgd-stat">
                必备率 <b>{{ formatPercent(guide.market.reqRatio, 0) }}</b>
              </span>
              <span class="sgd-stat" :class="{ 'is-ok': (guide.market.prem ?? 0) > 0 }">
                溢价 <b>{{ guide.market.prem != null ? formatSignedPercent(guide.market.prem, 0) : '—' }}</b>
              </span>
            </template>
            <span v-if="done" class="sgd-stat is-done">
              <Check :size="11" :stroke-width="3" />路线已完成
            </span>
          </div>

          <div v-if="guide.prereqs.length || guide.cooccurs.length" class="sgd-rel">
            <div v-if="guide.prereqs.length" class="sgd-rel__row">
              <span class="sgd-rel__k"><Link2 :size="11" />前置</span>
              <div class="sgd-rel__chips">
                <span v-for="p in guide.prereqs" :key="`pre-${p}`" class="sgd-chip is-pre">{{ p }}</span>
              </div>
            </div>
            <div v-if="guide.cooccurs.length" class="sgd-rel__row">
              <span class="sgd-rel__k"><Sparkles :size="11" />协同</span>
              <div class="sgd-rel__chips">
                <span v-for="c in guide.cooccurs" :key="`co-${c}`" class="sgd-chip">{{ c }}</span>
              </div>
            </div>
          </div>
        </section>

        <!-- 2. 核心考点 -->
        <section v-if="guide.keyTopics.length" class="sgd-sec">
          <header class="sgd-sec__head">
            <h3><Target :size="14" />核心考点</h3>
            <span class="sgd-sec__sub num">{{ guide.keyTopics.length }} 项重点</span>
          </header>
          <ol class="sgd-topics">
            <li v-for="(topic, idx) in guide.keyTopics" :key="`t-${idx}`" class="sgd-topic">
              <span class="sgd-topic__no num-cond">{{ String(idx + 1).padStart(2, '0') }}</span>
              <span class="sgd-topic__text">{{ topic }}</span>
            </li>
          </ol>
        </section>

        <!-- 3. 2 周可落地练手项目 -->
        <section v-if="guide.miniProject" class="sgd-sec">
          <header class="sgd-sec__head">
            <h3><Rocket :size="14" />2 周可落地练手项目</h3>
          </header>
          <div class="sgd-project">
            <h4 class="sgd-project__title">{{ guide.miniProject.title }}</h4>
            <p class="sgd-project__goal">{{ guide.miniProject.goal }}</p>

            <div v-if="guide.miniProject.deliverables.length" class="sgd-project__deliv">
              <span class="sgd-sublabel">可验证交付物</span>
              <ul>
                <li v-for="(item, idx) in guide.miniProject.deliverables" :key="`d-${idx}`">
                  <CheckCircle2 :size="13" class="sgd-project__chk" />
                  <span>{{ item }}</span>
                </li>
              </ul>
            </div>

            <div v-if="guide.miniProject.resumeBullet" class="sgd-resume">
              <div class="sgd-resume__head">
                <span class="sgd-sublabel is-brand">可直接参考的简历表述</span>
                <button type="button" class="sgd-copy" :class="{ 'is-ok': copied }" @click="copyResumeBullet">
                  <Check v-if="copied" :size="12" :stroke-width="2.8" />
                  <Copy v-else :size="12" />
                  <span>{{ copied ? '已复制' : '复制简历句' }}</span>
                </button>
              </div>
              <p class="sgd-resume__text">{{ guide.miniProject.resumeBullet }}</p>
            </div>
          </div>
        </section>

        <!-- 4. 面试自测验收题 -->
        <section v-if="guide.selfCheck.length" class="sgd-sec">
          <header class="sgd-sec__head">
            <h3><HelpCircle :size="14" />面试自测验收题</h3>
            <span class="sgd-sec__sub">点击题目展开答题要点</span>
          </header>
          <div class="sgd-qa-list">
            <div
              v-for="(qa, idx) in guide.selfCheck"
              :key="`qa-${idx}`"
              class="sgd-qa"
              :class="{ 'is-open': expandedChecks.has(idx) }"
            >
              <button
                type="button"
                class="sgd-qa__btn"
                :aria-expanded="expandedChecks.has(idx)"
                @click="toggleCheck(idx)"
              >
                <span class="sgd-qa__idx num-cond">Q{{ idx + 1 }}</span>
                <span class="sgd-qa__q">{{ qa.question }}</span>
                <ChevronDown :size="14" class="sgd-qa__chev" />
              </button>
              <div v-if="expandedChecks.has(idx)" class="sgd-qa__hint">
                <span class="sgd-qa__hint-k">验收要点</span>
                <p>{{ qa.hint }}</p>
              </div>
            </div>
          </div>
        </section>

        <!-- 5. 真实招聘 JD 原文依据 -->
        <section v-if="evidenceList.length" class="sgd-sec">
          <header class="sgd-sec__head">
            <h3><FileText :size="14" />真实招聘 JD 原文依据</h3>
            <span class="sgd-sec__sub num">{{ evidenceList.length }} 条真实摘录</span>
          </header>
          <ul class="sgd-evidences">
            <li v-for="(ev, idx) in evidenceList" :key="`ev-${idx}`" class="sgd-ev">
              <span class="sgd-ev__bar" aria-hidden="true" />
              <p>“{{ ev }}”</p>
            </li>
          </ul>
        </section>
      </div>

      <template #footer>
        <div class="sgd-foot">
          <n-button size="small" quaternary @click="show = false">关闭</n-button>
          <span v-if="isProficient" class="sgd-prof-badge">
            <CheckCircle2 :size="14" />
            档案已标记为熟练掌握
          </span>
          <n-button
            v-else
            type="primary"
            size="small"
            :loading="promoting"
            :disabled="!skillId"
            @click="handlePromote"
          >
            <template #icon><Award :size="14" /></template>
            学完实战，晋升为「熟练掌握」
          </n-button>
        </div>
      </template>
    </n-drawer-content>
  </n-drawer>
</template>

<style scoped>
.sgd-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.sgd-head__row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.sgd-head__dot {
  flex-shrink: 0;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--sg-c, var(--brand));
}
.sgd-head__title {
  margin: 0;
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 26px;
  color: var(--text-1);
}
.sgd-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  font-size: 11px;
  font-weight: 600;
}
.sgd-badge.is-llm {
  border-color: color-mix(in srgb, var(--brand) 42%, transparent);
  background: color-mix(in srgb, var(--brand) 12%, transparent);
  color: var(--brand);
}
.sgd-badge.is-rule {
  border-color: var(--line-strong);
  background: var(--surface-sunken);
  color: var(--text-2);
}

.sgd-skeleton {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.sgd {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

/* 1. 头部元数据条 */
.sgd-meta {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.sgd-meta__stats {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
  font-size: 12px;
  color: var(--text-2);
}
.sgd-stat {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.sgd-stat b {
  font-weight: 600;
  color: var(--text-1);
}
.sgd-stat.is-ok,
.sgd-stat.is-ok b {
  color: var(--ok);
}
.sgd-stat.is-done {
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 40%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
  color: var(--ok);
  font-weight: 500;
}
.sgd-rel {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-top: 8px;
  border-top: 1px dashed var(--line);
}
.sgd-rel__row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
.sgd-rel__k {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  margin-top: 2px;
  font-size: 11.5px;
  color: var(--text-3);
}
.sgd-rel__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.sgd-chip {
  display: inline-flex;
  align-items: center;
  height: 21px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  font-size: 11.5px;
  color: var(--text-2);
}
.sgd-chip.is-pre {
  border-color: color-mix(in srgb, var(--gap) 38%, var(--line));
  background: color-mix(in srgb, var(--gap) 10%, var(--surface-1, var(--surface)));
  color: var(--gap);
}

/* 通用小节 */
.sgd-sec {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.sgd-sec__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.sgd-sec__head h3 {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-1);
}
.sgd-sec__head h3 :deep(svg) {
  color: var(--brand);
}
.sgd-sec__sub {
  font-size: 11.5px;
  color: var(--text-3);
}

/* 2. 核心考点 */
.sgd-topics {
  display: flex;
  flex-direction: column;
  gap: 7px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sgd-topic {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 8px 11px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  transition: background var(--dur-1) var(--ease);
}
.sgd-topic:hover {
  background: var(--surface-2, var(--bg-2));
}
.sgd-topic__no {
  flex-shrink: 0;
  font-size: 13px;
  font-weight: 600;
  line-height: 20px;
  color: var(--brand);
}
.sgd-topic__text {
  font-size: 12.5px;
  line-height: 20px;
  color: var(--text-1);
}

/* 3. 练手项目 + 简历句 */
.sgd-project {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 13px 14px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.sgd-project__title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-1);
}
.sgd-project__goal {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--text-2);
}
.sgd-sublabel {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text-3);
}
.sgd-sublabel.is-brand {
  color: var(--brand);
}
.sgd-project__deliv {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.sgd-project__deliv ul {
  display: flex;
  flex-direction: column;
  gap: 5px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sgd-project__deliv li {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text-2);
}
.sgd-project__chk {
  flex-shrink: 0;
  margin-top: 3px;
  color: var(--ok);
}
.sgd-resume {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid color-mix(in srgb, var(--brand) 30%, var(--line));
  border-left: 3px solid var(--brand);
  background: color-mix(in srgb, var(--brand) 7%, var(--surface-sunken));
}
.sgd-resume__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.sgd-copy {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 40%, var(--line));
  background: var(--surface-1, var(--surface));
  color: var(--brand);
  font-size: 11.5px;
  font-weight: 500;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.sgd-copy:hover {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-1, var(--surface)));
}
.sgd-copy.is-ok {
  border-color: color-mix(in srgb, var(--ok) 48%, transparent);
  color: var(--ok);
}
.sgd-resume__text {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.65;
  color: var(--text-1);
  user-select: text;
}

/* 4. 面试自测题 */
.sgd-qa-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.sgd-qa {
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  overflow: hidden;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.sgd-qa:hover {
  background: var(--surface-2, var(--bg-2));
}
.sgd-qa.is-open {
  border-color: color-mix(in srgb, var(--brand) 38%, var(--line));
}
.sgd-qa__btn {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  padding: 10px 12px;
  border: 0;
  background: transparent;
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-1) var(--ease);
}
.sgd-qa__btn:hover {
  background: var(--surface-2, var(--bg-2));
}
.sgd-qa__idx {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-sunken));
  font-size: 11.5px;
  font-weight: 700;
  color: var(--brand);
}
.sgd-qa__q {
  flex: 1;
  font-size: 12.5px;
  font-weight: 500;
  line-height: 1.55;
  color: var(--text-1);
}
.sgd-qa__chev {
  flex-shrink: 0;
  margin-top: 2px;
  color: var(--text-3);
  transition: transform var(--dur-2) var(--ease), color var(--dur-1) var(--ease);
}
.sgd-qa.is-open .sgd-qa__chev {
  transform: rotate(180deg);
  color: var(--brand);
}
.sgd-qa__hint {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 9px 12px 11px;
  border-top: 1px dashed var(--line);
  background: var(--surface-sunken);
}
.sgd-qa__hint-k {
  font-size: 11px;
  font-weight: 600;
  color: var(--ok);
}
.sgd-qa__hint p {
  margin: 0;
  font-size: 12px;
  line-height: 1.65;
  color: var(--text-2);
}

/* 5. 真实招聘 JD 原文依据 */
.sgd-evidences {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sgd-ev {
  display: flex;
  align-items: stretch;
  gap: 9px;
  padding: 7px 11px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.sgd-ev__bar {
  flex-shrink: 0;
  width: 2px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--sg-c, var(--brand)) 72%, transparent);
}
.sgd-ev p {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: var(--text-2);
}

/* 6. 底栏 */
.sgd-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}
.sgd-prof-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 44%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
  font-size: 12px;
  font-weight: 600;
  color: var(--ok);
}
</style>
