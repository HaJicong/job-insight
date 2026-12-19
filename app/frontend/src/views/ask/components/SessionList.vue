<script setup lang="ts">
/**
 * 左侧会话列表：新建、切换、删除（二次确认）。
 * Props：sessions、activeId（null = 新会话）、loading
 * 事件：select(id)、create、remove(id)
 */
import { NButton, NPopconfirm } from 'naive-ui';
import { MessageSquareText, MessagesSquare, Plus, Trash2 } from 'lucide-vue-next';
import type { AgentSession } from '@/api/types';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';

defineProps<{ sessions: AgentSession[]; activeId: number | null; loading?: boolean }>();
defineEmits<{ select: [id: number]; create: []; remove: [id: number] }>();

/** 相对时间：今天显示时分，其余显示月-日 */
function when(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const p = (n: number) => String(n).padStart(2, '0');
  const now = new Date();
  return d.toDateString() === now.toDateString() ? `${p(d.getHours())}:${p(d.getMinutes())}` : `${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}
</script>

<template>
  <aside class="sessions">
    <n-button type="primary" block class="sessions__new" @click="$emit('create')">
      <template #icon><Plus :size="16" /></template>
      新建会话
    </n-button>
    <p class="sessions__title"><MessagesSquare :size="13" />历史会话</p>
    <div class="sessions__list">
      <template v-if="loading && !sessions.length">
        <SkeletonBlock v-for="i in 4" :key="i" :height="44" radius="var(--radius-ctl)" />
      </template>
      <p v-else-if="!sessions.length" class="sessions__empty">还没有会话，提一个问题就会自动创建</p>
      <div
        v-for="s in sessions"
        :key="s.id"
        class="sess"
        :class="{ 'is-active': s.id === activeId }"
        role="button"
        tabindex="0"
        :aria-current="s.id === activeId ? 'true' : undefined"
        @click="$emit('select', s.id)"
        @keydown.enter="$emit('select', s.id)"
      >
        <MessageSquareText :size="14" class="sess__icon" />
        <div class="sess__body">
          <span class="sess__title" :title="s.title">{{ s.title || '未命名会话' }}</span>
          <span class="sess__time num">{{ when(s.updatedAt) }}</span>
        </div>
        <n-popconfirm positive-text="删除" negative-text="取消" @positive-click="$emit('remove', s.id)">
          <template #trigger>
            <button type="button" class="sess__del" aria-label="删除会话" @click.stop><Trash2 :size="14" /></button>
          </template>
          删除这个会话及其全部消息？
        </n-popconfirm>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.sessions {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-height: 0;
  height: 100%;
  padding: 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-card);
  background: var(--surface);
  -webkit-backdrop-filter: var(--glass-blur);
  backdrop-filter: var(--glass-blur);
}
.sessions__title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 4px 2px 0;
  font-size: var(--fs-12);
  letter-spacing: 0.06em;
  color: var(--text-3);
}
.sessions__list {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4px;
  min-height: 0;
  margin: 0 -6px;
  padding: 0 6px;
  overflow-y: auto;
}
.sessions__empty {
  margin: 8px 2px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.sess {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 8px 9px 12px;
  border-radius: var(--radius-ctl);
  color: var(--text-2);
  cursor: pointer;
  transition: background var(--dur-1) var(--ease), color var(--dur-1) var(--ease);
}
.sess:hover { background: var(--surface-hover); color: var(--text-1); }
.sess.is-active {
  color: var(--text-1);
  background: linear-gradient(90deg, color-mix(in srgb, var(--brand) 16%, transparent), transparent);
}
.sess.is-active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 8px;
  bottom: 8px;
  width: 3px;
  border-radius: 2px;
  background: var(--grad-brand);
  box-shadow: 0 0 10px var(--brand);
}
.sess__icon { flex-shrink: 0; color: var(--text-3); }
.sess.is-active .sess__icon { color: var(--brand); }
.sess__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}
.sess__title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-14);
}
.sess__time {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.sess__del {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: var(--radius-sm);
  background: none;
  color: var(--text-3);
  opacity: 0;
  cursor: pointer;
  transition: opacity var(--dur-1) var(--ease), color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.sess:hover .sess__del,
.sess:focus-within .sess__del,
.sess.is-active .sess__del { opacity: 1; }
.sess__del:hover { color: var(--risk); background: color-mix(in srgb, var(--risk) 12%, transparent); }

/* ========== Round 4: Obsidian Quiet Rail Overrides ========== */
html[data-theme='obsidian'] .sessions {
  background: var(--bg-1);
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
}
html[data-theme='obsidian'] .sess.is-active {
  background: var(--surface-2);
}
html[data-theme='obsidian'] .sess.is-active::before {
  background: var(--brand);
  box-shadow: none;
}
</style>
