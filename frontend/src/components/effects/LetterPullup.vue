<script setup lang="ts">
import type { CSSProperties } from 'vue';
import { computed, useAttrs } from 'vue';
import { cn, type ClassValue } from '@/utils/cn';

defineOptions({ inheritAttrs: false });

interface Props {
  as?: string;
  words: string;
  delay?: number;
}

const props = withDefaults(defineProps<Props>(), {
  as: 'span',
  delay: 0.05,
});

const attrs = useAttrs();
const letters = computed(() => Array.from(props.words));
const rootClass = computed(() => cn('letter-pullup', attrs.class as ClassValue));
const rootAttrs = computed(() => {
  const { class: _class, ...rest } = attrs;
  return rest;
});

function letterStyle(index: number): CSSProperties {
  return {
    animationDelay: `${index * props.delay}s`,
  };
}
</script>

<template>
  <component :is="props.as" v-bind="rootAttrs" :class="rootClass" :aria-label="props.words">
    <span
      v-for="(letter, index) in letters"
      :key="`${letter}-${index}`"
      aria-hidden="true"
      class="letter-pullup__char"
      :style="letterStyle(index)"
    >
      <span v-if="letter === ' '">&nbsp;</span>
      <span v-else>{{ letter }}</span>
    </span>
  </component>
</template>

<style scoped>
.letter-pullup {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
}

.letter-pullup__char {
  display: inline-block;
  opacity: 0;
  transform: translateY(100%);
  animation: letter-pullup-in 720ms cubic-bezier(0.16, 1, 0.3, 1) forwards;
}

@keyframes letter-pullup-in {
  from {
    opacity: 0;
    transform: translateY(100%);
  }

  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .letter-pullup__char {
    opacity: 1;
    transform: none;
    animation: none;
  }
}
</style>
