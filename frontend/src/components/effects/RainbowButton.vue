<script setup lang="ts">
withDefaults(
  defineProps<{
    disabled?: boolean;
    loading?: boolean;
    type?: 'button' | 'submit';
    speed?: number;
  }>(),
  {
    disabled: false,
    loading: false,
    type: 'button',
    speed: 2.4,
  },
);

const emit = defineEmits<{
  click: [event: MouseEvent];
}>();
</script>

<template>
  <button
    class="rainbow-button"
    :style="{ '--speed': `${speed}s` }"
    :type="type"
    :disabled="disabled || loading"
    @click="emit('click', $event)"
  >
    <span v-if="loading" class="rainbow-button__loader" aria-hidden="true"></span>
    <span class="rainbow-button__content">
      <slot />
    </span>
  </button>
</template>

<style scoped>
.rainbow-button {
  --color-1: hsl(0 100% 63%);
  --color-2: hsl(270 100% 63%);
  --color-3: hsl(210 100% 63%);
  --color-4: hsl(195 100% 63%);
  --color-5: hsl(90 100% 63%);
  position: relative;
  display: inline-flex;
  min-height: 48px;
  align-items: center;
  justify-content: center;
  gap: 10px;
  overflow: hidden;
  padding: 0 22px;
  color: #f8fafc;
  font-weight: 800;
  border: 1.5px solid transparent;
  border-radius: 12px;
  background:
    linear-gradient(145deg, rgba(13, 18, 33, 0.96), rgba(22, 24, 47, 0.92)) padding-box,
    linear-gradient(90deg, var(--color-1), var(--color-5), var(--color-3), var(--color-4), var(--color-2), var(--color-1)) border-box;
  background-size: 200%;
  box-shadow:
    0 20px 52px rgba(137, 180, 250, 0.24),
    0 0 26px rgba(255, 79, 184, 0.12),
    inset 0 1px 0 rgba(255, 255, 255, 0.22);
  cursor: pointer;
  animation: rainbow var(--speed) linear infinite;
}

.rainbow-button::before {
  position: absolute;
  bottom: -22%;
  left: 50%;
  width: 62%;
  height: 26%;
  content: '';
  background: linear-gradient(90deg, var(--color-1), var(--color-5), var(--color-3), var(--color-4), var(--color-2));
  background-size: 200%;
  filter: blur(18px);
  transform: translateX(-50%);
  animation: rainbow var(--speed) linear infinite;
}

.rainbow-button:disabled {
  cursor: not-allowed;
  opacity: 0.58;
}

.rainbow-button__content {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}

.rainbow-button__loader {
  position: relative;
  z-index: 1;
  width: 16px;
  height: 16px;
  border: 2px solid rgba(248, 250, 252, 0.3);
  border-top-color: #f8fafc;
  border-radius: 999px;
  animation: rainbow-spin 0.9s linear infinite;
}

@keyframes rainbow {
  to {
    background-position: 200%;
  }
}

@keyframes rainbow-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .rainbow-button,
  .rainbow-button::before,
  .rainbow-button__loader {
    animation: none;
  }
}
</style>
