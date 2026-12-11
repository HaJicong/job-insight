<script setup lang="ts">
/**
 * 候选技能（S7 tab 2）：批处理候选（数仓 skill_candidate + T2 建议）与线上候选（JD 透镜用户粘贴发现）两个列表，
 * 一键「批准为新技能 / 并入已有技能 / 拉黑 / 驳回」（decideCandidate），处理后卡片带状态离场。
 */
import { computed, onMounted, ref } from 'vue';
import { NButton, NPopconfirm, useMessage } from 'naive-ui';
import { Ban, Bot, CircleSlash, Combine, Layers, Radar, Sparkles } from 'lucide-vue-next';
import GlassCard from '@/components/common/GlassCard.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import FlowPulseLine, { type FlowStage } from '@/components/effects/FlowPulseLine.vue';
import { decideCandidate, listCandidates } from '@/api/admin';
import type { Candidate, CandidateAction, CandidateSource, CandidateStatus } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { formatDateTime, formatNumber } from '@/utils/format';
import CandidateDecideModal from './CandidateDecideModal.vue';
import { candidateStatusText, candidateStatusTone, suggestMeta } from '../labels';

type Payload = { model?: string; confidence?: number; reason?: string; name?: string; l1?: string; type?: string };
type Row = Candidate & { rawExamples?: string[] | null; createdAt?: string | null; categoryL1?: string | null };

const message = useMessage();
const dims = useDimsStore();

const lists = ref<Record<CandidateSource, Row[]>>({ batch: [], online: [] });
const errors = ref<Record<CandidateSource, string>>({ batch: '', online: '' });
const loading = ref(true);
const view = ref<'pending' | 'done' | 'all'>('pending');
const busyKey = ref('');
const decidedCount = ref(0);

const flow: FlowStage[] = [
  { key: 'a', label: 'S7 审批', hint: '本页', status: 'done' },
  { key: 'b', label: '云端 MariaDB', hint: '回流契约表', status: 'done' },
  { key: 'c', label: 'pull_review', hint: '拉回 Hive', status: 'done' },
  { key: 'd', label: 'dim_load', hint: '重建 DIM', status: 'done' },
  { key: 'e', label: 'dwd_job_skill', hint: '只重跑归一', status: 'done' },
  { key: 'f', label: 'export_mariadb', hint: '回流 ADS', status: 'active' },
];

async function load() {
  loading.value = true;
  const [b, o] = await Promise.allSettled([listCandidates({ source: 'batch' }), listCandidates({ source: 'online' })]);
  lists.value = { batch: b.status === 'fulfilled' ? (b.value as Row[]) : [], online: o.status === 'fulfilled' ? (o.value as Row[]) : [] };
  errors.value = { batch: b.status === 'rejected' ? (b.reason as Error).message : '', online: o.status === 'rejected' ? (o.reason as Error).message : '' };
  loading.value = false;
}
onMounted(() => {
  void load();
  void dims.loadSkills().catch(() => undefined);
});

/** 刚处理的卡片在「待处理」里多留一会儿，先盖章再离场 */
const lingering = ref(new Set<string>());
const keep = (c: Row) =>
  view.value === 'all' ? true : view.value === 'pending' ? c.status === 'pending' || lingering.value.has(`${c.source}:${c.key}`) : c.status !== 'pending';
const batch = computed(() => lists.value.batch.filter(keep));
const online = computed(() => lists.value.online.filter(keep));
const pendingCount = computed(() => [...lists.value.batch, ...lists.value.online].filter((c) => c.status === 'pending').length);
const maxFreq = computed(() => Math.max(1, ...lists.value.batch.map((c) => c.freq ?? 0)));

const payloadOf = (c: Row): Payload => (c.suggestPayload && typeof c.suggestPayload === 'object' ? (c.suggestPayload as Payload) : {});
const recommended = (c: Row) => (c.suggestType ? suggestMeta[c.suggestType]?.action : undefined);
const examples = (c: Row) => (Array.isArray(c.rawExamples) ? c.rawExamples.slice(0, 4) : []);

function markDone(source: CandidateSource, key: string, status: CandidateStatus) {
  const row = lists.value[source].find((c) => c.key === key);
  if (row) row.status = status;
  decidedCount.value += 1;
  const id = `${source}:${key}`;
  lingering.value = new Set(lingering.value).add(id);
  window.setTimeout(() => {
    const next = new Set(lingering.value);
    next.delete(id);
    lingering.value = next;
  }, 1300);
}

