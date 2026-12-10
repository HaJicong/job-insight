<script setup lang="ts">
/**
 * 候选技能审批弹窗：approve_new（可编辑名称 / 类型 / 大类 / 新兴组 / 学习成本）或 merge（选择并入的已有技能）。
 * 批处理候选按 T2 建议（suggestPayload）预填，线上候选按其自带字段预填。
 * Props：show、candidate、action；事件：update:show、done(result 文案)
 */
import { computed, h, ref, watch } from 'vue';
import { NButton, NForm, NFormItem, NInput, NModal, NRate, NSelect, useMessage, type SelectOption } from 'naive-ui';
import { decideCandidate } from '@/api/admin';
import type { Candidate, CandidateAction } from '@/api/types';
import { colorOfL1, skillL1List } from '@/theme/skillColors';
import { useDimsStore } from '@/stores/dims';
import SkillPicker from './SkillPicker.vue';
import { emergingOptions, skillTypeOptions } from '../labels';

const props = defineProps<{ show: boolean; candidate: Candidate | null; action: Extract<CandidateAction, 'approve_new' | 'merge'> }>();
const emit = defineEmits<{ 'update:show': [v: boolean]; done: [key: string, summary: string] }>();

const message = useMessage();
const dims = useDimsStore();
const saving = ref(false);
const form = ref({ skillName: '', skillType: 'tool', categoryL1: null as string | null, emergingGroup: 'none', learnCost: 2 });
const mergeTo = ref<string | null>(null);

type Payload = { name?: string; type?: string; l1?: string; emerging_group?: string; learn_cost?: number };
type OnlineExtra = { skillType?: string | null; categoryL1?: string | null; emergingGroup?: string | null; learnCost?: number | null };

watch(
  () => [props.show, props.candidate?.key] as const,
  ([show]) => {
    const c = props.candidate;
    if (!show || !c) return;
    const p = (c.suggestPayload && typeof c.suggestPayload === 'object' ? c.suggestPayload : {}) as Payload;
    const o = c as Candidate & OnlineExtra;
    form.value = {
      skillName: p.name || c.name,
      skillType: p.type || o.skillType || 'tool',
      categoryL1: p.l1 || o.categoryL1 || null,
      emergingGroup: p.emerging_group || o.emergingGroup || 'none',
      learnCost: p.learn_cost || o.learnCost || 2,
    };
    mergeTo.value = c.suggestedSkillId ?? null;
  },
  { immediate: true },
);

const l1Options = computed<SelectOption[]>(() => skillL1List.map((x) => ({ label: x.cn, value: x.code })));
const renderL1 = (o: SelectOption) =>
  h('span', { style: 'display:inline-flex;align-items:center;gap:8px' }, [
    h('i', { style: `width:8px;height:8px;border-radius:50%;background:${colorOfL1(o.value as string)}` }),
    `${o.label}`,
    h('small', { style: 'color:var(--text-3)' }, String(o.value)),
  ]);

const title = computed(() => (props.action === 'approve_new' ? '批准为新技能' : '并入已有技能'));
const valid = computed(() =>
  props.action === 'merge' ? Boolean(mergeTo.value) : Boolean(form.value.skillName.trim() && form.value.categoryL1 && form.value.skillType),
);

async function save() {
  const c = props.candidate;
  if (!c || !valid.value) return;
  saving.value = true;
  try {
    const base = { source: c.source, key: c.key };
    const r =
      props.action === 'merge'
        ? await decideCandidate({ ...base, action: 'merge', skillId: mergeTo.value! })
        : await decideCandidate({
            ...base,
            action: 'approve_new',
            skillName: form.value.skillName.trim(),
            skillType: form.value.skillType,
            categoryL1: form.value.categoryL1!,
            emergingGroup: form.value.emergingGroup,
            learnCost: form.value.learnCost,
          });
    const summary =
      props.action === 'merge'
        ? `「${c.name}」已并入 ${dims.skillById.get(mergeTo.value!)?.skillName ?? mergeTo.value}`
        : `新技能「${form.value.skillName.trim()}」已入库${r.skillId ? `，编号 ${r.skillId}` : ''}`;
    emit('done', c.key, summary);
    emit('update:show', false);
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <n-modal :show="show" preset="card" :title="title" :style="{ width: '520px' }" :bordered="false" @update:show="(v: boolean) => emit('update:show', v)">
    <p v-if="candidate" class="cand-ref">
      候选 <b>{{ candidate.name }}</b>
      <span v-if="candidate.normKey" class="num">· normKey {{ candidate.normKey }}</span>
    </p>
    <n-form v-if="action === 'approve_new'" label-placement="left" label-width="84" :show-feedback="false" class="decide-form">
      <n-form-item label="标准名称" required>
        <n-input v-model:value="form.skillName" :maxlength="64" placeholder="技能标准名" />
      </n-form-item>
      <n-form-item label="技能类型" required>
        <n-select v-model:value="form.skillType" :options="skillTypeOptions" />
      </n-form-item>
      <n-form-item label="技能大类" required>
        <n-select v-model:value="form.categoryL1" :options="l1Options" :render-label="renderL1" filterable placeholder="选择大类（决定全站颜色）" />
      </n-form-item>
      <n-form-item label="新兴组">
        <n-select v-model:value="form.emergingGroup" :options="emergingOptions" />
      </n-form-item>
      <n-form-item label="学习成本">
        <n-rate v-model:value="form.learnCost" :count="5" />
        <span class="cost-hint">1 易 → 5 难</span>
      </n-form-item>
    </n-form>
    <div v-else class="decide-form">
      <p class="merge-hint">把这个写法登记为已有技能的别名（skill_alias_pending，approved），下次归一时自动映射。</p>
      <SkillPicker v-model:value="mergeTo" placeholder="搜索要并入的已有技能" />
    </div>
    <template #footer>
      <div class="decide-foot">
        <span>审批写入云端库，由 review_feedback Flow 拉回 Hive DIM 后生效</span>
        <n-button @click="emit('update:show', false)">取消</n-button>
        <n-button type="primary" :disabled="!valid" :loading="saving" @click="save">确认{{ action === 'merge' ? '并入' : '入库' }}</n-button>
      </div>
    </template>
  </n-modal>
</template>

<style scoped>
.cand-ref {
  margin: 0 0 16px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cand-ref b { color: var(--text-1); font-size: var(--fs-14); }
.decide-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.cost-hint {
  margin-left: 12px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.merge-hint {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.decide-foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
}
.decide-foot span {
  flex: 1;
  font-size: var(--fs-12);
  color: var(--text-3);
}
</style>
