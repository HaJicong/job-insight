<script setup lang="ts">
import type { SimpleIcon } from 'simple-icons';
import {
  siApacheflink,
  siApachehadoop,
  siApachekafka,
  siApachespark,
  siDocker,
  siJavascript,
  siMysql,
  siNodedotjs,
  siPython,
  siPytorch,
  siRedis,
  siSpringboot,
  siTensorflow,
  siTypescript,
  siVuedotjs,
} from 'simple-icons';
import { onBeforeUnmount, onMounted, ref } from 'vue';

interface CloudItem {
  label: string;
  icon?: SimpleIcon;
  color: string;
}

interface SphereItem extends CloudItem {
  x: number;
  y: number;
  z: number;
}

interface Rgb {
  r: number;
  g: number;
  b: number;
}

const items: CloudItem[] = [
  { label: 'Python', icon: siPython, color: '#f9d54a' },
  { label: 'Spark', icon: siApachespark, color: '#f99d2a' },
  { label: 'Hadoop', icon: siApachehadoop, color: '#f7ce3e' },
  { label: 'Kafka', icon: siApachekafka, color: '#f8fafc' },
  { label: 'MySQL', icon: siMysql, color: '#7bc8f6' },
  { label: 'PyTorch', icon: siPytorch, color: '#ff7b5c' },
  { label: 'TensorFlow', icon: siTensorflow, color: '#ffaf4a' },
  { label: 'Vue', icon: siVuedotjs, color: '#42d392' },
  { label: 'TypeScript', icon: siTypescript, color: '#75a7ff' },
  { label: 'JavaScript', icon: siJavascript, color: '#f7df1e' },
  { label: 'Spring', icon: siSpringboot, color: '#80df64' },
  { label: 'Node.js', icon: siNodedotjs, color: '#8ee88d' },
  { label: 'Redis', icon: siRedis, color: '#ff6b6b' },
  { label: 'Flink', icon: siApacheflink, color: '#f56991' },
  { label: 'Docker', icon: siDocker, color: '#6fb8ff' },
  { label: 'LLM', color: '#c7d2fe' },
  { label: 'RAG', color: '#99f6e4' },
  { label: 'NLP', color: '#f0abfc' },
  { label: 'DataX', color: '#fde68a' },
  { label: 'ECharts', color: '#fda4af' },
];

const canvasRef = ref<HTMLCanvasElement | null>(null);
const sphereItems = ref<SphereItem[]>([]);
const isDragging = ref(false);
const lastMouse = { x: 0, y: 0 };
const rotation = { x: -0.12, y: 0.18 };
const velocity = { x: 0.001, y: 0.0028 };
let animationId = 0;
let reduceMotion = false;

function buildSphere() {
  const count = items.length;
  const goldenAngle = Math.PI * (3 - Math.sqrt(5));
  sphereItems.value = items.map((item, index) => {
    const y = 1 - (index / Math.max(count - 1, 1)) * 2;
    const radius = Math.sqrt(1 - y * y);
    const theta = goldenAngle * index;
    return {
      ...item,
      x: Math.cos(theta) * radius,
      y,
      z: Math.sin(theta) * radius,
    };
  });
}

function resizeCanvas() {
  const canvas = canvasRef.value;
  if (!canvas) return;
  const rect = canvas.getBoundingClientRect();
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = Math.max(1, Math.floor(rect.width * dpr));
  canvas.height = Math.max(1, Math.floor(rect.height * dpr));
  const ctx = canvas.getContext('2d');
  ctx?.setTransform(dpr, 0, 0, dpr, 0, 0);
}

function roundedRect(ctx: CanvasRenderingContext2D, x: number, y: number, width: number, height: number, radius: number) {
  const r = Math.min(radius, width / 2, height / 2);
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.arcTo(x + width, y, x + width, y + height, r);
  ctx.arcTo(x + width, y + height, x, y + height, r);
  ctx.arcTo(x, y + height, x, y, r);
  ctx.arcTo(x, y, x + width, y, r);
  ctx.closePath();
}

function rotatePoint(item: SphereItem) {
  const cosY = Math.cos(rotation.y);
  const sinY = Math.sin(rotation.y);
  const cosX = Math.cos(rotation.x);
  const sinX = Math.sin(rotation.x);

  const x1 = item.x * cosY - item.z * sinY;
  const z1 = item.x * sinY + item.z * cosY;
  const y1 = item.y * cosX - z1 * sinX;
  const z2 = item.y * sinX + z1 * cosX;

  return { x: x1, y: y1, z: z2 };
}

function hexToRgb(hex: string): Rgb {
  const normalized = hex.replace('#', '');
  const value = Number.parseInt(normalized, 16);
  return {
    r: (value >> 16) & 255,
    g: (value >> 8) & 255,
    b: value & 255,
  };
}

function mixRgb(color: Rgb, overlay: Rgb, amount: number) {
  return {
    r: Math.round(color.r * (1 - amount) + overlay.r * amount),
    g: Math.round(color.g * (1 - amount) + overlay.g * amount),
    b: Math.round(color.b * (1 - amount) + overlay.b * amount),
  };
}

function rgba(color: Rgb, alpha: number) {
  return `rgba(${color.r}, ${color.g}, ${color.b}, ${alpha})`;
}

