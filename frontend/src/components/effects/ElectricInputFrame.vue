<template>
  <div class="electric-input-frame">
    <slot />
  </div>
</template>

<style scoped>
.electric-input-frame {
  position: relative;
  border-radius: 8px;
}

.electric-input-frame::before {
  position: absolute;
  inset: -1px;
  z-index: -1;
  content: '';
  border-radius: inherit;
  opacity: 0.78;
  background:
    linear-gradient(90deg, transparent, rgba(167, 243, 208, 0.62), transparent),
    linear-gradient(180deg, transparent, rgba(216, 180, 106, 0.42), transparent);
  background-size: 210% 100%, 100% 210%;
  filter: drop-shadow(0 0 16px rgba(125, 211, 198, 0.2));
  animation: electric-run 3.4s linear infinite;
}

.electric-input-frame::after {
  position: absolute;
  inset: 0;
  pointer-events: none;
  content: '';
  border-radius: inherit;
  box-shadow: inset 0 0 0 1px rgba(167, 243, 208, 0.12), 0 0 32px rgba(125, 211, 198, 0.11);
}

@keyframes electric-run {
  0% {
    background-position: 220% 0, 0 220%;
  }
  100% {
    background-position: -120% 0, 0 -120%;
  }
}

@media (prefers-reduced-motion: reduce) {
  .electric-input-frame::before {
    animation: none;
    opacity: 0.42;
  }
}
</style>
