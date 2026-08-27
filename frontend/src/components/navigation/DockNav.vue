<script setup lang="ts">
import type { Component, ComponentPublicInstance } from 'vue';
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';

export interface DockNavItem {
  label: string;
  path: string;
  icon: Component;
}

const props = defineProps<{
  items: DockNavItem[];
  activePath: string;
}>();

const navRef = ref<HTMLElement | null>(null);
const itemRefs = ref<HTMLElement[]>([]);
const isDesktop = ref(true);
const burstPath = ref('');
let pointer = { x: -9999, y: -9999, active: false };
let frame = 0;

const activeIndex = computed(() => props.items.findIndex((item) => item.path === props.activePath));

function setItemRef(element: Element | ComponentPublicInstance | null, index: number) {
  const htmlElement = element instanceof HTMLElement ? element : null;
  if (htmlElement) itemRefs.value[index] = htmlElement;
}

function updateBreakpoint() {
  isDesktop.value = window.innerWidth >= 768;
  queueDockUpdate();
}

function handlePointerMove(event: PointerEvent | MouseEvent) {
  pointer = { x: event.clientX, y: event.clientY, active: true };
  queueDockUpdate();
}

function resetPointer() {
  pointer = { x: -9999, y: -9999, active: false };
  queueDockUpdate();
}

function pointerInfluenceAxis() {
  const nav = navRef.value;
  if (!nav || !pointer.active) return null;
  const rect = nav.getBoundingClientRect();
  if (isDesktop.value) {
    const yInside = pointer.y >= rect.top - 82 && pointer.y <= rect.bottom + 82;
    const xNear = pointer.x >= rect.left - 24 && pointer.x <= rect.right + 92;
    if (!yInside || !xNear) return null;
    const crossDistance = pointer.x <= rect.right ? 0 : pointer.x - rect.right;
    const crossFactor = Math.max(0, 1 - crossDistance / 92);
    return { point: pointer.y, crossFactor };
  }

  const xInside = pointer.x >= rect.left - 82 && pointer.x <= rect.right + 82;
  const yNear = pointer.y >= rect.top - 88 && pointer.y <= rect.bottom + 24;
  if (!xInside || !yNear) return null;
  const crossDistance = pointer.y >= rect.top ? 0 : rect.top - pointer.y;
  const crossFactor = Math.max(0, 1 - crossDistance / 88);
  return { point: pointer.x, crossFactor };
}

function styleVarsFor(index: number) {
  const axis = pointerInfluenceAxis();
  if (!axis) {
    return {
      scale: 1,
      lift: '0px',
      glow: 0,
      z: 1,
    };
  }
  const element = itemRefs.value[index];
  if (!element) return {};
  const rect = element.getBoundingClientRect();
  const center = isDesktop.value ? rect.top + rect.height / 2 : rect.left + rect.width / 2;
  const distance = Math.abs(axis.point - center);
  const influence = Math.max(0, 1 - distance / 140) * axis.crossFactor;
  const eased = influence * influence * (3 - 2 * influence);
  const scale = 1 + eased * 0.16;
  const lift = eased * (isDesktop.value ? 8 : -6);
  return {
    scale: Number(scale.toFixed(3)),
    lift: `${lift.toFixed(2)}px`,
    glow: Number(eased.toFixed(3)),
    z: Math.round(10 + eased * 40),
  };
}

function applyItemStyle(index: number) {
  const element = itemRefs.value[index];
  if (!element) return;
  const vars = styleVarsFor(index);
  element.style.setProperty('--dock-scale', String(vars.scale ?? 1));
  element.style.setProperty('--dock-lift', vars.lift ?? '0px');
  element.style.setProperty('--dock-glow', String(vars.glow ?? 0));
  element.style.setProperty('--dock-z', String(vars.z ?? 1));
}

function updateDockStyles() {
  frame = 0;
  props.items.forEach((_, index) => applyItemStyle(index));
}

function queueDockUpdate() {
  if (frame) return;
  frame = window.requestAnimationFrame(updateDockStyles);
}

function triggerBurst(path: string) {
  burstPath.value = path;
  window.setTimeout(() => {
    if (burstPath.value === path) burstPath.value = '';
  }, 540);
}

onMounted(() => {
  updateBreakpoint();
  window.addEventListener('resize', updateBreakpoint);
  window.addEventListener('pointermove', handlePointerMove, { passive: true });
  window.addEventListener('mousemove', handlePointerMove, { passive: true });
  window.addEventListener('pointerleave', resetPointer);
  window.addEventListener('blur', resetPointer);
  void nextTick(updateDockStyles);
});

onBeforeUnmount(() => {
  if (frame) window.cancelAnimationFrame(frame);
  window.removeEventListener('resize', updateBreakpoint);
  window.removeEventListener('pointermove', handlePointerMove);
  window.removeEventListener('mousemove', handlePointerMove);
  window.removeEventListener('pointerleave', resetPointer);
  window.removeEventListener('blur', resetPointer);
});

