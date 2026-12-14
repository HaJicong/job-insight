<script setup lang="ts">
/**
 * S4+ 意向备选池与横向对比（/app/shortlist）：
 * - Tab 1（?tab=pool）：统一追踪收藏、投递、面试与 Offer 状态，支持状态筛选、快捷状态流转、自动保存备注与对比勾选。
 * - Tab 2（?tab=compare）：对 2–4 个目标岗位调用 POST /api/jobs/compare，生成核心维度横向对比表、
 *   技能需求矩阵（支持全部/共同必备/我的缺口过滤）与共同缺口补齐跃迁推演。
 */
import { computed, onMounted, reactive, ref, shallowRef, watch, type Component } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { NButton, NInput, NSelect, NSlider, useMessage } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import {
  AlertTriangle,
  ArrowRight,
  BookmarkCheck,
  Building2,
  Check,
  Clock,
  ExternalLink,
  GitCompareArrows,
  GraduationCap,
  MapPin,
  RefreshCw,
  Route,
  Sparkles,
  Stethoscope,
  Target,
  Trash2,
  TrendingUp,
  X,
} from 'lucide-vue-next';
import { ApiError } from '@/api/http';
import { compareJobs } from '@/api/jobs';
import type { BookmarkItem, BookmarkStatus, CompareJobItem, JobCompareRes } from '@/api/types';
import PageHeader from '@/components/common/PageHeader.vue';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import CompareDockBar from '@/components/job/CompareDockBar.vue';
import JobDetailDrawer from '@/components/job/JobDetailDrawer.vue';
import SalaryPercentileBar from '@/components/job/SalaryPercentileBar.vue';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { useShortlistStore } from '@/stores/shortlist';
import { colorOfL1 } from '@/theme/skillColors';
import { safeExternalUrl } from '@/utils/escape';
import { formatDateTime, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';

type TabKey = 'pool' | 'compare';
type StatusFilter = 'all' | BookmarkStatus;
type MatrixFilter = 'all' | 'shared_req' | 'my_gaps';

const route = useRoute();
const router = useRouter();
const message = useMessage();
const dims = useDimsStore();
const career = useCareerStore();
const shortlist = useShortlistStore();

// ---------------- 分段导航 (?tab=pool|compare) ----------------
const firstQuery = (v: unknown) => (Array.isArray(v) ? v[0] : v) as string | null | undefined;
const activeTab = computed<TabKey>(() => (firstQuery(route.query.tab) === 'compare' ? 'compare' : 'pool'));

const tabs = computed<Array<{ key: TabKey; label: string; icon: Component; count: number }>>(() => [
  { key: 'pool', label: '备选池追踪', icon: BookmarkCheck, count: shortlist.counts.all },
  { key: 'compare', label: '多岗位横向对比', icon: GitCompareArrows, count: shortlist.compareCount },
]);

function setTab(tab: TabKey) {
  if (activeTab.value === tab && route.query.tab === tab) return;
  void router.replace({ query: { ...route.query, tab } });
}

function onTabKeydown(e: KeyboardEvent, idx: number) {
  let nextIdx = -1;
  if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') nextIdx = (idx + 1) % tabs.value.length;
  else if (e.key === 'Home') nextIdx = 0;
  else if (e.key === 'End') nextIdx = tabs.value.length - 1;
  if (nextIdx < 0) return;
  e.preventDefault();
  const target = tabs.value[nextIdx];
  if (!target) return;
  setTab(target.key);
  const buttons = (e.currentTarget as HTMLElement | null)?.parentElement?.querySelectorAll<HTMLButtonElement>('[role="tab"]');
  buttons?.[nextIdx]?.focus();
}

// ---------------- Tab 1：备选池追踪 ----------------
const statusFilter = ref<StatusFilter>('all');

const statusPills: Array<{ key: StatusFilter; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'saved', label: '已收藏' },
  { key: 'applied', label: '已投递' },
  { key: 'interview', label: '面试中' },
  { key: 'offer', label: '已拿 Offer' },
];

const statusOptions: Array<{ label: string; value: BookmarkStatus }> = [
  { label: '已收藏', value: 'saved' },
  { label: '已投递', value: 'applied' },
  { label: '面试中', value: 'interview' },
  { label: '已拿 Offer', value: 'offer' },
];

const statusLabelMap: Record<BookmarkStatus, string> = {
  saved: '已收藏',
  applied: '已投递',
  interview: '面试中',
  offer: '已拿 Offer',
};

const filteredItems = computed(() =>
  statusFilter.value === 'all' ? shortlist.items : shortlist.items.filter((it) => it.status === statusFilter.value),
);

const noteDrafts = reactive<Record<string, string>>({});
const noteCommitted = reactive<Record<string, string>>({});
const noteSaving = reactive<Record<string, boolean>>({});
const statusSaving = reactive<Record<string, boolean>>({});
const removing = reactive<Record<string, boolean>>({});

watch(
  () => shortlist.items,
  (list) => {
    for (const item of list) {
      const id = item.jobId;
      const serverNote = item.note ?? '';
      const serverTrimmed = serverNote.trim();
      if (!(id in noteDrafts)) {
        noteDrafts[id] = serverNote;
        noteCommitted[id] = serverTrimmed;
        continue;
      }
      if (noteSaving[id]) continue;
      if ((noteDrafts[id] ?? '').trim() !== (noteCommitted[id] ?? '')) continue;
      if (noteCommitted[id] !== serverTrimmed) {
        noteDrafts[id] = serverNote;
        noteCommitted[id] = serverTrimmed;
      }
    }
  },
  { immediate: true },
);

async function onStatusChange(item: BookmarkItem, next: BookmarkStatus) {
  if (item.status === next || statusSaving[item.jobId]) return;
  statusSaving[item.jobId] = true;
  try {
    await shortlist.updateBookmarkItem(item.jobId, { status: next });
    message.success(`已更新为「${statusLabelMap[next]}」`);
  } catch (e) {
    message.error(e instanceof Error ? e.message : '更新状态失败，请稍后重试');
  } finally {
    statusSaving[item.jobId] = false;
  }
}

async function saveNote(id: string) {
  const item = shortlist.bookmarkedMap[id];
  if (!item || noteSaving[id]) return;

  const draft = (noteDrafts[id] ?? '').trim();
  const committed = (noteCommitted[id] ?? (item.note ?? '')).trim();
  if (draft === committed) return;

  noteSaving[id] = true;
  let needsFollowUp = false;
  try {
    const res = await shortlist.updateBookmarkItem(id, { note: draft });
    if (!shortlist.isBookmarked(id)) return;
    const next = res.note ?? '';
    noteCommitted[id] = next.trim();
    if ((noteDrafts[id] ?? '').trim() === draft) {
      noteDrafts[id] = next;
      message.success('备注已自动保存');
    } else {
      needsFollowUp = true;
    }
  } catch (e) {
    if (shortlist.isBookmarked(id)) {
      message.error(e instanceof Error ? e.message : '保存备注失败，请稍后重试');
    }
  } finally {
    if (shortlist.isBookmarked(id)) {
      noteSaving[id] = false;
    } else {
      delete noteSaving[id];
    }
  }
  if (needsFollowUp && shortlist.isBookmarked(id)) {
    void saveNote(id);
  }
}

async function onRemoveBookmark(item: BookmarkItem) {
  const id = item.jobId;
  if (removing[id]) return;
  removing[id] = true;
  try {
    await shortlist.removeBookmark(id);
    delete noteDrafts[id];
    delete noteCommitted[id];
    delete noteSaving[id];
    message.success('已移出意向备选池');
  } catch (e) {
    message.error(e instanceof Error ? e.message : '移除失败，请稍后重试');
  } finally {
    removing[id] = false;
  }
}

