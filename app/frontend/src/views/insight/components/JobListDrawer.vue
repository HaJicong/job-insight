<script setup lang="ts">
/**
 * 钻取第二级：岗位列表抽屉（/api/jobs/search 分页）。点岗位发出 openJob，由页面打开岗位详情抽屉。
 * Props：show（v-model）、filter（searchJobs 支持的筛选）、title
 */
import { computed, ref, watch } from 'vue';
import { NButton, NDrawer, NDrawerContent, NPagination, NTag } from 'naive-ui';
import { Building2, ChevronRight, GraduationCap, MapPin, Network, RotateCw } from 'lucide-vue-next';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import { searchJobs } from '@/api/jobs';
import type { JobBrief, Page } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { formatNumber, formatSalary } from '@/utils/format';
import type { JobFilter } from '../shared';

const props = defineProps<{ show: boolean; filter: JobFilter | null; title: string }>();
const emit = defineEmits<{ 'update:show': [boolean]; openJob: [jobId: string]; goSkillScope: [category: string] }>();

const dims = useDimsStore();
const pageSize = 20;
const page = ref(1);
const result = ref<Page<JobBrief> | null>(null);
const loading = ref(false);
const error = ref('');
let seq = 0;

async function load() {
  if (!props.filter) return;
  const my = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const res = await searchJobs({ ...props.filter, page: page.value, size: pageSize });
    if (my === seq) result.value = res;
  } catch (e) {
    if (my === seq) error.value = e instanceof Error ? e.message : String(e);
  } finally {
    if (my === seq) loading.value = false;
  }
}

watch(
  () => [props.show, props.filter] as const,
  ([show, filter], prev) => {
    if (!show) return;
    if (!prev?.[0] || filter !== prev[1]) {
      page.value = 1;
      result.value = null;
      void load();
    }
    void dims.loadDims().catch(() => undefined);
    void dims.loadSkills().catch(() => undefined);
  },
);

function onPage(p: number) {
  page.value = p;
  void load();
}

const skillByName = computed(() => new Map(dims.skills.map((s) => [s.skillName, s])));
const expLabel = computed(() => new Map((dims.dims?.buckets ?? []).filter((b) => b.type === 'exp').map((b) => [b.code, b.label])));

/** 筛选条件摘要（标签） */
const chips = computed(() => {
  const f = props.filter ?? {};
  const list: { key: string; text: string }[] = [];
  if (f.category) list.push({ key: 'category', text: `类别：${dims.categoryName(f.category)}` });
  if (f.industry) list.push({ key: 'industry', text: `行业：${f.industry}` });
  if (f.city) list.push({ key: 'city', text: `城市：${f.city}` });
  if (f.tier) list.push({ key: 'tier', text: `城市档：${f.tier}` });
  if (f.education) list.push({ key: 'education', text: `学历：${f.education}` });
  if (f.exp) list.push({ key: 'exp', text: `经验：${expLabel.value.get(f.exp) ?? f.exp}` });
  if (f.companySize) list.push({ key: 'companySize', text: `规模：${f.companySize}` });
  if (f.skillId) list.push({ key: 'skill', text: `技能：${dims.skillById.get(f.skillId)?.skillName ?? f.skillId}` });
  if (f.fresh) list.push({ key: 'fresh', text: '应届友好' });
  if (f.keyword) list.push({ key: 'keyword', text: `关键词：${f.keyword}` });
  return list;
});

const salaryOf = (j: JobBrief) => j.salaryText || (j.salaryAvg ? formatSalary(j.salaryAvg) : '薪资面议');
</script>

