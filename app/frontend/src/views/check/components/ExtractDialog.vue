<script setup lang="ts">
/**
 * 「从简历 / 课程文本识别技能」弹窗：粘贴文本 → POST /career/extract-skills → 勾选确认 → 并入档案。
 * 隐私：醒目提示原文只在内存中处理、不保存；关闭弹窗即清空输入与结果。
 * Props：show（v-model:show）、owned 已在档案的 skillId 集合
 * 事件：merge(选中的技能)
 */
import { computed, ref, watch } from 'vue';
import { NButton, NCheckbox, NInput, NModal, useMessage } from 'naive-ui';
import { Cpu, FileSearch, ShieldCheck } from 'lucide-vue-next';
import { extractSkills } from '@/api/career';
import type { ExtractedSkill, ExtractSkillsResult, Proficiency } from '@/api/types';
import SkillChip from '@/components/common/SkillChip.vue';
import { useDimsStore } from '@/stores/dims';

const show = defineModel<boolean>('show', { required: true });
const props = defineProps<{ owned: Set<string> }>();
const emit = defineEmits<{ merge: [skills: ExtractedSkill[]] }>();

const message = useMessage();
const dims = useDimsStore();

const text = ref('');
const loading = ref(false);
const result = ref<ExtractSkillsResult | null>(null);
const rows = ref<(ExtractedSkill & { checked: boolean })[]>([]);
const maxLen = 4000;

// 关闭即清空：原文不在页面里多留一秒
watch(show, (v) => {
  if (!v) {
    text.value = '';
    result.value = null;
    rows.value = [];
  }
});

async function run() {
  const t = text.value.trim();
  if (!t) return;
  loading.value = true;
  try {
    const r = await extractSkills(t);
    result.value = r;
    rows.value = r.skills.map((s) => ({ ...s, checked: !props.owned.has(s.skillId) }));
    if (!r.skills.length) message.info('没有识别到字典中的技能，可以换一段更具体的描述');
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    loading.value = false;
  }
}

function setLevel(i: number, level: Proficiency) {
  rows.value = rows.value.map((r, j) => (j === i ? { ...r, level } : r));
}

const picked = computed(() => rows.value.filter((r) => r.checked));

function confirm() {
  emit(
    'merge',
    picked.value.map(({ checked: _c, ...s }) => s),
  );
  show.value = false;
}
</script>

<template>
  <n-modal v-model:show="show" preset="card" class="xd" :style="{ width: 'min(680px, calc(100vw - 24px))' }" title="从简历 / 课程文本识别技能" :mask-closable="!loading">
    <div class="xd__privacy">
      <ShieldCheck :size="20" />
      <div>
        <b>原文只在内存中处理，不保存</b>
        <span>不写数据库、不写日志；只有你勾选确认的技能标签会写入档案。关闭弹窗即清空。</span>
      </div>
    </div>

    <n-input
      v-model:value="text"
      type="textarea"
      :maxlength="maxLen"
      show-count
      :autosize="{ minRows: 6, maxRows: 12 }"
      placeholder="粘贴简历片段、课程名称或项目经历，例如：熟练掌握 Python 和 SQL，熟悉 MySQL，做过基于 Spark 的课程项目……"
      :disabled="loading"
    />
    <div class="xd__run">
      <n-button type="primary" :loading="loading" :disabled="!text.trim()" @click="run">
        <template #icon><FileSearch :size="16" /></template>
        识别技能
      </n-button>
      <span v-if="result" class="xd__method"><Cpu :size="13" />识别方式：{{ result.method === 'llm' ? '大模型' : '规则（字典 + 别名）' }}</span>
    </div>

    <ul v-if="rows.length" class="xd__list">
      <li v-for="(r, i) in rows" :key="r.skillId" class="xd__row" :class="{ 'is-off': !r.checked }">
        <n-checkbox v-model:checked="r.checked" :aria-label="`选择 ${r.skillName}`" />
        <SkillChip :name="r.skillName" :l1="dims.skillById.get(r.skillId)?.categoryL1" :status="owned.has(r.skillId) ? 'have' : 'neutral'" size="sm" />
        <span v-if="owned.has(r.skillId)" class="xd__owned">已在档案</span>
        <span class="xd__evidence" :title="r.evidence">「{{ r.evidence }}」</span>
        <span class="xd__level">
          <button type="button" :class="{ on: r.level === 'proficient' }" @click="setLevel(i, 'proficient')">熟练</button>
          <button type="button" :class="{ on: r.level === 'familiar' }" @click="setLevel(i, 'familiar')">了解</button>
        </span>
      </li>
    </ul>

    <template #footer>
      <div class="xd__foot">
        <span v-if="rows.length" class="text-12 text-ink-3">已选 {{ picked.length }} / {{ rows.length }} 项；已在档案的技能会按这里的熟练度更新</span>
        <n-button :disabled="!picked.length" type="primary" @click="confirm">并入档案（{{ picked.length }}）</n-button>
      </div>
    </template>
  </n-modal>
</template>

<style scoped>
.xd__privacy {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 14px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--ok) 50%, transparent);
  background: color-mix(in srgb, var(--ok) 10%, transparent);
  color: var(--ok);
  box-shadow: 0 0 24px -10px var(--ok);
}
.xd__privacy div {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.xd__privacy b {
  font-size: var(--fs-14);
}
.xd__privacy span {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.xd__run {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.xd__method {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.xd__list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 300px;
  margin: 14px 0 0;
  padding: 0;
  overflow: auto;
  list-style: none;
}
.xd__row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  transition: opacity var(--dur-1) var(--ease);
}
.xd__row.is-off { opacity: 0.5; }
.xd__owned {
  flex-shrink: 0;
  font-size: 11px;
  color: var(--ok);
}
.xd__evidence {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  font-size: var(--fs-12);
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.xd__level {
  display: inline-flex;
  flex-shrink: 0;
  padding: 2px;
  border-radius: 999px;
  background: rgba(120, 160, 255, 0.08);
}
.xd__level button {
  height: 22px;
  padding: 0 10px;
  border: 0;
  border-radius: 999px;
  background: none;
  font-size: 11px;
  color: var(--text-3);
  cursor: pointer;
}
.xd__level button.on {
  color: var(--text-on-brand);
  background: var(--brand);
}
.xd__foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
}
@media (max-width: 560px) {
  .xd__evidence { display: none; }
}
</style>
