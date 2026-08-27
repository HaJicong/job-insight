<template>
  <div ref="containerRef" class="click-spark-root" @click.capture="handleClick">
    <canvas ref="canvasRef" class="click-spark-canvas" aria-hidden="true"></canvas>
    <slot />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';

interface Spark {
  x: number;
  y: number;
  angle: number;
  startTime: number;
}

const props = withDefaults(
  defineProps<{
    sparkColor?: string;
    color?: string;
    sparkSize?: number;
    sparkRadius?: number;
    sparkCount?: number;
    duration?: number;
    easing?: 'linear' | 'ease-in' | 'ease-out' | 'ease-in-out';
    extraScale?: number;
  }>(),
  {
    sparkColor: undefined,
    color: '#ff4fb8',
    sparkSize: 10,
    sparkRadius: 22,
    sparkCount: 10,
    duration: 420,
    easing: 'ease-out',
    extraScale: 1,
  },
);

const containerRef = ref<HTMLDivElement | null>(null);
const canvasRef = ref<HTMLCanvasElement | null>(null);
const sparks = ref<Spark[]>([]);
const animationId = ref<number | null>(null);
const reduceMotion = ref(false);

const resolvedColor = computed(() => props.sparkColor || props.color);

const easeFunc = computed(() => {
  switch (props.easing) {
    case 'ease-in':
      return (t: number) => t * t;
    case 'ease-in-out':
      return (t: number) => (t < 0.5 ? 2 * t * t : -1 + (4 - 2 * t) * t);
    case 'linear':
      return (t: number) => t;
    case 'ease-out':
    default:
      return (t: number) => t * (2 - t);
  }
});

function resizeCanvas() {
  const canvas = canvasRef.value;
  if (!canvas) return;
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  canvas.width = Math.floor(window.innerWidth * dpr);
  canvas.height = Math.floor(window.innerHeight * dpr);
  canvas.style.width = `${window.innerWidth}px`;
  canvas.style.height = `${window.innerHeight}px`;
  const ctx = canvas.getContext('2d');
  ctx?.setTransform(dpr, 0, 0, dpr, 0, 0);
}

function draw(timestamp: number) {
  const canvas = canvasRef.value;
  const ctx = canvas?.getContext('2d');
  if (!canvas || !ctx) return;

  ctx.clearRect(0, 0, window.innerWidth, window.innerHeight);

  sparks.value = sparks.value.filter((spark) => timestamp - spark.startTime < props.duration);

  sparks.value.forEach((spark) => {
    const elapsed = timestamp - spark.startTime;
    const progress = Math.min(elapsed / props.duration, 1);
    const eased = easeFunc.value(progress);
    const distance = eased * props.sparkRadius * props.extraScale;
    const length = props.sparkSize * (1 - progress);
    const opacity = 1 - progress;

    const startX = spark.x + Math.cos(spark.angle) * distance;
    const startY = spark.y + Math.sin(spark.angle) * distance;
    const endX = spark.x + Math.cos(spark.angle) * (distance + length);
    const endY = spark.y + Math.sin(spark.angle) * (distance + length);

    ctx.save();
    ctx.globalAlpha = opacity;
    ctx.strokeStyle = resolvedColor.value;
    ctx.shadowColor = resolvedColor.value;
    ctx.shadowBlur = 12;
    ctx.lineWidth = 2;
    ctx.lineCap = 'round';
    ctx.beginPath();
    ctx.moveTo(startX, startY);
    ctx.lineTo(endX, endY);
    ctx.stroke();
    ctx.restore();
  });

  if (sparks.value.length > 0) {
    animationId.value = window.requestAnimationFrame(draw);
  } else {
    animationId.value = null;
  }
}

function handleClick(event: MouseEvent) {
  if (reduceMotion.value || event.button !== 0) return;
  const angleStep = (Math.PI * 2) / props.sparkCount;
  const now = performance.now();
  sparks.value.push(
    ...Array.from({ length: props.sparkCount }, (_, index) => ({
      x: event.clientX,
      y: event.clientY,
      angle: index * angleStep,
      startTime: now,
    })),
  );

  if (animationId.value === null) {
    animationId.value = window.requestAnimationFrame(draw);
  }
}

onMounted(() => {
  reduceMotion.value = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  resizeCanvas();
  window.addEventListener('resize', resizeCanvas);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCanvas);
  if (animationId.value !== null) window.cancelAnimationFrame(animationId.value);
});

watch(resolvedColor, () => {
  if (animationId.value === null && sparks.value.length > 0) {
    animationId.value = window.requestAnimationFrame(draw);
  }
});
</script>

<style scoped>
.click-spark-root {
  min-height: 100vh;
}

.click-spark-canvas {
  position: fixed;
  inset: 0;
  z-index: 9999;
  width: 100vw;
  height: 100vh;
  pointer-events: none;
}
</style>
