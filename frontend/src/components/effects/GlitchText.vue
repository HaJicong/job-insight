<script setup lang="ts">
import type { CSSProperties } from 'vue';
import { computed, useAttrs } from 'vue';
import { cn, type ClassValue } from '@/utils/cn';

defineOptions({ inheritAttrs: false });

interface Props {
  text?: string;
  children?: string;
  speed?: number;
  enableShadows?: boolean;
  enableOnHover?: boolean;
  className?: string;
}

const props = withDefaults(defineProps<Props>(), {
  text: '',
  children: '',
  speed: 0.5,
  enableShadows: true,
  enableOnHover: false,
  className: '',
});

const attrs = useAttrs();
const displayText = computed(() => props.text || props.children);
const rootClass = computed(() =>
  cn(
    'glitch-text',
    props.enableOnHover ? 'glitch-text--hover' : '',
    props.className,
    attrs.class as ClassValue,
  ),
);
const rootAttrs = computed(() => {
  const { class: _class, ...rest } = attrs;
  return rest;
});
const inlineStyles = computed(
  () =>
    ({
      '--glitch-after-duration': `${props.speed * 3}s`,
      '--glitch-before-duration': `${props.speed * 2}s`,
      '--glitch-after-shadow': props.enableShadows ? '-0.14em 0 #ff3347' : 'none',
      '--glitch-before-shadow': props.enableShadows ? '0.14em 0 #25eaff' : 'none',
    }) as CSSProperties,
);
</script>

<template>
  <span v-bind="rootAttrs" :class="rootClass" :style="inlineStyles" :data-text="displayText">
    {{ displayText }}
  </span>
</template>

<style scoped>
.glitch-text {
  position: relative;
  display: inline-block;
  color: inherit;
  font-weight: 900;
  line-height: 1;
  white-space: nowrap;
  user-select: none;
}

.glitch-text::before,
.glitch-text::after {
  position: absolute;
  top: 0;
  overflow: hidden;
  color: inherit;
  pointer-events: none;
  content: attr(data-text);
  background: var(--glitch-background, transparent);
  clip-path: inset(0 0 0 0);
}

.glitch-text::after {
  left: 0.12em;
  text-shadow: var(--glitch-after-shadow);
  animation: glitch-text-clip var(--glitch-after-duration) infinite linear alternate-reverse;
}

.glitch-text::before {
  left: -0.12em;
  text-shadow: var(--glitch-before-shadow);
  animation: glitch-text-clip var(--glitch-before-duration) infinite linear alternate-reverse;
}

.glitch-text--hover::before,
.glitch-text--hover::after {
  opacity: 0;
  content: '';
  animation: none;
}

.glitch-text--hover:hover::before,
.glitch-text--hover:hover::after {
  opacity: 1;
  content: attr(data-text);
}

.glitch-text--hover:hover::before {
  left: -0.12em;
  text-shadow: var(--glitch-before-shadow);
  animation: glitch-text-clip var(--glitch-before-duration) infinite linear alternate-reverse;
}

.glitch-text--hover:hover::after {
  left: 0.12em;
  text-shadow: var(--glitch-after-shadow);
  animation: glitch-text-clip var(--glitch-after-duration) infinite linear alternate-reverse;
}

@keyframes glitch-text-clip {
  0% {
    clip-path: inset(20% 0 50% 0);
  }

  5% {
    clip-path: inset(10% 0 60% 0);
  }

  10% {
    clip-path: inset(15% 0 55% 0);
  }

  15% {
    clip-path: inset(25% 0 35% 0);
  }

  20% {
    clip-path: inset(30% 0 40% 0);
  }

  25% {
    clip-path: inset(40% 0 20% 0);
  }

  30% {
    clip-path: inset(10% 0 60% 0);
  }

  35% {
    clip-path: inset(15% 0 55% 0);
  }

  40% {
    clip-path: inset(25% 0 35% 0);
  }

  45% {
    clip-path: inset(30% 0 40% 0);
  }

  50% {
    clip-path: inset(20% 0 50% 0);
  }

  55% {
    clip-path: inset(10% 0 60% 0);
  }

  60% {
    clip-path: inset(15% 0 55% 0);
  }

  65% {
    clip-path: inset(25% 0 35% 0);
  }

  70% {
    clip-path: inset(30% 0 40% 0);
  }

  75% {
    clip-path: inset(40% 0 20% 0);
  }

  80% {
    clip-path: inset(20% 0 50% 0);
  }

  85% {
    clip-path: inset(10% 0 60% 0);
  }

  90% {
    clip-path: inset(15% 0 55% 0);
  }

  95% {
    clip-path: inset(25% 0 35% 0);
  }

  100% {
    clip-path: inset(30% 0 40% 0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .glitch-text::before,
  .glitch-text::after {
    animation: none;
  }
}
</style>
