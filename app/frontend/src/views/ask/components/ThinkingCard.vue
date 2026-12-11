<script setup lang="ts">
/**
 * 等待回答时的占位卡：列出问数链路的五个环节，一道流光循环扫过（不代表真实进度，只表示正在处理）。
 */
import { Bot } from 'lucide-vue-next';

const stages = ['理解问题', '生成 SQL', 'AST 校验', '只读执行', '选图解读'];
</script>

<template>
  <div class="thinking" role="status" aria-live="polite" aria-label="正在生成回答">
    <span class="thinking__avatar" aria-hidden="true"><Bot :size="18" /></span>
    <div class="thinking__card">
      <div class="thinking__dots" aria-hidden="true"><i /><i /><i /></div>
      <ol class="thinking__stages">
        <li v-for="(s, i) in stages" :key="s" :style="{ '--i': i }">{{ s }}</li>
      </ol>
    </div>
  </div>
</template>

<style scoped>
.thinking {
  display: flex;
  gap: 12px;
  align-items: flex-start;
}
.thinking__avatar {
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 38%, transparent);
}
.thinking__card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px;
  padding: 12px 16px;
  border: 1px solid var(--line);
  border-radius: 4px var(--radius-card) var(--radius-card) var(--radius-card);
  background: var(--surface);
}
.thinking__dots {
  display: flex;
  gap: 4px;
}
.thinking__dots i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  animation: dot 1s ease-in-out infinite;
}
.thinking__dots i:nth-child(2) { animation-delay: 150ms; }
.thinking__dots i:nth-child(3) { animation-delay: 300ms; }
@keyframes dot {
  0%, 100% { opacity: 0.25; transform: translateY(0); }
  50% { opacity: 1; transform: translateY(-3px); }
}
.thinking__stages {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.thinking__stages li {
  position: relative;
  padding: 2px 10px;
  border-radius: 999px;
  border: 1px solid var(--line);
  font-size: var(--fs-12);
  color: var(--text-3);
  animation: lit 2.5s var(--ease) infinite;
  animation-delay: calc(var(--i) * 0.5s);
}
@keyframes lit {
  0%, 30%, 100% { color: var(--text-3); border-color: var(--line); box-shadow: none; }
  10%, 20% {
    color: var(--text-1);
    border-color: var(--brand);
    box-shadow: 0 0 12px color-mix(in srgb, var(--brand) 40%, transparent);
  }
}
</style>