watch(
  () => props.items.length,
  () => {
    itemRefs.value = itemRefs.value.slice(0, props.items.length);
    void nextTick(updateDockStyles);
  },
);
</script>

<template>
  <aside class="dock-shell" aria-label="主导航">
    <nav
      ref="navRef"
      class="dock-nav"
      :class="{ 'dock-nav--vertical': isDesktop }"
      :style="{ '--active-index': activeIndex < 0 ? 0 : activeIndex }"
      @pointermove="handlePointerMove"
      @mousemove="handlePointerMove"
    >
      <span class="dock-gooey-active" aria-hidden="true"></span>

      <div
        v-for="(item, index) in items"
        :key="item.path"
        :ref="(element) => setItemRef(element, index)"
        class="dock-slot"
      >
        <RouterLink
          :to="item.path"
          :title="item.label"
          class="dock-link"
          :class="{ 'dock-link--active': activePath === item.path }"
          :data-burst="burstPath === item.path"
          @click="triggerBurst(item.path)"
        >
          <span class="dock-link__icon">
            <component :is="item.icon" :size="20" />
          </span>
          <span class="dock-link__tip">{{ item.label }}</span>
        </RouterLink>
      </div>
    </nav>

    <div class="dock-status" title="数据链路正常" aria-hidden="true"></div>
  </aside>
</template>

<style scoped>
.dock-shell {
  position: fixed;
  right: 12px;
  bottom: 12px;
  left: 12px;
  z-index: 40;
  display: flex;
  align-items: center;
  justify-content: center;
  pointer-events: none;
}

.dock-status {
  display: none;
}

.dock-nav {
  --dock-item-size: 50px;
  --dock-gap: 8px;
  --dock-pad: 8px;
  position: relative;
  display: flex;
  max-width: min(100%, 690px);
  gap: var(--dock-gap);
  align-items: flex-end;
  padding: var(--dock-pad);
  overflow-x: auto;
  pointer-events: auto;
  border: 1px solid var(--line);
  border-radius: 25px;
  background:
    linear-gradient(145deg, rgba(255, 255, 255, 0.2), transparent 42%),
    color-mix(in srgb, var(--sidebar-bg) 92%, transparent);
  box-shadow: var(--dock-shadow), inset 0 1px 0 rgba(255, 255, 255, 0.13);
  backdrop-filter: blur(26px) saturate(1.35);
  scrollbar-width: none;
}

.dock-nav::-webkit-scrollbar {
  display: none;
}

.dock-gooey-active {
  position: absolute;
  top: var(--dock-pad);
  left: calc(var(--dock-pad) + var(--active-index) * (var(--dock-item-size) + var(--dock-gap)));
  width: var(--dock-item-size);
  height: var(--dock-item-size);
  pointer-events: none;
  border: 1px solid rgba(255, 255, 255, 0.16);
  border-radius: 18px;
  background:
    radial-gradient(circle at 45% 33%, rgba(255, 255, 255, 0.62), transparent 28%),
    radial-gradient(circle at 50% 42%, rgba(255, 79, 184, 0.38), rgba(137, 180, 250, 0.22) 58%, rgba(45, 212, 191, 0.12));
  box-shadow:
    0 0 26px rgba(255, 79, 184, 0.2),
    inset 0 1px 0 rgba(255, 255, 255, 0.2);
  transition:
    left 270ms cubic-bezier(0.2, 0.9, 0.2, 1),
    top 270ms cubic-bezier(0.2, 0.9, 0.2, 1);
}

.dock-slot {
  --dock-scale: 1;
  --dock-lift: 0px;
  --dock-glow: 0;
  --dock-z: 1;
  position: relative;
  z-index: var(--dock-z);
  display: grid;
  flex: 0 0 auto;
  width: var(--dock-item-size);
  height: var(--dock-item-size);
  min-width: var(--dock-item-size);
  min-height: var(--dock-item-size);
  place-items: center;
}

.dock-link {
  position: absolute;
  inset: 0;
  display: grid;
  width: 100%;
  height: 100%;
  place-items: center;
  color: var(--dock-text);
  border: 0;
  border-radius: 18px;
  background: transparent;
  transition:
    color 170ms ease,
    transform 190ms cubic-bezier(0.16, 1, 0.3, 1);
}

.dock-link__icon {
  position: relative;
  inset: auto;
  z-index: 2;
  display: grid;
  width: 100%;
  height: 100%;
  place-items: center;
  padding: 0;
  color: inherit;
  pointer-events: auto;
  cursor: pointer;
  border: 1px solid rgba(255, 255, 255, 0.09);
  border-radius: 18px;
  background:
    radial-gradient(circle at 50% 36%, rgba(255, 255, 255, calc(0.06 + var(--dock-glow) * 0.14)), transparent 54%),
    rgba(255, 255, 255, 0.035);
  box-shadow:
    0 0 calc(var(--dock-glow) * 24px) rgba(102, 124, 240, calc(var(--dock-glow) * 0.2)),
    inset 0 1px 0 rgba(255, 255, 255, calc(0.08 + var(--dock-glow) * 0.12));
  opacity: 1;
  transform: translateY(var(--dock-lift)) scale(var(--dock-scale));
  transform-origin: center bottom;
  transition:
    border-color 170ms ease,
    background 170ms ease,
    box-shadow 170ms ease,
    transform 86ms cubic-bezier(0.2, 0, 0.2, 1);
  will-change: transform;
  backdrop-filter: none;
}

