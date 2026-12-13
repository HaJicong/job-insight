<script setup lang="ts">
/**
 * 助手回答卡：路由角标（大模型 / 意图匹配 / 拒答）+ 耗时、打字机结论、可折叠 SQL、自动图表、追问建议。
 * 拒答时换成红色「拦截」样式：给出原因与可以这样问的建议。
 * Props：item（ChatItem）、busy（正在提问时禁用追问芯片）
 * 事件：ask(question)；ready（新回答打字结束、SQL 与图表展开时，用于滚动定位）
 */
import { computed, ref, watch } from 'vue';
import { NTooltip } from 'naive-ui';
import { Bot, CornerDownRight, ShieldAlert, ShieldCheck, Sparkles, Timer, Waypoints } from 'lucide-vue-next';
import SqlBlock from './SqlBlock.vue';
import ResultView from './ResultView.vue';
import TypewriterText from './TypewriterText.vue';
import { formatElapsed, routeMeta, type ChatItem } from '../chat';

const props = withDefaults(defineProps<{ item: ChatItem; busy?: boolean }>(), { busy: false });
const emit = defineEmits<{ ask: [question: string]; ready: []; 'open-lab': [] }>();

const rejected = computed(() => props.item.route === 'reject');
const meta = computed(() => (props.item.route ? routeMeta[props.item.route] : null));
const routeIcon = computed(() => (props.item.route === 'llm' ? Sparkles : props.item.route === 'reject' ? ShieldAlert : Waypoints));
/** 打字结束后再展开 SQL、图表与追问（拒答卡没有打字过程） */
const typed = ref(!props.item.fresh || props.item.route === 'reject');
watch(typed, (v) => v && props.item.fresh && emit('ready'));
const hasRows = computed(() => (props.item.columns?.length ?? 0) > 0 && (props.item.rows?.length ?? 0) > 0);
const reason = computed(() => (props.item.rejectReason || props.item.content || '').replace(/。$/, ''));
</script>

<template>
  <article class="answer" :class="{ 'is-reject': rejected, 'is-fresh': item.fresh }">
    <span class="answer__avatar" aria-hidden="true">
      <ShieldAlert v-if="rejected" :size="18" />
      <Bot v-else :size="18" />
    </span>

    <div class="answer__card">
      <header class="answer__head">
        <span class="answer__who">问数助手</span>
        <n-tooltip v-if="meta" placement="top" :style="{ maxWidth: '300px' }">
          <template #trigger>
            <span class="route" :data-tone="meta.tone" tabindex="0">
              <component :is="routeIcon" :size="12" />
              {{ meta.label }}
            </span>
          </template>
          {{ meta.hint }}
        </n-tooltip>
        <button
          v-if="!rejected && item.sql"
          type="button"
          class="guard-pill"
          title="点击打开 SQL 安全实验室检视五层防线"
          @click="emit('open-lab')"
        >
          <ShieldCheck :size="12" />
          <span>AST 五层护栏通过 · 只读视图</span>
        </button>
        <span v-if="item.elapsedMs != null" class="answer__time num"><Timer :size="12" />{{ formatElapsed(item.elapsedMs) }}</span>
      </header>

      <!-- 拒答：拦截样式 -->
      <template v-if="rejected">
        <div class="reject">
          <div class="reject__stamp" aria-hidden="true">BLOCKED</div>
          <p class="reject__title">已拦截，未执行任何查询</p>
          <p class="reject__reason">{{ reason }}</p>
          <p class="reject__note">问数助手只做招聘数据的只读统计：只能查 4 个语义视图，不能改数据、读系统库或底表。</p>
        </div>
      </template>

      <template v-else>
        <TypewriterText class="answer__text" :text="item.content" :animate="item.fresh" @done="typed = true" />
        <div v-if="typed" class="answer__extra">
          <SqlBlock v-if="item.sql" :sql="item.sql" :default-open="item.fresh" />
          <ResultView v-if="hasRows" :columns="item.columns!" :rows="item.rows!" :chart="item.chart" :animate="item.fresh" />
        </div>
      </template>

      <footer v-if="item.suggestions?.length && typed" class="answer__suggest">
        <span class="answer__suggest-label">{{ rejected ? '可以这样问' : '继续追问' }}</span>
        <button
          v-for="(s, i) in item.suggestions.slice(0, 3)"
          :key="s"
          type="button"
          class="suggest"
          :style="{ animationDelay: `${i * 60}ms` }"
          :disabled="busy"
          @click="emit('ask', s)"
        >
          <CornerDownRight :size="12" />{{ s }}
        </button>
      </footer>
    </div>
  </article>