<template>
  <n-drawer :show="show" width="min(620px, 95vw)" placement="right" @update:show="emit('update:show', $event)">
    <n-drawer-content closable :native-scrollbar="false" body-content-style="padding: 16px 20px 20px">
      <template #header>
        <div class="drawer-hero">
          <span class="drawer-hero__glow" aria-hidden="true" />
          <div class="drawer-hero__pill">
            <i class="drawer-hero__dot" aria-hidden="true" />
            <span class="eyebrow">钻取 · 岗位列表</span>
          </div>
          <h3 class="drawer-title">{{ title }}</h3>
        </div>
      </template>

      <div class="summary">
        <n-tag v-for="c in chips" :key="c.key" size="small" round :bordered="false" type="info">{{ c.text }}</n-tag>
        <span class="summary__total">
          共 <b class="num-cond">{{ result ? formatNumber(result.total) : '—' }}</b> 个岗位
        </span>
        <n-button v-if="filter?.category && !filter.skillId" size="tiny" quaternary @click="emit('goSkillScope', filter.category)">
          <template #icon><Network :size="13" /></template>
          该类别技能星图
        </n-button>
      </div>

      <EmptyState v-if="error" compact title="岗位加载失败" :description="error">
        <n-button size="small" secondary @click="load">
          <template #icon><RotateCw :size="14" /></template>
          重试
        </n-button>
      </EmptyState>
      <div v-else-if="loading && !result" class="flex flex-col gap-3">
        <SkeletonBlock v-for="i in 6" :key="i" height="92px" radius="var(--radius-ctl)" />
      </div>
      <EmptyState v-else-if="result && !result.items.length" compact title="没有符合条件的岗位" description="换个类别、城市或技能再看看" />
      <ul v-else-if="result" class="jobs" :class="{ 'is-loading': loading }">
        <li v-for="j in result.items" :key="j.jobId">
          <button type="button" class="job" @click="emit('openJob', j.jobId)">
            <div class="job__top">
              <span class="job__title">{{ j.jobTitle }}</span>
              <span class="job__salary num-cond">{{ salaryOf(j) }}</span>
            </div>
            <div class="job__meta">
              <span><Building2 :size="13" />{{ j.companyName }}</span>
              <span><MapPin :size="13" />{{ j.city }}<em v-if="j.cityTier">· {{ j.cityTier }}</em></span>
              <span><GraduationCap :size="13" />{{ j.educationLevel || '未注明' }}<em v-if="j.expBucket">· {{ expLabel.get(j.expBucket) ?? j.expBucket }}</em></span>
              <span v-if="j.postedDate" class="num">{{ j.postedDate }}</span>
            </div>
            <div class="job__skills">
              <span class="job__cat">{{ j.categoryCn || dims.categoryName(j.jobCategory) }}</span>
              <span v-if="j.isFreshFriendly" class="job__flag is-ok">应届友好</span>
              <span v-if="j.isAiRelated" class="job__flag is-ai">AI 相关</span>
              <SkillChip v-for="s in j.skillNames" :key="s" :name="s" :l1="skillByName.get(s)?.categoryL1" size="sm" />
            </div>
            <ChevronRight class="job__go" :size="16" />
          </button>
        </li>
      </ul>

      <template v-if="result && result.total > pageSize" #footer>
        <n-pagination :page="page" :page-size="pageSize" :item-count="result.total" :page-slot="7" @update:page="onPage" />
      </template>
    </n-drawer-content>
  </n-drawer>
</template>

