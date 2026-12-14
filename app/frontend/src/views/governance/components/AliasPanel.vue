<script setup lang="ts">
/**
 * 别名规则（S7 tab 3）：skill_alias_pending 的别名 / 黑名单列表（按状态筛选）+ 新增规则（createAlias，后端算 normKey，即时生效）。
 */
import { computed, h, onMounted, ref, shallowRef } from 'vue';
import { NButton, NDataTable, NInput, NRadioButton, NRadioGroup, NTag, useMessage, type DataTableColumns } from 'naive-ui';
import { Ban, Link2, Plus } from 'lucide-vue-next';
import GlassCard from '@/components/common/GlassCard.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import { createAlias, decideAlias, listAliases } from '@/api/admin';
import type { AliasAction, AliasRow, AliasStatus } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { formatDateTime } from '@/utils/format';
import SkillPicker from './SkillPicker.vue';
import { aliasActionText, aliasStatusText } from '../labels';

const message = useMessage();
const dims = useDimsStore();

const allRows = shallowRef<AliasRow[] | null>(null);
const loading = ref(true);
const error = ref('');
const status = ref<AliasStatus | 'all'>('all');
const freshId = ref<number | null>(null);
let loadSeq = 0;

const rows = computed<AliasRow[]>(() => {
  const list = allRows.value ?? [];
  return status.value === 'all' ? list : list.filter((r) => r.status === status.value);
});

async function load(force = false) {
  if (!force && allRows.value !== null) return;
  if (force) allRows.value = null;
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    const list = await listAliases();
    if (seq === loadSeq) allRows.value = list;
  } catch (e) {
    if (seq === loadSeq) {
      error.value = (e as Error).message;
      allRows.value = null;
    }
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
}

onMounted(() => {
  void load();
  void dims.loadSkills().catch(() => undefined);
});

// ---------------------------------------------------------------- 新增
const form = ref<{ text: string; action: AliasAction; skillId: string | null; reason: string }>({ text: '', action: 'alias', skillId: null, reason: '' });
const saving = ref(false);
const valid = computed(() => form.value.text.trim() && (form.value.action === 'block' || form.value.skillId));

async function save() {
  if (!valid.value) return;
  saving.value = true;
  try {
    const row = await createAlias({
      text: form.value.text.trim(),
      action: form.value.action,
      skillId: form.value.action === 'alias' ? form.value.skillId! : undefined,
      reason: form.value.reason.trim() || undefined,
    });
    freshId.value = row.id;
    message.success(row.action === 'alias' ? `已登记：${row.normKey} → ${row.skillName ?? row.skillId}` : `已拉黑：${row.normKey}`);
    form.value = { text: '', action: form.value.action, skillId: null, reason: '' };
    allRows.value = null;
    await load();
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    saving.value = false;
  }
}

// ---------------------------------------------------------------- 审批 pending 申请
const deciding = ref<number | null>(null);
async function decide(row: AliasRow, action: 'approve' | 'reject') {
  deciding.value = row.id;
  try {
    const next = await decideAlias(row.id, action);
    freshId.value = next.id;
    message.success(action === 'approve' ? `已批准：${next.normKey}` : `已驳回：${next.normKey}`);
    allRows.value = null;
    await load();
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    deciding.value = null;
  }
}

const statusType: Record<AliasStatus, 'warning' | 'success' | 'default'> = { pending: 'warning', approved: 'success', rejected: 'default' };

const columns = computed<DataTableColumns<AliasRow>>(() => [
  { title: '#', key: 'id', width: 56, render: (r) => h('span', { class: 'num text-ink-3' }, r.id) },
  { title: '原写法（normKey）', key: 'normKey', minWidth: 120, render: (r) => h('code', { class: 'alias-key' }, r.normKey) },
  {
    title: '规则',
    key: 'action',
    minWidth: 160,
    render: (r) =>
      r.action === 'block'
        ? h(NTag, { size: 'small', type: 'error', bordered: false, round: true }, { default: () => '黑名单 · 丢弃' })
        : h('span', { class: 'alias-map' }, [
            h('span', { class: 'text-ink-3' }, '→'),
            h(SkillChip, { name: r.skillName ?? r.skillId ?? '—', l1: dims.skillById.get(r.skillId ?? '')?.categoryL1, size: 'sm' }),
          ]),
  },
  { title: '理由', key: 'reason', minWidth: 120, ellipsis: { tooltip: true }, render: (r) => r.reason || '—' },
  {
    title: '状态',
    key: 'status',
    width: 90,
    render: (r) => h(NTag, { size: 'small', type: statusType[r.status], bordered: false }, { default: () => aliasStatusText[r.status] }),
  },
  {
    title: '审批',
    key: 'approvedBy',
    width: 160,
    render: (r) =>
      r.status === 'pending'
        ? h('div', { class: 'flex gap-2' }, [
            h(NButton, { size: 'tiny', type: 'primary', loading: deciding.value === r.id, disabled: deciding.value !== null, onClick: () => decide(r, 'approve') }, { default: () => '批准' }),
            h(NButton, { size: 'tiny', secondary: true, disabled: deciding.value !== null, onClick: () => decide(r, 'reject') }, { default: () => '驳回' }),
          ])
        : h('span', { class: 'num text-ink-3' }, r.approvedBy ? `${r.approvedBy} · ${formatDateTime(r.approvedAt)}` : '—'),
  },
]);
const rowClass = (r: AliasRow) => (r.id === freshId.value ? 'is-fresh' : '');
</script>