function onToggleCompare(item: BookmarkItem) {
  if (!item.available) return;
  const res = shortlist.toggleCompare(item.jobId);
  if (res.full) {
    message.warning('最多同时对比 4 个岗位，请先移出其他岗位');
    return;
  }
  if (res.added) {
    message.success(`已加入对比（${shortlist.compareCount}/4）`);
  } else {
    message.info('已移出对比列表');
  }
}

function matchTone(item: BookmarkItem): 'is-ok' | 'is-gap' | 'is-risk' | 'is-muted' {
  if (item.eduOk === false) return 'is-risk';
  if (item.matchScore == null) return 'is-muted';
  return item.matchScore >= 0.6 ? 'is-ok' : 'is-gap';
}

function expBucketLabel(code?: string | null): string {
  return dims.dims?.buckets.find((b) => b.type === 'exp' && b.code === code)?.label ?? code ?? '';
}

// ---------------- Tab 2：多岗位横向对比 (POST /api/jobs/compare) ----------------
const theta = ref(0.6);
const compareData = shallowRef<JobCompareRes | null>(null);
const compareLoading = ref(false);
const compareError = ref('');
const matrixFilter = ref<MatrixFilter>('all');
let compareSeq = 0;
let lastCompareKey = '';

function shortJobId(id: string): string {
  const seg = id.includes(':') ? id.split(':').pop() || id : id;
  return seg.length > 12 ? `#${seg.slice(0, 10)}…` : `#${seg}`;
}

const compareJobMetaMap = computed(() => {
  const map: Record<string, CompareJobItem> = {};
  for (const j of compareData.value?.jobs ?? []) {
    map[j.jobId] = j;
  }
  return map;
});

const compareChips = computed(() =>
  shortlist.compareIds.map((id) => {
    const c = compareJobMetaMap.value[id];
    const bm = shortlist.bookmarkedMap[id];
    const title = c?.jobTitle || bm?.jobTitle || shortJobId(id);
    const company = c?.companyName || bm?.companyName || '';
    return { id, title, company };
  }),
);

async function fetchCompare(force = false) {
  const ids = [...shortlist.compareIds];
  if (ids.length < 2) {
    compareSeq++;
    compareData.value = null;
    compareError.value = '';
    compareLoading.value = false;
    lastCompareKey = '';
    return;
  }
  const key = `${ids.join(',')}|${theta.value}|${career.profileVersion}`;
  if (!force && key === lastCompareKey && compareData.value) {
    if (compareLoading.value) {
      compareSeq++;
      compareLoading.value = false;
    }
    return;
  }
  const my = ++compareSeq;
  compareLoading.value = true;
  compareError.value = '';
  try {
    const res = await compareJobs(ids, theta.value);
    if (my !== compareSeq) return;
    compareData.value = res;
    lastCompareKey = key;
  } catch (e: unknown) {
    if (my !== compareSeq) return;
    if (e instanceof ApiError && e.status === 404) {
      compareError.value = e.message || '多岗位对比接口暂未就绪或所选岗位已下架，请检查所选岗位或稍后重试';
    } else {
      compareError.value = e instanceof Error ? e.message : '加载多岗位对比失败，请稍后重试';
    }
  } finally {
    if (my === compareSeq) compareLoading.value = false;
  }
}

const debouncedFetchCompare = useDebounceFn(() => {
  if (activeTab.value === 'compare' && shortlist.compareCount >= 2) {
    void fetchCompare();
  }
}, 260);

watch(
  [activeTab, () => shortlist.compareIds.join(',')],
  ([tab]) => {
    if (tab !== 'compare') return;
    if (shortlist.compareCount < 2) {
      compareSeq++;
      compareData.value = null;
      compareError.value = '';
      compareLoading.value = false;
      lastCompareKey = '';
      return;
    }
    void fetchCompare();
  },
  { immediate: true },
);

watch(theta, () => {
  if (activeTab.value === 'compare' && shortlist.compareCount >= 2) {
    void debouncedFetchCompare();
  }
});

const matrixCounts = computed(() => {
  const rows = compareData.value?.skillMatrix ?? [];
  return {
    all: rows.length,
    shared_req: rows.filter((r) => r.requiredCount >= 2).length,
    my_gaps: rows.filter((r) => r.userLevel === null).length,
  };
});

const filteredMatrixRows = computed(() => {
  const rows = compareData.value?.skillMatrix ?? [];
  if (matrixFilter.value === 'shared_req') return rows.filter((r) => r.requiredCount >= 2);
  if (matrixFilter.value === 'my_gaps') return rows.filter((r) => r.userLevel === null);
  return rows;
});

const projectedSet = computed(() => new Set(compareData.value?.projectedSkillIds ?? []));

const projectedItems = computed(() => {
  const data = compareData.value;
  if (!data) return [];
  const jobById = new Map(data.jobs.map((j) => [j.jobId, j]));
  return data.projectedScores.map((p) => {
    const job = jobById.get(p.jobId);
    const beforePct = Math.round(p.beforeScore * 100);
    const afterPct = Math.round(p.afterScore * 100);
    const deltaPct = Math.max(0, afterPct - beforePct);
    const unlocked = !p.beforeEligible && p.afterEligible;
    return { ...p, job, beforePct, afterPct, deltaPct, unlocked };
  });
});

function toRoadmap() {
  void router.push({ path: '/app/roadmap', query: theta.value !== 0.6 ? { theta: String(theta.value) } : undefined });
}

// ---------------- 详情抽屉 ----------------
const drawerOpen = ref(false);
const drawerJobId = ref<string | null>(null);

function openJob(id: string) {
  drawerJobId.value = id;
  drawerOpen.value = true;
}

onMounted(() => {
  void dims.loadDims().catch(() => undefined);
  void shortlist.ensureLoaded();
});
</script>

