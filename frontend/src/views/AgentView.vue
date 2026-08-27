<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from 'vue';
import type { RouteLocationRaw } from 'vue-router';
import { useRouter } from 'vue-router';
import { ArrowRight, BarChart3, Bot, CornerDownLeft, Database, GitCompareArrows, Lightbulb, Network, Send, ShieldCheck, Sparkles, UserRound } from 'lucide-vue-next';
import { useMessage } from 'naive-ui';
import { sendAgentMessage } from '@/api/agent';
import { getOverview } from '@/api/dashboard';
import PageHeader from '@/components/common/PageHeader.vue';
import DataStreamRibbon from '@/components/effects/DataStreamRibbon.vue';
import GlowBorderCard from '@/components/effects/GlowBorderCard.vue';
import type { AgentChartTarget, ChatMessage } from '@/types';

const message = useMessage();
const router = useRouter();
const loading = ref(false);
const question = ref('');
const sessionId = ref<number | null>(null);
const scrollRef = ref<HTMLElement | null>(null);
let scrollRequestId = 0;

const prompts = [
  { label: '城市机会', question: '哪个城市 AI 岗位最多？', intent: 'city', icon: BarChart3 },
  { label: '技能画像', question: '大模型岗位常见技能有哪些？', intent: 'skills', icon: Sparkles },
  { label: '数据质量', question: '当前数据质量怎么样，有哪些缺失或异常？', intent: 'data_quality', icon: ShieldCheck },
  { label: '对比分析', question: '对比北京、上海、深圳的 AI 岗位机会和薪资。', intent: 'compare', icon: GitCompareArrows },
  { label: '应届友好', question: '应届生适合投哪些技术方向？', intent: 'fresh_graduate', icon: UserRound },
  { label: '关键结论', question: '帮我总结当前数据的关键结论。', intent: 'overview', icon: Lightbulb },
];

const agentStreamItems: { label: string; value: string | number; tone: 'emerald' | 'amber' | 'slate' }[] = [
  { label: 'Intent', value: '固定意图', tone: 'emerald' },
  { label: 'Metrics', value: 'Spark 指标', tone: 'amber' },
  { label: 'Citations', value: '引用指标', tone: 'slate' },
  { label: 'Chart Route', value: '推荐图表', tone: 'emerald' },
  { label: 'Safety', value: '只读问答', tone: 'amber' },
];

const intentLabels: Record<string, string> = {
  overview: '总览洞察',
  city: '城市分析',
  skills: '技能画像',
  skill_cooccurrence: '技能共现',
  data_quality: '数据质量',
  compare: '对比分析',
  fresh_graduate: '应届友好',
  education_salary: '学历薪资',
};

interface UiChartTarget {
  label: string;
  route: RouteLocationRaw;
  icon: typeof BarChart3;
}

function toRouteLocation(target: AgentChartTarget): RouteLocationRaw {
  const query: Record<string, string> = {};
  Object.entries(target.filters || {}).forEach(([key, value]) => {
    if (value !== null && value !== undefined && value !== '') {
      query[key] = Array.isArray(value) ? value.map(String).join(',') : String(value);
    }
  });
  if (target.tab) query.tab = target.tab;
  return Object.keys(query).length ? { path: target.route, query } : target.route;
}

function getChartTarget(item: ChatMessage): UiChartTarget | null {
  if (item.chartTarget) {
    const route = toRouteLocation(item.chartTarget);
    const routePath = item.chartTarget.route;
    const tab = item.chartTarget.tab || '';
    const icon = routePath === '/quality'
      ? ShieldCheck
      : routePath === '/compare'
        ? GitCompareArrows
        : routePath === '/jobs'
          ? Database
          : routePath === '/analysis' && tab === 'skills'
            ? Network
            : BarChart3;
    return {
      label: item.chartTarget.label || '查看推荐图表',
      route,
      icon,
    };
  }

  const intent = item.intent || '';
  const suggestion = item.chartSuggestion || '';
  const text = `${intent} ${suggestion}`.toLowerCase();

  if (text.includes('data_quality') || suggestion.includes('质量')) {
    return { label: '查看数据质量中心', route: '/quality', icon: ShieldCheck };
  }
  if (text.includes('compare') || suggestion.includes('对比')) {
    return { label: '查看对比分析', route: '/compare', icon: GitCompareArrows };
  }
  if (text.includes('skill_cooccurrence') || suggestion.includes('共现')) {
    return { label: '查看技能共现图', route: { name: 'analysis', query: { tab: 'skills' } }, icon: Network };
  }
  if (text.includes('skill') || suggestion.includes('技能')) {
    return { label: '查看技能画像', route: { name: 'analysis', query: { tab: 'skills' } }, icon: Sparkles };
  }
  if (text.includes('city') || suggestion.includes('城市')) {
    return { label: '查看城市分析', route: { name: 'analysis', query: { tab: 'city' } }, icon: BarChart3 };
  }
  if (suggestion) {
    return { label: '查看推荐图表', route: '/analysis', icon: BarChart3 };
  }
  return null;
}

