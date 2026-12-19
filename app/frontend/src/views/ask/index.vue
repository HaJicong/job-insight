<script setup lang="ts">
/**
 * S5 问数助手（/app/ask）：自然语言 → 只读 SQL → 结果、图表与解读。
 * 布局：左侧会话列表 · 中间对话流与输入框 · 右侧抽屉「SQL 安全实验室」。
 * 接口：askAgent / listExamples / listSessions / getSessionMessages / deleteSession（validateSql 在实验室里）。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NDrawer, NDrawerContent, NInput, NTooltip, useMessage } from 'naive-ui';
import { ArrowRight, ArrowUp, MessageCircleQuestion, RotateCcw, Shield, ShieldCheck, Sparkles, TriangleAlert, Waypoints } from 'lucide-vue-next';
import PageHeader from '@/components/common/PageHeader.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import { askAgent, deleteSession, getSessionMessages, listExamples, listSessions } from '@/api/agent';
import type { AgentDrilldown, AgentExample, AgentSession } from '@/api/types';
import { useSystemStore } from '@/stores/system';
import { useDimsStore } from '@/stores/dims';
import { prefersReducedMotion } from '@/utils/motion';
import JobListDrawer from '@/views/insight/components/JobListDrawer.vue';
import JobDetailDrawer from '@/components/job/JobDetailDrawer.vue';
import type { JobFilter } from '@/views/insight/shared';
import SessionList from './components/SessionList.vue';
import AnswerCard from './components/AnswerCard.vue';
import ThinkingCard from './components/ThinkingCard.vue';
import SqlLab from './components/SqlLab.vue';
import { defenseLayers, fromAskResult, fromMessage, type ChatItem } from './chat';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const system = useSystemStore();
const dims = useDimsStore();

type LocalChatItem = ChatItem & { resetContext?: boolean };

const sessions = ref<AgentSession[]>([]);
const sessionsLoading = ref(true);
const activeId = ref<number | null>(null);
const items = ref<LocalChatItem[]>([]);
const messagesLoading = ref(false);
const examples = ref<AgentExample[]>([]);
const examplesError = ref('');
const input = ref('');
const resetContext = ref(false);
const busy = ref(false);
const labOpen = ref(false);
const scroller = ref<HTMLElement | null>(null);

const drillOpen = ref(false);
const drillFilter = ref<JobFilter | null>(null);
const drillTitle = ref('');
const detailOpen = ref(false);
const detailJobId = ref<string | null>(null);

watch(
  () => route.query.lab,
  (v) => {
    if (v === '1') {
      labOpen.value = true;
      void router.replace({ query: { ...route.query, lab: undefined } });
    }
  },
  { immediate: true },
);
/** 切换 / 新建会话时递增：迟到的回答不再写进当前视图 */
let viewToken = 0;
/** 新回答展开后要滚到顶部的那条提问 */
let scrollAnchor = '';

const maxLen = 300;
const canSend = computed(() => input.value.trim().length > 0 && input.value.trim().length <= maxLen && !busy.value);

async function loadSessions() {
  try {
    sessions.value = await listSessions();
  } catch (e) {
    message.error(`会话列表加载失败：${(e as Error).message}`);
  } finally {
    sessionsLoading.value = false;
  }
}

async function loadExamples() {
  try {
    examples.value = await listExamples();
  } catch (e) {
    examplesError.value = (e as Error).message;
  }
}

onMounted(() => {
  void loadSessions();
  void loadExamples();
  void dims.loadDims().catch(() => undefined);
  void dims.loadSkills().catch(() => undefined);
});

function scrollTo(top: number | 'bottom') {
  const el = scroller.value;
  if (!el) return;
  el.scrollTo({ top: top === 'bottom' ? el.scrollHeight : top, behavior: prefersReducedMotion() ? 'auto' : 'smooth' });
}

async function selectSession(id: number) {
  if (id === activeId.value && items.value.length) return;
  const token = ++viewToken;
  busy.value = false;
  activeId.value = id;
  items.value = [];
  resetContext.value = false;
  messagesLoading.value = true;
  try {
    const list = await getSessionMessages(id);
    if (token !== viewToken) return;
    items.value = list.map(fromMessage);
    await nextTick();
    scrollTo('bottom');
  } catch (e) {
    if (token === viewToken) message.error(`会话加载失败：${(e as Error).message}`);
  } finally {
    if (token === viewToken) messagesLoading.value = false;
  }
}

