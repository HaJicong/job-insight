<script setup lang="ts">
/**
 * 打字机文本：animate 为 true 时逐字显示（总时长封顶约 1.4 秒），结束发出 done；
 * 「减少动态效果」或 animate=false 时直接显示全文。整句通过 aria-label 一次读出。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(defineProps<{ text: string; animate?: boolean }>(), { animate: false });
const emit = defineEmits<{ done: [] }>();

const shown = ref(props.animate ? 0 : props.text.length);
const typing = ref(false);
let timer = 0;

onMounted(() => {
  const total = props.text.length;
  if (!props.animate || prefersReducedMotion() || total === 0) {
    shown.value = total;
    emit('done');
    return;
  }
  typing.value = true;
  const step = Math.max(1, Math.ceil(total / 70)); // 约 70 帧 × 20ms
  timer = window.setInterval(() => {
    shown.value = Math.min(total, shown.value + step);
    if (shown.value >= total) {
      window.clearInterval(timer);
      typing.value = false;
      emit('done');
    }
  }, 20);
});
onBeforeUnmount(() => window.clearInterval(timer));
</script>

<template>
  <p class="tw" :aria-label="text">
    <span aria-hidden="true">{{ text.slice(0, shown) }}</span><i v-if="typing" class="tw__caret" aria-hidden="true" />
  </p>
</template>

<style scoped>
.tw {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}
.tw__caret {
  display: inline-block;
  width: 2px;
  height: 1.05em;
  margin-left: 2px;
  vertical-align: -0.15em;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
  animation: caret 0.8s steps(1) infinite;
}
@keyframes caret {
  50% { opacity: 0; }
}
</style>