function intentLabel(intent?: string) {
  if (!intent) return '指标问答';
  return intentLabels[intent] || intent.replace(/_/g, ' ');
}

async function openChartTarget(item: ChatMessage) {
  const target = getChartTarget(item);
  if (!target) return;
  await router.push(target.route);
}

const messages = ref<ChatMessage[]>([
  {
    id: 1,
    role: 'assistant',
    content: '你好，我是智岗洞察助手。你可以问我城市机会、岗位薪资、技能画像、学历经验差异或应届生投递方向。',
    createdAt: new Date().toISOString(),
    chartSuggestion: '技能画像分析',
    chartTarget: { route: '/analysis', tab: 'skills', label: '查看技能画像' },
    intent: 'overview',
    dataAvailable: true,
  },
]);

async function loadOpeningMetrics() {
  try {
    const data = await getOverview();
    const opening = messages.value[0];
    if (opening?.role === 'assistant') {
      opening.citedMetrics = [
        { label: '总岗位数', value: data.totalRows.toLocaleString('zh-CN'), source: 'analysis_run_summary' },
        { label: '薪资有效记录', value: data.salaryRecordCount.toLocaleString('zh-CN'), source: 'analysis_run_summary' },
        { label: 'AI 岗位数', value: data.aiRelatedCount.toLocaleString('zh-CN'), source: 'analysis_run_summary' },
      ];
    }
  } catch {
    // The next real chat request still reports the API error; the opening card can stay without metrics.
  }
}

function nextFrame() {
  return new Promise<void>((resolve) => window.requestAnimationFrame(() => resolve()));
}

async function scrollToBottom(behavior: ScrollBehavior = 'smooth') {
  const requestId = ++scrollRequestId;
  await nextTick();
  await nextFrame();
  await nextFrame();
  if (requestId !== scrollRequestId) return;
  const scrollEl = scrollRef.value;
  if (!scrollEl) return;
  const targetTop = Math.max(scrollEl.scrollHeight - scrollEl.clientHeight, 0);
  scrollEl.scrollTo({ top: targetTop, behavior });
  if (behavior === 'auto') {
    scrollEl.scrollTop = targetTop;
  }
}

async function ask(text = question.value) {
  const content = text.trim();
  if (!content || loading.value) return;

  question.value = '';
  messages.value.push({ id: Date.now(), role: 'user', content, createdAt: new Date().toISOString() });

  loading.value = true;
  await scrollToBottom();
  try {
    const result = await sendAgentMessage({ question: content, sessionId: sessionId.value });
    sessionId.value = result.sessionId;
    messages.value.push({
      id: Date.now() + 1,
      role: 'assistant',
      content: result.answer,
      createdAt: new Date().toISOString(),
      citedMetrics: result.citedMetrics,
      chartSuggestion: result.chartSuggestion,
      chartTarget: result.chartTarget,
      intent: result.intent,
      dataAvailable: result.dataAvailable,
    });
  } catch (error) {
    message.error(error instanceof Error ? error.message : '智能问答暂时不可用');
  } finally {
    loading.value = false;
    await scrollToBottom();
  }
}

watch(
  () => [messages.value.length, loading.value],
  () => {
    void scrollToBottom();
  },
  { flush: 'post' },
);

onMounted(() => {
  void loadOpeningMetrics();
  void scrollToBottom('auto');
});
</script>

