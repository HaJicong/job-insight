<script setup lang="ts">
defineProps<{
  brief: string;
  detail?: string;
}>();
</script>

<template>
  <div class="chart-insight-shell">
    <div class="chart-insight">
      <span class="chart-insight__brief">{{ brief }}</span>
      <details v-if="detail" class="chart-detail">
        <summary class="chart-detail__summary" aria-label="展开详细分析">
          <span class="chart-detail__text">深度解读</span>
        </summary>
        <div class="chart-detail__panel" role="note">
          <p>{{ detail }}</p>
        </div>
      </details>
    </div>
  </div>
</template>

<style scoped>
.chart-insight-shell {
  margin-top: auto;
  padding-top: 14px;
}

.chart-insight {
  position: relative;
  display: flex;
  min-height: 52px;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.68;
  overflow: visible;
  overflow-wrap: anywhere;
  border: 1px solid rgba(137, 180, 250, 0.18);
  border-radius: 8px;
  background:
    linear-gradient(135deg, rgba(137, 180, 250, 0.08), rgba(148, 226, 213, 0.05)),
    rgba(255, 255, 255, 0.045);
}

.chart-insight::before {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  height: 18px;
  padding: 0 7px;
  color: var(--brand);
  font-size: 11px;
  font-weight: 800;
  line-height: 1;
  content: '分析';
  border: 1px solid rgba(137, 180, 250, 0.24);
  border-radius: 999px;
  background: rgba(137, 180, 250, 0.08);
}

.chart-insight__brief {
  min-width: 0;
  flex: 1 1 auto;
  font-weight: 540;
  letter-spacing: 0;
}

.chart-detail {
  position: relative;
  z-index: 6;
  flex: 0 0 auto;
}

.chart-detail__summary {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 26px;
  padding: 0 10px;
  color: #d8b36a;
  font-size: 12px;
  font-weight: 820;
  line-height: 1;
  list-style: none;
  white-space: nowrap;
  border: 1px solid rgba(250, 204, 21, 0.3);
  border-radius: 999px;
  background:
    linear-gradient(135deg, rgba(250, 204, 21, 0.12), rgba(148, 226, 213, 0.08)),
    rgba(250, 204, 21, 0.045);
  cursor: pointer;
  user-select: none;
  transition:
    border-color 160ms ease,
    background 160ms ease,
    color 160ms ease;
}

.chart-detail__summary::-webkit-details-marker {
  display: none;
}

.chart-detail__summary::before {
  width: 5px;
  height: 5px;
  content: '';
  border-radius: 50%;
  background: currentColor;
  box-shadow: 0 0 8px rgba(216, 179, 106, 0.26);
}

.chart-detail__summary::after {
  content: '>';
  font-size: 10px;
  transition: transform 160ms ease;
}

.chart-detail__summary:hover,
.chart-detail__summary:focus-visible,
.chart-detail[open] .chart-detail__summary {
  color: var(--text-primary);
  border-color: rgba(216, 179, 106, 0.46);
  background:
    linear-gradient(135deg, rgba(250, 204, 21, 0.18), rgba(148, 226, 213, 0.12)),
    rgba(250, 204, 21, 0.08);
  outline: none;
}

.chart-detail[open] .chart-detail__summary::after {
  transform: rotate(90deg);
}

.chart-detail__panel {
  position: absolute;
  right: 0;
  bottom: calc(100% + 9px);
  width: min(500px, calc(100vw - 56px));
  max-height: min(330px, 52vh);
  padding: 14px 16px;
  overflow-y: auto;
  color: var(--text-secondary);
  font-size: 13px;
  font-weight: 510;
  letter-spacing: 0;
  border: 1px solid rgba(250, 204, 21, 0.24);
  border-radius: 8px;
  background:
    linear-gradient(145deg, rgba(250, 204, 21, 0.11), rgba(148, 226, 213, 0.055) 46%, transparent 72%),
    var(--panel-strong);
  box-shadow:
    0 18px 44px rgba(0, 0, 0, 0.28),
    inset 0 1px 0 rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(20px) saturate(1.2);
}

.chart-detail__panel p {
  margin: 0;
  line-height: 1.86;
}

:global(:root[data-theme='light']) .chart-insight {
  color: #596579;
  border-color: rgba(102, 124, 240, 0.18);
  background:
    linear-gradient(135deg, rgba(102, 124, 240, 0.075), rgba(85, 183, 232, 0.065)),
    rgba(231, 238, 249, 0.66);
}

:global(:root[data-theme='light']) .chart-detail__panel {
  color: #596579;
  border-color: rgba(217, 119, 6, 0.24);
  background:
    linear-gradient(145deg, rgba(255, 247, 237, 0.9), rgba(236, 253, 245, 0.42) 46%, transparent 72%),
    rgba(231, 238, 249, 0.96);
  box-shadow:
    12px 16px 34px rgba(105, 121, 146, 0.2),
    inset 0 1px 1px rgba(255, 255, 255, 0.78);
}

:global(:root[data-theme='light']) .chart-detail__summary {
  color: #b45309;
  border-color: rgba(217, 119, 6, 0.26);
  background:
    linear-gradient(135deg, rgba(245, 158, 11, 0.12), rgba(20, 184, 166, 0.08)),
    rgba(255, 247, 237, 0.74);
}

:global(:root[data-theme='light']) .chart-detail__summary:hover,
:global(:root[data-theme='light']) .chart-detail__summary:focus-visible,
:global(:root[data-theme='light']) .chart-detail[open] .chart-detail__summary {
  color: #92400e;
  border-color: rgba(217, 119, 6, 0.42);
  background:
    linear-gradient(135deg, rgba(245, 158, 11, 0.18), rgba(20, 184, 166, 0.12)),
    rgba(255, 247, 237, 0.92);
}

@media (max-width: 640px) {
  .chart-insight {
    min-height: auto;
  }

  .chart-detail__panel {
    right: -10px;
    max-height: min(320px, 52vh);
  }
}
</style>
