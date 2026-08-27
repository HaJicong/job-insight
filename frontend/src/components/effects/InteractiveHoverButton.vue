<script setup lang="ts">
withDefaults(
  defineProps<{
    text?: string;
    type?: 'button' | 'submit';
  }>(),
  {
    text: '',
    type: 'button',
  },
);

const emit = defineEmits<{
  click: [event: MouseEvent];
}>();
</script>

<template>
  <button class="interactive-hover-button" :type="type" @click="emit('click', $event)">
    <span class="interactive-hover-button__front">
      <span class="interactive-hover-button__dot"></span>
      <span class="interactive-hover-button__label">
        <slot>{{ text }}</slot>
      </span>
    </span>

    <span class="interactive-hover-button__back">
      <span>
        <slot>{{ text }}</slot>
      </span>
      <svg viewBox="0 0 24 24" aria-hidden="true">
        <path d="M5 12h14" />
        <path d="m12 5 7 7-7 7" />
      </svg>
    </span>
  </button>
</template>

<style scoped>
.interactive-hover-button {
  position: relative;
  display: inline-flex;
  min-height: 46px;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  padding: 0 24px;
  color: var(--text-primary);
  font-weight: 760;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: color-mix(in srgb, var(--panel-strong) 78%, transparent);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.14);
  cursor: pointer;
}

.interactive-hover-button::before {
  position: absolute;
  top: 50%;
  left: 24px;
  width: 9px;
  height: 9px;
  content: '';
  background: linear-gradient(135deg, #ff4fb8, #89b4fa);
  border-radius: 999px;
  transform: translateY(-50%) scale(1);
  transition: transform 320ms cubic-bezier(0.2, 0.9, 0.2, 1);
}

.interactive-hover-button__front,
.interactive-hover-button__back {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-width: 0;
  transition: opacity 260ms ease, transform 260ms ease;
}

.interactive-hover-button__front {
  position: relative;
  z-index: 1;
}

.interactive-hover-button__dot {
  width: 9px;
  height: 9px;
  background: #ff4fb8;
  border-radius: 999px;
  box-shadow: 0 0 18px rgba(255, 79, 184, 0.72);
  transition: transform 260ms ease;
}

.interactive-hover-button__label {
  white-space: nowrap;
}

.interactive-hover-button__back {
  position: absolute;
  inset: 0;
  z-index: 2;
  color: #0f172a;
  opacity: 0;
  transform: translateX(42px);
}

.interactive-hover-button__back svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-linecap: round;
  stroke-linejoin: round;
  stroke-width: 2;
}

.interactive-hover-button:hover::before {
  transform: translateY(-50%) scale(96);
}

.interactive-hover-button:hover .interactive-hover-button__front {
  opacity: 0;
  transform: translateX(-42px);
}

.interactive-hover-button:hover .interactive-hover-button__back {
  opacity: 1;
  transform: translateX(0);
}

@media (prefers-reduced-motion: reduce) {
  .interactive-hover-button::before,
  .interactive-hover-button__front,
  .interactive-hover-button__back,
  .interactive-hover-button__dot {
    transition: none;
  }
}
</style>