<template>
  <div>
    <PageHeader title="智能问答" subtitle="基于岗位指标表进行可控问答，回答中展示引用指标、数据来源与推荐查看图表。" />

    <div class="mb-5">
      <DataStreamRibbon dense :items="agentStreamItems" />
    </div>

    <section class="grid min-w-0 grid-cols-1 items-stretch gap-5 xl:grid-cols-[320px_minmax(0,1fr)]">
      <GlowBorderCard class="h-full" tone="amber" :active="false">
      <aside class="agent-chat-panel glass-panel flex h-full min-w-0 flex-col rounded-lg p-5">
        <div class="mb-5 flex items-center gap-3">
          <div class="grid h-11 w-11 place-items-center rounded-lg bg-amber-100/12 text-amber-100 ring-1 ring-amber-100/20">
            <Sparkles :size="22" />
          </div>
          <div>
            <h2 class="text-base font-semibold text-primary">预设问题</h2>
            <p class="text-xs text-muted">点击即可发送</p>
          </div>
        </div>
        <div class="agent-prompt-list thin-scrollbar grid min-h-0 flex-1 grid-cols-1 gap-2 overflow-y-auto pr-1 sm:grid-cols-2 xl:grid-cols-1">
          <button
            v-for="item in prompts"
            :key="item.question"
            class="group w-full rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] px-4 py-2 text-left transition hover:border-emerald-100/30 hover:text-primary"
            @click="ask(item.question)"
          >
            <span class="mb-2 flex items-center justify-between gap-3">
              <span class="flex items-center gap-2 text-xs font-medium text-emerald-100">
                <component :is="item.icon" :size="14" />
                {{ item.label }}
              </span>
              <ArrowRight :size="14" class="text-muted opacity-0 transition group-hover:translate-x-1 group-hover:opacity-100" />
            </span>
            <span class="block text-sm leading-6 text-secondary">{{ item.question }}</span>
          </button>
        </div>

      </aside>
      </GlowBorderCard>

      <GlowBorderCard class="h-full" tone="emerald" :active="false">
      <section class="agent-chat-panel glass-panel flex h-full min-h-[560px] min-w-0 flex-col overflow-hidden rounded-lg">
        <div class="border-b border-[var(--line)] p-5">
          <div class="flex items-center gap-3">
            <div class="grid h-10 w-10 place-items-center rounded-lg bg-emerald-100/12 text-emerald-100">
              <Bot :size="22" />
            </div>
            <div>
              <h2 class="text-base font-semibold text-primary">岗位洞察助手</h2>
              <p class="text-xs text-muted">支持城市、技能、学历、经验、应届机会等问题</p>
            </div>
          </div>
        </div>

        <div ref="scrollRef" class="thin-scrollbar min-h-0 flex-1 space-y-5 overflow-y-auto p-6">
          <div v-for="item in messages" :key="item.id" class="flex gap-3" :class="{ 'justify-end': item.role === 'user' }">
            <div v-if="item.role === 'assistant'" class="grid h-9 w-9 shrink-0 place-items-center rounded-lg bg-emerald-100/12 text-emerald-100">
              <Bot :size="19" />
            </div>
            <div class="max-w-[92%] rounded-lg border p-4 xl:max-w-[76%]" :class="item.role === 'user' ? 'border-emerald-100/25 bg-emerald-100/12 text-emerald-50' : 'border-[var(--line)] bg-[var(--panel-soft)] text-secondary'">
              <div v-if="item.role === 'assistant'" class="mb-3 flex flex-wrap items-center gap-2">
                <span class="rounded-full border border-emerald-100/20 bg-emerald-100/10 px-2.5 py-1 text-xs font-medium text-emerald-100">{{ intentLabel(item.intent) }}</span>
                <span v-if="item.dataAvailable !== undefined" class="rounded-full border px-2.5 py-1 text-xs" :class="item.dataAvailable ? 'border-emerald-100/20 bg-emerald-100/10 text-emerald-100' : 'border-amber-100/20 bg-amber-100/10 text-amber-100'">
                  {{ item.dataAvailable ? '指标可用' : '数据不足' }}
                </span>
              </div>
              <p class="whitespace-pre-wrap text-sm leading-7">{{ item.content }}</p>
              <div v-if="item.citedMetrics?.length" class="mt-4 grid grid-cols-1 gap-2 sm:grid-cols-2 2xl:grid-cols-3">
                <div v-for="metric in item.citedMetrics" :key="metric.label" class="metric-highlight min-w-0 rounded-lg bg-black/10 p-3">
                  <p class="truncate text-xs text-muted">{{ metric.label }}</p>
                  <p class="mt-1 break-words text-lg font-semibold text-primary">{{ metric.value }}</p>
                  <p class="mt-1 truncate text-xs text-muted">{{ metric.source }}</p>
                </div>
              </div>
              <div v-if="item.chartSuggestion || getChartTarget(item)" class="mt-3 flex flex-wrap items-center gap-2 rounded-lg border border-amber-100/15 bg-amber-100/8 px-3 py-2 text-xs text-amber-100">
                <Lightbulb :size="14" />
                <span class="min-w-0 flex-1 truncate">推荐查看：{{ item.chartSuggestion || getChartTarget(item)?.label }}</span>
                <button v-if="getChartTarget(item)" class="inline-flex shrink-0 items-center gap-1 rounded-md border border-amber-100/20 bg-amber-100/10 px-2.5 py-1 font-medium transition hover:bg-amber-100/16" @click="openChartTarget(item)">
                  <component :is="getChartTarget(item)?.icon" :size="13" />
                  {{ getChartTarget(item)?.label }}
                </button>
              </div>
            </div>
            <div v-if="item.role === 'user'" class="grid h-9 w-9 shrink-0 place-items-center rounded-lg bg-amber-100/12 text-amber-100">
              <UserRound :size="19" />
            </div>
          </div>

          <div v-if="loading" class="flex gap-3">
            <div class="grid h-9 w-9 shrink-0 place-items-center rounded-lg bg-emerald-100/12 text-emerald-100">
              <Bot :size="19" />
            </div>
            <div class="rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] px-4 py-3">
              <div class="flex items-center gap-2 text-sm text-muted">
                <span class="h-2 w-2 animate-bounce rounded-full bg-emerald-200"></span>
                <span class="h-2 w-2 animate-bounce rounded-full bg-amber-200 [animation-delay:120ms]"></span>
                <span class="h-2 w-2 animate-bounce rounded-full bg-emerald-300 [animation-delay:240ms]"></span>
                正在查询指标并生成回答
              </div>
            </div>
          </div>
        </div>

        <div class="border-t border-[var(--line)] p-5">
          <div class="agent-input-shell rounded-lg border border-[var(--line)] bg-[var(--panel-strong)] p-2 shadow-[0_16px_44px_rgba(15,23,42,0.08)]">
            <div class="flex gap-3">
              <n-input
                v-model:value="question"
                size="large"
                type="textarea"
                :autosize="{ minRows: 1, maxRows: 3 }"
                placeholder="输入你想了解的岗位趋势、城市薪资或技能需求"
                @keydown.enter.exact.prevent="ask()"
              />
              <n-button class="!h-auto !px-5" type="primary" :loading="loading" :disabled="!question.trim()" @click="ask()">
                <template #icon>
                  <Send :size="18" />
                </template>
                发送
              </n-button>
            </div>
          </div>
          <p class="mt-2 flex items-center gap-1.5 text-xs text-muted">
            <CornerDownLeft :size="13" />
            Enter 发送，Shift + Enter 换行
          </p>
        </div>
      </section>
      </GlowBorderCard>
    </section>
  </div>
