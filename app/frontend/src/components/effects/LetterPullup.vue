<script setup lang="ts">
/**
 * 逐字上拉入场（移植自旧项目）。整句通过 aria-label 读出，单字对读屏隐藏。
 * Props：
 * - text        文本
 * - as          根标签，默认 span（标题用 h1）
 * - delay       相邻字的间隔 ms，默认 70
 * - startDelay  首字延迟 ms，默认 0
 * - gradient    是否用品牌渐变填充（按整句连续铺开，不会每字各自一段渐变）
 */
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{ text: string; as?: string; delay?: number; startDelay?: number; gradient?: boolean }>(),
  { as: 'span', delay: 70, startDelay: 0, gradient: false },
);

const letters = computed(() => Array.from(props.text));
</script>

<template>
  <component :is="as" class="letter-pullup" :aria-label="text">
    <span
      v-for="(ch, i) in letters"
      :key="`${ch}-${i}`"
      aria-hidden="true"
      class="letter-pullup__char"
      :class="{ 'is-gradient': gradient }"
      :style="{
        animationDelay: `${startDelay + i * delay}ms`,
        '--i': i,
        '--n': letters.length,
      }"
      >{{ ch === ' ' ? ' ' : ch }}</span
    >
  </component>
</template>

<style scoped>
.letter-pullup {
  display: inline-flex;
  flex-wrap: wrap;
}
.letter-pullup__char {
  display: inline-block;
  opacity: 0;
  transform: translateY(56%);
  filter: blur(5px);
  animation: pullup 540ms var(--ease-out-expo) forwards;
}
@media (prefers-reduced-motion: reduce) {
  .letter-pullup__char {
    opacity: 1;
    transform: none;
    filter: none;
    animation: none;
  }
}
.letter-pullup__char.is-gradient {
  background-image: linear-gradient(100deg, var(--text-1) 0%, var(--brand) 45%, var(--brand-2) 100%);
  background-size: calc(var(--n) * 100%) 100%;
  background-position: calc(var(--i) / max(var(--n) - 1, 1) * 100%) 0;
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
@keyframes pullup {
  to {
    opacity: 1;
    transform: translateY(0);
    filter: blur(0);
  }
}
</style>
