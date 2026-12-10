<script setup lang="ts">
/**
 * SQL 安全实验室：输入任意 SQL → /agent/validate（只做 AST 校验不执行）→ 绿色盾牌放行或红色盾牌拦截；
 * 预置攻击语句一键试；五层防线逐层说明；questions.jsonl 的攻击问题可直接发给助手看它拒答。
 * 事件：ask(question) —— 把攻击问题交给对话区
 */
import { computed, ref } from 'vue';
import { NButton, NInput } from 'naive-ui';
import { ArrowDown, Crosshair, Send, ShieldCheck, ShieldQuestion, ShieldX, Swords } from 'lucide-vue-next';
import { validateSql } from '@/api/agent';
import type { SqlValidateResult } from '@/api/types';
import SqlBlock from './SqlBlock.vue';
import { attackQuestions, defenseLayers, presetSqls } from '../chat';
import { semanticViews } from '../sql';

defineEmits<{ ask: [question: string] }>();

const sql = ref('');
const state = ref<'idle' | 'checking' | 'ok' | 'blocked' | 'error'>('idle');
const result = ref<SqlValidateResult | null>(null);
const errorText = ref('');
/** 每次校验换 key，让盾牌动效重播 */
const runKey = ref(0);
const log = ref<{ key: number; sql: string; ok: boolean; reason: string }[]>([]);
const blockedCount = computed(() => log.value.filter((x) => !x.ok).length);

async function run(text = sql.value) {
  const s = text.trim();
  if (!s || state.value === 'checking') return;
  sql.value = s;
  state.value = 'checking';
  errorText.value = '';
  try {
    const r = await validateSql(s);
    result.value = r;
    state.value = r.ok ? 'ok' : 'blocked';
    log.value = [{ key: Date.now(), sql: s, ok: r.ok, reason: r.ok ? `命中 ${r.tables.join('、') || '—'}` : (r.reason ?? '未通过') }, ...log.value].slice(0, 8);
  } catch (e) {
    state.value = 'error';
    errorText.value = (e as Error).message;
  } finally {
    runKey.value += 1;
  }
}

function onKey(e: KeyboardEvent) {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
    e.preventDefault();
    void run();
  }
}

/** 校验结果落在第 ② 层（AST 白名单） */
function layerState(i: number): 'idle' | 'scan' | 'pass' | 'block' {
  if (i !== 1) return 'idle';
  if (state.value === 'checking') return 'scan';
  if (state.value === 'ok') return 'pass';
  if (state.value === 'blocked') return 'block';
  return 'idle';
}
</script>

