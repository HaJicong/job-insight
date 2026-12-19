<script setup lang="ts">
/**
 * 助手回答卡：路由角标（大模型 / 意图匹配 / 拒答）+ 耗时、打字机结论、可折叠 SQL、自动图表、追问建议。
 * 拒答时换成红色「拦截」样式：给出原因与可以这样问的建议。
 * Props：item（ChatItem）、busy（正在提问时禁用追问芯片）
 * 事件：ask(question)；ready（新回答打字结束、SQL 与图表展开时，用于滚动定位）
 */
import { computed, ref, watch } from 'vue';
import { RouterLink } from 'vue-router';
import { NTooltip } from 'naive-ui';
import { Bot, Check, CornerDownRight, Link2, ShieldAlert, ShieldCheck, SlidersHorizontal, Sparkles, Timer, UserCheck, Waypoints } from 'lucide-vue-next';
import type { AgentDrilldown } from '@/api/types';
import SqlBlock from './SqlBlock.vue';
import ResultView from './ResultView.vue';
import TypewriterText from './TypewriterText.vue';
import { formatElapsed, routeMeta, type ChatItem } from '../chat';

const props = withDefaults(defineProps<{ item: ChatItem; busy?: boolean }>(), { busy: false });
const emit = defineEmits<{
  ask: [question: string];
  ready: [];
  'open-lab': [];
  drill: [payload: { drilldown: AgentDrilldown; row: unknown[] }];
}>();

const rejected = computed(() => props.item.route === 'reject');
const meta = computed(() => (props.item.route ? routeMeta[props.item.route] : null));
const routeIcon = computed(() => {
  if (props.item.route === 'llm') return Sparkles;
  if (props.item.route === 'slot') return SlidersHorizontal;
  if (props.item.route === 'reject') return ShieldAlert;
  return Waypoints;
});
/** 打字结束后再展开 SQL、图表与追问（拒答卡没有打字过程） */
const typed = ref(!props.item.fresh || props.item.route === 'reject');
watch(typed, (v) => v && props.item.fresh && emit('ready'));
const hasRows = computed(() => (props.item.columns?.length ?? 0) > 0 && (props.item.rows?.length ?? 0) > 0);
const reason = computed(() => (props.item.rejectReason || props.item.content || '').replace(/。$/, ''));

function onResultDrill(idx: number) {
  const d = props.item.drilldown;
  const row = props.item.rows?.[idx];
  if (d && row) emit('drill', { drilldown: d, row });
}

const emergingLabelMap: Record<string, string> = {
  llm_app: '大模型应用',
  ai_tool: 'AI 工具',
  ai_core: 'AI 核心',
  bigdata_base: '大数据基础',
};

function formatSalaryMin(v: number): string {
  if (v >= 1000) return v % 1000 === 0 ? `${v / 1000}k` : `${(v / 1000).toFixed(1)}k`;
  return `${v}元`;
}

const slotChips = computed<{ key: string; label: string; value?: string; accent?: 'brand' | 'ok' | 'gap' }[]>(() => {
  const s = props.item.matchedSlots;
  if (!s || typeof s !== 'object') return [];
  const list: { key: string; label: string; value?: string; accent?: 'brand' | 'ok' | 'gap' }[] = [];
  const asArr = (v: unknown): string[] => (Array.isArray(v) ? v.map(String).filter(Boolean) : []);

  const cities = asArr(s.cities);
  if (cities.length) list.push({ key: 'cities', label: '城市', value: cities.join(' / '), accent: 'brand' });

  const tiers = asArr(s.tiers);
  if (tiers.length) list.push({ key: 'tiers', label: '城市档', value: tiers.join(' / ') });

  const cat =
    typeof s.categoryCn === 'string' && s.categoryCn
      ? s.categoryCn
      : typeof s.category === 'string' && s.category
        ? s.category
        : '';
  if (cat) list.push({ key: 'category', label: '赛道', value: cat, accent: 'brand' });

  const skills = asArr(s.skills);
  if (skills.length) list.push({ key: 'skills', label: '技能', value: skills.join(' + '), accent: 'ok' });

  const edus = asArr(s.educations);
  if (edus.length) list.push({ key: 'educations', label: '学历', value: edus.join(' / ') });

  if (s.fresh === true) list.push({ key: 'fresh', label: '仅应届', accent: 'ok' });

  if (typeof s.salaryMin === 'number' && Number.isFinite(s.salaryMin) && s.salaryMin > 0) {
    list.push({ key: 'salaryMin', label: `起薪 ≥ ${formatSalaryMin(s.salaryMin)}`, accent: 'gap' });
  }

  if (typeof s.topN === 'number' && Number.isFinite(s.topN) && s.topN > 0) {
    list.push({ key: 'topN', label: `Top ${s.topN}` });
  }

  if (typeof s.emergingGroup === 'string' && s.emergingGroup) {
    list.push({ key: 'emergingGroup', label: '新兴组', value: emergingLabelMap[s.emergingGroup] ?? s.emergingGroup, accent: 'brand' });
  }

  if (s.aiRelated === true) list.push({ key: 'aiRelated', label: 'AI 相关', accent: 'brand' });

  return list;
});