<template>
  <div class="sl">
    <PageHeader
      eyebrow="S4+ · Shortlist & Compare"
      title="意向备选池与横向对比"
      description="统一追踪收藏、投递、面试与 Offer 进度，并对 2–4 个目标岗位进行技能硬门槛矩阵与共同缺口补齐推演。"
    >
      <template #actions>
        <n-button secondary @click="router.push('/app/jobs')">
          <template #icon><Target :size="15" /></template>
          去岗位匹配挑选
        </n-button>
      </template>
    </PageHeader>

    <!-- 46px Obsidian Segmented Control -->
    <nav class="seg-deck" aria-label="备选池与横向对比切换栏">
      <div class="seg-rail" role="tablist" aria-label="视图切换">
        <button
          v-for="(t, idx) in tabs"
          :key="t.key"
          :id="`shortlist-tab-${t.key}`"
          type="button"
          role="tab"
          class="seg-tab"
          :class="{ 'is-active': activeTab === t.key }"
          :aria-selected="activeTab === t.key"
          :aria-controls="`shortlist-panel-${t.key}`"
          :tabindex="activeTab === t.key ? 0 : -1"
          @click="setTab(t.key)"
          @keydown="onTabKeydown($event, idx)"
        >
          <component :is="t.icon" :size="15" :stroke-width="1.9" class="seg-tab__icon" aria-hidden="true" />
          <span class="seg-tab__label">{{ t.label }}</span>
          <span class="seg-tab__badge num-cond">{{ t.count }}</span>
        </button>
      </div>
    </nav>

    <!-- ==================== Tab 1: 备选池追踪 ==================== -->
    <section
      v-if="activeTab === 'pool'"
      id="shortlist-panel-pool"
      role="tabpanel"
      aria-labelledby="shortlist-tab-pool"
      class="sl-pool"
    >
      <!-- 数据表未初始化降级提示（不崩溃，且保留对比入口） -->
      <div v-if="!shortlist.tableReady" class="sl-banner is-warn" role="status">
        <AlertTriangle :size="16" class="sl-banner__icon" />
        <p class="sl-banner__text">
          备选池数据表暂未初始化或后端尚未升级至 v0.4，升级部署后将自动启用收藏与进度追踪；你仍可通过勾选岗位使用多岗位对比功能。
        </p>
        <div class="sl-banner__actions">
          <n-button size="tiny" secondary @click="setTab('compare')">去多岗位对比</n-button>
          <n-button size="tiny" quaternary @click="shortlist.reload()">
            <template #icon><RefreshCw :size="13" /></template>
            重试检测
          </n-button>
        </div>
      </div>

      <!-- 状态筛选条 -->
      <div class="sl-toolbar">
        <div class="sl-filters" role="group" aria-label="按投递进度筛选">
          <button
            v-for="p in statusPills"
            :key="p.key"
            type="button"
            class="sl-fpill"
            :class="{ 'is-active': statusFilter === p.key }"
            @click="statusFilter = p.key"
          >
            <span>{{ p.label }}</span>
            <b class="num-cond">{{ shortlist.counts[p.key] }}</b>
          </button>
        </div>
        <n-button size="small" quaternary :loading="shortlist.loading" @click="shortlist.reload()">
          <template #icon><RefreshCw :size="13" /></template>
          刷新
        </n-button>
      </div>

      <!-- 错误 / 加载 / 空状态 / 备选卡列表 -->
      <EmptyState
        v-if="shortlist.tableReady && shortlist.loadError && !shortlist.items.length"
        :icon="AlertTriangle"
        title="意向备选池加载失败"
        :description="shortlist.loadError"
      >
        <n-button size="small" @click="shortlist.reload()">
          <template #icon><RefreshCw :size="14" /></template>
          重试
        </n-button>
      </EmptyState>

      <div v-else-if="shortlist.loading && !shortlist.loaded" class="sl-list">
        <SkeletonBlock v-for="n in 3" :key="n" :height="136" radius="var(--radius-card)" />
      </div>

      <EmptyState
        v-else-if="shortlist.tableReady && shortlist.counts.all === 0"
        :icon="BookmarkCheck"
        title="意向备选池还是空的"
        description="在「岗位匹配」或任意岗位详情抽屉点击「收藏」，即可在这里统一追踪投递、面试与 Offer 进度。"
      >
        <n-button type="primary" size="small" @click="router.push('/app/jobs')">
          <template #icon><Target :size="14" /></template>
          去岗位匹配挑选
        </n-button>
      </EmptyState>

      <EmptyState
        v-else-if="shortlist.tableReady && !filteredItems.length"
        :icon="BookmarkCheck"
        compact
        title="该进度分组暂无岗位"
        description="可以切换其他状态筛选，或在岗位卡片中直接流转当前投递进度。"
      >
        <n-button size="small" secondary @click="statusFilter = 'all'">查看全部备选岗位</n-button>
      </EmptyState>

      <div v-else-if="shortlist.tableReady" class="sl-list">
        <article
          v-for="item in filteredItems"
          :key="item.jobId"
          class="bm-card"
          :class="{ 'is-unavailable': !item.available, 'is-compared': shortlist.isCompared(item.jobId) }"
        >
          <div class="bm-card__head">
            <div class="bm-card__title-block">
              <div class="bm-card__title-row">
                <button
                  v-if="item.available"
                  type="button"
                  class="bm-card__title"
                  :title="`查看岗位详情：${item.jobTitle || item.jobId}`"
                  @click="openJob(item.jobId)"
                >
                  {{ item.jobTitle || item.jobId }}
                </button>
                <span v-else class="bm-card__title is-disabled">{{ item.jobTitle || item.jobId }}</span>
                <span v-if="!item.available" class="bm-tag is-risk">岗位已下架</span>
                <span v-if="item.available && item.isFreshFriendly" class="bm-tag is-brand"><Sparkles :size="11" />应届友好</span>
                <span v-if="item.available && item.isAiRelated" class="bm-tag is-ai">AI 相关</span>
                <span v-if="item.available && item.eduOk === false" class="bm-tag is-risk"><GraduationCap :size="11" />学历不达标</span>
                <span v-if="item.categoryCn" class="bm-tag">{{ item.categoryCn }}</span>
              </div>
              <p class="bm-card__meta">
                <span v-if="item.companyName"><Building2 :size="13" />{{ item.companyName }}</span>
                <span v-if="item.city">
                  <MapPin :size="13" />{{ item.city }}<template v-if="item.cityTier"> · {{ item.cityTier }}</template>
                </span>
                <span v-if="item.educationLevel">{{ item.educationLevel }}</span>
                <span v-if="item.expBucket">{{ expBucketLabel(item.expBucket) }}</span>
              </p>
            </div>

            <div class="bm-card__metrics">
              <div class="bm-metric">
                <span class="bm-metric__label">月薪与分位</span>
                <b class="bm-metric__salary num">{{ item.salaryText || '面议' }}</b>
                <SalaryPercentileBar v-if="item.available" :pct="item.salaryPct" compact class="bm-metric__bar" />
              </div>
              <div class="bm-score" :class="matchTone(item)">
                <span class="bm-score__label">匹配度</span>
                <b class="bm-score__val num-cond">
                  {{ item.matchScore != null ? `${Math.round(item.matchScore * 100)}%` : '—' }}
                </b>
              </div>
            </div>
          </div>

          <div class="bm-card__track">
            <div class="bm-card__status">
              <span class="bm-field-label">进度</span>
              <n-select
                size="small"
                :value="item.status"
                :options="statusOptions"
                :disabled="Boolean(statusSaving[item.jobId])"
                class="bm-select"
                @update:value="(v: BookmarkStatus) => onStatusChange(item, v)"
              />
            </div>

            <div class="bm-card__note">
              <span class="bm-field-label">备注</span>
              <n-input
                v-model:value="noteDrafts[item.jobId]"
                size="small"
                :maxlength="255"
                :loading="Boolean(noteSaving[item.jobId])"
                placeholder="添加投递/面试备注，回车或失焦自动保存"
                @blur="saveNote(item.jobId)"
                @keydown.enter="(e: KeyboardEvent) => { if (!e.isComposing) void saveNote(item.jobId); }"
              />
            </div>

            <div class="bm-card__ops">
              <button
                type="button"
                class="bm-op"
                :class="{ 'is-active': shortlist.isCompared(item.jobId) }"
                :disabled="!item.available"
                :aria-pressed="shortlist.isCompared(item.jobId)"
                :title="!item.available ? '该岗位已下架，无法参与对比' : shortlist.isCompared(item.jobId) ? '点击移出对比' : '加入横向对比（最多 4 个）'"
                @click="onToggleCompare(item)"
              >
                <GitCompareArrows :size="13" />
                <span class="num">{{ shortlist.isCompared(item.jobId) ? '已选对比' : `加入对比 (${shortlist.compareCount}/4)` }}</span>
              </button>
              <button
                type="button"
                class="bm-op is-danger"
                :disabled="Boolean(removing[item.jobId])"
                title="从意向备选池移除"
                @click="onRemoveBookmark(item)"
              >
                <Trash2 :size="13" />
                <span>移除</span>
              </button>
            </div>
          </div>

          <footer class="bm-card__foot">
            <span class="num">更新于 {{ formatDateTime(item.updatedAt) }}</span>
            <span v-if="item.skillNames?.length" class="bm-card__skills-hint">
              关键词：{{ item.skillNames.slice(0, 5).join(' · ') }}
            </span>
          </footer>
        </article>
      </div>

      <CompareDockBar />
    </section>

    <!-- ==================== Tab 2: 多岗位横向对比矩阵 ==================== -->
    <section
      v-else
      id="shortlist-panel-compare"
      role="tabpanel"
      aria-labelledby="shortlist-tab-compare"
      class="sl-compare"
    >
      <!-- 顶部对比槽位 + 阈值控制栏 -->
      <div v-if="shortlist.compareCount > 0" class="cmp-bar">
        <div class="cmp-bar__left">
          <span class="cmp-bar__title">
            对比槽位
            <b class="num-cond">{{ shortlist.compareCount }} / 4</b>
          </span>
          <div class="cmp-chips">
            <span v-for="(c, idx) in compareChips" :key="c.id" class="cmp-chip" :title="c.company ? `${c.title} · ${c.company}` : c.title">
              <span class="cmp-chip__idx num-cond">#{{ idx + 1 }}</span>
              <span class="cmp-chip__text">{{ c.title }}</span>
              <button
                type="button"
                class="cmp-chip__rm"
                :aria-label="`移出对比：${c.title}`"
                @click="shortlist.toggleCompare(c.id)"
              >
                <X :size="12" />
              </button>
            </span>
          </div>
        </div>

        <div class="cmp-bar__right">
          <div v-if="shortlist.compareCount >= 2" class="cmp-theta">
            <span class="cmp-theta__label">
              可投阈值 θ
              <b class="num">{{ theta.toFixed(2) }}</b>
            </span>
            <n-slider v-model:value="theta" :min="0.3" :max="0.9" :step="0.05" :tooltip="false" class="cmp-theta__slider" />
          </div>
          <n-button size="small" quaternary @click="shortlist.clearCompare()">
            <template #icon><Trash2 :size="13" /></template>
            清空
          </n-button>
          <n-button v-if="shortlist.compareCount < 4" size="small" secondary @click="setTab('pool')">
            继续添加
          </n-button>
        </div>
      </div>

      <!-- 少于 2 个岗位：空引导 -->
      <EmptyState
        v-if="shortlist.compareCount < 2"
        :icon="GitCompareArrows"
        title="至少选择 2 个岗位即可开始横向对比"
        description="至少选择 2 个岗位（最多 4 个）即可生成技能需求矩阵与共同缺口补齐预测。"
      >
        <n-button type="primary" size="small" @click="setTab('pool')">
          <template #icon><BookmarkCheck :size="14" /></template>
          去备选池挑选
        </n-button>
        <n-button secondary size="small" @click="router.push('/app/jobs')">
          <template #icon><Target :size="14" /></template>
          去岗位匹配挑选
        </n-button>
      </EmptyState>

      <!-- 对比请求出错 -->
      <EmptyState
        v-else-if="compareError && !compareData"
        :icon="AlertTriangle"
        title="多岗位对比加载失败"
        :description="compareError"
      >
        <n-button size="small" @click="fetchCompare(true)">
          <template #icon><RefreshCw :size="14" /></template>
          重试
        </n-button>
        <n-button size="small" quaternary @click="shortlist.clearCompare()">清空对比列表</n-button>
      </EmptyState>

      <!-- 初次加载骨架 -->
      <div v-else-if="compareLoading && !compareData" class="cmp-stack">
        <SkeletonBlock :height="260" radius="var(--radius-card)" />
        <SkeletonBlock :height="320" radius="var(--radius-card)" />
        <SkeletonBlock :height="220" radius="var(--radius-card)" />
      </div>

      <!-- 对比结果三大模块 -->
      <div v-else-if="compareData" class="cmp-stack" :class="{ 'is-busy': compareLoading }">
        <div v-if="compareError" class="sl-banner is-warn" role="status">
          <AlertTriangle :size="15" class="sl-banner__icon" />
          <p class="sl-banner__text">{{ compareError }}</p>
          <n-button size="tiny" secondary @click="fetchCompare(true)">重试</n-button>
        </div>

        <div v-if="compareData.jobs.length < shortlist.compareCount" class="sl-banner is-warn" role="status">
          <AlertTriangle :size="15" class="sl-banner__icon" />
          <p class="sl-banner__text">
            所选岗位中有部分已下架或未命中当前索引，当前展示 {{ compareData.jobs.length }} 个有效岗位的对比结果。
          </p>
        </div>

        <div v-if="!compareData.hasProfile" class="sl-banner is-info" role="status">
          <Stethoscope :size="15" class="sl-banner__icon" />
          <p class="sl-banner__text">
            你尚未配置个人技能档案，当前匹配度与缺失标记按 0 技能基准展示；建档后可解锁精确的个人掌握度与补齐跃迁推演。
          </p>
          <n-button size="tiny" type="primary" secondary @click="router.push('/app/check')">去建立技能档案</n-button>
        </div>

        <!-- 1. 核心维度横向对比表 -->
        <section class="cmp-panel">
          <header class="cmp-panel__head">
            <div>
              <h2 class="cmp-panel__title">核心维度横向对比</h2>
              <p class="cmp-panel__sub">覆盖公司规模、城市档位、同城薪资分位、学历与经验硬风险及当前可投状态</p>
            </div>
            <span class="cmp-panel__stat num">已对比 {{ compareData.jobs.length }} 岗 · 阈值 θ = {{ compareData.theta.toFixed(2) }}</span>
          </header>

          <div class="cmp-table-wrap">
            <table class="cmp-table">
              <thead>
                <tr>
                  <th scope="col" class="cmp-sticky cmp-dim-col">对比维度</th>
                  <th v-for="(job, idx) in compareData.jobs" :key="job.jobId" scope="col" class="cmp-job-col">
                    <div class="cmp-jhead">
                      <span class="cmp-jhead__idx num-cond">#{{ idx + 1 }}</span>
                      <button type="button" class="cmp-jhead__title" :title="job.jobTitle || job.jobId" @click="openJob(job.jobId)">
                        {{ job.jobTitle || job.jobId }}
                      </button>
                      <button
                        type="button"
                        class="cmp-jhead__rm"
                        :aria-label="`移出对比：${job.jobTitle || job.jobId}`"
                        @click="shortlist.toggleCompare(job.jobId)"
                      >
                        <X :size="13" />
                      </button>
                    </div>
                    <div class="cmp-jhead__sub">
                      <span v-if="job.categoryCn">{{ job.categoryCn }}</span>
                      <span v-if="job.isAiRelated" class="cmp-mini-tag is-ai">AI</span>
                    </div>
                  </th>
                </tr>
              </thead>
              <tbody>
                <tr>
                  <th scope="row" class="cmp-sticky cmp-row-label">公司与规模</th>
                  <td v-for="job in compareData.jobs" :key="`co-${job.jobId}`">
                    <div class="cmp-cell-main">{{ job.companyName || '企业未标明' }}</div>
                    <div class="cmp-cell-sub">
                      {{ [job.companySize, job.industryL1].filter(Boolean).join(' · ') || '规模未标注' }}
                    </div>
                  </td>
                </tr>
                <tr>
                  <th scope="row" class="cmp-sticky cmp-row-label">城市 / 档位</th>
                  <td v-for="job in compareData.jobs" :key="`city-${job.jobId}`">
                    <div class="cmp-cell-inline">
                      <span>{{ [job.city, job.district].filter(Boolean).join(' · ') || '—' }}</span>
                      <span v-if="job.cityTier" class="cmp-mini-tag">{{ job.cityTier }}</span>
                    </div>
                  </td>
                </tr>
                <tr>
                  <th scope="row" class="cmp-sticky cmp-row-label">月薪与同城分位</th>
                  <td v-for="job in compareData.jobs" :key="`sal-${job.jobId}`">
                    <div class="cmp-salary-val num">
                      {{ job.salaryText || '面议' }}
                      <small v-if="job.salaryAvg">均 {{ formatSalary(job.salaryAvg) }}</small>
                    </div>
                    <SalaryPercentileBar :pct="job.salaryPct" compact class="cmp-salary-bar" />
                  </td>
                </tr>
                <tr>
                  <th scope="row" class="cmp-sticky cmp-row-label">学历与经验风险</th>
                  <td v-for="job in compareData.jobs" :key="`edu-${job.jobId}`">
                    <div class="cmp-cell-inline">
                      <span>{{ job.educationLevel || '学历不限' }}</span>
                      <span v-if="!job.eduOk" class="cmp-mini-tag is-risk">学历不达标</span>
                    </div>
                    <div class="cmp-cell-inline mt-1">
                      <span class="cmp-cell-sub">{{ job.experienceText || '经验未标明' }}</span>
                      <span v-if="job.expWarn" class="cmp-mini-tag is-gap">
                        <AlertTriangle :size="11" />经验门槛偏高
                      </span>
                      <span v-if="job.isFreshFriendly" class="cmp-mini-tag is-brand">应届友好</span>
                    </div>
                  </td>
                </tr>
                <tr>
                  <th scope="row" class="cmp-sticky cmp-row-label">当前匹配与可投</th>
                  <td v-for="job in compareData.jobs" :key="`score-${job.jobId}`">
                    <div class="cmp-score-row">
                      <b class="cmp-score-num num-cond" :class="job.eligible ? 'is-ok' : !job.eduOk ? 'is-risk' : 'is-gap'">
                        {{ Math.round(job.matchScore * 100) }}%
                      </b>
                      <span class="cmp-elig" :class="job.eligible ? 'is-ok' : !job.eduOk ? 'is-risk' : 'is-gap'">
                        <Check v-if="job.eligible" :size="11" :stroke-width="3" />
                        {{ job.eligible ? '可投' : !job.eduOk ? '学历受限' : '未达阈值' }}
                      </span>
                    </div>
                    <div class="cmp-cell-sub num">
                      具备 {{ job.haveCount }} · 缺必备 {{ job.missingRequiredCount }} · 缺加分 {{ job.missingPreferredCount }}
                    </div>
                  </td>
                </tr>
                <tr>
                  <th scope="row" class="cmp-sticky cmp-row-label">原岗位链接</th>
                  <td v-for="job in compareData.jobs" :key="`url-${job.jobId}`">
                    <a
                      v-if="safeExternalUrl(job.jobUrl)"
                      :href="safeExternalUrl(job.jobUrl) || undefined"
                      target="_blank"
                      rel="noopener noreferrer"
                      class="cmp-ext"
                    >
                      <span>查看原岗位</span>
                      <ExternalLink :size="12" />
                    </a>
                    <span v-else class="cmp-dash">—</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <!-- 2. 核心亮点：技能需求矩阵 -->
        <section class="cmp-panel">
          <header class="cmp-panel__head">
            <div>
              <h2 class="cmp-panel__title">技能需求矩阵</h2>
              <p class="cmp-panel__sub">逐项对照你的掌握程度与各岗位的硬门槛（必备 / 加分），快速识别决定性技能</p>
            </div>
            <div class="mtx-controls">
              <div class="mtx-filters" role="group" aria-label="技能矩阵筛选">
                <button
                  type="button"
                  class="mtx-fbtn"
                  :class="{ 'is-active': matrixFilter === 'all' }"
                  @click="matrixFilter = 'all'"
                >
                  全部技能 <span class="num-cond">{{ matrixCounts.all }}</span>
                </button>
                <button
                  type="button"
                  class="mtx-fbtn"
                  :class="{ 'is-active': matrixFilter === 'shared_req' }"
                  @click="matrixFilter = 'shared_req'"
                >
                  仅看共同必备 <span class="num-cond">{{ matrixCounts.shared_req }}</span>
                </button>
                <button
                  type="button"
                  class="mtx-fbtn"
                  :class="{ 'is-active': matrixFilter === 'my_gaps' }"
                  @click="matrixFilter = 'my_gaps'"
                >
                  仅看我的缺口 <span class="num-cond">{{ matrixCounts.my_gaps }}</span>
                </button>
              </div>
              <div class="mtx-legend">
                <span><i class="mtx-dot is-req-have" />必备(已具备)</span>
                <span><i class="mtx-dot is-req-miss" />必备(缺失)</span>
                <span><i class="mtx-dot is-pref" />加分</span>
              </div>
            </div>
          </header>

          <div v-if="!filteredMatrixRows.length" class="mtx-empty">
            <p>当前筛选条件下没有匹配的技能行。</p>
            <n-button size="tiny" secondary @click="matrixFilter = 'all'">显示全部技能</n-button>
          </div>

          <div v-else class="cmp-table-wrap">
            <table class="cmp-table mtx-table">
              <thead>
                <tr>
                  <th scope="col" class="cmp-sticky cmp-dim-col">技能与大类</th>
                  <th scope="col" class="mtx-me-col">我的掌握度</th>
                  <th v-for="(job, idx) in compareData.jobs" :key="`mth-${job.jobId}`" scope="col" class="mtx-job-col">
                    <button
                      type="button"
                      class="mtx-jbtn"
                      :title="`${job.jobTitle || job.jobId} · ${job.companyName || '企业未标明'}`"
                      @click="openJob(job.jobId)"
                    >
                      <span class="num-cond">#{{ idx + 1 }}</span>
                      <span>{{ job.jobTitle || job.jobId }}</span>
                    </button>
                  </th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in filteredMatrixRows" :key="row.skillId" :class="{ 'is-gap-row': row.userLevel === null && row.requiredCount > 0 }">
                  <th scope="row" class="cmp-sticky mtx-skill-cell">
                    <span class="mtx-skill-name">
                      <i class="mtx-l1-dot" :style="{ background: colorOfL1(row.categoryL1) }" aria-hidden="true" />
                      <span>{{ row.skillName }}</span>
                    </span>
                    <span class="mtx-skill-meta num">
                      {{ row.categoryL1Cn || '其他' }} · 必备 {{ row.requiredCount }}/{{ compareData.jobs.length }}
                    </span>
                  </th>
                  <td class="mtx-center">
                    <span
                      class="mtx-level"
                      :class="row.userLevel === 'proficient' ? 'is-prof' : row.userLevel === 'familiar' ? 'is-fam' : 'is-none'"
                    >
                      {{ row.userLevel === 'proficient' ? '已熟练' : row.userLevel === 'familiar' ? '了解' : '缺失' }}
                    </span>
                  </td>
                  <td v-for="(lvl, jIdx) in row.levels" :key="`${row.skillId}-${jIdx}`" class="mtx-center">
                    <span
                      v-if="lvl === 'required'"
                      class="mtx-req"
                      :class="row.userLevel ? 'is-covered' : 'is-missing'"
                      :title="row.userLevel ? '岗位必备 · 你已具备' : '岗位必备 · 当前缺失'"
                    >
                      必备
                    </span>
                    <span v-else-if="lvl === 'preferred'" class="mtx-pref" title="岗位加分项">加分</span>
                    <span v-else class="cmp-dash">—</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <!-- 3. 共同缺口与补齐跃迁卡 -->
        <section class="cmp-bottom-grid">
          <!-- 左：共同缺口技能清单 -->
          <div class="cmp-panel">
            <header class="cmp-panel__head">
              <div>
                <h2 class="cmp-panel__title">共同缺口技能</h2>
                <p class="cmp-panel__sub">按覆盖岗位数与必备权重排序，补齐这些技能能同时拉升多个意向岗位</p>
              </div>
              <span class="cmp-panel__stat num">{{ compareData.sharedMissing.length }} 项</span>
            </header>

            <div v-if="!compareData.sharedMissing.length" class="mtx-empty">
              <p>这些对比岗位暂不存在共同缺失技能，你已覆盖它们的交集要求或各岗缺口互不重叠。</p>
            </div>

            <ul v-else class="shared-list">
              <li v-for="s in compareData.sharedMissing" :key="s.skillId" class="shared-item">
                <div class="shared-item__top">
                  <span class="shared-item__name">
                    <i class="mtx-l1-dot" :style="{ background: colorOfL1(s.categoryL1) }" aria-hidden="true" />
                    <b>{{ s.skillName }}</b>
                    <span class="shared-item__cat">{{ s.categoryL1Cn || '其他' }}</span>
                  </span>
                  <span v-if="projectedSet.has(s.skillId)" class="shared-item__proj">推演纳入</span>
                </div>
                <div class="shared-item__stats num">
                  <span class="is-strong">覆盖 {{ s.coveredJobs }} 岗</span>
                  <span :class="{ 'is-gap': s.requiredJobs > 0 }">必备 {{ s.requiredJobs }} 岗</span>
                  <span><Clock :size="11" />约 {{ s.hours }} 学时</span>
                  <span>渗透率 {{ formatPercent(s.pen) }}</span>
                  <span :class="{ 'is-ok': (s.prem ?? 0) > 0 }">溢价 {{ formatSignedPercent(s.prem) }}</span>
                </div>
                <div v-if="s.jobIndices.length" class="shared-item__jobs">
                  <span
                    v-for="ji in s.jobIndices"
                    :key="`${s.skillId}-j-${ji}`"
                    class="shared-job-pill num-cond"
                    :title="compareData.jobs[ji]?.jobTitle || compareData.jobs[ji]?.jobId || undefined"
                  >
                    #{{ ji + 1 }} {{ compareData.jobs[ji]?.jobTitle || compareData.jobs[ji]?.jobId || '' }}
                  </span>
                </div>
              </li>
            </ul>
          </div>

          <!-- 右：补齐跃迁推演卡 -->
          <div class="cmp-panel cmp-proj">
            <header class="cmp-panel__head">
              <div>
                <h2 class="cmp-panel__title">补齐跃迁推演</h2>
                <p class="cmp-panel__sub">
                  假设掌握上方 {{ compareData.projectedSkillIds.length }} 项核心共同缺口后，各岗匹配度与可投状态变化（θ = {{ compareData.theta.toFixed(2) }}）
                </p>
              </div>
              <TrendingUp :size="16" class="cmp-proj__icon" aria-hidden="true" />
            </header>

            <div class="proj-list">
              <div v-for="(p, idx) in projectedItems" :key="p.jobId" class="proj-row" :class="{ 'is-unlocked': p.unlocked }">
                <div class="proj-row__head">
                  <button type="button" class="proj-row__title" :title="p.job?.jobTitle || p.jobId" @click="openJob(p.jobId)">
                    <span class="num-cond">#{{ idx + 1 }}</span>
                    <span>{{ p.job?.jobTitle || shortJobId(p.jobId) }}</span>
                  </button>
                  <span v-if="p.unlocked" class="proj-badge is-unlock">
                    <Check :size="11" :stroke-width="3" />未达标 → 可投 ✓
                  </span>
                  <span v-else-if="p.beforeEligible && p.afterEligible" class="proj-badge is-ok">
                    {{ p.deltaPct > 0 ? '已可投 · 匹配提升' : '已可投 · 匹配持平' }}
                  </span>
                  <span v-else class="proj-badge is-muted">
                    {{ p.job && !p.job.eduOk ? '学历受限' : '仍低于阈值' }}
                  </span>
                </div>

                <div class="proj-row__nums num">
                  <span>{{ p.beforePct }}%</span>
                  <ArrowRight :size="13" class="proj-row__arrow" />
                  <b class="num-cond" :class="p.afterEligible ? 'is-ok' : ''">{{ p.afterPct }}%</b>
                  <span v-if="p.deltaPct > 0" class="proj-row__delta">+{{ p.deltaPct }}%</span>
                </div>

                <div class="proj-bar" :title="`补齐前 ${p.beforePct}% → 补齐后 ${p.afterPct}%（阈值 ${Math.round(compareData.theta * 100)}%）`">
                  <div class="proj-bar__after" :style="{ width: `${Math.min(100, p.afterPct)}%` }" />
                  <div class="proj-bar__before" :style="{ width: `${Math.min(100, p.beforePct)}%` }" />
                  <i class="proj-bar__theta" :style="{ left: `${compareData.theta * 100}%` }" aria-hidden="true" />
                </div>
              </div>
            </div>

            <footer class="proj-foot">
              <n-button secondary size="small" @click="router.push('/app/check')">
                <template #icon><Stethoscope :size="14" /></template>
                去技能体检试算
              </n-button>
              <n-button type="primary" size="small" @click="toRoadmap">
                <template #icon><Route :size="14" /></template>
                排进学习路线
              </n-button>
            </footer>
          </div>
        </section>
      </div>
    </section>

    <JobDetailDrawer v-model:show="drawerOpen" :job-id="drawerJobId" />
  </div>
