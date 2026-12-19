<script setup lang="ts">
/**
 * 底部浮动对比坞（CompareDockBar）：
 * - 当 shortlist.compareCount > 0 时浮现在内容区底部，支持快速查看已选岗位、单项移除、清空及一键进入横向对比矩阵。
 * - 可选 jobTitles 映射用于补全未收藏岗位的标题展示；未提供时自动回退至 shortlist.bookmarkedMap 或短 ID。
 */
import { computed } from 'vue';
import { useRouter } from 'vue-router';
import { NButton } from 'naive-ui';
import { ArrowRight, GitCompareArrows, Trash2, X } from 'lucide-vue-next';
import { useShortlistStore } from '@/stores/shortlist';

const props = defineProps<{
  jobTitles?: Record<string, string>;
}>();

const shortlist = useShortlistStore();
const router = useRouter();

function shortJobId(id: string): string {
  const seg = id.includes(':') ? id.split(':').pop() || id : id;
  return seg.length > 12 ? `#${seg.slice(0, 10)}…` : `#${seg}`;
}

const selectedChips = computed(() =>
  shortlist.compareIds.map((id) => {
    const bm = shortlist.bookmarkedMap[id];
    const title = bm?.jobTitle || props.jobTitles?.[id] || shortJobId(id);
    const tip = bm?.companyName ? `${title} · ${bm.companyName}` : title;
    return { id, title, tip };
  }),
);

function startCompare() {
  if (shortlist.compareCount < 2) return;
  void router.push({ path: '/app/shortlist', query: { tab: 'compare' } });
}
</script>

<template>
  <Transition name="dock">
    <aside v-if="shortlist.compareCount > 0" class="dock" aria-label="多岗位横向对比栏">
      <div class="dock__inner">
        <div class="dock__status">
          <span class="dock__icon" aria-hidden="true">
            <GitCompareArrows :size="15" />
          </span>
          <span class="dock__label">已选对比岗位</span>
          <span class="dock__count num-cond">{{ shortlist.compareCount }} / 4</span>
        </div>

        <div class="dock__chips" role="list" aria-label="已选对比岗位列表">
          <span v-for="chip in selectedChips" :key="chip.id" class="dock__chip" role="listitem" :title="chip.tip">
            <span class="dock__chip-text">{{ chip.title }}</span>
            <button
              type="button"
              class="dock__chip-rm"
              :aria-label="`移出对比：${chip.title}`"
              @click="shortlist.toggleCompare(chip.id)"
            >
              <X :size="12" />
            </button>
          </span>
        </div>

        <div class="dock__actions">
          <span v-if="shortlist.compareCount === 1" class="dock__hint">再选 1 个岗位即可对比</span>
          <n-button size="small" quaternary @click="shortlist.clearCompare()">
            <template #icon><Trash2 :size="13" /></template>
            清空
          </n-button>
          <n-button size="small" type="primary" icon-placement="right" :disabled="shortlist.compareCount < 2" @click="startCompare">
            开始横向对比
            <template #icon><ArrowRight :size="14" /></template>
          </n-button>
        </div>
      </div>
    </aside>
  </Transition>
</template>

<style scoped>
.dock {
  position: sticky;
  bottom: 16px;
  z-index: 20;
  display: flex;
  justify-content: center;
  margin-top: 20px;
  pointer-events: none;
}
.dock__inner {
  pointer-events: auto;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  width: min(100%, 1040px);
  padding: 10px 14px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line-strong);
  background: var(--bg-2);
  box-shadow: var(--shadow-pop), var(--specular-top);
}
.dock__status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.dock__icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-sunken));
  border: 1px solid color-mix(in srgb, var(--brand) 36%, transparent);
}
.dock__label {
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.dock__count {
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 42%, transparent);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
  font-size: 12px;
  font-weight: 700;
  color: var(--brand);
}
.dock__chips {
  display: flex;
  flex: 1;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.dock__chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 196px;
  height: 26px;
  padding: 0 6px 0 10px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  font-size: 12px;
  color: var(--text-1);
}
.dock__chip-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dock__chip-rm {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 16px;
  height: 16px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.dock__chip-rm:hover {
  color: var(--text-1);
  background: var(--surface-hover);
}
.dock__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
  flex-shrink: 0;
}
.dock__hint {
  font-size: 12px;
  color: var(--text-3);
  white-space: nowrap;
}

.dock-enter-active,
.dock-leave-active {
  transition:
    opacity var(--dur-2) var(--ease),
    transform var(--dur-2) var(--ease);
}
.dock-enter-from,
.dock-leave-to {
  opacity: 0;
  transform: translateY(10px);
}

@media (max-width: 720px) {
  .dock__inner {
    flex-direction: column;
    align-items: stretch;
  }
  .dock__actions {
    justify-content: flex-end;
    margin-left: 0;
  }
}
</style>
