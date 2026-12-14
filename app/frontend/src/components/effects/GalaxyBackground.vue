<script setup lang="ts">
/**
 * 星系粒子背景（ogl / WebGL，移植自旧项目并按新令牌改造）。
 * 铺满父容器（父元素需定位）。不支持 WebGL 时静默不渲染，底色由页面负责。
 * 「减少动态效果」时只画一帧静止星空；页面隐藏或滚出视口时暂停渲染。
 *
 * Props：
 * - density     星点密度，1 为标准，大屏建议 0.6–0.8
 * - brightness  整体亮度倍率，1 为标准
 * - glowIntensity 单颗星光晕强度
 * - hueShift / saturation 星色（默认偏青靛）
 * - speed / starSpeed / rotationSpeed / twinkleIntensity 动态参数
 * - mouseInteraction / mouseRepulsion / repulsionStrength 鼠标交互
 * - dpr         渲染分辨率倍率（性能敏感，默认 1）
 * - maxFps      最大帧率上限（0 为不限频跟随显示器刷新率）
 */
import { Color, Mesh, Program, Renderer, Triangle } from 'ogl';
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { prefersReducedMotion } from '@/utils/motion';

const props = withDefaults(
  defineProps<{
    density?: number;
    brightness?: number;
    glowIntensity?: number;
    hueShift?: number;
    saturation?: number;
    speed?: number;
    starSpeed?: number;
    rotationSpeed?: number;
    twinkleIntensity?: number;
    mouseInteraction?: boolean;
    mouseRepulsion?: boolean;
    repulsionStrength?: number;
    focal?: [number, number];
    dpr?: number;
    maxFps?: number;
  }>(),
  {
    density: 1,
    brightness: 1,
    glowIntensity: 0.32,
    hueShift: 190,
    saturation: 0.45,
    speed: 1,
    starSpeed: 0.4,
    rotationSpeed: 0.03,
    twinkleIntensity: 0.35,
    mouseInteraction: true,
    mouseRepulsion: true,
    repulsionStrength: 1.6,
    focal: () => [0.5, 0.5],
    dpr: 1,
    maxFps: 0,
  },
);

const vertex = /* glsl */ `
attribute vec2 uv;
attribute vec2 position;
varying vec2 vUv;
void main() {
  vUv = uv;
  gl_Position = vec4(position, 0, 1);
}
`;