</template>

<style scoped>
.sl {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

/* ---------- 46px 紧凑 Obsidian 分段控制条 ---------- */
.seg-deck {
  position: sticky;
  top: var(--topbar-h);
  z-index: 6;
  margin: -4px 0 0;
  padding: 4px 0 6px;
  background: linear-gradient(180deg, color-mix(in srgb, var(--bg-0) 94%, transparent) 78%, transparent);
}
.seg-rail {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px;
  max-width: 480px;
  height: 46px;
  padding: 4px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.seg-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-width: 0;
  height: 36px;
  padding: 0 14px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: transparent;
  color: var(--text-2);
  font-size: var(--fs-14);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.seg-tab::after {
  content: '';
  position: absolute;
  left: 16px;
  right: 16px;
  bottom: 0;
  height: 2px;
  border-radius: 999px;
  background: var(--brand);
  opacity: 0;
  transform: scaleX(0.45);
  transition:
    opacity var(--dur-1) var(--ease),
    transform var(--dur-2) var(--ease);
  pointer-events: none;
}
.seg-tab:hover {
  color: var(--text-1);
  background: color-mix(in srgb, var(--surface-2, var(--bg-2)) 55%, transparent);
}
.seg-tab.is-active {
  background: var(--surface-2, var(--bg-2));
  border-color: var(--line);
  color: var(--text-1);
  font-weight: 600;
  box-shadow: var(--specular-top);
}
.seg-tab.is-active::after {
  opacity: 1;
  transform: scaleX(1);
}
.seg-tab__icon {
  flex-shrink: 0;
  color: var(--text-3);
  transition: color var(--dur-1) var(--ease);
}
.seg-tab:hover .seg-tab__icon,
.seg-tab.is-active .seg-tab__icon {
  color: var(--brand);
}
.seg-tab__label {
  overflow: hidden;
  text-overflow: ellipsis;
}
.seg-tab__badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  font-size: 11px;
  font-weight: 700;
  color: var(--text-2);
}
.seg-tab.is-active .seg-tab__badge {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 42%, transparent);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
}

