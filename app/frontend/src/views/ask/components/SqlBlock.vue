<script setup lang="ts">
/**
 * 可折叠 SQL 终端块：IDE 顶栏（三圆点 + READ-ONLY SQL · AST GUARDED 护栏徽标）+ 按子句换行 + 关键字高亮 + 一键复制。
 * Props：sql；defaultOpen 是否默认展开；compact 去掉标题行的行数说明
 */
import { computed, onBeforeUnmount, ref } from 'vue';
import { useMessage } from 'naive-ui';
import { Check, ChevronDown, Copy, Database } from 'lucide-vue-next';
import { formatSqlTokens } from '../sql';

const props = withDefaults(defineProps<{ sql: string; defaultOpen?: boolean; compact?: boolean }>(), { defaultOpen: false, compact: false });

const message = useMessage();
const open = ref(props.defaultOpen);
const copied = ref(false);
const tokens = computed(() => formatSqlTokens(props.sql));
const lineCount = computed(() => tokens.value.filter((t) => t.text === '\n').length + 1);

let copyTimer: number | null = null;
onBeforeUnmount(() => {
  if (copyTimer != null) window.clearTimeout(copyTimer);
});

async function copy() {
  try {
    await navigator.clipboard.writeText(props.sql);
  } catch {
    // 非安全上下文（http + IP）没有 clipboard API：退回 execCommand
    const ta = document.createElement('textarea');
    ta.value = props.sql;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    const ok = document.execCommand('copy');
    ta.remove();
    if (!ok) {
      message.error('复制失败，请手动选择文本');
      return;
    }
  }
  copied.value = true;
  message.success('SQL 已复制');
  if (copyTimer != null) window.clearTimeout(copyTimer);
  copyTimer = window.setTimeout(() => {
    copied.value = false;
    copyTimer = null;
  }, 1600);
}
</script>

<template>
  <div class="sql" :class="{ 'is-open': open }">
    <div class="sql__head">
      <button type="button" class="sql__toggle" :aria-expanded="open" @click="open = !open">
        <span class="sql__dots" aria-hidden="true">
          <i class="is-red" />
          <i class="is-amber" />
          <i class="is-green" />
        </span>
        <Database :size="13" class="sql__db" />
        <span class="sql__label">SQL</span>
        <span class="sql__guard">READ-ONLY SQL · AST GUARDED</span>
        <span v-if="!compact" class="sql__meta num">{{ lineCount }} 行</span>
        <ChevronDown :size="14" class="sql__chev" />
      </button>
      <button type="button" class="sql__copy" :class="{ 'is-copied': copied }" :aria-label="copied ? '已复制' : '复制 SQL'" @click="copy">
        <Check v-if="copied" :size="13" />
        <Copy v-else :size="13" />
        <span>{{ copied ? '已复制' : '复制' }}</span>
      </button>
    </div>
    <div class="sql__body">
      <div class="sql__inner">
        <pre class="sql__code"><code><span v-for="(t, i) in tokens" :key="i" :class="`t-${t.kind}`">{{ t.text }}</span></code></pre>
      </div>
    </div>
  </div>
</template>

<style scoped>
.sql {
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: rgba(5, 9, 20, 0.76);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.06);
  overflow: hidden;
  transition: border-color var(--dur-2) var(--ease);
}
.sql.is-open {
  border-color: color-mix(in srgb, var(--brand) 36%, var(--line));
}
.sql__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 8px 0 0;
  background: linear-gradient(180deg, rgba(20, 34, 64, 0.78), rgba(10, 18, 36, 0.85));
}
.sql__toggle {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 8px 12px;
  border: 0;
  background: none;
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
  text-align: left;
}
.sql__toggle:hover {
  color: var(--text-1);
}
.sql__dots {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 5px;
  margin-right: 2px;
}
.sql__dots i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  opacity: 0.72;
  transition: opacity var(--dur-1) var(--ease);
}
.sql:hover .sql__dots i,
.sql.is-open .sql__dots i {
  opacity: 0.96;
}
.sql__dots i.is-red {
  background: #ff5f56;
  box-shadow: 0 0 6px rgba(255, 95, 86, 0.45);
}
.sql__dots i.is-amber {
  background: #ffbd2e;
  box-shadow: 0 0 6px rgba(255, 189, 46, 0.4);
}
.sql__dots i.is-green {
  background: #27c93f;
  box-shadow: 0 0 6px rgba(39, 201, 63, 0.45);
}
.sql__db {
  flex-shrink: 0;
  color: var(--brand);
}
.sql__label {
  font-family: var(--font-mono);
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--brand);
}
.sql__guard {
  display: inline-flex;
  align-items: center;
  height: 19px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 38%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
  color: color-mix(in srgb, var(--brand) 90%, var(--text-1));
  font-family: var(--font-mono);
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.05em;
  white-space: nowrap;
}
@media (max-width: 560px) {
  .sql__guard {
    display: none;
  }
}
.sql__meta {
  color: var(--text-3);
  white-space: nowrap;
}
.sql__chev {
  flex-shrink: 0;
  margin-left: auto;
  transition: transform var(--dur-2) var(--ease);
}
.sql.is-open .sql__chev {
  transform: rotate(180deg);
}
.sql__copy {
  display: inline-flex;
  flex-shrink: 0;
  align-items: center;
  gap: 4px;
  height: 25px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: rgba(6, 11, 24, 0.45);
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.sql__copy:hover {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 50%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
.sql__copy.is-copied {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 55%, transparent);
}
/* grid 0fr → 1fr 实现高度自适应的展开动画 */
.sql__body {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows var(--dur-3) var(--ease);
}
.sql.is-open .sql__body {
  grid-template-rows: 1fr;
}
.sql__inner {
  min-height: 0;
  overflow: hidden;
}
.sql__code {
  margin: 0;
  padding: 11px 15px 14px;
  border-top: 1px solid var(--line);
  overflow-x: auto;
  font-family: var(--font-mono);
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--text-1);
  white-space: pre-wrap;
  word-break: break-word;
}
.t-keyword { color: var(--brand-2); font-weight: 600; }
.t-func { color: color-mix(in srgb, var(--brand) 55%, var(--brand-2)); }
.t-view { color: var(--brand); text-shadow: 0 0 10px color-mix(in srgb, var(--brand) 45%, transparent); }
.t-string { color: var(--ok); }
.t-number { color: var(--gap); }
.t-ident { color: var(--text-1); font-weight: 600; }
.t-comment { color: var(--text-3); font-style: italic; }
.t-punct { color: var(--text-2); }

/* ========== Round 4: Obsidian SQL Terminal Overrides ========== */
html[data-theme='obsidian'] .sql {
  background: var(--surface-sunken);
  box-shadow: none;
}
html[data-theme='obsidian'] .sql__head {
  background: var(--surface-2);
}
html[data-theme='obsidian'] .sql__dots i.is-red,
html[data-theme='obsidian'] .sql__dots i.is-amber,
html[data-theme='obsidian'] .sql__dots i.is-green {
  box-shadow: none;
}
html[data-theme='obsidian'] .sql__copy {
  border-color: var(--line);
  background: var(--surface-sunken);
}
html[data-theme='obsidian'] .t-view {
  text-shadow: none;
}
</style>