const fragment = /* glsl */ `
precision highp float;
uniform float uTime;
uniform vec3 uResolution;
uniform vec2 uFocal;
uniform float uStarSpeed;
uniform float uDensity;
uniform float uHueShift;
uniform float uSpeed;
uniform vec2 uMouse;
uniform float uGlowIntensity;
uniform float uSaturation;
uniform bool uMouseRepulsion;
uniform float uTwinkleIntensity;
uniform float uRotationSpeed;
uniform float uRepulsionStrength;
uniform float uMouseActiveFactor;
uniform float uBrightness;
varying vec2 vUv;

#define NUM_LAYER 4.0
#define STAR_COLOR_CUTOFF 0.2
#define MAT45 mat2(0.7071, -0.7071, 0.7071, 0.7071)
#define PERIOD 3.0

float Hash21(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}
float tri(float x) { return abs(fract(x) * 2.0 - 1.0); }
float tris(float x) { float t = fract(x); return 1.0 - smoothstep(0.0, 1.0, abs(2.0 * t - 1.0)); }
float trisn(float x) { float t = fract(x); return 2.0 * (1.0 - smoothstep(0.0, 1.0, abs(2.0 * t - 1.0))) - 1.0; }
vec3 hsv2rgb(vec3 c) {
  vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
  vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
  return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}
float Star(vec2 uv, float flare) {
  float d = length(uv);
  float m = (0.05 * uGlowIntensity) / d;
  float rays = smoothstep(0.0, 1.0, 1.0 - abs(uv.x * uv.y * 1000.0));
  m += rays * flare * uGlowIntensity;
  uv *= MAT45;
  rays = smoothstep(0.0, 1.0, 1.0 - abs(uv.x * uv.y * 1000.0));
  m += rays * 0.3 * flare * uGlowIntensity;
  m *= smoothstep(1.0, 0.2, d);
  return m;
}
vec3 StarLayer(vec2 uv) {
  vec3 col = vec3(0.0);
  vec2 gv = fract(uv) - 0.5;
  vec2 id = floor(uv);
  float hueShiftNorm = uHueShift / 360.0;
  float tSpeed = uTime * uSpeed;
  for (int y = -1; y <= 1; y++) {
    for (int x = -1; x <= 1; x++) {
      vec2 offset = vec2(float(x), float(y));
      vec2 si = id + offset;
      float seed = Hash21(si);
      vec2 pad = vec2(tris(seed * 34.0 + tSpeed / 10.0), tris(seed * 38.0 + tSpeed / 30.0)) - 0.5;
      vec2 dUv = gv - offset - pad;
      if (dot(dUv, dUv) >= 1.0) continue;
      float size = fract(seed * 345.32);
      float glossLocal = tri(uStarSpeed / (PERIOD * seed + 1.0));
      float flareSize = smoothstep(0.9, 1.0, size) * glossLocal;
      float red = smoothstep(STAR_COLOR_CUTOFF, 1.0, Hash21(si + 1.0)) + STAR_COLOR_CUTOFF;
      float blu = smoothstep(STAR_COLOR_CUTOFF, 1.0, Hash21(si + 3.0)) + STAR_COLOR_CUTOFF;
      float grn = min(red, blu) * seed;
      vec3 base = vec3(red, grn, blu);
      float hue = atan(base.g - base.r, base.b - base.r) / (2.0 * 3.14159) + 0.5;
      hue = fract(hue + hueShiftNorm);
      float sat = length(base - vec3(dot(base, vec3(0.299, 0.587, 0.114)))) * uSaturation;
      float val = max(max(base.r, base.g), base.b);
      base = hsv2rgb(vec3(hue, sat, val));
      float star = Star(dUv, flareSize);
      float twinkle = trisn(tSpeed + seed * 6.2831) * 0.5 + 1.0;
      twinkle = mix(1.0, twinkle, uTwinkleIntensity);
      col += star * twinkle * size * base;
    }
  }
  return col;
}
void main() {
  vec2 focalPx = uFocal * uResolution.xy;
  vec2 uv = (vUv * uResolution.xy - focalPx) / uResolution.y;
  if (uMouseActiveFactor > 0.0001) {
    if (uMouseRepulsion) {
      vec2 mousePosUV = (uMouse * uResolution.xy - focalPx) / uResolution.y;
      float mouseDist = length(uv - mousePosUV);
      vec2 repulsion = normalize(uv - mousePosUV) * (uRepulsionStrength / (mouseDist + 0.1));
      uv += repulsion * 0.05 * uMouseActiveFactor;
    } else {
      uv += (uMouse - vec2(0.5)) * 0.1 * uMouseActiveFactor;
    }
  }
  float a = uTime * uRotationSpeed;
  uv = mat2(cos(a), -sin(a), sin(a), cos(a)) * uv;
  vec3 col = vec3(0.0);
  for (float i = 0.0; i < 1.0; i += 1.0 / NUM_LAYER) {
    float depth = fract(i + uStarSpeed * uSpeed);
    float scale = mix(20.0 * uDensity, 0.5 * uDensity, depth);
    float fade = depth * smoothstep(1.0, 0.9, depth);
    col += StarLayer(uv * scale + i * 453.32) * fade;
  }
  col *= uBrightness;
  float alpha = min(smoothstep(0.0, 0.3, length(col)), 1.0);
  gl_FragColor = vec4(col, alpha);
}
`;

const host = ref<HTMLDivElement | null>(null);
let teardown: (() => void) | null = null;
let onDprChange: (() => void) | null = null;
let program: Program | null = null;

function syncUniforms() {
  if (!program) return;
  const u = program.uniforms;
  u.uDensity.value = props.density;
  u.uBrightness.value = props.brightness;
  u.uGlowIntensity.value = props.glowIntensity;
  u.uHueShift.value = props.hueShift;
  u.uSaturation.value = props.saturation;
  u.uSpeed.value = props.speed;
  u.uRotationSpeed.value = props.rotationSpeed;
  u.uTwinkleIntensity.value = props.twinkleIntensity;
  u.uMouseRepulsion.value = props.mouseRepulsion;
  u.uRepulsionStrength.value = props.repulsionStrength;
  const focalArr = u.uFocal.value as Float32Array;
  focalArr[0] = props.focal[0];
  focalArr[1] = props.focal[1];
}

