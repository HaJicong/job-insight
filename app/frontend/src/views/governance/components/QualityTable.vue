<script setup lang="ts">
/**
 * DQ 断言表（ads_data_quality）：按数仓分层分组，未通过的置顶；通过 / 告警（warn 未过）/ 阻断（block 未过）三态。
 * Props：checks
 */
import { computed, ref } from 'vue';
import { CircleCheck, OctagonX, TriangleAlert } from 'lucide-vue-next';
import type { DataQualityCheck } from '@/api/types';

const props = defineProps<{ checks: DataQualityCheck[] }>();

type Level = 'pass' | 'warn' | 'block';
const levelOf = (c: DataQualityCheck): Level => (c.passed === 1 ? 'pass' : c.severity === 'block' ? 'block' : 'warn');
const levelText: Record<Level, string> = { pass: '通过', warn: '告警', block: '阻断' };
const rank: Record<Level, number> = { block: 0, warn: 1, pass: 2 };
const layerOrder = ['ODS', 'DIM', 'DWD', 'DWS', 'ADS'];

const groups = computed(() => {
  const map = new Map<string, DataQualityCheck[]>();
  for (const c of props.checks) {
    const k = (c.layer || '其他').toUpperCase();
    map.set(k, [...(map.get(k) ?? []), c]);
  }
  return [...map.entries()]
    .map(([layer, list]) => ({
      layer,
      list: [...list].sort((a, b) => rank[levelOf(a)] - rank[levelOf(b)] || a.checkId.localeCompare(b.checkId)),
      bad: list.filter((c) => levelOf(c) !== 'pass').length,
    }))
    // 有未通过的分组置顶，其余按数仓分层顺序
    .sort((a, b) => Number(b.bad > 0) - Number(a.bad > 0) || (layerOrder.indexOf(a.layer) + 1 || 99) - (layerOrder.indexOf(b.layer) + 1 || 99));
});

/** 每组默认展示全部未通过 + 前 foldAt 条通过；展开状态按分层记 */
const foldAt = 5;
const open = ref(new Set<string>());
const visible = (g: { layer: string; list: DataQualityCheck[]; bad: number }) => (open.value.has(g.layer) ? g.list : g.list.slice(0, g.bad + foldAt));
function toggle(layer: string) {
  const next = new Set(open.value);
  if (!next.delete(layer)) next.add(layer);
  open.value = next;
}

function fmt(v?: number | null): string {
  if (v == null) return '—';
  if (Number.isInteger(v)) return v.toLocaleString('zh-CN');
  return String(Number(v.toFixed(4)));
}
</script>

<template>
  <div class="dq">
    <section v-for="g in groups" :key="g.layer" class="dq__group">
      <header class="dq__head">
        <span class="dq__layer">{{ g.layer }}</span>
        <span>{{ g.list.length }} 项</span>
        <span v-if="g.bad" class="dq__bad">未通过 {{ g.bad }}</span>
      </header>
      <div v-for="c in visible(g)" :key="c.checkId" class="dq__row" :data-level="levelOf(c)">
        <span class="dq__state">
          <OctagonX v-if="levelOf(c) === 'block'" :size="14" />
          <TriangleAlert v-else-if="levelOf(c) === 'warn'" :size="14" />
          <CircleCheck v-else :size="14" />
          {{ levelText[levelOf(c)] }}
        </span>
        <code class="dq__id" :title="c.checkId">{{ c.checkId }}</code>
        <span class="dq__metric" :title="c.tableName">
          {{ c.metric || '—' }}
          <small>{{ c.tableName }}</small>
        </span>
        <span class="dq__val num">
          <b>{{ fmt(c.value) }}</b>
          <i>{{ c.op }}</i>
          {{ fmt(c.threshold) }}
        </span>
        <span class="dq__sev" :class="`is-${c.severity}`">{{ c.severity === 'block' ? 'block 级' : 'warn 级' }}</span>
        <span class="dq__note" :title="c.note">{{ c.note || '' }}</span>
      </div>
      <button v-if="g.list.length > g.bad + foldAt" type="button" class="dq__more" @click="toggle(g.layer)">
        {{ open.has(g.layer) ? '收起通过项' : `展开其余 ${g.list.length - g.bad - foldAt} 项通过` }}
      </button>
    </section>
  </div>
</template>

<style scoped>
.dq {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.dq__head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.dq__layer {
  padding: 1px 10px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand-2) 45%, transparent);
  color: var(--brand-2);
  font-family: var(--font-num-cond);
  font-weight: 600;
  letter-spacing: 0.12em;
}
.dq__bad { color: var(--gap); }
.dq__row {
  --c: var(--ok);
  display: grid;
  grid-template-columns: 76px minmax(120px, 1fr) minmax(160px, 1.6fr) 150px 64px minmax(0, 2fr);
  gap: 12px;
  align-items: center;
  padding: 7px 12px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-12);
  color: var(--text-2);
}
.dq__row:nth-child(even) { background: rgba(255, 255, 255, 0.02); }
.dq__row:hover { background: var(--surface-hover); }
.dq__row[data-level='warn'] { --c: var(--gap); background: color-mix(in srgb, var(--gap) 8%, transparent); box-shadow: inset 3px 0 0 var(--gap); }
.dq__row[data-level='block'] { --c: var(--risk); background: color-mix(in srgb, var(--risk) 10%, transparent); box-shadow: inset 3px 0 0 var(--risk); }
.dq__state {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-weight: 600;
  color: var(--c);
}
.dq__id {
  overflow: hidden;
  font-family: var(--font-mono);
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dq__metric {
  display: flex;
  flex-direction: column;
  min-width: 0;
  color: var(--text-1);
}
.dq__metric small {
  overflow: hidden;
  font-family: var(--font-mono);
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dq__val {
  text-align: right;
  white-space: nowrap;
}
.dq__val b { color: var(--c); font-weight: 600; }
.dq__val i {
  margin: 0 4px;
  font-style: normal;
  color: var(--text-3);
}
.dq__sev {
  color: var(--text-3);
  white-space: nowrap;
}
.dq__sev.is-block { color: color-mix(in srgb, var(--risk) 70%, var(--text-3)); }
.dq__note {
  overflow: hidden;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dq__more {
  margin: 4px 0 0 12px;
  padding: 0;
  border: 0;
  background: none;
  font-size: var(--fs-12);
  color: var(--brand);
  cursor: pointer;
}
.dq__more:hover { text-decoration: underline; }
@media (max-width: 1100px) {
  .dq__row { grid-template-columns: 70px minmax(0, 1fr) 130px; }
  .dq__metric, .dq__sev, .dq__note { display: none; }
}
</style>