function drawIcon(ctx: CanvasRenderingContext2D, item: CloudItem, x: number, y: number, size: number, alpha: number) {
  const color = mixRgb(hexToRgb(item.color), { r: 214, g: 226, b: 244 }, 0.24);
  const iconAlpha = Math.min(0.95, alpha * 0.95);

  ctx.save();
  ctx.globalAlpha = iconAlpha;
  ctx.shadowColor = rgba(color, 1);
  ctx.shadowBlur = 12 * iconAlpha;

  roundedRect(ctx, x - size / 2, y - size / 2, size, size, size * 0.28);
  ctx.fillStyle = 'rgba(12, 18, 31, 0.46)';
  ctx.fill();
  ctx.strokeStyle = 'rgba(226, 232, 240, 0.14)';
  ctx.lineWidth = 1;
  ctx.stroke();

  ctx.fillStyle = rgba(color, 0.94);
  if (item.icon && typeof Path2D !== 'undefined') {
    const path = new Path2D(item.icon.path);
    const scale = size * 0.022;
    ctx.translate(x - size * 0.265, y - size * 0.265);
    ctx.scale(scale, scale);
    ctx.fill(path);
  } else {
    ctx.font = `800 ${Math.max(10, size * 0.24)}px Inter, system-ui, sans-serif`;
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.fillText(item.label, x, y);
  }

  ctx.restore();
}

function render() {
  const canvas = canvasRef.value;
  const ctx = canvas?.getContext('2d');
  if (!canvas || !ctx) return;

  const width = canvas.clientWidth;
  const height = canvas.clientHeight;
  const centerX = width / 2;
  const centerY = height / 2;
  const radiusX = width * 0.31;
  const radiusY = height * 0.28;
  const glowRadius = Math.max(radiusX, radiusY);

  ctx.clearRect(0, 0, width, height);

  const glow = ctx.createRadialGradient(centerX, centerY, 0, centerX, centerY, glowRadius * 1.05);
  glow.addColorStop(0, 'rgba(191, 219, 254, 0.028)');
  glow.addColorStop(0.52, 'rgba(251, 207, 232, 0.011)');
  glow.addColorStop(1, 'rgba(0, 0, 0, 0)');
  ctx.fillStyle = glow;
  ctx.fillRect(0, 0, width, height);

  const projected = sphereItems.value
    .map((item) => {
      const rotated = rotatePoint(item);
      const perspective = 0.78 + (rotated.z + 1) * 0.13;
      return {
        ...item,
        screenX: centerX + rotated.x * radiusX * perspective,
        screenY: centerY + rotated.y * radiusY * perspective,
        depth: rotated.z,
        size: Math.min(50, Math.max(31, Math.min(width, height) * 0.1 + perspective * 22)),
        alpha: 0.2 + (rotated.z + 1) * 0.28,
      };
    })
    .sort((a, b) => a.depth - b.depth);

  const bounds = projected.reduce(
    (acc, item) => {
      const half = item.size / 2;
      return {
        left: Math.min(acc.left, item.screenX - half),
        right: Math.max(acc.right, item.screenX + half),
        top: Math.min(acc.top, item.screenY - half),
        bottom: Math.max(acc.bottom, item.screenY + half),
      };
    },
    { left: Number.POSITIVE_INFINITY, right: Number.NEGATIVE_INFINITY, top: Number.POSITIVE_INFINITY, bottom: Number.NEGATIVE_INFINITY },
  );
  const offsetX = centerX - (bounds.left + bounds.right) / 2;
  const offsetY = centerY - (bounds.top + bounds.bottom) / 2;

  projected.forEach((item) => {
    drawIcon(ctx, item, item.screenX + offsetX, item.screenY + offsetY, item.size, item.alpha);
  });

  if (!reduceMotion && !isDragging.value) {
    rotation.x += velocity.x;
    rotation.y += velocity.y;
  }
  animationId = window.requestAnimationFrame(render);
}

function handlePointerDown(event: PointerEvent) {
  isDragging.value = true;
  lastMouse.x = event.clientX;
  lastMouse.y = event.clientY;
  canvasRef.value?.setPointerCapture(event.pointerId);
}

function handlePointerMove(event: PointerEvent) {
  if (!isDragging.value) return;
  const dx = event.clientX - lastMouse.x;
  const dy = event.clientY - lastMouse.y;
  rotation.y += dx * 0.008;
  rotation.x += dy * 0.008;
  lastMouse.x = event.clientX;
  lastMouse.y = event.clientY;
}

function handlePointerUp(event: PointerEvent) {
  isDragging.value = false;
  canvasRef.value?.releasePointerCapture(event.pointerId);
}

onMounted(() => {
  reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  buildSphere();
  resizeCanvas();
  window.addEventListener('resize', resizeCanvas);
  animationId = window.requestAnimationFrame(render);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCanvas);
  window.cancelAnimationFrame(animationId);
});
</script>

<template>
  <canvas
    ref="canvasRef"
    class="icon-cloud"
    aria-label="岗位技术栈图标云"
    @pointerdown="handlePointerDown"
    @pointermove="handlePointerMove"
    @pointerup="handlePointerUp"
    @pointercancel="handlePointerUp"
  ></canvas>
</template>

<style scoped>
.icon-cloud {
  display: block;
  width: 100%;
  height: 100%;
  min-height: 0;
  cursor: grab;
  touch-action: none;
}

.icon-cloud:active {
  cursor: grabbing;
}

@media (max-width: 640px) {
  .icon-cloud {
    width: 100%;
    height: 100%;
    min-height: 0;
  }
}
</style>