</template>

<style scoped>
.answer {
  --tone: var(--brand);
  display: flex;
  gap: 12px;
  align-items: flex-start;
  max-width: 100%;
}
.answer.is-reject { --tone: var(--risk); }
.answer__avatar {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--tone) 38%, transparent), 0 0 18px color-mix(in srgb, var(--tone) 25%, transparent);
}
.answer__card {
  position: relative;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 18px 16px;
  border: 1px solid var(--line);
  border-radius: 4px var(--radius-card) var(--radius-card) var(--radius-card);
  background: var(--surface);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
  box-shadow: var(--shadow-card);
}
.answer.is-fresh .answer__card { animation: card-in var(--dur-3) var(--ease) both; }
@keyframes card-in {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
}
.answer.is-reject .answer__card {
  border-color: color-mix(in srgb, var(--risk) 45%, transparent);
  background:
    repeating-linear-gradient(135deg, color-mix(in srgb, var(--risk) 6%, transparent) 0 10px, transparent 10px 20px),
    var(--surface);
  box-shadow: var(--shadow-card), 0 0 32px -10px color-mix(in srgb, var(--risk) 55%, transparent);
}
.answer.is-reject.is-fresh .answer__card { animation: card-in var(--dur-3) var(--ease) both, shake 420ms var(--ease) 260ms; }
@keyframes shake {
  20%, 60% { transform: translateX(-4px); }
  40%, 80% { transform: translateX(4px); }
}
.answer__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.answer__who {
  font-weight: 600;
  color: var(--text-2);
}
.route {
  --c: var(--brand);
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--c) 45%, transparent);
  background: color-mix(in srgb, var(--c) 12%, transparent);
  color: var(--c);
  font-weight: 600;
  cursor: help;
}
.route[data-tone='violet'] { --c: var(--brand-2); }
.route[data-tone='risk'] { --c: var(--risk); }
.guard-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid rgba(61, 220, 151, 0.45);
  background: rgba(61, 220, 151, 0.11);
  color: var(--ok);
  font-size: 11px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.18s;
}
.guard-pill:hover {
  border-color: var(--ok);
  box-shadow: 0 0 14px rgba(61, 220, 151, 0.35);
}
.answer__time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
}
.answer__text {
  font-size: var(--fs-14);
  line-height: 1.8;
  color: var(--text-1);
}
.answer__extra {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.answer.is-fresh .answer__extra { animation: card-in var(--dur-3) var(--ease) both; }
.answer__suggest {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
}
.answer__suggest-label {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.suggest {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  padding: 5px 12px;
  border: 1px solid color-mix(in srgb, var(--brand) 30%, transparent);
  border-radius: 999px;
  background: color-mix(in srgb, var(--brand) 7%, transparent);
  color: var(--text-1);
  font-size: var(--fs-12);
  text-align: left;
  cursor: pointer;
  animation: card-in var(--dur-3) var(--ease) both;
  transition: border-color var(--dur-1) var(--ease), box-shadow var(--dur-1) var(--ease), transform var(--dur-1) var(--ease);
}
.suggest svg { flex-shrink: 0; color: var(--brand); }
.suggest:hover:not(:disabled) {
  border-color: var(--brand);
  box-shadow: 0 0 16px color-mix(in srgb, var(--brand) 30%, transparent);
}
.suggest:active:not(:disabled) { transform: scale(0.98); }
.suggest:disabled { opacity: 0.5; cursor: not-allowed; }
/* 拒答块 */
.reject {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 2px 0;
}
.reject__stamp {
  position: absolute;
  top: -6px;
  right: 0;
  padding: 2px 10px;
  border: 2px solid var(--risk);
  border-radius: 6px;
  color: var(--risk);
  font-family: var(--font-num-cond);
  font-size: var(--fs-16);
  font-weight: 700;
  letter-spacing: 0.2em;
  transform: rotate(-8deg);
  opacity: 0.85;
  text-shadow: 0 0 12px color-mix(in srgb, var(--risk) 60%, transparent);
}
.answer.is-fresh .reject__stamp { animation: stamp 480ms var(--ease-out-expo) 120ms both; }
@keyframes stamp {
  from {
    opacity: 0;
    transform: rotate(-8deg) scale(2.2);
  }
}
.reject__title {
  margin: 0;
  padding-right: 120px;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.reject__reason {
  margin: 0;
  padding: 8px 12px;
  border-left: 3px solid var(--risk);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
  background: color-mix(in srgb, var(--risk) 10%, transparent);
  color: var(--text-1);
}
.reject__note {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
</style>