<template>
  <div class="alias">
    <GlassCard tone="violet" padding="md" title="新增规则" subtitle="管理员直接提交即时生效；后端按 jiwh.normkey 同一规则计算 normKey">
      <div class="alias__form">
        <n-radio-group v-model:value="form.action" class="alias__mode">
          <n-radio-button value="alias"><Link2 :size="13" class="mr-1 inline" />别名 · 并入技能</n-radio-button>
          <n-radio-button value="block"><Ban :size="13" class="mr-1 inline" />黑名单 · 丢弃</n-radio-button>
        </n-radio-group>
        <label class="alias__field">
          <span>原写法</span>
          <n-input v-model:value="form.text" placeholder="如：Py Torch 2.x、办公软件" :maxlength="191" />
        </label>
        <label v-if="form.action === 'alias'" class="alias__field">
          <span>并入技能</span>
          <SkillPicker v-model:value="form.skillId" placeholder="搜索标准技能" />
        </label>
        <label class="alias__field">
          <span>理由</span>
          <n-input v-model:value="form.reason" placeholder="可选，如：版本号写法 / 过于笼统" :maxlength="500" />
        </label>
        <n-button type="primary" block :disabled="!valid" :loading="saving" @click="save">
          <template #icon><Plus :size="16" /></template>
          提交{{ aliasActionText[form.action] }}规则
        </n-button>
        <p class="alias__note">同一规范化写法只能有一条生效规则；字典已映射或已拉黑的写法会被拒绝（409）。</p>
      </div>
    </GlassCard>

    <GlassCard padding="md" title="别名与黑名单申请" subtitle="skill_alias_pending：pull_review 只拉 approved 行进 Hive DIM">
      <template #extra>
        <n-radio-group v-model:value="status" size="small">
          <n-radio-button value="all">全部</n-radio-button>
          <n-radio-button value="pending">待审批</n-radio-button>
          <n-radio-button value="approved">已生效</n-radio-button>
          <n-radio-button value="rejected">已驳回</n-radio-button>
        </n-radio-group>
      </template>
      <n-data-table
        :columns="columns"
        :data="rows"
        :loading="loading"
        :row-key="(r: AliasRow) => r.id"
        :row-class-name="rowClass"
        :pagination="{ pageSize: 12 }"
        :bordered="false"
        size="small"
      >
        <template #empty>
          <span class="text-ink-3">{{ error ? `加载失败：${error}` : '暂无规则' }}</span>
        </template>
      </n-data-table>
    </GlassCard>
  </div>
</template>

<style scoped>
.alias {
  display: grid;
  grid-template-columns: 360px minmax(0, 1fr);
  gap: var(--gutter);
  align-items: start;
}
@media (max-width: 1100px) {
  .alias { grid-template-columns: 1fr; }
}
.alias__form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.alias__mode { display: flex; }
.alias__mode :deep(.n-radio-button) { flex: 1; min-width: 0; padding: 0 8px; text-align: center; white-space: nowrap; }
.alias__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.alias__note {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
:deep(.alias-key) {
  padding: 1px 6px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--brand) 10%, transparent);
  color: var(--brand);
  font-family: var(--font-mono);
  font-size: 12px;
}
:deep(.alias-map) {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
:deep(.is-fresh td) {
  animation: row-in 1.6s var(--ease);
}
@keyframes row-in {
  0%, 40% { background: color-mix(in srgb, var(--brand) 18%, transparent); }
}
</style>
