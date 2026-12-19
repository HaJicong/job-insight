<script setup lang="ts">
/**
 * 品牌标识：罗盘图形 + 「智岗罗盘」+ 可选英文副标。侧栏、Landing、登录页共用。
 * Props：size 图形边长 px（默认 32）；text 是否显示文字（默认 true）；subtitle 副标（默认 JobCompass）
 */
withDefaults(defineProps<{ size?: number; text?: boolean; subtitle?: string }>(), { size: 32, text: true, subtitle: 'JobCompass' });
const gid = `brand-g-${Math.random().toString(36).slice(2, 8)}`;
</script>

<template>
  <span class="brand">
    <svg :width="size" :height="size" viewBox="0 0 64 64" class="brand__icon" aria-hidden="true">
      <defs>
        <linearGradient :id="gid" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" style="stop-color: var(--brand)" />
          <stop offset="1" style="stop-color: var(--brand-2)" />
        </linearGradient>
      </defs>
      <circle cx="32" cy="32" r="28" fill="none" :stroke="`url(#${gid})`" stroke-width="2.5" opacity=".9" />
      <circle cx="32" cy="32" r="21" fill="none" style="stroke: var(--line-strong)" stroke-width="1" stroke-dasharray="2 3" />
      <path d="M32 8 L37.5 32 L32 56 L26.5 32 Z" :fill="`url(#${gid})`" />
      <path d="M8 32 L32 27.5 L56 32 L32 36.5 Z" style="fill: var(--brand-2)" opacity=".4" />
      <circle cx="32" cy="32" r="3.5" style="fill: var(--text-1)" />
    </svg>
    <span v-if="text" class="brand__text">
      <b>智岗罗盘</b>
      <small v-if="subtitle">{{ subtitle }}</small>
    </span>
  </span>
</template>

<style scoped>
.brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.brand__icon {
  flex-shrink: 0;
  filter: drop-shadow(0 0 8px rgba(45, 212, 230, 0.45));
}
.brand__text {
  display: flex;
  flex-direction: column;
  line-height: 1.1;
  white-space: nowrap;
}
.brand__text b {
  font-size: var(--fs-16);
  font-weight: 700;
  letter-spacing: 0.12em;
  color: var(--text-1);
}
.brand__text small {
  margin-top: 2px;
  font-family: var(--font-num-cond);
  font-size: 11px;
  letter-spacing: 0.24em;
  text-transform: uppercase;
  color: var(--text-3);
}

/* ========== Round 4: Obsidian Precision Instrument Overrides ========== */
html[data-theme='obsidian'] .brand__icon {
  filter: none;
}
</style>
