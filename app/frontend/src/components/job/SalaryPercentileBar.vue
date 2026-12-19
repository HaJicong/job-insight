<script setup lang="ts">
/**
 * 薪资分位条：薪资色阶底条 + 当前岗位所在分位的游标（同城同类有效薪资中的位置）。
 * Props：
 * - pct    0–1 分位（null 显示「无有效薪资」）
 * - group  分组说明（如「深圳·数据/大数据」）
 * - n      分组样本量
 * - compact 紧凑模式（列表卡片里用：只画条与 P 值）
 */
import { computed } from 'vue';
import { salaryColor, salaryStops } from '@/theme/skillColors';

const props = withDefaults(defineProps<{ pct?: number | null; group?: string; n?: number | null; compact?: boolean }>(), {
  pct: null,
  group: '',
  n: null,
  compact: false,
});

const has = computed(() => typeof props.pct === 'number' && Number.isFinite(props.pct));
const p = computed(() => (has.value ? Math.min(Math.max(props.pct as number, 0), 1) : 0));
const grad = computed(() => `linear-gradient(90deg, ${salaryStops().join(', ')})`);
const dot = computed(() => salaryColor(p.value));
const pLabel = computed(() => `P${Math.round(p.value * 100)}`);
const tip = computed(() => {
  if (!has.value) return '该岗位薪资面议或缺失，不参与分位计算';
  const where = props.group ? `在「${props.group}」` : '在同城同类岗位';
  const n = props.n ? `${props.n.toLocaleString('zh-CN')} 个有效薪资中` : '有效薪资中';
  return `${where}${n}，月薪高于约 ${Math.round(p.value * 100)}% 的岗位`;
});
</script>

<template>
  <div class="spb" :class="{ 'is-compact': compact, 'is-empty': !has }" :title="tip">
    <div v-if="!compact" class="spb__head">
      <span class="spb__label">同城同类薪资分位</span>
      <b v-if="has" class="spb__p num" :style="{ color: dot }">{{ pLabel }}</b>
      <span v-else class="spb__na">无有效薪资</span>
    </div>
    <div class="spb__track" :style="{ '--grad': grad }">
      <template v-if="!compact">
        <i class="spb__tick" style="left: 25%" aria-hidden="true" />
        <i class="spb__tick is-mid" style="left: 50%" aria-hidden="true" />
        <i class="spb__tick" style="left: 75%" aria-hidden="true" />
      </template>
      <span v-if="has" class="spb__cursor" :style="{ left: `${p * 100}%`, '--dot': dot }" />
    </div>
    <div v-if="!compact && has" class="spb__foot">
      <span>{{ group || '同城同类' }}<template v-if="n"> · n = {{ n.toLocaleString('zh-CN') }}</template></span>
      <span>高于 {{ Math.round(p * 100) }}% 的岗位</span>
    </div>
    <b v-if="compact" class="spb__p num" :style="{ color: has ? dot : undefined }">{{ has ? pLabel : '—' }}</b>
  </div>
</template>

<style scoped>
.spb {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.spb__head,
.spb__foot {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.spb__label {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.spb__p {
  font-size: var(--fs-16);
  font-weight: 600;
}
.spb__na {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.spb__track {
  position: relative;
  height: 8px;
  border-radius: 999px;
  background: var(--grad);
  opacity: 0.9;
  box-shadow:
    inset 0 1px 1px rgba(255, 255, 255, 0.28),
    0 0 14px rgba(45, 212, 230, 0.16);
}
.is-empty .spb__track {
  background: var(--line);
  box-shadow: none;
}
.spb__tick {
  position: absolute;
  top: 1px;
  bottom: 1px;
  width: 1px;
  background: color-mix(in srgb, var(--bg-0) 55%, transparent);
  box-shadow: 1px 0 0 rgba(255, 255, 255, 0.25);
  pointer-events: none;
}
.spb__tick.is-mid {
  top: 0;
  bottom: 0;
  width: 1.5px;
  background: color-mix(in srgb, var(--bg-0) 72%, transparent);
  box-shadow: 1px 0 0 rgba(255, 255, 255, 0.38);
}
.spb__cursor {
  position: absolute;
  top: 50%;
  z-index: 1;
  width: 15px;
  height: 15px;
  border-radius: 50%;
  border: 2px solid var(--bg-0);
  background: var(--dot);
  box-shadow:
    0 0 0 1.5px var(--dot),
    0 0 0 4px color-mix(in srgb, var(--dot) 24%, transparent),
    0 0 14px var(--dot);
  transform: translate(-50%, -50%);
  transition: left var(--dur-3) var(--ease);
}
.spb__foot {
  font-size: var(--fs-12);
  color: var(--text-3);
}
/* 紧凑：条 + P 值同一行 */
.spb.is-compact {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}
.spb.is-compact .spb__track {
  flex: 1;
  height: 4px;
  box-shadow: none;
}
.spb.is-compact .spb__cursor {
  width: 10px;
  height: 10px;
  border-width: 1.5px;
  box-shadow:
    0 0 0 1px var(--dot),
    0 0 0 2.5px color-mix(in srgb, var(--dot) 20%, transparent),
    0 0 8px var(--dot);
}
.spb.is-compact .spb__p {
  min-width: 30px;
  font-size: var(--fs-12);
  text-align: right;
  color: var(--text-3);
}

/* ========== Obsidian: 精密细轨与无霓虹游标（保留 ?theme=r3 原样） ========== */
html[data-theme='obsidian'] .spb .spb__track {
  height: 4px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  opacity: 1;
  box-shadow: none;
}
html[data-theme='obsidian'] .spb.is-empty .spb__track {
  border-color: var(--line);
  background: var(--surface-sunken);
  box-shadow: none;
}
html[data-theme='obsidian'] .spb__tick {
  top: 0;
  bottom: 0;
  background: var(--line-strong);
  box-shadow: none;
}
html[data-theme='obsidian'] .spb__tick.is-mid {
  width: 1px;
  background: var(--text-3);
  opacity: 0.55;
  box-shadow: none;
}
html[data-theme='obsidian'] .spb .spb__cursor,
html[data-theme='obsidian'] .spb.is-compact .spb__cursor {
  width: 8px;
  height: 8px;
  border: 1.5px solid var(--surface-1);
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.6);
}
</style>
