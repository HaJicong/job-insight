<script setup lang="ts">
/**
 * 「从简历 / 课程文本识别技能」弹窗：支持本地 PDF 简历提取或粘贴文本 → POST /career/extract-skills → 勾选确认 → 并入档案。
 * 隐私：PDF 仅在浏览器本地解析，不上传原文件；文本仅在内存中处理、不落库；关闭弹窗即清空输入与结果。
 * Props：show（v-model:show）、owned 已在档案的 skillId 集合
 * 事件：merge(选中的技能)
 */
import { computed, ref, watch } from 'vue';
import { NButton, NCheckbox, NInput, NModal, NSpin, useMessage } from 'naive-ui';
import { AlertTriangle, Cpu, FileSearch, FileText, FileUp, ShieldCheck, Sparkles, X } from 'lucide-vue-next';
import { extractSkills } from '@/api/career';
import type { ExtractedSkill, ExtractSkillsResult, Proficiency } from '@/api/types';
import SkillChip from '@/components/common/SkillChip.vue';
import { useDimsStore } from '@/stores/dims';
import { extractTextFromPdf, type PdfExtractResult } from '@/utils/pdfExtract';

interface PdfStatus extends PdfExtractResult {
  fileName: string;
}

const show = defineModel<boolean>('show', { required: true });
const props = defineProps<{ owned: Set<string> }>();
const emit = defineEmits<{ merge: [skills: ExtractedSkill[]] }>();

const message = useMessage();
const dims = useDimsStore();

const fileInputRef = ref<HTMLInputElement | null>(null);
const text = ref('');
const loading = ref(false);
const pdfParsing = ref(false);
const dragging = ref(false);
const pdfStatus = ref<PdfStatus | null>(null);
const pdfFileName = ref('');
const result = ref<ExtractSkillsResult | null>(null);
const rows = ref<(ExtractedSkill & { checked: boolean })[]>([]);
const maxLen = 4000;
let sessionSeq = 0;

/** 演示用计算机大三学生示例简历（无任何个人隐私信息，覆盖数据开发与轻量后端常见技能） */
const SAMPLE_RESUME = `【教育背景】计算机科学与技术专业，本科大三在读，主修数据结构、数据库系统原理、操作系统与大数据计算框架等课程。
【专业技能】熟练掌握 Python 与 SQL 数据分析与脚本开发，熟悉 Spark、Hive 离线数仓分层建模（ODS/DWD/ADS）及 MySQL 索引优化；掌握 Linux 常用命令、Git 协作开发与 Docker 容器化部署，了解 Kafka 消息队列与 FastAPI 轻量后端接口开发。
【项目经历】校园招聘岗位数据洞察平台：负责基于 Spark 与 Hive 清洗十万级招聘数据并构建指标宽表，使用 MySQL 存储统计结果，通过 FastAPI 封装查询接口，配合 Docker 与 Kafka 完成日志采集与本地联调。`;

// 关闭即清空：原文与解析记录不在页面里多留一秒
watch(show, (v) => {
  if (!v) {
    sessionSeq += 1;
    text.value = '';
    loading.value = false;
    pdfParsing.value = false;
    dragging.value = false;
    pdfStatus.value = null;
    pdfFileName.value = '';
    result.value = null;
    rows.value = [];
    if (fileInputRef.value) fileInputRef.value.value = '';
  }
});

function triggerPickPdf() {
  if (loading.value || pdfParsing.value) return;
  fileInputRef.value?.click();
}

async function handlePdfFile(file: File | null | undefined) {
  if (!file || loading.value || pdfParsing.value) return;
  const mySession = sessionSeq;
  pdfParsing.value = true;
  pdfFileName.value = file.name;
  try {
    const res = await extractTextFromPdf(file);
    if (mySession !== sessionSeq || !show.value) return;
    text.value = res.text;
    pdfStatus.value = { ...res, fileName: file.name };
    result.value = null;
    rows.value = [];
  } catch (e) {
    if (mySession !== sessionSeq || !show.value) return;
    message.error((e as Error).message || 'PDF 解析失败');
  } finally {
    if (mySession === sessionSeq) {
      pdfParsing.value = false;
      pdfFileName.value = '';
    }
    if (fileInputRef.value) fileInputRef.value.value = '';
  }
}