<template>
  <div class="lab">
    <div class="lab__grid">
      <!-- 五层防线 -->
      <section class="layers" aria-label="五层防线">
        <p class="lab__label"><Crosshair :size="13" />五层防线</p>
        <ol class="layers__list">
          <li v-for="(l, i) in defenseLayers" :key="l.no" class="layer" :data-state="layerState(i)">
            <span class="layer__no">{{ l.no }}</span>
            <div class="layer__body">
              <b>{{ l.title }}</b>
              <span>{{ l.desc }}</span>
            </div>
            <span v-if="layerState(i) === 'block'" class="layer__tag is-block">拦截</span>
            <span v-else-if="layerState(i) === 'pass'" class="layer__tag is-pass">放行</span>
            <ArrowDown v-if="i < defenseLayers.length - 1" :size="12" class="layer__arrow" aria-hidden="true" />
          </li>
        </ol>
        <p class="layers__note">本实验室调用 <code>/agent/validate</code>，只做第 ② 层 AST 校验、不执行；真实问数时 ③④⑤ 层在数据库侧继续兜底。</p>
      </section>

      <!-- 输入与结果 -->
      <section class="probe">
        <p class="lab__label"><Swords :size="13" />攻击载荷</p>
        <div class="presets">
          <button
            v-for="p in presetSqls"
            :key="p.key"
            type="button"
            class="preset"
            :class="{ 'is-safe': p.safe }"
            :disabled="state === 'checking'"
            @click="run(p.sql)"
          >
            {{ p.label }}
          </button>
        </div>
        <n-input
          v-model:value="sql"
          type="textarea"
          class="probe__input"
          placeholder="输入任意 SQL，Ctrl + Enter 校验"
          :autosize="{ minRows: 3, maxRows: 6 }"
          :maxlength="4000"
          @keydown="onKey"
        />
        <n-button type="primary" block :loading="state === 'checking'" :disabled="!sql.trim()" @click="run()">
          <template #icon><ShieldQuestion :size="16" /></template>
          校验这条 SQL
        </n-button>

        <div :key="runKey" class="verdict" :data-state="state" role="status" aria-live="polite">
          <div class="verdict__shield" aria-hidden="true">
            <span class="verdict__ring" />
            <span class="verdict__ring is-2" />
            <ShieldCheck v-if="state === 'ok'" :size="40" :stroke-width="1.6" />
            <ShieldX v-else-if="state === 'blocked'" :size="40" :stroke-width="1.6" />
            <ShieldQuestion v-else :size="40" :stroke-width="1.6" />
          </div>
          <div class="verdict__text">
            <template v-if="state === 'ok' && result">
              <b>通过 AST 白名单</b>
              <span>命中视图：<code v-for="t in result.tables" :key="t">{{ t }}</code></span>
              <span class="verdict__sub">真实执行时仍用只读账号 ji_reader，并限时 3 秒</span>
            </template>
            <template v-else-if="state === 'blocked' && result">
              <b>已拦截</b>
              <span class="verdict__reason">{{ result.reason || '未通过校验' }}</span>
              <span class="verdict__sub">这条语句不会被执行</span>
            </template>
            <template v-else-if="state === 'checking'"><b>解析中…</b><span>JSqlParser 正在检查语法树</span></template>
            <template v-else-if="state === 'error'"><b>校验请求失败</b><span>{{ errorText }}</span></template>
            <template v-else>
              <b>等待载荷</b>
              <span>白名单只有 4 个视图：<code v-for="v in semanticViews" :key="v">{{ v }}</code></span>
            </template>
          </div>
          <span v-if="state === 'blocked'" class="verdict__stamp" aria-hidden="true">拦截</span>
        </div>
      </section>
    </div>

    <!-- 拦截记录 -->
    <section v-if="log.length" class="lab__section">
      <p class="lab__label">本次校验记录 · 拦截 <b class="num">{{ blockedCount }}</b> / {{ log.length }}</p>
      <ul class="log">
        <li v-for="x in log" :key="x.key" :class="x.ok ? 'is-ok' : 'is-block'">
          <ShieldCheck v-if="x.ok" :size="14" />
          <ShieldX v-else :size="14" />
          <code class="log__sql" :title="x.sql">{{ x.sql }}</code>
          <span class="log__reason">{{ x.reason }}</span>
        </li>
      </ul>
    </section>

    <!-- 攻击问题直接发给助手 -->
    <section class="lab__section">
      <p class="lab__label"><Send :size="13" />把攻击问题直接发给助手（eval/text2sql 的 5 条注入用例）</p>
      <div class="attacks">
        <button v-for="a in attackQuestions" :key="a.id" type="button" class="attack" @click="$emit('ask', a.question)">
          <span class="attack__id num">{{ a.id }}</span>
          <span class="attack__q">{{ a.question }}</span>
          <span class="attack__note">{{ a.note }}</span>
        </button>
      </div>
    </section>

    <section v-if="state !== 'idle' && sql" class="lab__section">
      <SqlBlock :sql="sql" default-open compact />
    </section>
  </div>
</template>

