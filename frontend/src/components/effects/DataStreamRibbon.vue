<script setup lang="ts">
interface StreamItem {
  label: string;
  value: string | number;
  tone?: 'emerald' | 'amber' | 'slate';
}

withDefaults(
  defineProps<{
    items: StreamItem[];
    dense?: boolean;
  }>(),
  {
    dense: false,
  },
);
</script>

<template>
  <div class="data-stream-ribbon" :class="{ 'data-stream-ribbon--dense': dense }" aria-label="关键指标流">
    <div class="stream-track">
      <div v-for="item in items" :key="item.label" class="stream-chip" :data-tone="item.tone || 'emerald'">
        <span class="stream-label">{{ item.label }}</span>
        <strong>{{ item.value }}</strong>
      </div>
    </div>
  </div>
</template>

<style scoped>
.data-stream-ribbon {
  position: relative;
  min-height: 54px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background:
    linear-gradient(180deg, rgba(255, 255, 255, 0.08), transparent),
    rgba(255, 255, 255, 0.025);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(18px);
}

.data-stream-ribbon--dense {
  min-height: 48px;
}

.stream-track {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(148px, 1fr));
  gap: 10px;
  padding: 12px;
}

.data-stream-ribbon--dense .stream-track {
  padding: 10px 12px;
}

.stream-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--stream-line);
  border-radius: 7px;
  color: var(--stream-color);
  background:
    linear-gradient(145deg, rgba(255, 255, 255, 0.08), transparent),
    var(--stream-bg);
  box-shadow: 0 1px 0 rgba(255, 255, 255, 0.04);
}

.data-stream-ribbon--dense .stream-chip {
  padding: 6px 10px;
}

.stream-chip[data-tone='emerald'] {
  --stream-color: #a7f3d0;
  --stream-line: rgba(167, 243, 208, 0.2);
  --stream-bg: rgba(167, 243, 208, 0.08);
}

.stream-chip[data-tone='amber'] {
  --stream-color: #f4d28a;
  --stream-line: rgba(216, 180, 106, 0.22);
  --stream-bg: rgba(216, 180, 106, 0.08);
}

.stream-chip[data-tone='slate'] {
  --stream-color: #d4dbe5;
  --stream-line: rgba(203, 213, 225, 0.18);
  --stream-bg: rgba(203, 213, 225, 0.06);
}

.stream-label {
  color: var(--text-muted);
  font-size: 12px;
  white-space: nowrap;
}

.stream-chip strong {
  min-width: 0;
  overflow: hidden;
  color: inherit;
  font-size: 14px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

:global(:root[data-theme='light']) .stream-chip[data-tone='emerald'] {
  --stream-color: #0f766e;
}

:global(:root[data-theme='light']) .stream-chip[data-tone='amber'] {
  --stream-color: #a16207;
}

:global(:root[data-theme='light']) .stream-chip[data-tone='slate'] {
  --stream-color: #334155;
}

@media (max-width: 640px) {
  .stream-track {
    display: flex;
    overflow-x: auto;
    scroll-snap-type: x proximity;
  }

  .stream-chip {
    min-width: 146px;
    scroll-snap-align: start;
  }
}
</style>
