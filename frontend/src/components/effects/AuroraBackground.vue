<script setup lang="ts">
withDefaults(
  defineProps<{
    intensity?: 'soft' | 'strong';
  }>(),
  {
    intensity: 'strong',
  },
);
</script>

<template>
  <div class="aurora-background" :data-intensity="intensity" aria-hidden="true">
    <div class="aurora-layer aurora-layer-a"></div>
    <div class="aurora-layer aurora-layer-b"></div>
    <div class="aurora-layer aurora-layer-c"></div>
    <div class="aurora-scan"></div>
  </div>
</template>

<style scoped>
.aurora-background {
  position: absolute;
  inset: 0;
  overflow: hidden;
  pointer-events: none;
}

.aurora-background::before {
  position: absolute;
  inset: -20%;
  content: '';
  opacity: 0.9;
  background:
    linear-gradient(115deg, transparent 0 18%, rgba(125, 211, 198, 0.28) 30%, transparent 46%),
    linear-gradient(64deg, transparent 24%, rgba(216, 180, 106, 0.16) 48%, transparent 70%),
    radial-gradient(circle at 22% 24%, rgba(167, 243, 208, 0.22), transparent 30%),
    radial-gradient(circle at 78% 18%, rgba(184, 196, 214, 0.15), transparent 32%);
  filter: blur(38px);
  animation: aurora-shift 13s ease-in-out infinite alternate;
}

.aurora-background[data-intensity='soft']::before {
  opacity: 0.52;
}

.aurora-layer {
  position: absolute;
  width: 58vw;
  height: 44vh;
  border-radius: 999px;
  filter: blur(34px);
  mix-blend-mode: screen;
  opacity: 0.38;
}

.aurora-layer-a {
  top: 10%;
  left: 3%;
  background: rgba(125, 211, 198, 0.3);
  animation: aurora-float-a 16s ease-in-out infinite;
}

.aurora-layer-b {
  right: -8%;
  bottom: 12%;
  background: rgba(216, 180, 106, 0.23);
  animation: aurora-float-b 19s ease-in-out infinite;
}

.aurora-layer-c {
  top: 30%;
  left: 38%;
  background: rgba(148, 163, 184, 0.17);
  animation: aurora-float-c 21s ease-in-out infinite;
}

.aurora-scan {
  position: absolute;
  inset: 0;
  opacity: 0.42;
  background:
    linear-gradient(rgba(255, 255, 255, 0.055) 1px, transparent 1px),
    linear-gradient(90deg, rgba(255, 255, 255, 0.045) 1px, transparent 1px),
    repeating-linear-gradient(0deg, rgba(255, 255, 255, 0.028) 0 1px, transparent 1px 5px);
  background-size: 46px 46px, 46px 46px, 100% 5px;
  mask-image: radial-gradient(ellipse at 48% 46%, black, transparent 78%);
}

:global(:root[data-theme='light']) .aurora-layer,
:global(:root[data-theme='light']) .aurora-background::before {
  mix-blend-mode: multiply;
  opacity: 0.32;
}

@keyframes aurora-shift {
  from {
    transform: translate3d(-2%, -2%, 0) rotate(-4deg) scale(1);
  }
  to {
    transform: translate3d(4%, 3%, 0) rotate(5deg) scale(1.06);
  }
}

@keyframes aurora-float-a {
  0%,
  100% {
    transform: translate3d(0, 0, 0) rotate(-8deg);
  }
  50% {
    transform: translate3d(7%, 12%, 0) rotate(6deg);
  }
}

@keyframes aurora-float-b {
  0%,
  100% {
    transform: translate3d(0, 0, 0) rotate(8deg);
  }
  50% {
    transform: translate3d(-9%, -10%, 0) rotate(-5deg);
  }
}

@keyframes aurora-float-c {
  0%,
  100% {
    transform: translate3d(0, 0, 0) scale(1);
  }
  50% {
    transform: translate3d(-5%, 8%, 0) scale(1.12);
  }
}

@media (prefers-reduced-motion: reduce) {
  .aurora-background::before,
  .aurora-layer {
    animation: none;
  }
}
</style>