.dock-link__icon svg {
  width: calc(20px + var(--dock-glow) * 4px);
  height: calc(20px + var(--dock-glow) * 4px);
  filter: drop-shadow(0 0 calc(var(--dock-glow) * 8px) rgba(102, 124, 240, 0.38));
  transition:
    width 190ms cubic-bezier(0.16, 1, 0.3, 1),
    height 190ms cubic-bezier(0.16, 1, 0.3, 1),
    filter 170ms ease;
}

.dock-link__tip {
  position: absolute;
  bottom: 64px;
  left: 50%;
  z-index: 3;
  padding: 6px 9px;
  color: #f8fafc !important;
  font-size: 0.76rem;
  white-space: nowrap;
  pointer-events: none;
  border: 1px solid rgba(255, 255, 255, 0.14);
  border-radius: 8px;
  background: rgba(30, 41, 59, 0.86);
  box-shadow: 0 12px 28px rgba(15, 23, 42, 0.2);
  opacity: 0;
  transform: translateX(-50%) translateY(6px);
  transition: opacity 160ms ease, transform 160ms ease;
  backdrop-filter: blur(18px);
}

.dock-link:hover,
.dock-link--active {
  color: var(--dock-active);
}

.dock-link:hover .dock-link__icon,
.dock-link--active .dock-link__icon {
  border-color: rgba(255, 255, 255, 0.2);
  background:
    radial-gradient(circle at 50% 36%, rgba(255, 255, 255, calc(0.08 + var(--dock-glow) * 0.14)), transparent 54%),
    rgba(255, 255, 255, 0.085);
  box-shadow:
    0 0 calc(12px + var(--dock-glow) * 20px) rgba(102, 124, 240, calc(0.08 + var(--dock-glow) * 0.18)),
    inset 0 1px 0 rgba(255, 255, 255, 0.16);
}

.dock-link:hover .dock-link__tip {
  opacity: 1;
  transform: translateX(-50%) translateY(0);
}

.dock-link[data-burst='true']::before,
.dock-link[data-burst='true']::after {
  position: absolute;
  inset: -8px;
  content: '';
  pointer-events: none;
  border-radius: 24px;
  background: radial-gradient(circle, rgba(255, 79, 184, 0.58), transparent 62%);
  animation: dock-gooey-burst 540ms ease-out both;
}

.dock-link[data-burst='true']::after {
  background: radial-gradient(circle, rgba(45, 212, 191, 0.32), transparent 64%);
  animation-delay: 55ms;
}

.dock-status span {
  display: block;
  width: 10px;
  height: 10px;
  border-radius: 999px;
  background: #34d399;
  box-shadow: 0 0 18px rgba(52, 211, 153, 0.82);
}

@media (min-width: 768px) {
  .dock-shell {
    top: 50%;
    right: auto;
    bottom: auto;
    left: 16px;
    width: 112px;
    flex-direction: column;
    gap: 10px;
    transform: translateY(-50%);
  }

  .dock-nav {
    --dock-gap: 10px;
    max-height: calc(100vh - 48px);
    flex-direction: column;
    align-items: center;
    overflow: visible;
  }

  .dock-gooey-active {
    top: calc(var(--dock-pad) + var(--active-index) * (var(--dock-item-size) + var(--dock-gap)));
    left: var(--dock-pad);
  }

  .dock-link {
    transform-origin: left center;
  }

  .dock-link__icon {
    transform: translateX(var(--dock-lift)) scale(var(--dock-scale));
    transform-origin: left center;
  }

  .dock-link__tip {
    top: 50%;
    bottom: auto;
    left: 64px;
    transform: translateY(-50%) translateX(-6px);
  }

  .dock-link:hover .dock-link__tip {
    transform: translateY(-50%) translateX(0);
  }
}

@media (min-width: 768px) and (max-height: 760px) {
  .dock-nav {
    --dock-item-size: 46px;
    --dock-gap: 9px;
    --dock-pad: 7px;
  }
}

@keyframes dock-gooey-burst {
  0% {
    opacity: 0.95;
    transform: scale(0.36);
  }
  100% {
    opacity: 0;
    transform: scale(1.45);
  }
}

@media (prefers-reduced-motion: reduce) {
  .dock-link,
  .dock-link__icon,
  .dock-gooey-active,
  .dock-link__tip,
  .dock-link[data-burst='true']::before,
  .dock-link[data-burst='true']::after {
    animation: none !important;
    transition: none !important;
    transform: none !important;
  }
}
</style>