function newSession() {
  viewToken++;
  busy.value = false;
  activeId.value = null;
  items.value = [];
  resetContext.value = false;
  messagesLoading.value = false;
  input.value = '';
}

async function removeSession(id: number) {
  try {
    await deleteSession(id);
    sessions.value = sessions.value.filter((s) => s.id !== id);
    if (activeId.value === id) newSession();
    message.success('会话已删除');
  } catch (e) {
    message.error(`删除失败：${(e as Error).message}`);
  }
}

async function ask(raw: string, opts?: { resetContext?: boolean }) {
  const question = raw.trim();
  if (!question || busy.value) return;
  if (question.length > maxLen) {
    message.warning(`问题最多 ${maxLen} 字`);
    return;
  }
  const token = viewToken;
  const sessionId = activeId.value ?? undefined;
  const shouldReset = opts?.resetContext !== undefined ? opts.resetContext : resetContext.value;
  if (opts?.resetContext === undefined) resetContext.value = false;
  const stamp = Date.now();
  const userKey = `u${stamp}`;
  items.value.push({ key: userKey, role: 'user', content: question }, { key: `p${stamp}`, role: 'pending', content: '' });
  input.value = '';
  busy.value = true;
  await nextTick();
  scrollTo('bottom');
  try {
    const r = await askAgent({
      question,
      sessionId,
      resetContext: shouldReset || undefined,
    });
    if (token === viewToken) {
      items.value = items.value.map((x) => (x.key === `p${stamp}` ? fromAskResult(r) : x));
      activeId.value = r.sessionId;
      scrollAnchor = userKey;
      await nextTick();
      scrollTo('bottom');
    }
    void loadSessions();
  } catch (e) {
    if (token === viewToken) {
      items.value = items.value.map((x) =>
        x.key === `p${stamp}` ? { key: `e${stamp}`, role: 'error', content: (e as Error).message, resetContext: shouldReset } : x,
      );
    }
  } finally {
    if (token === viewToken) busy.value = false;
  }
}

/** 失败重试：去掉失败的一问一答再重新提问，并保留原始 resetContext 标记 */
function retry(errKey: string) {
  if (busy.value) return;
  const i = items.value.findIndex((x) => x.key === errKey);
  if (i < 1) return;
  const errItem = items.value[i];
  const q = items.value[i - 1]?.role === 'user' ? items.value[i - 1].content : '';
  if (!q) return;
  const shouldReset = Boolean(errItem.resetContext);
  items.value.splice(i - 1, 2);
  void ask(q, { resetContext: shouldReset });
}

/** 回答展开（SQL、图表出现）后把这次提问滚到顶部，回答完整落在视野里 */
async function onAnswerReady() {
  if (!scrollAnchor) return;
  await nextTick();
  const el = scroller.value?.querySelector<HTMLElement>(`[data-key="${scrollAnchor}"]`);
  scrollAnchor = '';
  if (el) scrollTo(el.offsetTop - 16);
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault();
    void ask(input.value);
  }
}

function askFromLab(q: string) {
  labOpen.value = false;
  void ask(q);
}

async function onDrill({ drilldown, row }: { drilldown: AgentDrilldown; row: unknown[] }) {
  const cellVal = String(row[drilldown.columnIndex] ?? '').trim();
  if (!cellVal) return;

  if (drilldown.dim === 'jobId') {
    detailJobId.value = cellVal;
    detailOpen.value = true;
    return;
  }

  const nextFilter: JobFilter = { ...(drilldown.baseFilter ?? {}) };
  let title = `${drilldown.column}：${cellVal}`;

  if (drilldown.dim === 'city' || drilldown.dim === 'tier' || drilldown.dim === 'education' || drilldown.dim === 'industry') {
    nextFilter[drilldown.dim] = cellVal;
    if (drilldown.dim === 'city') title = `${cellVal} · 原始岗位列表`;
    else if (drilldown.dim === 'tier') title = `${cellVal}城市 · 原始岗位列表`;
    else if (drilldown.dim === 'education') title = `${cellVal}学历 · 原始岗位列表`;
    else title = `${cellVal}行业 · 原始岗位列表`;
  } else if (drilldown.dim === 'category') {
    if (!dims.dims) await dims.loadDims().catch(() => undefined);
    const matched = dims.dims?.categories.find((c) => c.cn === cellVal || c.code === cellVal);
    nextFilter.category = matched ? matched.code : cellVal;
    title = `${matched?.cn ?? cellVal} · 原始岗位列表`;
  } else if (drilldown.dim === 'skill') {
    if (!dims.skills.length) await dims.loadSkills().catch(() => undefined);
    if (drilldown.column.toLowerCase() === 'skill_id') {
      nextFilter.skillId = cellVal;
      title = `要求「${dims.skillById.get(cellVal)?.skillName ?? cellVal}」的岗位`;
    } else {
      const low = cellVal.toLowerCase();
      const matched = dims.skills.find((s) => s.skillName.toLowerCase() === low || s.skillId.toLowerCase() === low);
      if (matched) {
        nextFilter.skillId = matched.skillId;
      } else {
        nextFilter.keyword = cellVal;
      }
      title = `要求「${matched?.skillName ?? cellVal}」的岗位`;
    }
  }

  drillTitle.value = title;
  drillFilter.value = { ...nextFilter };
  drillOpen.value = true;
}