/* ---------- 提示横幅 ---------- */
.sl-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  padding: 12px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  font-size: var(--fs-12);
}
.sl-banner.is-warn {
  border-color: color-mix(in srgb, var(--gap) 44%, var(--line));
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-1, var(--surface)));
  color: var(--gap);
}
.sl-banner.is-info {
  border-color: color-mix(in srgb, var(--brand) 38%, var(--line));
  background: color-mix(in srgb, var(--brand) 8%, var(--surface-1, var(--surface)));
  color: var(--text-2);
}
.sl-banner__icon {
  flex-shrink: 0;
  color: inherit;
}
.sl-banner.is-info .sl-banner__icon {
  color: var(--brand);
}
.sl-banner__text {
  flex: 1;
  min-width: 220px;
  margin: 0;
  line-height: 1.55;
}
.sl-banner__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

/* ==================== Tab 1: 备选池追踪 ==================== */
.sl-pool {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.sl-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
}
.sl-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.sl-fpill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 500;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.sl-fpill b {
  font-size: 13px;
  font-weight: 700;
  color: var(--text-3);
}
.sl-fpill:hover {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-2, var(--bg-2));
}
.sl-fpill.is-active {
  color: var(--text-1);
  border-color: color-mix(in srgb, var(--brand) 54%, var(--line));
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-2, var(--bg-2)));
}
.sl-fpill.is-active b {
  color: var(--brand);
}