function setup(el: HTMLDivElement) {
  let renderer: Renderer;
  try {
    renderer = new Renderer({ alpha: true, premultipliedAlpha: false, dpr: props.dpr });
    if (!renderer.gl) return;
  } catch {
    return; // 无 WebGL：静默降级
  }
  const gl = renderer.gl;
  gl.enable(gl.BLEND);
  gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
  gl.clearColor(0, 0, 0, 0);

  const prog = new Program(gl, {
    vertex,
    fragment,
    uniforms: {
      uTime: { value: 0 },
      uResolution: { value: new Color(1, 1, 1) },
      uFocal: { value: new Float32Array(props.focal) },
      uStarSpeed: { value: 0 },
      uDensity: { value: props.density },
      uHueShift: { value: props.hueShift },
      uSpeed: { value: props.speed },
      uMouse: { value: new Float32Array([0.5, 0.5]) },
      uGlowIntensity: { value: props.glowIntensity },
      uSaturation: { value: props.saturation },
      uMouseRepulsion: { value: props.mouseRepulsion },
      uTwinkleIntensity: { value: props.twinkleIntensity },
      uRotationSpeed: { value: props.rotationSpeed },
      uRepulsionStrength: { value: props.repulsionStrength },
      uMouseActiveFactor: { value: 0 },
      uBrightness: { value: props.brightness },
    },
  });
  program = prog;
  const mesh = new Mesh(gl, { geometry: new Triangle(gl), program: prog });
  const canvas = gl.canvas as HTMLCanvasElement;
  canvas.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;display:block;';
  el.appendChild(canvas);

  const reduced = prefersReducedMotion();
  const mouse = { x: 0.5, y: 0.5, tx: 0.5, ty: 0.5, active: 0, target: 0 };
  let raf = 0;
  let lastRender = 0;
  let visible = true;
  let inView = true;
  let cachedRect = el.getBoundingClientRect();

  const render = () => renderer.render({ scene: mesh });
  const updateRect = () => {
    cachedRect = el.getBoundingClientRect();
  };

  function resize() {
    renderer.setSize(el.clientWidth || 1, el.clientHeight || 1);
    prog.uniforms.uResolution.value = new Color(gl.canvas.width, gl.canvas.height, gl.canvas.width / gl.canvas.height);
    updateRect();
    if (reduced) render();
  }

  onDprChange = () => {
    if (renderer.dpr === props.dpr) return;
    renderer.dpr = props.dpr;
    resize();
  };

  function frame(t: number) {
    raf = requestAnimationFrame(frame);
    if (props.maxFps > 0 && lastRender > 0 && t - lastRender < 1000 / props.maxFps - 1) return;
    lastRender = t;
    prog.uniforms.uTime.value = t * 0.001;
    prog.uniforms.uStarSpeed.value = (t * 0.001 * props.starSpeed) / 10;
    mouse.x += (mouse.tx - mouse.x) * 0.05;
    mouse.y += (mouse.ty - mouse.y) * 0.05;
    mouse.active += (mouse.target - mouse.active) * 0.05;
    prog.uniforms.uMouse.value[0] = mouse.x;
    prog.uniforms.uMouse.value[1] = mouse.y;
    prog.uniforms.uMouseActiveFactor.value = mouse.active;
    render();
  }

  function play() {
    if (reduced || raf || !visible || !inView) return;
    raf = requestAnimationFrame(frame);
  }
  function pause() {
    cancelAnimationFrame(raf);
    raf = 0;
    lastRender = 0;
  }

  function onMove(e: MouseEvent) {
    const r = cachedRect;
    if (!r.width || !r.height) return;
    mouse.tx = Math.min(Math.max((e.clientX - r.left) / r.width, 0), 1);
    mouse.ty = Math.min(Math.max(1 - (e.clientY - r.top) / r.height, 0), 1);
    mouse.target = 1;
  }
  const onLeave = () => (mouse.target = 0);
  const onVisibility = () => {
    visible = !document.hidden;
    if (visible) play();
    else pause();
  };

  const ro = new ResizeObserver(resize);
  ro.observe(el);
  const io = new IntersectionObserver(([entry]) => {
    if (!entry) return;
    inView = entry.isIntersecting;
    if (inView) play();
    else pause();
  });
  io.observe(el);
  document.addEventListener('visibilitychange', onVisibility);
  if (props.mouseInteraction && !reduced) {
    window.addEventListener('mousemove', onMove, { passive: true });
    window.addEventListener('scroll', updateRect, { passive: true, capture: true });
    window.addEventListener('resize', updateRect, { passive: true });
    document.addEventListener('mouseleave', onLeave);
    window.addEventListener('blur', onLeave);
  }

  resize();
  if (reduced) {
    prog.uniforms.uTime.value = 12;
    render();
  } else play();

  teardown = () => {
    pause();
    onDprChange = null;
    ro.disconnect();
    io.disconnect();
    document.removeEventListener('visibilitychange', onVisibility);
    window.removeEventListener('mousemove', onMove);
    window.removeEventListener('scroll', updateRect, true);
    window.removeEventListener('resize', updateRect);
    document.removeEventListener('mouseleave', onLeave);
    window.removeEventListener('blur', onLeave);
    canvas.remove();
    gl.getExtension('WEBGL_lose_context')?.loseContext();
    program = null;
  };
}

onMounted(() => host.value && setup(host.value));
onBeforeUnmount(() => teardown?.());
watch(
  [
    () => props.density,
    () => props.brightness,
    () => props.glowIntensity,
    () => props.hueShift,
    () => props.saturation,
    () => props.speed,
    () => props.rotationSpeed,
    () => props.twinkleIntensity,
    () => props.mouseRepulsion,
    () => props.repulsionStrength,
    () => props.focal[0],
    () => props.focal[1],
  ],
  syncUniforms,
);
watch(() => props.dpr, () => onDprChange?.());
</script>

<template>
  <div ref="host" class="galaxy-bg" aria-hidden="true" />
</template>

<style scoped>
.galaxy-bg {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}
</style>
