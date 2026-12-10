<script setup lang="ts">
/**
 * 可折叠 SQL 块：按子句换行 + 关键字高亮 + 一键复制（复制原始 SQL）。
 * Props：sql；defaultOpen 是否默认展开；compact 去掉标题行的说明文字
 */
import { computed, ref } from 'vue';
import { useMessage } from 'naive-ui';
import { Check, ChevronDown, Copy, Database } from 'lucide-vue-next';
import { formatSqlTokens } from '../sql';

const props = withDefaults(defineProps<{ sql: string; defaultOpen?: boolean; compact?: boolean }>(), { defaultOpen: false, compact: false });

const message = useMessage();
const open = ref(props.defaultOpen);
const copied = ref(false);
const tokens = computed(() => formatSqlTokens(props.sql));
const lineCount = computed(() => tokens.value.filter((t) => t.text === '\n').length + 1);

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
  window.setTimeout(() => (copied.value = false), 1600);
}
</script>

<template>
  <div class="sql" :class="{ 'is-open': open }">
    <div class="sql__head">
      <button type="button" class="sql__toggle" :aria-expanded="open" @click="open = !open">
        <Database :size="14" />
        <span class="sql__label">SQL</span>
        <span v-if="!compact" class="sql__meta">只读 · {{ lineCount }} 行</span>
        <ChevronDown :size="14" class="sql__chev" />
      </button>
      <button type="button" class="sql__copy" :aria-label="copied ? '已复制' : '复制 SQL'" @click="copy">
        <Check v-if="copied" :size="14" />
        <Copy v-else :size="14" />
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
  background: var(--surface-sunken);
  overflow: hidden;
}
.sql__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 6px 0 0;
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
.sql__toggle:hover { color: var(--text-1); }
.sql__label {
  font-family: var(--font-mono);
  font-weight: 600;
  letter-spacing: 0.08em;
  color: var(--brand);
}
.sql__meta { color: var(--text-3); }
.sql__chev {
  margin-left: auto;
  transition: transform var(--dur-2) var(--ease);
}
.sql.is-open .sql__chev { transform: rotate(180deg); }
.sql__copy {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-2);
  font-size: var(--fs-12);
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease);
}
.sql__copy:hover {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 50%, transparent);
}
/* grid 0fr → 1fr 实现高度自适应的展开动画 */
.sql__body {
  display: grid;
  grid-template-rows: 0fr;
  transition: grid-template-rows var(--dur-3) var(--ease);
}
.sql.is-open .sql__body { grid-template-rows: 1fr; }
.sql__inner { min-height: 0; overflow: hidden; }
.sql__code {
  margin: 0;
  padding: 10px 14px 14px;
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
</style>