.sl-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.bm-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px 18px 12px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  content-visibility: auto;
  contain-intrinsic-size: auto 192px;
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.bm-card:hover {
  border-color: var(--line-strong);
}
.bm-card.is-compared {
  border-color: color-mix(in srgb, var(--brand) 48%, var(--line));
}
.bm-card.is-unavailable {
  opacity: 0.65;
  background: var(--surface-sunken);
}
.bm-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px 20px;
}
.bm-card__title-block {
  flex: 1;
  min-width: 240px;
}
.bm-card__title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
}
.bm-card__title {
  padding: 0;
  border: 0;
  background: none;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
  transition: color var(--dur-1) var(--ease);
}
.bm-card__title:hover {
  color: var(--brand);
}
.bm-card__title.is-disabled {
  color: var(--text-3);
  text-decoration: line-through;
  cursor: default;
}
.bm-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: 11px;
  color: var(--text-2);
}
.bm-tag.is-brand {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 42%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
.bm-tag.is-ai {
  color: var(--l1-llm);
  border-color: color-mix(in srgb, var(--l1-llm) 42%, transparent);
  background: color-mix(in srgb, var(--l1-llm) 12%, transparent);
}
.bm-tag.is-risk {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 45%, transparent);
  background: color-mix(in srgb, var(--risk) 10%, transparent);
}
.bm-card__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 14px;
  margin: 6px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.bm-card__meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.bm-card__metrics {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-shrink: 0;
}
.bm-metric {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 3px;
  min-width: 118px;
}
.bm-metric__label {
  font-size: 11px;
  color: var(--text-3);
}
.bm-metric__salary {
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.bm-metric__bar {
  width: 118px;
}
.bm-score {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-width: 68px;
  padding: 6px 10px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.bm-score__label {
  font-size: 10.5px;
  color: var(--text-3);
}
.bm-score__val {
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 1.15;
  color: var(--text-1);
}
.bm-score.is-ok {
  border-color: color-mix(in srgb, var(--ok) 44%, var(--line));
}
.bm-score.is-ok .bm-score__val {
  color: var(--ok);
}
.bm-score.is-gap {
  border-color: color-mix(in srgb, var(--gap) 44%, var(--line));
}
.bm-score.is-gap .bm-score__val {
  color: var(--gap);
}
.bm-score.is-risk {
  border-color: color-mix(in srgb, var(--risk) 44%, var(--line));
}
.bm-score.is-risk .bm-score__val {
  color: var(--risk);
}

.bm-card__track {
  display: grid;
  grid-template-columns: 164px minmax(200px, 1fr) auto;
  align-items: center;
  gap: 10px 14px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
.bm-card__status,
.bm-card__note {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.bm-field-label {
  flex-shrink: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.bm-select {
  flex: 1;
  min-width: 112px;
}
.bm-card__ops {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.bm-op {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.bm-op:hover:not(:disabled) {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-hover);
}
.bm-op:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.bm-op.is-active {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 60%, transparent);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-sunken));
}
.bm-op.is-danger:hover:not(:disabled) {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 50%, transparent);
  background: color-mix(in srgb, var(--risk) 10%, var(--surface-sunken));
}
.bm-card__foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 16px;
  font-size: 11px;
  color: var(--text-3);
}
.bm-card__skills-hint {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}

/* ==================== Tab 2: 多岗位横向对比矩阵 ==================== */
.sl-compare {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.cmp-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 12px 16px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
}
.cmp-bar__left {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  flex: 1;
  min-width: 0;
}
.cmp-bar__title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--text-2);
  white-space: nowrap;
}
.cmp-bar__title b {
  color: var(--brand);
  font-size: 13px;
}
.cmp-chips {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.cmp-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 210px;
  height: 26px;
  padding: 0 6px 0 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: 12px;
  color: var(--text-1);
}
.cmp-chip__idx {
  font-size: 11px;
  font-weight: 700;
  color: var(--brand);
}
.cmp-chip__text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cmp-chip__rm {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 16px;
  height: 16px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.cmp-chip__rm:hover {
  color: var(--text-1);
  background: var(--surface-hover);
}
.cmp-bar__right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
  flex-shrink: 0;
}
.cmp-theta {
  display: flex;
  align-items: center;
  gap: 10px;
}
.cmp-theta__label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-12);
  color: var(--text-2);
  white-space: nowrap;
}
.cmp-theta__label b {
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: color-mix(in srgb, var(--gap) 12%, transparent);
  color: var(--gap);
  font-size: 12px;
}
.cmp-theta__slider {
  width: 116px;
}