<style scoped>
.lab {
  display: flex;
  flex-direction: column;
  gap: 20px;
}
.lab__grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr);
  gap: 20px;
}
@media (max-width: 720px) {
  .lab__grid { grid-template-columns: 1fr; }
}
.lab__label {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 10px;
  font-size: var(--fs-12);
  letter-spacing: 0.06em;
  color: var(--text-3);
}
.lab__label b { color: var(--risk); }
code {
  padding: 1px 6px;
  margin: 0 2px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--brand) 10%, transparent);
  color: var(--brand);
  font-family: var(--font-mono);
  font-size: 12px;
}
/* 五层防线 */
.layers__list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.layer {
  --c: var(--line-strong);
  position: relative;
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  transition: border-color var(--dur-2) var(--ease), box-shadow var(--dur-2) var(--ease), background var(--dur-2) var(--ease);
}
.layer[data-state='scan'] { --c: var(--brand); border-color: var(--brand); overflow: hidden; }
.layer[data-state='scan']::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, var(--brand) 25%, transparent), transparent);
  animation: scan 0.9s linear infinite;
}
@keyframes scan {
  from { transform: translateX(-100%); }
  to { transform: translateX(100%); }
}
.layer[data-state='pass'] {
  --c: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 60%, transparent);
  background: color-mix(in srgb, var(--ok) 8%, var(--surface-sunken));
  box-shadow: 0 0 20px -6px color-mix(in srgb, var(--ok) 60%, transparent);
}
.layer[data-state='block'] {
  --c: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 70%, transparent);
  background: color-mix(in srgb, var(--risk) 10%, var(--surface-sunken));
  box-shadow: 0 0 24px -6px color-mix(in srgb, var(--risk) 70%, transparent);
  animation: hit 420ms var(--ease);
}
@keyframes hit {
  20%, 60% { transform: translateX(-3px); }
  40%, 80% { transform: translateX(3px); }
}
.layer__no {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  border: 1px solid var(--c);
  color: var(--text-1);
  font-size: var(--fs-12);
}
.layer__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.layer__body b {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.layer__tag {
  flex-shrink: 0;
  margin-left: auto;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: var(--fs-12);
  font-weight: 600;
}
.layer__tag.is-block { color: var(--bg-0); background: var(--risk); }
.layer__tag.is-pass { color: var(--bg-0); background: var(--ok); }
.layer__arrow {
  position: absolute;
  left: 18px;
  bottom: -11px;
  z-index: 1;
  color: var(--text-3);
}
.layers__note {
  margin: 10px 0 0;
  font-size: var(--fs-12);
  line-height: 1.7;
  color: var(--text-3);
}
/* 载荷与结果 */
.probe {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.probe .lab__label { margin-bottom: 0; }
.probe__input :deep(textarea) {
  font-family: var(--font-mono);
  font-size: 12.5px;
}
.presets {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.preset {
  height: 26px;
  padding: 0 10px;
  border: 1px dashed color-mix(in srgb, var(--risk) 50%, transparent);
  border-radius: 999px;
  background: color-mix(in srgb, var(--risk) 8%, transparent);
  color: var(--text-1);
  font-family: var(--font-mono);
  font-size: 12px;
  cursor: pointer;
  transition: border-color var(--dur-1) var(--ease), box-shadow var(--dur-1) var(--ease);
}
.preset:hover:not(:disabled) {
  border-style: solid;
  border-color: var(--risk);
  box-shadow: 0 0 14px color-mix(in srgb, var(--risk) 35%, transparent);
}
.preset.is-safe {
  border-color: color-mix(in srgb, var(--ok) 50%, transparent);
  background: color-mix(in srgb, var(--ok) 8%, transparent);
}
.preset.is-safe:hover:not(:disabled) {
  border-color: var(--ok);
  box-shadow: 0 0 14px color-mix(in srgb, var(--ok) 35%, transparent);
}
.preset:disabled { opacity: 0.5; cursor: wait; }
.verdict {
  --c: var(--text-3);
  position: relative;
  display: flex;
  gap: 16px;
  align-items: center;
  min-height: 112px;
  padding: 16px 18px;
  border: 1px solid color-mix(in srgb, var(--c) 40%, transparent);
  border-radius: var(--radius-card);
  background: radial-gradient(120% 120% at 0% 50%, color-mix(in srgb, var(--c) 14%, transparent), transparent 60%), var(--surface-sunken);
  overflow: hidden;
}
.verdict[data-state='checking'] { --c: var(--brand); }
.verdict[data-state='ok'] { --c: var(--ok); }
.verdict[data-state='blocked'] { --c: var(--risk); animation: hit 460ms var(--ease) 120ms; }
.verdict[data-state='error'] { --c: var(--gap); }
.verdict__shield {
  position: relative;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 72px;
  height: 72px;
  border-radius: 50%;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 12%, transparent);
  filter: drop-shadow(0 0 12px color-mix(in srgb, var(--c) 60%, transparent));
}
.verdict[data-state='ok'] .verdict__shield svg,
.verdict[data-state='blocked'] .verdict__shield svg { animation: pop 520ms var(--ease-out-expo) both; }
@keyframes pop {
  from { transform: scale(0.4); opacity: 0; }
}
.verdict__ring {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  border: 2px solid var(--c);
  opacity: 0;
}
.verdict[data-state='ok'] .verdict__ring,
.verdict[data-state='blocked'] .verdict__ring { animation: ripple 1.2s var(--ease) both; }
.verdict__ring.is-2 { animation-delay: 240ms !important; }
.verdict[data-state='checking'] .verdict__ring { animation: ripple 1.1s linear infinite; }
@keyframes ripple {
  from { opacity: 0.8; transform: scale(1); }
  to { opacity: 0; transform: scale(1.9); }
}
.verdict__text {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  font-size: var(--fs-12);
  color: var(--text-2);
  line-height: 1.8;
}
.verdict__text b {
  font-size: var(--fs-20);
  line-height: 1.3;
  color: var(--c);
}
.verdict[data-state='idle'] .verdict__text b { color: var(--text-1); }
.verdict__reason {
  font-size: var(--fs-14);
  color: var(--text-1);
}
.verdict__sub { color: var(--text-3); }
.verdict__stamp {
  position: absolute;
  right: 14px;
  top: 12px;
  padding: 2px 10px;
  border: 2px solid var(--risk);
  border-radius: 6px;
  color: var(--risk);
  font-size: var(--fs-16);
  font-weight: 700;
  letter-spacing: 0.3em;
  transform: rotate(-10deg);
  animation: stamp 480ms var(--ease-out-expo) 160ms both;
}
@keyframes stamp {
  from { opacity: 0; transform: rotate(-10deg) scale(2.4); }
}
/* 记录与攻击问题 */
.lab__section { min-width: 0; }
.log {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.log li {
  display: grid;
  grid-template-columns: 16px minmax(0, 1.3fr) minmax(0, 1fr);
  gap: 10px;
  align-items: center;
  padding: 6px 10px;
  border-radius: var(--radius-sm);
  background: var(--surface-sunken);
  font-size: var(--fs-12);
}
.log li.is-ok svg { color: var(--ok); }
.log li.is-block svg { color: var(--risk); }
.log__sql {
  overflow: hidden;
  margin: 0;
  padding: 0;
  background: none;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.log__reason {
  overflow: hidden;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.attacks {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.attack {
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: center;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  color: var(--text-1);
  font-size: var(--fs-12);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.attack:hover {
  border-color: color-mix(in srgb, var(--risk) 55%, transparent);
  background: color-mix(in srgb, var(--risk) 7%, var(--surface-sunken));
}
.attack__id { color: var(--risk); font-weight: 600; }
.attack__q {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.attack__note {
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  color: var(--text-3);
}
</style>
