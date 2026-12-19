<script setup lang="ts">
/**
 * 流光标题：品牌渐变文字 + 周期性高光扫过。
 * Props：text；as 标签（默认 span）
 */
withDefaults(defineProps<{ text: string; as?: string }>(), { as: 'span' });
</script>

<template>
  <component :is="as" class="shiny" :data-text="text">{{ text }}</component>
</template>

<style scoped>
.shiny {
  position: relative;
  display: inline-block;
  color: transparent;
  background: linear-gradient(92deg, var(--text-1) 0%, var(--brand) 30%, var(--brand-2) 60%, var(--text-1) 100%);
  background-size: 220% 100%;
  -webkit-background-clip: text;
  background-clip: text;
  animation: shiny-shift 6s ease-in-out infinite;
  contain: layout style paint;
  transform: translateZ(0);
}
.shiny::after {
  content: attr(data-text);
  position: absolute;
  inset: 0;
  color: transparent;
  background: linear-gradient(100deg, transparent 40%, rgba(255, 255, 255, 0.85) 50%, transparent 60%);
  background-size: 250% 100%;
  -webkit-background-clip: text;
  background-clip: text;
  animation: shiny-sweep 4.2s ease-in-out infinite;
  pointer-events: none;
}
@keyframes shiny-shift {
  50% { background-position: 100% 50%; }
}
@keyframes shiny-sweep {
  0%, 55% { background-position: 150% 0; }
  100% { background-position: -50% 0; }
}
html[data-theme='obsidian'] .shiny {
  background: linear-gradient(180deg, #ffffff 0%, #cfd6e0 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  animation: none;
}
html[data-theme='obsidian'] .shiny::after {
  display: none;
  animation: none;
}
</style>