.cmp-stack {
  display: flex;
  flex-direction: column;
  gap: 18px;
  transition: opacity var(--dur-2) var(--ease);
}
.cmp-stack.is-busy {
  opacity: 0.62;
}
.cmp-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 18px 20px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  min-width: 0;
}
.cmp-panel__head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px 16px;
}
.cmp-panel__title {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.cmp-panel__sub {
  margin: 3px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cmp-panel__stat {
  font-size: var(--fs-12);
  color: var(--text-3);
  white-space: nowrap;
}

/* 对比表格公共样式 */
.cmp-table-wrap {
  overflow-x: auto;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.cmp-table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: var(--fs-12);
}
.cmp-table th,
.cmp-table td {
  padding: 11px 14px;
  border-bottom: 1px solid var(--line);
  border-right: 1px solid var(--line);
  vertical-align: top;
  text-align: left;
}
.cmp-table th:last-child,
.cmp-table td:last-child {
  border-right: 0;
}
.cmp-table tbody tr:last-child th,
.cmp-table tbody tr:last-child td {
  border-bottom: 0;
}
.cmp-table thead th {
  background: var(--surface-2, var(--bg-2));
  color: var(--text-1);
  font-weight: 600;
}
.cmp-table tbody tr:hover td,
.cmp-table tbody tr:hover th.cmp-sticky {
  background: color-mix(in srgb, var(--surface-2, var(--bg-2)) 65%, var(--surface-1, var(--surface)));
}
.cmp-sticky {
  position: sticky;
  left: 0;
  z-index: 2;
  background: var(--surface-1, var(--surface));
  box-shadow: 1px 0 0 var(--line);
}
.cmp-table thead .cmp-sticky {
  z-index: 3;
  background: var(--surface-2, var(--bg-2));
}
.cmp-dim-col {
  width: 180px;
  min-width: 156px;
}
.cmp-job-col {
  min-width: 210px;
}
.cmp-row-label {
  font-weight: 600;
  color: var(--text-2);
  white-space: nowrap;
}
.cmp-jhead {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.cmp-jhead__idx {
  flex-shrink: 0;
  font-size: 11px;
  font-weight: 700;
  color: var(--brand);
}
.cmp-jhead__title {
  flex: 1;
  min-width: 0;
  padding: 0;
  border: 0;
  background: none;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}
.cmp-jhead__title:hover {
  color: var(--brand);
}
.cmp-jhead__rm {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 20px;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
}
.cmp-jhead__rm:hover {
  color: var(--text-1);
  background: var(--surface-hover);
}
.cmp-jhead__sub {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 4px;
  font-size: 11px;
  font-weight: 400;
  color: var(--text-3);
}
.cmp-cell-main {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}
.cmp-cell-sub {
  font-size: 11.5px;
  color: var(--text-3);
  margin-top: 2px;
}
.cmp-cell-inline {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  color: var(--text-1);
}
.cmp-mini-tag {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 19px;
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
  font-size: 10.5px;
  font-weight: 500;
  color: var(--text-2);
}
.cmp-mini-tag.is-brand {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 42%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
.cmp-mini-tag.is-gap {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 48%, transparent);
  background: color-mix(in srgb, var(--gap) 12%, transparent);
}
.cmp-mini-tag.is-risk {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 46%, transparent);
  background: color-mix(in srgb, var(--risk) 12%, transparent);
}
.cmp-mini-tag.is-ai {
  color: var(--l1-llm);
  border-color: color-mix(in srgb, var(--l1-llm) 42%, transparent);
  background: color-mix(in srgb, var(--l1-llm) 12%, transparent);
}
.cmp-salary-val {
  display: flex;
  align-items: baseline;
  gap: 6px;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  margin-bottom: 5px;
}
.cmp-salary-val small {
  font-size: 11px;
  font-weight: 400;
  color: var(--text-3);
}
.cmp-salary-bar {
  max-width: 164px;
}
.cmp-score-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.cmp-score-num {
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 1.1;
}
.cmp-score-num.is-ok {
  color: var(--ok);
}
.cmp-score-num.is-gap {
  color: var(--gap);
}
.cmp-score-num.is-risk {
  color: var(--risk);
}
.cmp-elig {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.cmp-elig.is-ok {
  color: var(--ok);
  border: 1px solid color-mix(in srgb, var(--ok) 46%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
}
.cmp-elig.is-gap {
  color: var(--gap);
  border: 1px solid color-mix(in srgb, var(--gap) 46%, transparent);
  background: color-mix(in srgb, var(--gap) 12%, transparent);
}
.cmp-elig.is-risk {
  color: var(--risk);
  border: 1px solid color-mix(in srgb, var(--risk) 46%, transparent);
  background: color-mix(in srgb, var(--risk) 12%, transparent);
}
.cmp-ext {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--brand);
  font-weight: 500;
  text-decoration: none;
}
.cmp-ext:hover {
  text-decoration: underline;
}
.cmp-dash {
  color: var(--text-3);
  opacity: 0.45;
}

/* ---------- 技能需求矩阵 ---------- */
.mtx-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 14px;
}
.mtx-filters {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 3px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.mtx-fbtn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 26px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--text-2);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease);
}
.mtx-fbtn span {
  font-size: 11px;
  color: var(--text-3);
}
.mtx-fbtn:hover {
  color: var(--text-1);
}
.mtx-fbtn.is-active {
  background: var(--surface-2, var(--bg-2));
  border-color: var(--line);
  color: var(--text-1);
  font-weight: 600;
}
.mtx-fbtn.is-active span {
  color: var(--brand);
}
.mtx-legend {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  font-size: 11px;
  color: var(--text-3);
}
.mtx-legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.mtx-dot {
  width: 9px;
  height: 9px;
  border-radius: 3px;
}
.mtx-dot.is-req-have {
  background: var(--brand);
}
.mtx-dot.is-req-miss {
  background: var(--gap);
}
.mtx-dot.is-pref {
  border: 1px solid var(--line-strong);
  background: transparent;
}
.mtx-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 26px 16px;
  border-radius: var(--radius-ctl);
  border: 1px dashed var(--line);
  background: var(--surface-sunken);
  text-align: center;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.mtx-empty p {
  margin: 0;
}
.mtx-table th,
.mtx-table td {
  vertical-align: middle;
}
.mtx-me-col {
  width: 112px;
  min-width: 104px;
  text-align: center !important;
}
.mtx-job-col {
  min-width: 152px;
  text-align: center !important;
}
.mtx-jbtn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  max-width: 190px;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-1);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
}
.mtx-jbtn span:first-child {
  color: var(--brand);
  flex-shrink: 0;
}
.mtx-jbtn span:last-child {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mtx-jbtn:hover {
  color: var(--brand);
}
.mtx-skill-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.mtx-skill-name {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}
.mtx-l1-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex-shrink: 0;
}
.mtx-skill-meta {
  padding-left: 14px;
  font-size: 11px;
  font-weight: 400;
  color: var(--text-3);
}
.mtx-center {
  text-align: center !important;
}
.mtx-table tbody tr.is-gap-row td {
  background: color-mix(in srgb, var(--gap) 4%, transparent);
}
.mtx-level {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.mtx-level.is-prof {
  color: var(--ok);
  border: 1px solid color-mix(in srgb, var(--ok) 46%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
}
.mtx-level.is-fam {
  color: var(--brand);
  border: 1px solid color-mix(in srgb, var(--brand) 44%, transparent);
  background: color-mix(in srgb, var(--brand) 12%, transparent);
}
.mtx-level.is-none {
  color: var(--text-3);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.mtx-req {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 22px;
  padding: 0 10px;
  border-radius: 6px;
  font-size: 11.5px;
  font-weight: 700;
  color: var(--text-on-brand);
}
.mtx-req.is-covered {
  background: var(--brand);
}
.mtx-req.is-missing {
  background: var(--gap);
}
.mtx-pref {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 22px;
  padding: 0 9px;
  border-radius: 6px;
  border: 1px solid var(--line-strong);
  background: transparent;
  font-size: 11.5px;
  font-weight: 500;
  color: var(--text-2);
}

/* ---------- 共同缺口与补齐跃迁 ---------- */
.cmp-bottom-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.shared-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.shared-item {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.shared-item__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.shared-item__name {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}
.shared-item__name b {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.shared-item__cat {
  font-size: 11px;
  color: var(--text-3);
}
.shared-item__proj {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 44%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
  font-size: 10.5px;
  font-weight: 600;
  color: var(--ok);
}
.shared-item__stats {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
  font-size: 12px;
  color: var(--text-2);
}
.shared-item__stats span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.shared-item__stats .is-strong {
  color: var(--text-1);
  font-weight: 600;
}
.shared-item__stats .is-gap {
  color: var(--gap);
  font-weight: 600;
}
.shared-item__stats .is-ok {
  color: var(--ok);
}
.shared-item__jobs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.shared-job-pill {
  max-width: 180px;
  overflow: hidden;
  padding: 1px 7px;
  border-radius: 6px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11px;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cmp-proj__icon {
  color: var(--ok);
  flex-shrink: 0;
}
.proj-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.proj-row {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--bg-2));
}
.proj-row.is-unlocked {
  border-color: color-mix(in srgb, var(--ok) 46%, var(--line));
  background: color-mix(in srgb, var(--ok) 6%, var(--surface-2, var(--bg-2)));
}
.proj-row__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.proj-row__title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 0;
  border: 0;
  background: none;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
}
.proj-row__title span:first-child {
  color: var(--brand);
  flex-shrink: 0;
}
.proj-row__title span:last-child {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.proj-row__title:hover {
  color: var(--brand);
}
.proj-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  flex-shrink: 0;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}
.proj-badge.is-unlock {
  color: var(--ok);
  border: 1px solid color-mix(in srgb, var(--ok) 54%, transparent);
  background: color-mix(in srgb, var(--ok) 14%, var(--surface-sunken));
}
.proj-badge.is-ok {
  color: var(--ok);
  border: 1px solid color-mix(in srgb, var(--ok) 36%, transparent);
  background: color-mix(in srgb, var(--ok) 8%, transparent);
}
.proj-badge.is-muted {
  color: var(--text-3);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.proj-row__nums {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--text-2);
}
.proj-row__arrow {
  color: var(--text-3);
}
.proj-row__nums b {
  font-size: var(--fs-16);
  color: var(--text-1);
}
.proj-row__nums b.is-ok {
  color: var(--ok);
}
.proj-row__delta {
  padding: 0 6px;
  border-radius: 999px;
  background: color-mix(in srgb, var(--ok) 14%, transparent);
  font-size: 11.5px;
  font-weight: 600;
  color: var(--ok);
}
.proj-bar {
  position: relative;
  height: 9px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}
.proj-bar__after,
.proj-bar__before {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  border-radius: 999px;
  transition: width var(--dur-3) var(--ease);
}
.proj-bar__after {
  background: var(--ok);
}
.proj-bar__before {
  background: var(--brand);
}
.proj-bar__theta {
  position: absolute;
  top: 0;
  bottom: 0;
  width: 1.5px;
  background: var(--text-1);
  opacity: 0.72;
  pointer-events: none;
}
.proj-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--line);
}

@media (max-width: 1024px) {
  .seg-deck {
    position: relative;
    top: auto;
    margin: 0;
    padding: 0;
    background: none;
  }
  .seg-rail {
    max-width: none;
  }
  .bm-card__track {
    grid-template-columns: 1fr;
  }
  .bm-card__ops {
    justify-content: flex-end;
  }
  .cmp-bottom-grid {
    grid-template-columns: 1fr;
  }
}
</style>