</template>

<style scoped>
@property --agent-input-angle {
  syntax: "<angle>";
  inherits: false;
  initial-value: 0deg;
}

.agent-chat-panel {
  height: clamp(560px, calc(100vh - 160px), 760px);
}

.agent-prompt-list {
  align-content: start;
}

.agent-input-shell {
  position: relative;
  isolation: isolate;
  overflow: visible;
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
}

.agent-input-shell::before,
.agent-input-shell::after {
  content: "";
  position: absolute;
  pointer-events: none;
  opacity: 0;
  transition: opacity 0.2s ease;
}

.agent-input-shell::before {
  inset: -3px;
  z-index: -2;
  border-radius: 14px;
  background: conic-gradient(
    from var(--agent-input-angle, 0deg),
    rgba(129, 140, 248, 0.38),
    rgba(34, 211, 238, 0.34),
    rgba(52, 211, 153, 0.32),
    rgba(251, 191, 36, 0.3),
    rgba(244, 114, 182, 0.34),
    rgba(129, 140, 248, 0.38)
  );
  filter: blur(5px);
}

.agent-input-shell::after {
  inset: -1px;
  z-index: -1;
  border-radius: 13px;
  padding: 1px;
  background: conic-gradient(
    from var(--agent-input-angle, 0deg),
    rgba(129, 140, 248, 0.88),
    rgba(34, 211, 238, 0.86),
    rgba(52, 211, 153, 0.78),
    rgba(251, 191, 36, 0.76),
    rgba(244, 114, 182, 0.84),
    rgba(129, 140, 248, 0.88)
  );
  -webkit-mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
  -webkit-mask-composite: xor;
  mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
  mask-composite: exclude;
}

.agent-input-shell:focus-within {
  border-color: transparent;
  box-shadow: 0 10px 28px rgba(34, 211, 238, 0.08), 0 0 0 1px rgba(248, 250, 252, 0.06);
}

.agent-input-shell:focus-within::before {
  opacity: 0.38;
  animation: agent-input-spin 3.6s linear infinite;
}

.agent-input-shell:focus-within::after {
  opacity: 0.82;
  animation: agent-input-spin 3.6s linear infinite;
}

.agent-input-shell > * {
  position: relative;
  z-index: 1;
}

@keyframes agent-input-spin {
  to {
    --agent-input-angle: 360deg;
  }
}

@media (max-width: 1279px) {
  .agent-chat-panel {
    height: min(82vh, 760px);
  }
}
</style>