<style scoped>
/* ---------- 头部全息背光区 ---------- */
.drawer-hero {
  position: relative;
  min-width: 0;
  padding: 2px 0 4px;
}
.drawer-hero__glow {
  position: absolute;
  inset: -20px -26px -18px -26px;
  background:
    radial-gradient(85% 130% at 8% 0%, color-mix(in srgb, var(--brand) 22%, transparent), transparent 68%),
    radial-gradient(65% 100% at 92% 0%, color-mix(in srgb, var(--brand-2) 16%, transparent), transparent 72%);
  pointer-events: none;
  z-index: 0;
}
.drawer-hero > *:not(.drawer-hero__glow) {
  position: relative;
  z-index: 1;
}
.drawer-hero__pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
  padding: 2px 9px 2px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--brand) 36%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, rgba(6, 10, 20, 0.5));
}
.drawer-hero__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  box-shadow: 0 0 8px var(--brand);
}
.drawer-title {
  margin: 0;
  overflow: hidden;
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 28px;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-1);
  text-shadow: 0 0 22px color-mix(in srgb, var(--brand) 30%, transparent);
}
.summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid rgba(130, 175, 255, 0.14);
  background: rgba(8, 14, 28, 0.52);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.06);
}
.summary :deep(.n-tag),
.summary :deep(.n-button) {
  font-size: var(--fs-12);
}
.summary__total {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  margin-left: auto;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.summary__total b {
  font-family: var(--font-num-cond);
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.02em;
  line-height: 1.1;
  color: var(--brand);
  text-shadow: 0 0 16px color-mix(in srgb, var(--brand) 48%, transparent);
}
.jobs {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
  transition: opacity var(--dur-2) var(--ease);
}
.jobs.is-loading {
  opacity: 0.5;
}
.job {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 7px;
  width: 100%;
  padding: 13px 38px 13px 16px;
  border: 1px solid rgba(130, 175, 255, 0.16);
  border-radius: var(--radius-ctl);
  background: linear-gradient(180deg, rgba(16, 27, 50, 0.72), rgba(7, 13, 26, 0.78));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.09);
  overflow: hidden;
  text-align: left;
  color: inherit;
  cursor: pointer;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease);
}
.job::before {
  content: '';
  position: absolute;
  top: 8px;
  bottom: 8px;
  left: 0;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--brand);
  box-shadow: 0 0 10px var(--brand);
  opacity: 0;
  transform: scaleY(0.45);
  transition:
    opacity var(--dur-1) var(--ease),
    transform var(--dur-2) var(--ease);
}
.job:hover,
.job:focus-visible {
  border-color: color-mix(in srgb, var(--brand) 48%, transparent);
  background:
    radial-gradient(90% 140% at 0% 50%, color-mix(in srgb, var(--brand) 10%, transparent), transparent 65%),
    var(--surface-hover);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.15),
    0 10px 26px -12px rgba(0, 0, 0, 0.55),
    0 0 20px -8px color-mix(in srgb, var(--brand) 32%, transparent);
}
.job:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 1px;
}
.job:hover::before,
.job:focus-visible::before {
  opacity: 1;
  transform: scaleY(1);
}
.job__top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}
.job__title {
  overflow: hidden;
  font-size: var(--fs-14);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-1);
  transition: transform var(--dur-1) var(--ease);
}
.job:hover .job__title {
  transform: translateX(2px);
}
.job__salary {
  flex-shrink: 0;
  font-family: var(--font-num-cond);
  font-size: 17px;
  font-weight: 600;
  letter-spacing: 0.02em;
  line-height: 1.2;
  color: var(--brand);
  text-shadow: 0 0 16px color-mix(in srgb, var(--brand) 38%, transparent);
}
.job__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  font-size: var(--fs-12);
  color: var(--text-2);
}
.job__meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.job__meta em {
  font-style: normal;
}
.job__skills {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.job__cat,
.job__flag {
  padding: 0 8px;
  border-radius: 999px;
  font-size: var(--fs-12);
  line-height: 21px;
  color: var(--text-2);
  background: color-mix(in srgb, var(--brand-2) 14%, transparent);
}
.job__flag.is-ok {
  color: var(--ok);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
}
.job__flag.is-ai {
  color: var(--l1-ai_ml);
  background: color-mix(in srgb, var(--l1-ai_ml) 12%, transparent);
}
.job__go {
  position: absolute;
  top: 50%;
  right: 12px;
  transform: translateY(-50%);
  color: var(--text-3);
  transition:
    transform var(--dur-1) var(--ease),
    color var(--dur-1) var(--ease);
}
.job:hover .job__go {
  transform: translate(2px, -50%);
  color: var(--brand);
}
@media (prefers-reduced-motion: reduce) {
  .job:hover .job__title {
    transform: none;
  }
  .job:hover .job__go {
    transform: translateY(-50%);
  }
  .job::before {
    transform: none;
  }
}
</style>
