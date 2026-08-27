<script setup lang="ts">
withDefaults(
  defineProps<{
    text: string;
    as?: 'span' | 'strong';
  }>(),
  {
    as: 'span',
  },
);
</script>

<template>
  <component :is="as" class="shiny-title">{{ text }}</component>
</template>

<style scoped>
.shiny-title {
  position: relative;
  display: inline-block;
  color: transparent;
  background: linear-gradient(92deg, #e5fff5 0%, #a7f3d0 26%, #d8b46a 50%, #b8c4d6 74%, #e5fff5 100%);
  background-size: 220% 100%;
  background-clip: text;
  animation: shiny-title 4.8s ease-in-out infinite;
}

.shiny-title::after {
  position: absolute;
  inset: 0;
  pointer-events: none;
  content: '';
  background: linear-gradient(90deg, transparent 0 42%, rgba(255, 255, 255, 0.72) 50%, transparent 58% 100%);
  background-size: 240% 100%;
  mix-blend-mode: overlay;
  animation: shiny-sweep 3.6s ease-in-out infinite;
}

@keyframes shiny-title {
  0%,
  100% {
    background-position: 0% 50%;
  }
  50% {
    background-position: 100% 50%;
  }
}

@keyframes shiny-sweep {
  0%,
  55% {
    background-position: 180% 0;
  }
  100% {
    background-position: -40% 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .shiny-title,
  .shiny-title::after {
    animation: none;
  }
}
</style>