const statusAfter: Record<CandidateAction, CandidateStatus> = { approve_new: 'approved', merge: 'merged', block: 'blocked', reject: 'rejected' };

async function quick(c: Row, action: 'block' | 'reject') {
  busyKey.value = `${c.source}:${c.key}`;
  try {
    await decideCandidate({ source: c.source, key: c.key, action });
    markDone(c.source, c.key, statusAfter[action]);
    message.success(action === 'block' ? `「${c.name}」已拉黑，归一时直接丢弃` : `已驳回「${c.name}」`);
  } catch (e) {
    message.error((e as Error).message);
  } finally {
    busyKey.value = '';
  }
}

const modal = ref<{ show: boolean; candidate: Row | null; action: 'approve_new' | 'merge' }>({ show: false, candidate: null, action: 'approve_new' });
function openModal(c: Row, action: 'approve_new' | 'merge') {
  modal.value = { show: true, candidate: c, action };
}
function onDecided(key: string, summary: string) {
  const c = modal.value.candidate;
  if (c) markDone(c.source, key, statusAfter[modal.value.action]);
  message.success(summary, { duration: 4000 });
}
</script>

<template>
  <div class="cand">
    <GlassCard padding="md" class="cand__intro">
      <div class="cand__intro-row">
        <div class="cand__intro-text">
          <p class="cand__intro-title"><Layers :size="16" />审批 → 回流闭环</p>
          <p class="cand__intro-desc">审批结果由 Azkaban <code>review_feedback</code> Flow 拉回 Hive DIM，只重跑归一及下游，不调大模型。</p>
        </div>
        <div class="cand__stats">
          <span><b class="num">{{ pendingCount }}</b>待处理</span>
          <span><b class="num text-ok">{{ decidedCount }}</b>本次已处理</span>
        </div>
      </div>
      <FlowPulseLine :stages="flow" class="mt-4" />
    </GlassCard>

    <div class="cand__filter" role="tablist" aria-label="候选状态">
      <button v-for="v in [{ k: 'pending', t: '待处理' }, { k: 'done', t: '已处理' }, { k: 'all', t: '全部' }] as const" :key="v.k" type="button" role="tab" :aria-selected="view === v.k" :class="{ 'is-on': view === v.k }" @click="view = v.k">
        {{ v.t }}
      </button>
    </div>

    <div class="cand__grid">
      <!-- 批处理候选 -->
      <GlassCard padding="md" title="批处理候选" subtitle="数仓 skill_candidate：字典未命中的写法 + T2 大模型归类建议，按频次排序">
        <template #extra><Bot :size="16" class="text-brand-2" /></template>
        <div v-if="loading" class="flex flex-col gap-3"><SkeletonBlock v-for="i in 3" :key="i" :height="120" radius="var(--radius-ctl)" /></div>
        <EmptyState v-else-if="errors.batch" compact title="加载失败" :description="errors.batch" />
        <EmptyState v-else-if="!batch.length" compact :title="view === 'pending' ? '批处理候选都处理完了' : '暂无候选'" />
        <TransitionGroup v-else tag="ul" name="card" class="cards">
          <li v-for="c in batch" :key="c.key" class="cc" :data-status="c.status">
            <div class="cc__head">
              <SkillChip :name="c.name" status="new" />
              <span v-if="examples(c).length > 1" class="cc__raw">写法 {{ examples(c).join(' / ') }}</span>
              <span class="cc__freq">
                <i :style="{ width: `${((c.freq ?? 0) / maxFreq) * 100}%` }" />
                <b class="num">{{ formatNumber(c.freq) }}</b> 个岗位
              </span>
            </div>
            <div v-if="c.suggestType" class="cc__suggest" :data-type="c.suggestType">
              <Sparkles :size="13" />
              <span class="cc__suggest-tag">T2 建议 · {{ suggestMeta[c.suggestType]?.label ?? c.suggestType }}</span>
              <template v-if="c.suggestType === 'new' && payloadOf(c).l1">
                <SkillChip :name="payloadOf(c).name || c.name" :l1="payloadOf(c).l1" size="sm" />
                <span class="cc__dim">{{ dims.l1Name(payloadOf(c).l1) }}</span>
              </template>
              <SkillChip v-else-if="c.suggestType === 'alias' && c.suggestedSkillName" :name="c.suggestedSkillName" :l1="dims.skillById.get(c.suggestedSkillId ?? '')?.categoryL1" size="sm" />
              <span v-if="payloadOf(c).confidence != null" class="cc__conf num">置信 {{ payloadOf(c).confidence }}</span>
            </div>
            <p v-if="payloadOf(c).reason || c.suggestReason" class="cc__reason">理由：{{ payloadOf(c).reason || c.suggestReason }}</p>
            <p v-if="c.sampleEvidence" class="cc__ev">
              “{{ c.sampleEvidence }}”
              <span v-if="c.sampleJobId" class="num">— {{ c.sampleJobId }}</span>
            </p>
            <div v-if="c.status === 'pending'" class="cc__actions">
              <n-button size="small" :type="recommended(c) === 'approve_new' ? 'primary' : 'default'" :secondary="recommended(c) !== 'approve_new'" @click="openModal(c, 'approve_new')">
                <template #icon><Sparkles :size="14" /></template>批准为新技能
              </n-button>
              <n-button size="small" :type="recommended(c) === 'merge' ? 'primary' : 'default'" :secondary="recommended(c) !== 'merge'" @click="openModal(c, 'merge')">
                <template #icon><Combine :size="14" /></template>并入已有技能
              </n-button>
              <n-popconfirm @positive-click="quick(c, 'block')">
                <template #trigger>
                  <n-button size="small" :type="recommended(c) === 'block' ? 'error' : 'default'" :secondary="recommended(c) !== 'block'" :loading="busyKey === `batch:${c.key}`">
                    <template #icon><Ban :size="14" /></template>拉黑
                  </n-button>
                </template>
                拉黑后这个写法在归一时直接丢弃，确定？
              </n-popconfirm>
              <n-popconfirm @positive-click="quick(c, 'reject')">
                <template #trigger>
                  <n-button size="small" quaternary><template #icon><CircleSlash :size="14" /></template>驳回</n-button>
                </template>
                驳回只记录决定，不改变归一规则。确定？
              </n-popconfirm>
            </div>
            <span v-else class="cc__stamp" :data-tone="candidateStatusTone[c.status]">{{ candidateStatusText[c.status] }}</span>
          </li>
        </TransitionGroup>
      </GlassCard>

      <!-- 线上候选 -->
      <GlassCard padding="md" title="线上候选" subtitle="JD 透镜里用户粘贴的 JD 出现、字典未收录的技能">
        <template #extra><Radar :size="16" class="text-brand" /></template>
        <div v-if="loading" class="flex flex-col gap-3"><SkeletonBlock v-for="i in 3" :key="i" :height="100" radius="var(--radius-ctl)" /></div>
        <EmptyState v-else-if="errors.online" compact title="加载失败" :description="errors.online" />
        <EmptyState v-else-if="!online.length" compact :title="view === 'pending' ? '线上候选都处理完了' : '暂无候选'" />
        <TransitionGroup v-else tag="ul" name="card" class="cards">
          <li v-for="c in online" :key="c.key" class="cc is-online" :data-status="c.status">
            <div class="cc__head">
              <SkillChip :name="c.name" status="new" />
              <span class="cc__mention"><b class="num">{{ c.mentionCnt ?? 0 }}</b> 次提及</span>
            </div>
            <p v-if="c.sampleEvidence" class="cc__ev">“{{ c.sampleEvidence }}”</p>
            <p class="cc__dim num">{{ formatDateTime(c.createdAt) }}</p>
            <div v-if="c.status === 'pending'" class="cc__actions">
              <n-button size="small" type="primary" @click="openModal(c, 'approve_new')">批准新技能</n-button>
              <n-button size="small" secondary @click="openModal(c, 'merge')">并入</n-button>
              <n-popconfirm @positive-click="quick(c, 'block')">
                <template #trigger><n-button size="small" secondary :loading="busyKey === `online:${c.key}`">拉黑</n-button></template>
                拉黑后这个写法在归一时直接丢弃，确定？
              </n-popconfirm>
              <n-popconfirm @positive-click="quick(c, 'reject')">
                <template #trigger><n-button size="small" quaternary>驳回</n-button></template>
                驳回只记录决定，确定？
              </n-popconfirm>
            </div>
            <span v-else class="cc__stamp" :data-tone="candidateStatusTone[c.status]">{{ candidateStatusText[c.status] }}</span>
          </li>
        </TransitionGroup>
      </GlassCard>
    </div>

    <CandidateDecideModal v-model:show="modal.show" :candidate="modal.candidate" :action="modal.action" @done="onDecided" />
  </div>
