<script setup lang="ts">
/**
 * 点击火花：在页面任意位置点击时迸出放射短线。挂在页面里一次即可（全屏透明画布，不拦截事件）。
 * Props：color（默认品牌青）、count 火花数、radius 扩散半径、size 线长、duration 毫秒
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { cssVar } from '@/theme/cssVar';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(
  defineProps<{ color?: string; count?: number; radius?: number; size?: number; duration?: number }>(),
  { color: undefined, count: 9, radius: 22, size: 9, duration: 420 },
);

interface Spark {
  x: number;
  y: number;
  angle: number;
  t0: number;
}

const canvas = ref<HTMLCanvasElement | null>(null);
let sparks: Spark[] = [];
let raf = 0;

function resize() {
  const c = canvas.value;
  if (!c) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  c.width = Math.floor(window.innerWidth * dpr);
  c.height = Math.floor(window.innerHeight * dpr);
  c.getContext('2d')?.setTransform(dpr, 0, 0, dpr, 0, 0);
}

function draw(now: number) {
  const ctx = canvas.value?.getContext('2d');
  if (!ctx) return;
  ctx.clearRect(0, 0, window.innerWidth, window.innerHeight);
  sparks = sparks.filter((s) => now - s.t0 < props.duration);
  const color = props.color || cssVar('--brand');
  for (const s of sparks) {
    const p = (now - s.t0) / props.duration;
    const eased = p * (2 - p);
    const d = eased * props.radius;
    const len = props.size * (1 - p);
    ctx.globalAlpha = 1 - p;
    ctx.strokeStyle = color;
    ctx.shadowColor = color;
    ctx.shadowBlur = 10;
    ctx.lineWidth = 2;
    ctx.lineCap = 'round';
    ctx.beginPath();
    ctx.moveTo(s.x + Math.cos(s.angle) * d, s.y + Math.sin(s.angle) * d);
    ctx.lineTo(s.x + Math.cos(s.angle) * (d + len), s.y + Math.sin(s.angle) * (d + len));
    ctx.stroke();
  }
  raf = sparks.length ? requestAnimationFrame(draw) : 0;
}

function onPointer(e: PointerEvent) {
  if (e.button !== 0 || prefersReducedMotion()) return;
  const t0 = performance.now();
  const step = (Math.PI * 2) / props.count;
  for (let i = 0; i < props.count; i++) sparks.push({ x: e.clientX, y: e.clientY, angle: i * step, t0 });
  if (!raf) raf = requestAnimationFrame(draw);
}

onMounted(() => {
  resize();
  window.addEventListener('resize', resize);
  window.addEventListener('pointerdown', onPointer, { passive: true });
});
onBeforeUnmount(() => {
  cancelAnimationFrame(raf);
  window.removeEventListener('resize', resize);
  window.removeEventListener('pointerdown', onPointer);
});
</script>

<template>
  <canvas ref="canvas" class="click-spark" aria-hidden="true" />
</template>

<style scoped>
.click-spark {
  position: fixed;
  inset: 0;
  z-index: 9999;
  width: 100vw;
  height: 100vh;
  pointer-events: none;
}
</style>