function onFileChange(e: Event) {
  const input = e.target as HTMLInputElement | null;
  const file = input?.files?.[0];
  void handlePdfFile(file);
}

function onDragOver(e: DragEvent) {
  e.preventDefault();
  if (loading.value || pdfParsing.value) return;
  dragging.value = true;
}

function onDragLeave(e: DragEvent) {
  e.preventDefault();
  if ((e.currentTarget as HTMLElement | null)?.contains(e.relatedTarget as Node | null)) return;
  dragging.value = false;
}

function onDrop(e: DragEvent) {
  e.preventDefault();
  dragging.value = false;
  if (loading.value || pdfParsing.value) return;
  const file = e.dataTransfer?.files?.[0];
  void handlePdfFile(file);
}

function clearPdfStatus() {
  pdfStatus.value = null;
}

function fillSampleResume() {
  if (loading.value || pdfParsing.value) return;
  text.value = SAMPLE_RESUME;
  pdfStatus.value = null;
  result.value = null;
  rows.value = [];
  if (fileInputRef.value) fileInputRef.value.value = '';
  message.success('已填入示例简历，点击「识别技能」即可提取');
}

async function run() {
  const t = text.value.trim();
  if (!t || loading.value || pdfParsing.value) return;
  const mySession = sessionSeq;
  loading.value = true;
  try {
    const r = await extractSkills(t);
    if (mySession !== sessionSeq || !show.value) return;
    result.value = r;
    rows.value = r.skills.map((s) => ({ ...s, checked: !props.owned.has(s.skillId) }));
    if (!r.skills.length) message.info('没有识别到字典中的技能，可以换一段更具体的描述');
  } catch (e) {
    if (mySession !== sessionSeq || !show.value) return;
    message.error((e as Error).message);
  } finally {
    if (mySession === sessionSeq) loading.value = false;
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
  <n-modal
    v-model:show="show"
    preset="card"
    class="xd"
    :style="{ width: 'min(680px, calc(100vw - 24px))' }"
    title="从简历 / 课程文本识别技能"
    :mask-closable="!loading && !pdfParsing"
    :closable="!loading && !pdfParsing"
    :close-on-esc="!loading && !pdfParsing"
  >
    <div class="xd__privacy">
      <ShieldCheck :size="20" />
      <div>
        <b>原文只在内存中处理，不保存</b>
        <span>不写数据库、不写日志；只有你勾选确认的技能标签会写入档案。关闭弹窗即清空。</span>
      </div>
    </div>

    <!-- 本地 PDF 简历拖放 / 选择区 -->
    <div
      class="xd__drop"
      :class="{ 'is-dragging': dragging, 'is-busy': pdfParsing, 'is-disabled': loading || pdfParsing }"
      role="button"
      tabindex="0"
      aria-label="上传 PDF 简历"
      @click="triggerPickPdf"
      @keydown.enter.prevent="triggerPickPdf"
      @keydown.space.prevent="triggerPickPdf"
      @dragenter.prevent="onDragOver"
      @dragover="onDragOver"
      @dragleave="onDragLeave"
      @drop="onDrop"
    >
      <input
        ref="fileInputRef"
        type="file"
        accept=".pdf,application/pdf"
        class="xd__file-input"
        :disabled="loading || pdfParsing"
        @click.stop
        @change="onFileChange"
      />
      <template v-if="pdfParsing">
        <n-spin size="small" />
        <div class="xd__drop-copy">
          <b>正在浏览器本地解析 PDF…</b>
          <span>{{ pdfFileName || '读取文档文本层中' }}</span>
        </div>
      </template>
      <template v-else>
        <span class="xd__drop-icon"><FileUp :size="18" /></span>
        <div class="xd__drop-copy">
          <b>上传 PDF 简历（本地浏览器解析，不上传原文件、不落库；≤ 10MB、最多 15 页）</b>
          <span>拖拽 PDF 到此处，或点击选择文件；解析后自动填入下方文本框，可先脱敏再识别</span>
        </div>
      </template>
    </div>

    <!-- PDF 解析结果状态条 -->
    <div v-if="pdfStatus" class="xd__pdf-meta">
      <div class="xd__pdf-bar">
        <FileText :size="14" class="xd__pdf-icon" />
        <span class="xd__pdf-name" :title="pdfStatus.fileName">{{ pdfStatus.fileName }}</span>
        <span class="xd__pdf-stat num">
          已解析 {{ pdfStatus.processedPages }}/{{ pdfStatus.pageCount }} 页 · 共 {{ pdfStatus.totalChars }} 字
        </span>
        <button type="button" class="xd__pdf-clear" aria-label="关闭解析提示" @click="clearPdfStatus">
          <X :size="13" />
        </button>
      </div>
      <div v-if="pdfStatus.truncated" class="xd__pdf-warn" role="alert">
        <AlertTriangle :size="14" />
        <span>原文超过 4000 字，已智能截断保留前 4000 字，可在下方手动裁剪敏感信息</span>
      </div>
    </div>

    <div class="xd__text-head">
      <span class="xd__text-label">简历 / 课程 / 项目经历文本</span>
      <n-button
        size="tiny"
        secondary
        :disabled="loading || pdfParsing"
        @click="fillSampleResume"
      >
        <template #icon><Sparkles :size="13" /></template>
        填入示例简历
      </n-button>
    </div>

    <n-input
      v-model:value="text"
      type="textarea"
      :maxlength="maxLen"
      show-count
      :autosize="{ minRows: 6, maxRows: 12 }"
      placeholder="粘贴简历片段、课程名称或项目经历，或通过上方上传 PDF 简历自动填入。识别前可手动删去姓名、手机号、邮箱等隐私信息。"
      :disabled="loading || pdfParsing"
    />
    <div class="xd__run">
      <n-button type="primary" :loading="loading" :disabled="pdfParsing || !text.trim()" @click="run">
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
        <span v-if="rows.length" class="text-12 text-ink-3 num">已选 {{ picked.length }} / {{ rows.length }} 项；已在档案的技能会按这里的熟练度更新</span>
        <n-button :disabled="!picked.length || pdfParsing || loading" type="primary" @click="confirm">并入档案（<span class="num">{{ picked.length }}</span>）</n-button>
      </div>
    </template>
  </n-modal>
</template>

<style scoped>
.xd__privacy {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 12px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--ok) 42%, var(--line));
  background: color-mix(in srgb, var(--ok) 8%, var(--surface-sunken));
  color: var(--ok);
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
.xd__drop {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line-strong);
  background: var(--surface-sunken);
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.xd__drop:hover:not(.is-disabled),
.xd__drop.is-dragging {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 8%, var(--surface-2, var(--bg-2)));
}
.xd__drop.is-disabled {
  opacity: 0.72;
  cursor: wait;
}
.xd__file-input {
  display: none;
}
.xd__drop-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--brand) 36%, var(--line));
  background: color-mix(in srgb, var(--brand) 10%, var(--surface-1, var(--surface)));
  color: var(--brand);
}
.xd__drop-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.xd__drop-copy b {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  line-height: 1.45;
}
.xd__drop-copy span {
  font-size: var(--fs-12);
  color: var(--text-3);
  line-height: 1.45;
}
.xd__pdf-meta {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
}
.xd__pdf-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: var(--fs-12);
  color: var(--text-2);
}
.xd__pdf-icon {
  flex-shrink: 0;
  color: var(--brand);
}
.xd__pdf-name {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.xd__pdf-stat {
  flex-shrink: 0;
  color: var(--text-2);
  white-space: nowrap;
}
.xd__pdf-clear {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 20px;
  height: 20px;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.xd__pdf-clear:hover {
  color: var(--text-1);
  background: var(--surface-hover);
}
.xd__pdf-warn {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 48%, var(--line));
  background: color-mix(in srgb, var(--gap) 10%, var(--surface-sunken));
  font-size: var(--fs-12);
  color: var(--gap);
  line-height: 1.45;
}
.xd__pdf-warn svg {
  flex-shrink: 0;
}
.xd__text-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}
.xd__text-label {
  font-size: var(--fs-12);
  font-weight: 500;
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
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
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
  font-weight: 600;
}
.xd__foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
}
@media (max-width: 560px) {
  .xd__evidence { display: none; }
  .xd__pdf-bar { flex-wrap: wrap; }
}
</style>
