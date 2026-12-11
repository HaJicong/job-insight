<script setup lang="ts">
/**
 * 深空网格背景（纯 CSS/SVG，无 WebGL）：径向星云光晕 + 3% 透明度网格 + 闪烁星点 + 可选透视地平网格。
 * 铺满父容器（父元素需定位），不拦截事件。
 * Props：
 * - stars       星点数量，默认 120（0 关闭）
 * - grid        平面网格，默认 true
 * - gridOpacity 网格线透明度，默认 0.035
 * - floor       透视地平网格（Landing/登录页用），默认 false
 * - nebula      青/靛星云光晕，默认 true
 */
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{ stars?: number; grid?: boolean; gridOpacity?: number; floor?: boolean; nebula?: boolean }>(),
  { stars: 120, grid: true, gridOpacity: 0.035, floor: false, nebula: true },
);

/** 固定种子的伪随机，保证每次渲染星点位置一致 */
function rng(seed: number) {
  return () => {
    seed = (seed * 16807) % 2147483647;
    return (seed - 1) / 2147483646;
  };
}

const starList = computed(() => {
  const r = rng(20261210);
  return Array.from({ length: props.stars }, (_, i) => ({
    x: (r() * 100).toFixed(2),
    y: (r() * 100).toFixed(2),
    size: r() < 0.12 ? 1.6 : r() < 0.5 ? 1 : 0.6,
    group: i % 3,
    o: (0.35 + r() * 0.6).toFixed(2),
  }));
});
</script>

<template>
  <div class="starfield" aria-hidden="true">
    <div v-if="nebula" class="starfield__nebula" />
    <div v-if="grid" class="starfield__grid" :style="{ '--grid-o': gridOpacity }" />
    <svg v-if="stars" class="starfield__stars" width="100%" height="100%">
      <g v-for="g in 3" :key="g" :class="`twinkle-${g}`">
        <circle v-for="(s, i) in starList.filter((x) => x.group === g - 1)" :key="i" :cx="`${s.x}%`" :cy="`${s.y}%`" :r="s.size" :opacity="s.o" />
      </g>
    </svg>
    <div v-if="floor" class="starfield__floor"><div class="starfield__floor-plane" /></div>
  </div>
</template>

<style scoped>
.starfield {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}
.starfield__nebula {
  position: absolute;
  inset: -20%;
  background:
    radial-gradient(40% 35% at 18% 20%, rgba(45, 212, 230, 0.12), transparent 70%),
    radial-gradient(45% 40% at 85% 75%, rgba(124, 140, 255, 0.14), transparent 70%),
    radial-gradient(30% 30% at 60% 10%, rgba(192, 132, 252, 0.06), transparent 70%);
}
.starfield__grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(120, 160, 255, var(--grid-o)) 1px, transparent 1px),
    linear-gradient(90deg, rgba(120, 160, 255, var(--grid-o)) 1px, transparent 1px);
  background-size: 48px 48px;
  -webkit-mask-image: radial-gradient(ellipse 80% 70% at 50% 40%, #000 30%, transparent 100%);
  mask-image: radial-gradient(ellipse 80% 70% at 50% 40%, #000 30%, transparent 100%);
}
.starfield__stars {
  position: absolute;
  inset: 0;
  fill: #dbe8ff;
}
.twinkle-1 { animation: twinkle 5s ease-in-out infinite; }
.twinkle-2 { animation: twinkle 7s ease-in-out 1.5s infinite; }
.twinkle-3 { animation: twinkle 9s ease-in-out 3s infinite; }
.starfield__floor {
  position: absolute;
  left: -50%;
  right: -50%;
  bottom: 0;
  height: 40%;
  overflow: hidden;
  perspective: 520px;
  perspective-origin: 50% 0%;
  -webkit-mask-image: linear-gradient(to top, #000 0%, rgba(0, 0, 0, 0.55) 45%, transparent 90%);
  mask-image: linear-gradient(to top, #000 0%, rgba(0, 0, 0, 0.55) 45%, transparent 90%);
}
.starfield__floor-plane {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 320%;
  transform: rotateX(78deg);
  transform-origin: 50% 100%;
  background-image:
    linear-gradient(rgba(45, 212, 230, 0.3) 1px, transparent 1px),
    linear-gradient(90deg, rgba(124, 140, 255, 0.24) 1px, transparent 1px);
  background-size: 72px 72px;
  animation: floor-move 5s linear infinite;
}
@keyframes twinkle {
  50% { opacity: 0.35; }
}
@keyframes floor-move {
  to { background-position: 0 72px, 0 0; }
}
</style>
