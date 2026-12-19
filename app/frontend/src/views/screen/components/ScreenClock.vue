<script setup lang="ts">
/**
 * 大屏右上角实时时钟（独立组件，隔离 1Hz 定时器更新，避免整页大屏每秒重渲染）。
 * 页面不可见时暂停计时，恢复可见时立即同步。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';

const WEEKDAYS = '日一二三四五六';

const clock = ref('');
const today = ref('');
let lastDayKey = -1;
let timer: ReturnType<typeof setInterval> | null = null;

function pad(n: number): string {
  return String(n).padStart(2, '0');
}

function update() {
  const d = new Date();
  clock.value = `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
  const dayKey = d.getFullYear() * 10000 + (d.getMonth() + 1) * 100 + d.getDate();
  if (dayKey !== lastDayKey) {
    lastDayKey = dayKey;
    today.value = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} 星期${WEEKDAYS[d.getDay()]}`;
  }
}

function start() {
  if (timer) return;
  update();
  timer = setInterval(update, 1000);
}

function stop() {
  if (!timer) return;
  clearInterval(timer);
  timer = null;
}

function onVisibility() {
  if (document.hidden) stop();
  else start();
}

update();

onMounted(() => {
  document.addEventListener('visibilitychange', onVisibility);
  if (!document.hidden) start();
});

onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', onVisibility);
  stop();
});
</script>

<template>
  <div class="hd__clock">
    <b class="hd__time num">{{ clock }}</b>
    <span class="hd__date">{{ today }}</span>
  </div>
</template>

<style scoped>
.hd__clock {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  line-height: 1.1;
}
.hd__clock b {
  font-size: 26px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--brand);
  text-shadow: var(--text-glow);
}
.hd__clock span {
  font-size: 12px;
  color: var(--text-3);
}
html[data-theme='obsidian'] .hd__clock {
  gap: 2px;
}
html[data-theme='obsidian'] .hd__clock .hd__time {
  font-size: 22px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #f2f4f7;
  text-shadow: none;
}
html[data-theme='obsidian'] .hd__clock .hd__date {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
html[data-theme='obsidian'] .hd__clock .hd__date::before {
  content: '';
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--brand);
  flex-shrink: 0;
}
</style>