</template>

<style scoped>
.cand {
  display: flex;
  flex-direction: column;
  gap: var(--gutter);
}
.cand__intro-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}
.cand__intro-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-weight: 600;
  color: var(--text-1);
}
.cand__intro-title svg { color: var(--brand); }
.cand__intro-desc {
  margin: 4px 0 0;
  font-size: var(--fs-12);
  color: var(--text-2);
}
code {
  padding: 1px 6px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--brand) 10%, transparent);
  color: var(--brand);
  font-family: var(--font-mono);
  font-size: 12px;
}
.cand__stats {
  display: flex;
  gap: 24px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cand__stats span {
  display: flex;
  align-items: baseline;
  gap: 6px;
}
.cand__stats b {
  font-size: var(--fs-28);
  font-weight: 600;
  color: var(--text-1);
}
.cand__stats b.text-ok { color: var(--ok); }
.cand__filter {
  display: inline-flex;
  align-self: flex-start;
  padding: 3px;
  border: 1px solid var(--line);
  border-radius: 999px;
  background: var(--surface-sunken);
}
.cand__filter button {
  height: 28px;
  padding: 0 16px;
  border: 0;
  border-radius: 999px;
  background: none;
  color: var(--text-3);
  font-size: var(--fs-12);
  cursor: pointer;
}
.cand__filter button.is-on {
  color: var(--text-on-brand);
  background: var(--grad-brand);
}
.cand__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.75fr) minmax(0, 1fr);
  gap: var(--gutter);
  align-items: start;
}
@media (max-width: 1100px) {
  .cand__grid { grid-template-columns: 1fr; }
}
.cards {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.cc {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--surface-sunken);
  transition: border-color var(--dur-2) var(--ease);
}
.cc:hover { border-color: var(--line-strong); }
.cc[data-status='approved'] { border-color: color-mix(in srgb, var(--ok) 45%, transparent); }
.cc[data-status='merged'] { border-color: color-mix(in srgb, var(--brand-2) 45%, transparent); }
.cc[data-status='blocked'] { border-color: color-mix(in srgb, var(--risk) 45%, transparent); }
.cc__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.cc__raw {
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cc__freq {
  position: relative;
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  margin-left: auto;
  min-width: 120px;
  justify-content: flex-end;
  padding-bottom: 6px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cc__freq b { font-size: var(--fs-16); color: var(--text-1); }
.cc__freq i {
  position: absolute;
  right: 0;
  bottom: 0;
  height: 3px;
  border-radius: 2px;
  background: var(--grad-brand);
  box-shadow: 0 0 8px var(--brand);
}
.cc__mention {
  margin-left: auto;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cc__mention b { font-size: var(--fs-16); color: var(--text-1); }
.cc__suggest {
  --c: var(--brand-2);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--c) 10%, transparent);
  font-size: var(--fs-12);
}
.cc__suggest[data-type='block'] { --c: var(--risk); }
.cc__suggest[data-type='alias'] { --c: var(--brand); }
.cc__suggest > svg { color: var(--c); }
.cc__suggest-tag { font-weight: 600; color: var(--c); }
.cc__conf { margin-left: auto; color: var(--text-3); }
.cc__dim {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cc__reason {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.cc__ev {
  margin: 0;
  padding-left: 10px;
  border-left: 2px solid var(--line-strong);
  font-size: var(--fs-12);
  color: var(--text-2);
}
.cc__ev span { color: var(--text-3); }
.cc__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 2px;
}
.cc__stamp {
  --c: var(--text-3);
  position: absolute;
  right: 14px;
  bottom: 12px;
  padding: 2px 10px;
  border: 2px solid var(--c);
  border-radius: 6px;
  color: var(--c);
  font-size: var(--fs-12);
  font-weight: 700;
  letter-spacing: 0.15em;
  transform: rotate(-6deg);
  animation: stamp-in 420ms var(--ease-out-expo) both;
}
.cc__stamp[data-tone='ok'] { --c: var(--ok); }
.cc__stamp[data-tone='violet'] { --c: var(--brand-2); }
.cc__stamp[data-tone='risk'] { --c: var(--risk); }
@keyframes stamp-in {
  from { opacity: 0; transform: rotate(-6deg) scale(2); }
}
/* 列表进出场：处理后的卡片先盖章再滑出 */
.card-leave-active {
  transition: opacity var(--dur-3) var(--ease), transform var(--dur-3) var(--ease);
}
.card-leave-to {
  opacity: 0;
  transform: translateX(40px);
}
.card-move { transition: transform var(--dur-3) var(--ease); }
</style>
