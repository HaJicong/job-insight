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
let active = false;
let ctx: CanvasRenderingContext2D | null = null;

function sizeCanvas() {
  const c = canvas.value;
  if (!c) return null;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  c.width = Math.floor(window.innerWidth * dpr);
  c.height = Math.floor(window.innerHeight * dpr);
  const context = c.getContext('2d');
  context?.setTransform(dpr, 0, 0, dpr, 0, 0);
  return context;
}

function activate() {
  const c = canvas.value;
  if (!c || active) return;
  active = true;
  c.style.display = 'block';
  ctx = sizeCanvas();
}

function deactivate() {
  const c = canvas.value;
  active = false;
  ctx = null;
  if (!c) return;
  c.width = 0;
  c.height = 0;
  c.style.display = 'none';
}

function onResize() {
  if (!active) return;
  ctx = sizeCanvas();
}

function draw(now: number) {
  const context = ctx ?? canvas.value?.getContext('2d') ?? null;
  if (!context) {
    raf = 0;
    deactivate();
    return;
  }
  context.clearRect(0, 0, window.innerWidth, window.innerHeight);
  sparks = sparks.filter((s) => now - s.t0 < props.duration);
  if (!sparks.length) {
    raf = 0;
    deactivate();
    return;
  }
  const color = props.color || cssVar('--brand');
  context.strokeStyle = color;
  context.shadowColor = color;
  context.shadowBlur = 10;
  context.lineWidth = 2;
  context.lineCap = 'round';
  for (const s of sparks) {
    const p = (now - s.t0) / props.duration;
    const eased = p * (2 - p);
    const d = eased * props.radius;
    const len = props.size * (1 - p);
    context.globalAlpha = 1 - p;
    context.beginPath();
    context.moveTo(s.x + Math.cos(s.angle) * d, s.y + Math.sin(s.angle) * d);
    context.lineTo(s.x + Math.cos(s.angle) * (d + len), s.y + Math.sin(s.angle) * (d + len));
    context.stroke();
  }
  raf = requestAnimationFrame(draw);
}

function onPointer(e: PointerEvent) {
  if (e.button !== 0 || prefersReducedMotion()) return;
  activate();
  const t0 = performance.now();
  const step = (Math.PI * 2) / props.count;
  for (let i = 0; i < props.count; i++) sparks.push({ x: e.clientX, y: e.clientY, angle: i * step, t0 });
  if (!raf) raf = requestAnimationFrame(draw);
}

onMounted(() => {
  window.addEventListener('resize', onResize);
  window.addEventListener('pointerdown', onPointer, { passive: true });
});
onBeforeUnmount(() => {
  cancelAnimationFrame(raf);
  raf = 0;
  sparks = [];
  window.removeEventListener('resize', onResize);
  window.removeEventListener('pointerdown', onPointer);
  deactivate();
});
</script>

<template>
  <canvas ref="canvas" class="click-spark" width="0" height="0" aria-hidden="true" />
</template>

<style scoped>
.click-spark {
  position: fixed;
  inset: 0;
  z-index: 9999;
  display: none;
  width: 100vw;
  height: 100vh;
  pointer-events: none;
}
</style>