function openDetailJob(jobId: string) {
  detailJobId.value = jobId;
  detailOpen.value = true;
}

function goSkillScope(category: string) {
  drillOpen.value = false;
  void router.push({ path: '/app/insight', query: { tab: 'skill', scope: category } });
}
</script>

<template>
  <div class="ask-page">
    <PageHeader eyebrow="S5 · Text2SQL 问数助手" title="问数助手" description="用一句中文问招聘数据：自动生成只读 SQL、执行、选图并解读，越权与注入一律拦截。">
      <template #actions>
        <n-tooltip placement="bottom" :style="{ maxWidth: '300px' }">
          <template #trigger>
            <span class="llm-badge" :class="{ 'is-on': system.llmEnabled }" tabindex="0">
              <i />
              <template v-if="system.llmEnabled"><Sparkles :size="13" />大模型在线{{ system.info?.llmModel ? ` · ${system.info.llmModel}` : '' }}</template>
              <template v-else><Waypoints :size="13" />语义意图标准路由引擎</template>
            </span>
          </template>
          有大模型时按语义层提示词生成 SQL；没有或失败时，与示例问题做相似度匹配复用标准 SQL；都不行就拒答并给出建议。
        </n-tooltip>
        <n-button secondary class="lab-btn" @click="labOpen = true">
          <template #icon><Shield :size="16" /></template>
          SQL 安全实验室
        </n-button>
      </template>
    </PageHeader>

    <div class="ask-grid">
      <SessionList
        class="ask-grid__side"
        :sessions="sessions"
        :active-id="activeId"
        :loading="sessionsLoading"
        @select="selectSession"
        @create="newSession"
        @remove="removeSession"
      />

      <section class="chat">
        <div ref="scroller" class="chat__scroll">
          <div v-if="messagesLoading" class="chat__stream">
            <SkeletonBlock v-for="i in 3" :key="i" :height="i === 2 ? 220 : 44" radius="var(--radius-card)" />
          </div>

          <!-- 新会话：欢迎区 + 示例问题 -->
          <div v-else-if="!items.length" class="welcome">
            <div class="welcome__orb" aria-hidden="true">
              <span class="welcome__ring is-outer" />
              <span class="welcome__ring is-inner" />
              <span class="welcome__core">
                <MessageCircleQuestion :size="30" :stroke-width="1.65" />
              </span>
            </div>
            <h2 class="welcome__title">一句话，问出招聘数据里的答案</h2>
            <p class="welcome__desc">问题会被翻译成只读 SQL，只查 4 个语义视图，结果自动配图。下面是评测集里有标准答案的问题，点一下就问。</p>
            <div v-if="examples.length" class="welcome__grid">
              <button
                v-for="(ex, i) in examples.slice(0, 6)"
                :key="ex.question"
                type="button"
                class="ex-card"
                :style="{ animationDelay: `${i * 50}ms` }"
                @click="ask(ex.question)"
              >
                <span class="ex-card__head">
                  <span class="ex-card__idx num-cond">Q{{ i + 1 }}</span>
                  <ArrowRight :size="13" class="ex-card__go" aria-hidden="true" />
                </span>
                <span class="ex-card__q">{{ ex.question }}</span>
                <span v-if="ex.note" class="ex-card__note">{{ ex.note.split('；')[0] }}</span>
              </button>
            </div>
            <EmptyState v-else-if="examplesError" compact title="示例问题加载失败" :description="examplesError" />
            <button type="button" class="welcome__shield" @click="labOpen = true">
              <span class="welcome__shield-icon" aria-hidden="true">
                <ShieldCheck :size="15" />
              </span>
              <span v-for="l in defenseLayers" :key="l.no" class="welcome__shield-item">{{ l.no }} {{ l.title }}</span>
              <span class="welcome__shield-cta">点击进入攻防实验室 →</span>
            </button>
          </div>

          <div v-else class="chat__stream">
            <template v-for="it in items" :key="it.key">
              <div v-if="it.role === 'user'" class="bubble" :data-key="it.key">
                <p>{{ it.content }}</p>
              </div>
              <ThinkingCard v-else-if="it.role === 'pending'" />
              <div v-else-if="it.role === 'error'" class="fail" role="alert">
                <TriangleAlert :size="16" />
                <span>{{ it.content }}</span>
                <n-button size="tiny" secondary :disabled="busy" @click="retry(it.key)">
                  <template #icon><RotateCcw :size="12" /></template>
                  重试
                </n-button>
              </div>
              <AnswerCard v-else :item="it" :busy="busy" @ask="ask" @ready="onAnswerReady" @open-lab="labOpen = true" @drill="onDrill" />
            </template>
          </div>
        </div>

        <!-- 输入区 -->
        <div class="composer">
          <div v-if="items.length" class="composer__bar">
            <button
              type="button"
              class="ctx-toggle"
              :class="{ 'is-on': resetContext }"
              :aria-pressed="resetContext"
              :disabled="busy"
              title="开启后下一轮提问将不继承上文的城市、赛道、技能或学历等筛选条件"
              @click="resetContext = !resetContext"
            >
              <i aria-hidden="true" />
              <span>新话题（忽略上文）</span>
            </button>
            <div v-if="examples.length" class="composer__examples" aria-label="示例问题">
              <span class="composer__label">示例</span>
              <button v-for="ex in examples" :key="ex.question" type="button" class="chip-q" :title="ex.note" :disabled="busy" @click="ask(ex.question)">
                {{ ex.question }}
              </button>
            </div>
          </div>
          <div class="composer__box">
            <n-input
              v-model:value="input"
              type="textarea"
              :autosize="{ minRows: 1, maxRows: 4 }"
              :maxlength="maxLen"
              show-count
              :placeholder="busy ? '正在生成回答…' : '问点什么，或追问「只看应届生呢」「换成成都呢」…（Enter 发送，Shift+Enter 换行）'"
              class="composer__input"
              @keydown="onKeydown"
            />
            <button type="button" class="send" :disabled="!canSend" aria-label="发送" @click="ask(input)">
              <ArrowUp :size="18" :stroke-width="2.4" />
            </button>
          </div>
        </div>
      </section>
    </div>

    <n-drawer v-model:show="labOpen" width="min(780px, 95vw)" placement="right" class="lab-drawer">
      <n-drawer-content closable :native-scrollbar="false">
        <template #header>
          <span class="lab-head"><Shield :size="18" />SQL 安全实验室</span>
        </template>
        <SqlLab @ask="askFromLab" />
      </n-drawer-content>
    </n-drawer>

    <JobListDrawer
      v-model:show="drillOpen"
      :filter="drillFilter"
      :title="drillTitle"
      @open-job="openDetailJob"
      @go-skill-scope="goSkillScope"
    />
    <JobDetailDrawer v-model:show="detailOpen" :job-id="detailJobId" />
  </div>
