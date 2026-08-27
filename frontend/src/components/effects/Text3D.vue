<script setup lang="ts">
import type { CSSProperties } from 'vue';
import { computed, useAttrs } from 'vue';
import { cn, type ClassValue } from '@/utils/cn';

defineOptions({ inheritAttrs: false });

interface Props {
  as?: string;
  textColor?: string;
  letterSpacing?: number;
  strokeColor?: string;
  shadowColor?: string;
  strokeSize?: number;
  shadow1Size?: number;
  shadow2Size?: number;
  animate?: boolean;
  animationDuration?: number;
}

const props = withDefaults(defineProps<Props>(), {
  as: 'div',
  textColor: 'white',
  letterSpacing: 0,
  strokeColor: 'black',
  shadowColor: 'yellow',
  strokeSize: 20,
  shadow1Size: 7,
  shadow2Size: 10,
  animate: true,
  animationDuration: 1500,
});

const attrs = useAttrs();
const rootClass = computed(() =>
  cn('text-3d', props.animate ? 'text-3d--animate' : '', attrs.class as ClassValue),
);
const rootAttrs = computed(() => {
  const { class: _class, ...rest } = attrs;
  return rest;
});
const rootStyle = computed(
  () =>
    ({
      '--text-3d-color': props.textColor,
      '--text-3d-letter-spacing': `${props.letterSpacing}ch`,
      '--text-3d-stroke-color': props.strokeColor,
      '--text-3d-shadow-color': props.shadowColor,
      '--text-3d-stroke-size': `${props.strokeSize}px`,
      '--text-3d-shadow-1': `${props.shadow1Size}px`,
      '--text-3d-shadow-2': `${props.shadow2Size}px`,
      '--text-3d-duration': `${props.animationDuration}ms`,
    }) as CSSProperties,
);
</script>

<template>
  <component :is="props.as" v-bind="rootAttrs" :class="rootClass" :style="rootStyle">
    <slot />
  </component>
</template>

<style scoped>
.text-3d {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--text-3d-color);
  letter-spacing: var(--text-3d-letter-spacing);
  paint-order: stroke fill;
  -webkit-text-stroke: var(--text-3d-stroke-size) var(--text-3d-stroke-color);
  text-shadow:
    var(--text-3d-shadow-1) var(--text-3d-shadow-1) 0 var(--text-3d-stroke-color),
    var(--text-3d-shadow-2) var(--text-3d-shadow-2) 0 var(--text-3d-shadow-color);
}

.text-3d--animate {
  transform-origin: center;
  animation: text-3d-wiggle var(--text-3d-duration) ease-in-out infinite alternate;
}

@keyframes text-3d-wiggle {
  0%,
  50%,
  100% {
    transform: rotate(0deg);
  }

  12% {
    transform: rotate(2deg);
  }

  25% {
    transform: rotate(-2deg);
  }

  38% {
    transform: rotate(1deg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .text-3d--animate {
    animation: none;
  }
}
</style>
