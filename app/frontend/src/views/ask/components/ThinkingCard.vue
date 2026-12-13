<script setup lang="ts">
/**
 * 问数助手过检遥测卡：把原本隐藏在后台的 Text2SQL 五层安全护栏与查询链路以逐级亮灯形式实时演出来。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { Bot, CheckCircle2, Database, BarChart3, ShieldCheck, Sparkles, Waypoints } from 'lucide-vue-next';
import { prefersReducedMotion } from '@/utils/motion';

const stages = [
  { key: 'intent', title: '词法护栏与意图识别', sub: '拦截多语句分号/注释注入', icon: Sparkles },
  { key: 'route', title: '4 语义视图路由生成', sub: '隔离系统表，仅映射公开语义层', icon: Waypoints },
  { key: 'ast', title: 'JSqlParser AST 白名单', sub: '语法树校验 · 强制 LIMIT ≤ 500', icon: ShieldCheck },
  { key: 'exec', title: 'ji_reader 只读限时执行', sub: '最小权限账号 · 3s 超时熔断', icon: Database },
  { key: 'chart', title: '智能图表映射与解读', sub: '自动推断图形维度与数据摘要', icon: BarChart3 },
];

const step = ref(0);
let timer: ReturnType<typeof setInterval> | null = null;

onMounted(() => {
  if (prefersReducedMotion()) {
    step.value = stages.length - 1;
    return;
  }
  timer = setInterval(() => {
    if (step.value < stages.length - 1) step.value += 1;
  }, 380);
});

onBeforeUnmount(() => {
  if (timer) clearInterval(timer);
});
</script>

<template>
  <div class="thinking" role="status" aria-live="polite" aria-label="正在通过五层安全防线并执行查询">
    <span class="thinking__avatar" aria-hidden="true"><Bot :size="18" /></span>
    <div class="thinking__card">
      <div class="thinking__head">
        <span class="thinking__pulse" />
        <b>Text2SQL 五层纵深防御流水线运行中…</b>
        <span class="thinking__step num-cond">STAGE {{ step + 1 }} / {{ stages.length }}</span>
      </div>
      <ol class="thinking__grid">
        <li
          v-for="(s, i) in stages"
          :key="s.key"
          class="stage"
          :class="{ 'is-done': i < step, 'is-active': i === step }"
        >
          <span class="stage__icon">
            <CheckCircle2 v-if="i < step" :size="15" />
            <component :is="s.icon" v-else :size="15" />
          </span>
          <div class="min-w-0">
            <div class="stage__title">{{ s.title }}</div>
            <div class="stage__sub">{{ s.sub }}</div>
          </div>
        </li>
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
  border: 1px solid color-mix(in srgb, var(--brand) 38%, var(--line));
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
}
.thinking__card {
  flex: 1;
  min-width: 0;
  padding: 14px 18px;
  border: 1px solid color-mix(in srgb, var(--brand) 34%, var(--line));
  border-radius: 4px var(--radius-card) var(--radius-card) var(--radius-card);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
}
.thinking__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--text-1);
}
.thinking__pulse {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--brand);
  animation: pulse 1.2s ease-in-out infinite;
}
.thinking__step {
  margin-left: auto;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.1em;
  color: var(--brand);
}
.thinking__grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
@media (max-width: 1180px) {
  .thinking__grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
.stage {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  opacity: 0.52;
  transition: opacity 0.25s var(--ease), border-color 0.25s var(--ease), background 0.25s var(--ease);
}
.stage.is-active {
  opacity: 1;
  border-color: var(--brand);
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 12%, var(--surface-sunken)));
}
.stage.is-done {
  opacity: 0.95;
  border-color: color-mix(in srgb, var(--ok) 40%, transparent);
  background: color-mix(in srgb, var(--ok) 8%, var(--surface-sunken));
}
.stage__icon {
  flex-shrink: 0;
  margin-top: 1px;
  color: var(--text-3);
}
.stage.is-active .stage__icon { color: var(--brand); }
.stage.is-done .stage__icon { color: var(--ok); }
.stage__title {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-1);
  line-height: 1.3;
}
.stage__sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-3);
  line-height: 1.3;
}
@keyframes pulse {
  50% { transform: scale(1.35); opacity: 0.45; }
}
</style>