</template>

<style scoped>
.ask-page {
  display: flex;
  flex-direction: column;
  height: calc(100vh - var(--topbar-h) - 76px);
  min-height: 640px;
}
.ask-page :deep(.page-header) { margin-bottom: 16px; }
.llm-badge {
  --c: var(--brand);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  border: 1px solid color-mix(in srgb, var(--c) 40%, transparent);
  border-radius: 999px;
  background: color-mix(in srgb, var(--c) 10%, transparent);
  color: var(--c);
  font-size: var(--fs-12);
  font-weight: 600;
  cursor: help;
}
.llm-badge.is-on { --c: var(--brand-2); }
.llm-badge i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--c);
}
.lab-btn {
  border: 1px solid color-mix(in srgb, var(--risk) 45%, transparent);
}
.ask-grid {
  display: grid;
  flex: 1;
  grid-template-columns: 248px minmax(0, 1fr);
  gap: var(--gutter);
  min-height: 0;
}
@media (max-width: 1100px) {
  .ask-grid { grid-template-columns: 1fr; grid-template-rows: auto minmax(0, 1fr); }
  .ask-grid__side { max-height: 180px; }
}
.chat {
  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 0;
  border: 1px solid var(--line);
  border-radius: var(--radius-card);
  background: var(--bg-1);
  overflow: hidden;
}
.chat__scroll {
  position: relative;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  scroll-padding-top: 16px;
}
.chat__stream {
  display: flex;
  flex-direction: column;
  gap: 18px;
  max-width: 980px;
  margin: 0 auto;
  padding: 24px 28px 32px;
}
/* 用户气泡 */
.bubble {
  align-self: flex-end;
  max-width: min(78%, 680px);
  padding: 10px 16px;
  border-radius: var(--radius-card) var(--radius-card) 4px var(--radius-card);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-2, var(--bg-2)));
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  animation: rise var(--dur-3) var(--ease) both;
}
.bubble p {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--text-1);
}
@keyframes rise {
  from { opacity: 0; transform: translateY(8px); }
}
.fail {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-left: 46px;
  padding: 10px 14px;
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  border-radius: var(--radius-ctl);
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-sunken));
  color: var(--gap);
  font-size: var(--fs-12);
}
.fail span { flex: 1; color: var(--text-1); }
/* 欢迎区 */
.welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  max-width: 900px;
  margin: 0 auto;
  padding: 44px 28px 32px;
  text-align: center;
}
.welcome__orb {
  position: relative;
  display: grid;
  place-items: center;
  width: 90px;
  height: 90px;
  margin-bottom: 20px;
  border-radius: 50%;
}
.welcome__ring {
  position: absolute;
  border-radius: 50%;
  pointer-events: none;
}
.welcome__ring.is-outer {
  inset: -4px;
  border: 1px dashed var(--line-strong);
}
.welcome__ring.is-outer::before {
  content: '';
  position: absolute;
  top: -3px;
  left: 50%;
  width: 6px;
  height: 6px;
  margin-left: -3px;
  border-radius: 50%;
  background: var(--brand);
}
.welcome__ring.is-inner {
  inset: 6px;
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
}
.welcome__core {
  position: relative;
  z-index: 1;
  display: grid;
  place-items: center;
  width: 62px;
  height: 62px;
  border-radius: 50%;
  color: var(--brand);
  border: 1px solid color-mix(in srgb, var(--brand) 42%, var(--line));
  background: var(--surface-2, var(--surface));
  box-shadow: var(--specular-top);
}
.welcome__title {
  margin: 0;
  font-size: var(--fs-28);
  font-weight: 700;
  line-height: 1.3;
  color: var(--text-1);
}
.welcome__desc {
  max-width: 560px;
  margin: 10px 0 24px;
  color: var(--text-2);
}
.welcome__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(256px, 1fr));
  gap: 12px;
  width: 100%;
}
.ex-card {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 9px;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius-card);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--specular-top);
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
  overflow: hidden;
  animation: rise var(--dur-3) var(--ease) both;
  transition:
    border-color var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.ex-card:hover {
  border-color: color-mix(in srgb, var(--brand) 55%, var(--line-strong));
  background: var(--surface-2, var(--surface-hover));
  transform: translateY(-1px);
  box-shadow: var(--shadow-card);
}
.ex-card__head {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
}
.ex-card__idx {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 6px;
  border: 1px solid color-mix(in srgb, var(--brand) 38%, transparent);
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 12%, transparent));
  color: var(--brand);
  font-size: 11.5px;
  font-weight: 700;
  letter-spacing: 0.06em;
}
.ex-card__go {
  margin-left: auto;
  color: var(--brand);
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity var(--dur-2) var(--ease), transform var(--dur-2) var(--ease);
}
.ex-card:hover .ex-card__go {
  opacity: 1;
  transform: translateX(0);
}
.ex-card__q {
  font-size: var(--fs-14);
  line-height: 1.6;
}
.ex-card__note {
  margin-top: auto;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand-2) 28%, transparent);
  background: color-mix(in srgb, var(--brand-2) 12%, transparent);
  color: var(--brand-2);
  font-size: var(--fs-12);
}
.welcome__shield {
  display: inline-flex;
  flex-wrap: wrap;
  justify-content: center;
  align-items: center;
  gap: 6px 12px;
  margin-top: 28px;
  padding: 8px 16px 8px 12px;
  border: 1px solid color-mix(in srgb, var(--ok) 36%, var(--line));
  border-radius: var(--radius-ctl);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--specular-top);
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
  transition:
    border-color var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
}
.welcome__shield:hover {
  border-color: var(--ok);
  background: var(--surface-2, var(--surface-hover));
  color: var(--text-1);
  transform: translateY(-1px);
}
.welcome__shield-icon {
  position: relative;
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: color-mix(in srgb, var(--ok) 14%, transparent);
  color: var(--ok);
}
.welcome__shield-item {
  white-space: nowrap;
}
.welcome__shield-cta {
  padding-left: 10px;
  border-left: 1px solid color-mix(in srgb, var(--ok) 32%, var(--line));
  color: var(--ok);
  font-weight: 600;
  white-space: nowrap;
  transition: transform var(--dur-1) var(--ease);
}
.welcome__shield:hover .welcome__shield-cta {
  transform: translateX(2px);
}
/* 输入区 */
.composer {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 20px 16px;
  border-top: 1px solid var(--line);
  background: var(--surface-1, var(--bg-1));
}
.composer__bar {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.ctx-toggle {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 11px;
  border: 1px solid var(--line-strong);
  border-radius: 999px;
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.ctx-toggle i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--text-3);
  transition: background var(--dur-1) var(--ease);
}
.ctx-toggle:hover:not(:disabled) {
  color: var(--text-1);
  border-color: color-mix(in srgb, var(--gap) 55%, var(--line-strong));
}
.ctx-toggle.is-on {
  border-color: color-mix(in srgb, var(--gap) 65%, transparent);
  background: var(--gap-soft, color-mix(in srgb, var(--gap) 14%, var(--surface-sunken)));
  color: var(--gap);
  font-weight: 600;
}
.ctx-toggle.is-on i {
  background: var(--gap);
}
.ctx-toggle:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.composer__examples {
  display: flex;
  flex: 1;
  min-width: 0;
  align-items: center;
  gap: 8px;
  overflow-x: auto;
  padding-bottom: 2px;
  mask-image: linear-gradient(90deg, #000 92%, transparent);
}
.composer__label {
  flex-shrink: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.chip-q {
  flex-shrink: 0;
  max-width: 320px;
  height: 28px;
  padding: 0 12px;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: 999px;
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: var(--fs-12);
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease);
}
.chip-q:hover:not(:disabled) { color: var(--text-1); border-color: var(--brand); }
.chip-q:disabled { opacity: 0.5; cursor: not-allowed; }
.composer__box {
  display: flex;
  align-items: flex-end;
  gap: 10px;
}
.composer__input { flex: 1; }
.composer__input :deep(.n-input__textarea-el),
.composer__input :deep(.n-input__placeholder) {
  padding-right: 68px;
}
.composer__input :deep(.n-input__placeholder) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.send {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 40px;
  height: 40px;
  margin-bottom: 1px;
  border: 0;
  border-radius: var(--radius-ctl);
  background: var(--grad-brand);
  color: var(--text-on-brand);
  cursor: pointer;
  transition: transform var(--dur-1) var(--ease), filter var(--dur-1) var(--ease), opacity var(--dur-1) var(--ease);
}
.send:hover:not(:disabled) { filter: brightness(1.08); }
.send:active:not(:disabled) { transform: scale(0.94); }
.send:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}
.lab-head {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--text-1);
}
.lab-head svg { color: var(--risk); }

/* ========== Round 4: Obsidian Ask Stage Overrides ========== */
html[data-theme='obsidian'] .chat {
  background: var(--surface-1);
}
html[data-theme='obsidian'] .ex-card,
html[data-theme='obsidian'] .welcome__shield {
  background: var(--surface-2);
}
html[data-theme='obsidian'] .ex-card:hover,
html[data-theme='obsidian'] .welcome__shield:hover {
  background: var(--surface-hover);
}
html[data-theme='obsidian'] .send {
  background: var(--brand);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.28);
}
</style>
