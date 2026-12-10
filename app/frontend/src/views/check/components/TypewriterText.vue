<script setup lang="ts">
/**
 * 打字机文字：逐字显示，结束后光标消失；text 变化时重打。「减少动态效果」时直接显示全文。
 * Props：text；cps 每秒字数（默认 60，总时长封顶 3.5 秒）
 */
import { onBeforeUnmount, ref, watch } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(defineProps<{ text: string; cps?: number }>(), { cps: 60 });
const shown = ref('');
const typing = ref(false);
let raf = 0;

function play(text: string) {
  cancelAnimationFrame(raf);
  if (prefersReducedMotion() || !text) {
    shown.value = text;
    typing.value = false;
    return;
  }
  const chars = Array.from(text);
  const duration = Math.min((chars.length / props.cps) * 1000, 3500);
  const t0 = performance.now();
  typing.value = true;
  const step = (now: number) => {
    const n = Math.min(chars.length, Math.ceil(((now - t0) / duration) * chars.length));
    shown.value = chars.slice(0, n).join('');
    if (n < chars.length) raf = requestAnimationFrame(step);
    else typing.value = false;
  };
  raf = requestAnimationFrame(step);
}

watch(() => props.text, play, { immediate: true });
onBeforeUnmount(() => cancelAnimationFrame(raf));
</script>

<template>
  <p class="tw" :aria-label="text">
    <span aria-hidden="true">{{ shown }}</span><i v-if="typing" class="tw__caret" aria-hidden="true" />
  </p>
</template>

<style scoped>
.tw {
  margin: 0;
  white-space: pre-wrap;
}
.tw__caret {
  display: inline-block;
  width: 2px;
  height: 1.1em;
  margin-left: 2px;
  vertical-align: text-bottom;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
  animation: caret 0.9s steps(1) infinite;
}
@keyframes caret {
  50% { opacity: 0; }
}
</style>