const insight = computed(() => (!rejected.value ? props.item.personalInsight ?? null : null));
const insightMeta = computed(() => {
  const ins = insight.value;
  if (!ins?.hasProfile) return '';
  const parts: string[] = [];
  if (typeof ins.ownedCount === 'number') parts.push(`已登记 ${ins.ownedCount} 项技能`);
  if (ins.educationLevel) parts.push(ins.educationLevel);
  return parts.join(' · ');
});
const insightItems = computed(() => {
  const ins = insight.value;
  if (!ins?.hasProfile || !ins.items?.length) return [];
  return ins.dim === 'skill' ? ins.items.slice(0, 6) : ins.items.slice(0, 4);
});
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
        <span v-if="item.contextUsed" class="ctx-pill" title="已自动衔接同会话上一轮查询条件">
          <Link2 :size="11" />
          已衔接上文
        </span>
        <div v-if="(!rejected && item.sql) || item.elapsedMs != null" class="answer__right">
          <button
            v-if="!rejected && item.sql"
            type="button"
            class="guard-pill"
            title="AST 五层护栏通过 · 只读视图"
            @click="emit('open-lab')"
          >
            <ShieldCheck :size="12" />
            <span>只读校验通过</span>
          </button>
          <span v-if="item.elapsedMs != null" class="answer__time num"><Timer :size="12" />{{ formatElapsed(item.elapsedMs) }}</span>
        </div>
      </header>

      <div v-if="!rejected && slotChips.length" class="slot-bar" aria-label="已识别查询槽位">
        <span v-for="c in slotChips" :key="c.key" class="slot-chip" :data-accent="c.accent">
          <template v-if="c.value">
            <span class="slot-chip__k">{{ c.label }}:</span>
            <b class="slot-chip__v">{{ c.value }}</b>
          </template>
          <b v-else class="slot-chip__v">{{ c.label }}</b>
        </span>
      </div>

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
          <section
            v-if="insight"
            class="insight-strip"
            :class="{ 'is-empty': !insight.hasProfile }"
            aria-label="结合你的技能档案"
          >
            <header class="insight-strip__head">
              <span class="insight-strip__title">
                <UserCheck :size="13" />
                <span>结合你的技能档案</span>
              </span>
              <span v-if="insight.hasProfile && insightMeta" class="insight-strip__meta num">{{ insightMeta }}</span>
              <RouterLink v-else-if="!insight.hasProfile" to="/app/check" class="insight-strip__link">去建档 →</RouterLink>
            </header>
            <p v-if="insight.summary" class="insight-strip__summary">{{ insight.summary }}</p>
            <div v-if="insight.hasProfile && insightItems.length" class="insight-strip__chips">
              <template v-if="insight.dim === 'skill'">
                <span
                  v-for="(it, idx) in insightItems"
                  :key="it.skillId || `${it.label}-${idx}`"
                  class="insight-chip is-skill"
                  :class="it.owned ? 'is-owned' : 'is-missing'"
                >
                  <Check v-if="it.owned" :size="11" :stroke-width="2.6" />
                  <i v-else class="insight-chip__dot" />
                  <span>{{ it.label }}</span>
                </span>
              </template>
              <template v-else-if="insight.dim === 'city' || insight.dim === 'category' || insight.dim === 'tier'">
                <span
                  v-for="(it, idx) in insightItems"
                  :key="`${it.label}-${idx}`"
                  class="insight-chip is-scope"
                >
                  <b class="insight-chip__label">{{ it.label }}</b>
                  <span class="insight-chip__ratio num">可投 <b>{{ it.eligibleJobs ?? 0 }}</b>/{{ it.totalJobs ?? 0 }}</span>
                  <span
                    v-if="it.topGapSkill && (it.topGapUnlock ?? 0) > 0"
                    class="insight-chip__unlock num"
                    :title="`补齐 ${it.topGapSkill} 可多解锁 ${it.topGapUnlock} 个可投岗位`"
                  >+{{ it.topGapUnlock }} ({{ it.topGapSkill }})</span>
                </span>
              </template>
            </div>
          </section>
          <SqlBlock v-if="item.sql" :sql="item.sql" :default-open="item.fresh" />
          <ResultView
            v-if="hasRows"
            :columns="item.columns!"
            :rows="item.rows!"
            :chart="item.chart"
            :drilldown="item.drilldown ?? null"
            :animate="item.fresh"
            @drill="onResultDrill"
          />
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
  border: 1px solid color-mix(in srgb, var(--tone) 36%, var(--line));
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 12%, var(--surface-sunken));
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
  background: var(--surface-1, var(--surface));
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
  border-color: color-mix(in srgb, var(--risk) 48%, transparent);
  background:
    repeating-linear-gradient(135deg, color-mix(in srgb, var(--risk) 5%, transparent) 0 10px, transparent 10px 20px),
    var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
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
.route[data-tone='ok'] { --c: var(--ok); }
.route[data-tone='risk'] { --c: var(--risk); }
.ctx-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 38%, transparent);
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 12%, transparent));
  color: var(--brand);
  font-size: 11px;
  font-weight: 600;
}
.guard-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 42%, transparent);
  background: color-mix(in srgb, var(--ok) 10%, transparent);
  color: var(--ok);
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.guard-pill:hover {
  border-color: var(--ok);
  background: color-mix(in srgb, var(--ok) 16%, transparent);
}
.slot-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.slot-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 22px;
  padding: 0 8px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11.5px;
  color: var(--text-2);
}
.slot-chip__k {
  color: var(--text-3);
}
.slot-chip__v {
  font-weight: 600;
  color: var(--text-1);
}
.slot-chip[data-accent='brand'] {
  border-color: color-mix(in srgb, var(--brand) 32%, var(--line));
}
.slot-chip[data-accent='brand'] .slot-chip__v {
  color: var(--brand);
}
.slot-chip[data-accent='ok'] {
  border-color: color-mix(in srgb, var(--ok) 32%, var(--line));
}
.slot-chip[data-accent='ok'] .slot-chip__v {
  color: var(--ok);
}
.slot-chip[data-accent='gap'] {
  border-color: color-mix(in srgb, var(--gap) 32%, var(--line));
}
.slot-chip[data-accent='gap'] .slot-chip__v {
  color: var(--gap);
}
.answer__right {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
.answer__time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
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
.insight-strip {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 10px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 28%, var(--line));
  border-left: 3px solid var(--brand);
  background: color-mix(in srgb, var(--brand) 6%, var(--surface-2, var(--bg-2)));
}
.insight-strip.is-empty {
  border-color: var(--line);
  border-left-color: var(--text-3);
  background: var(--surface-sunken);
}
.insight-strip__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
}
.insight-strip__title {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--brand);
}
.insight-strip.is-empty .insight-strip__title {
  color: var(--text-2);
}
.insight-strip__meta {
  font-size: 11.5px;
  color: var(--text-3);
}
.insight-strip__link {
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--brand);
  text-decoration: none;
  transition: opacity var(--dur-1) var(--ease);
}
.insight-strip__link:hover {
  text-decoration: underline;
  opacity: 0.9;
}
.insight-strip__summary {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text-1);
}
.insight-strip__chips {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.insight-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 22px;
  padding: 2px 8px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11.5px;
  line-height: 1.2;
  color: var(--text-2);
}
.insight-chip.is-owned {
  border-color: color-mix(in srgb, var(--ok) 38%, var(--line));
  background: color-mix(in srgb, var(--ok) 10%, var(--surface-sunken));
  color: var(--ok);
  font-weight: 500;
}
.insight-chip.is-missing {
  border-color: color-mix(in srgb, var(--gap) 48%, var(--line));
  background: color-mix(in srgb, var(--gap) 7%, var(--surface-sunken));
  color: var(--gap);
}
.insight-chip__dot {
  width: 5px;
  height: 5px;
  flex-shrink: 0;
  border-radius: 50%;
  background: currentColor;
}
.insight-chip.is-scope {
  padding: 2px 9px;
  border-radius: 999px;
  border-color: color-mix(in srgb, var(--brand) 26%, var(--line));
  background: var(--surface-1, var(--surface));
}
.insight-chip__label {
  font-weight: 600;
  color: var(--text-1);
}
.insight-chip__ratio {
  color: var(--text-2);
}
.insight-chip__ratio b {
  color: var(--ok);
  font-weight: 600;
}
.insight-chip__unlock {
  padding: 0 5px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--gap) 14%, transparent);
  color: var(--gap);
  font-size: 11px;
  font-weight: 600;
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
  border: 1px solid color-mix(in srgb, var(--brand) 28%, var(--line));
  border-radius: 999px;
  background: var(--surface-sunken);
  color: var(--text-1);
  font-size: var(--fs-12);
  text-align: left;
  cursor: pointer;
  animation: card-in var(--dur-3) var(--ease) both;
  transition: border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease), transform var(--dur-1) var(--ease);
}
.suggest svg { flex-shrink: 0; color: var(--brand); }
.suggest:hover:not(:disabled) {
  border-color: var(--brand);
  background: var(--surface-2, var(--surface-hover));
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
  background: color-mix(in srgb, var(--risk) 10%, var(--surface-sunken));
  color: var(--risk);
  font-family: var(--font-num-cond);
  font-size: var(--fs-16);
  font-weight: 700;
  letter-spacing: 0.2em;
  transform: rotate(-8deg);
  opacity: 0.9;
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

html[data-theme='obsidian'] .answer__card {
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
</style>
