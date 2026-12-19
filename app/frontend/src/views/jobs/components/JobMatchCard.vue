<script setup lang="ts">
/**
 * 岗位匹配卡（Obsidian 三阶层级 + F6 收藏/对比操作）：
 * - Tier 1（< θ）：中性 surface-1 与 --line 描边
 * - Tier 2（可投）：顶部细 --ok 基准线
 * - Tier 3（≥80% 且学历达标）：surface-2 提亮 + 1.5px 顶部品牌光束 + 3px 精密外环
 * - 内置收藏（Bookmark）与横向对比（GitCompareArrows）操作按钮，严格阻止冒泡以免误触抽屉打开。
 */
import { computed, ref } from 'vue';
import { useMessage } from 'naive-ui';
import { AlertTriangle, Award, Bookmark, Check, GitCompareArrows, GraduationCap, Sparkles } from 'lucide-vue-next';
import type { JobMatch } from '@/api/types';
import SkillChip from '@/components/common/SkillChip.vue';
import SalaryPercentileBar from '@/components/job/SalaryPercentileBar.vue';
import { useDimsStore } from '@/stores/dims';
import { useShortlistStore } from '@/stores/shortlist';

const props = defineProps<{ job: JobMatch; theta: number }>();
defineEmits<{ open: [] }>();

const dims = useDimsStore();
const shortlist = useShortlistStore();
const message = useMessage();
const uid = `jmr-${Math.random().toString(36).slice(2, 8)}`;

const score = computed(() => Math.round(props.job.matchScore * 100));
const over = computed(() => props.job.matchScore >= props.theta);
const eligible = computed(() => over.value && props.job.eduOk);
const isHigh = computed(() => score.value >= 80 && props.job.eduOk);
const expLabel = computed(() => dims.dims?.buckets.find((b) => b.type === 'exp' && b.code === props.job.expBucket)?.label ?? '');

const bookmarked = computed(() => shortlist.isBookmarked(props.job.jobId));
const compared = computed(() => shortlist.isCompared(props.job.jobId));
const bookmarkPending = ref(false);

async function onToggleBookmark() {
  if (bookmarkPending.value) return;
  bookmarkPending.value = true;
  try {
    const res = await shortlist.toggleBookmark(props.job.jobId);
    if (res.ok) {
      message.success(res.message || (res.bookmarked ? '已加入意向备选池' : '已移出意向备选池'));
    } else {
      message.warning(res.message || '收藏操作失败，请稍后重试');
    }
  } finally {
    bookmarkPending.value = false;
  }
}

function onToggleCompare() {
  const res = shortlist.toggleCompare(props.job.jobId);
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

const r = 22;
const circ = 2 * Math.PI * r;

/** 技能条：已具备在前、缺失必备、缺失加分；每个技能一格 */
const segments = computed(() => [
  ...props.job.have.map((name) => ({ name, kind: 'have' as const })),
  ...props.job.missing.filter((m) => m.required).map((m) => ({ name: m.skillName, kind: 'miss-req' as const })),
  ...props.job.missing.filter((m) => !m.required).map((m) => ({ name: m.skillName, kind: 'miss-pref' as const })),
]);

/** 卡片芯片最多展示 8 枚（已具备优先最多占 5 席，其余按缺失必备→加分补齐），保持双列行高均衡 */
const MAX_VISIBLE_CHIPS = 8;
const sortedMissing = computed(() => [
  ...props.job.missing.filter((m) => m.required),
  ...props.job.missing.filter((m) => !m.required),
]);
const visibleHave = computed(() => {
  const maxHave = Math.max(5, MAX_VISIBLE_CHIPS - sortedMissing.value.length);
  return props.job.have.slice(0, maxHave);
});
const visibleMissing = computed(() => {
  const remain = Math.max(0, MAX_VISIBLE_CHIPS - visibleHave.value.length);
  return sortedMissing.value.slice(0, remain);
});
const hiddenSkillNames = computed(() => [
  ...props.job.have.slice(visibleHave.value.length),
  ...sortedMissing.value.slice(visibleMissing.value.length).map((m) => m.skillName),
]);
const hiddenSkillCount = computed(() => hiddenSkillNames.value.length);

const l1Of = (name: string) => dims.skillByName.get(name)?.categoryL1 ?? null;
</script>

<template>
  <article
    class="jm-card"
    :class="{ 'is-edu-no': !job.eduOk, 'is-eligible': eligible, 'is-high': isHigh }"
    tabindex="0"
    role="button"
    @click="$emit('open')"
    @keydown.enter="$emit('open')"
  >
    <div class="jm-card__top">
      <!-- 三阶匹配分环 -->
      <div
        class="jm-ring"
        :class="{ 'is-over': over, 'is-high': isHigh }"
        :title="`岗位匹配度 ${score}%（必备 1、加分 0.5 加权），阈值 θ = ${theta}`"
      >
        <svg viewBox="0 0 56 56" width="56" height="56" aria-hidden="true">
          <defs>
            <linearGradient :id="uid" x1="0" y1="1" x2="1" y2="0">
              <stop offset="0%" stop-color="var(--brand)" />
              <stop offset="100%" stop-color="var(--ok)" />
            </linearGradient>
          </defs>
          <circle cx="28" cy="28" :r="r" class="jm-ring__track" />
          <circle
            cx="28"
            cy="28"
            :r="r"
            class="jm-ring__bar"
            :style="isHigh ? { stroke: `url(#${uid})` } : undefined"
            :stroke-dasharray="`${(circ * score) / 100} ${circ}`"
            transform="rotate(-90 28 28)"
          />
        </svg>
        <span class="jm-ring__num num-cond">{{ score }}<small>%</small></span>
      </div>

      <div class="jm-card__main">
        <h4 class="jm-card__title" :title="job.jobTitle">{{ job.jobTitle }}</h4>
        <p class="jm-card__sub">
          {{ job.companyName }} · {{ job.city }}<template v-if="job.educationLevel"> · {{ job.educationLevel }}</template><template v-if="expLabel"> · {{ expLabel }}</template>
        </p>
      </div>

      <div class="jm-card__salary">
        <b class="num">{{ job.salaryText || '面议' }}</b>
        <SalaryPercentileBar :pct="job.salaryPct ?? null" compact />
      </div>
    </div>

    <div class="jm-card__flags">
      <span v-if="isHigh" class="flag is-high"><Award :size="11" />高匹配优选</span>
      <span v-if="eligible" class="flag is-ok"><Check :size="11" :stroke-width="3" />可投</span>
      <span v-if="job.isFreshFriendly" class="flag is-brand"><Sparkles :size="11" />应届友好</span>
      <span v-if="job.expWarn" class="flag is-gap"><AlertTriangle :size="11" />经验门槛偏高</span>
      <span v-if="!job.eduOk" class="flag is-risk"><GraduationCap :size="11" />学历不达标（要求{{ job.educationLevel }}）</span>
      <span class="flag is-muted">{{ job.categoryCn }}</span>
    </div>

    <!-- 分格技能条 -->
    <div class="jm-card__skills">
      <div class="jm-bar" :class="{ 'is-empty': !segments.length }" :aria-label="`已具备 ${job.have.length} 项，缺失 ${job.missing.length} 项`">
        <i
          v-for="(s, i) in segments"
          :key="`${s.name}-${i}`"
          :class="`is-${s.kind}`"
          :title="`${s.name} · ${s.kind === 'have' ? '已具备' : s.kind === 'miss-req' ? '缺失（必备）' : '缺失（加分）'}`"
        />
      </div>
      <div class="jm-card__legend num">
        <span class="is-have">已具备 {{ job.have.length }}</span>
        <span class="is-miss">缺失 {{ job.missing.length }}</span>
      </div>
      <div class="jm-card__chips">
        <SkillChip v-for="n in visibleHave" :key="`h-${n}`" :name="n" :l1="l1Of(n)" status="have" size="sm" />
        <SkillChip
          v-for="m in visibleMissing"
          :key="`m-${m.skillId}`"
          :name="m.skillName"
          status="missing"
          size="sm"
          :level="m.required ? 'required' : undefined"
        />
        <span
          v-if="hiddenSkillCount > 0"
          class="jm-chip-more num"
          :title="`其余 ${hiddenSkillCount} 项技能：${hiddenSkillNames.join('、')}（点击卡片查看详情）`"
        >
          +{{ hiddenSkillCount }} 项
        </span>
      </div>
    </div>

    <!-- F6 快捷收藏 / 横向对比操作栏 -->
    <footer class="jm-card__foot">
      <span class="jm-card__date num">{{ job.postedDate ? `发布于 ${job.postedDate}` : '点击查看 JD 原文与证据链' }}</span>
      <div class="jm-card__actions">
        <button
          type="button"
          class="jm-act"
          :class="{ 'is-bookmarked': bookmarked }"
          :disabled="bookmarkPending"
          :aria-pressed="bookmarked"
          :title="bookmarked ? '已加入意向备选池，点击移出' : '加入意向备选池'"
          @click.stop="onToggleBookmark"
          @keydown.enter.stop.prevent="onToggleBookmark"
          @keydown.space.stop.prevent="onToggleBookmark"
        >
          <Bookmark :size="13" :fill="bookmarked ? 'currentColor' : 'none'" />
          <span>{{ bookmarked ? '已收藏' : '收藏' }}</span>
        </button>
        <button
          type="button"
          class="jm-act"
          :class="{ 'is-compared': compared }"
          :aria-pressed="compared"
          :title="compared ? '已加入横向对比，点击移出' : '加入多岗位横向对比（最多 4 个）'"
          @click.stop="onToggleCompare"
          @keydown.enter.stop.prevent="onToggleCompare"
          @keydown.space.stop.prevent="onToggleCompare"
        >
          <GitCompareArrows :size="13" />
          <span>{{ compared ? '已选对比' : '对比' }}</span>
        </button>
      </div>
    </footer>
  </article>
</template>

<style scoped>
/* Tier 1 (< θ): 中性 surface-1 + 细线边框 */
.jm-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px 14px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  overflow: hidden;
  cursor: pointer;
  outline: none;
  transition:
    transform var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    opacity var(--dur-2) var(--ease);
}
.jm-card:hover,
.jm-card:focus-visible {
  transform: translateY(-1px);
  border-color: var(--line-strong);
  box-shadow: var(--shadow-pop);
}
.jm-card:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}

/* Tier 2 (eligible): 顶部细 --ok 基准线 */
.jm-card.is-eligible::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 1px;
  background: color-mix(in srgb, var(--ok) 62%, transparent);
  pointer-events: none;
}

/* Tier 3 (is-high, ≥ 80% && eduOk): surface-2 提亮 + 品牌细边 + 1.5px 顶部光束 */
.jm-card.is-high {
  background: var(--surface-2, var(--bg-2));
  border-color: color-mix(in srgb, var(--brand) 38%, var(--line));
}
.jm-card.is-high::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 1.5px;
  background: linear-gradient(90deg, transparent, var(--brand) 22%, var(--ok) 78%, transparent);
  pointer-events: none;
}
.jm-card.is-high:hover,
.jm-card.is-high:focus-visible {
  border-color: color-mix(in srgb, var(--brand) 58%, var(--line-strong));
}

/* 学历不达标：整卡降权置灰 */
.jm-card.is-edu-no {
  opacity: 0.56;
  filter: grayscale(0.68);
}
.jm-card.is-edu-no:hover {
  opacity: 0.86;
}

.jm-card__top {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
}

/* 三阶匹配分环：<θ 琥珀，≥θ 品牌青，isHigh 精密 3px 外细环 */
.jm-ring {
  position: relative;
  flex-shrink: 0;
  width: 56px;
  height: 56px;
  border-radius: 50%;
  --tone: var(--gap);
}
.jm-ring.is-over {
  --tone: var(--brand);
}
.jm-ring.is-high {
  --tone: var(--ok);
  box-shadow:
    0 0 0 2px var(--surface-2, var(--bg-2)),
    0 0 0 3px color-mix(in srgb, var(--brand) 48%, transparent);
}
.jm-ring__track {
  fill: none;
  stroke: var(--line);
  stroke-width: 5;
}
.jm-ring__bar {
  fill: none;
  stroke: var(--tone);
  stroke-width: 5;
  stroke-linecap: round;
  transition: stroke-dasharray var(--dur-3) var(--ease);
}
.jm-ring.is-high .jm-ring__bar {
  stroke-width: 5.2;
}
.jm-ring__num {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
}
.jm-ring__num small {
  font-size: 10px;
  color: var(--text-3);
}

.jm-card__main {
  min-width: 0;
  flex: 1;
}
.jm-card__title {
  margin: 0;
  overflow: hidden;
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jm-card__sub {
  margin: 2px 0 0;
  overflow: hidden;
  font-size: var(--fs-12);
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jm-card__salary {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
  flex-shrink: 0;
  width: 120px;
}
.jm-card__salary b {
  font-size: var(--fs-16);
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.jm-card__salary :deep(.spb) {
  width: 100%;
}

.jm-card__flags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.flag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11px;
  font-weight: 500;
  line-height: 1;
  color: var(--text-2);
  white-space: nowrap;
}
.flag.is-high {
  font-weight: 600;
  color: var(--text-1);
  border-color: color-mix(in srgb, var(--brand) 38%, transparent);
  background: color-mix(in srgb, var(--brand) 12%, transparent);
}
.flag.is-ok {
  color: var(--ok);
  border-color: color-mix(in srgb, var(--ok) 34%, transparent);
  background: color-mix(in srgb, var(--ok) 10%, transparent);
}
.flag.is-brand {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 34%, transparent);
  background: color-mix(in srgb, var(--brand) 10%, transparent);
}
.flag.is-gap {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 34%, transparent);
  background: color-mix(in srgb, var(--gap) 10%, transparent);
}
.flag.is-risk {
  color: var(--risk);
  border-color: color-mix(in srgb, var(--risk) 34%, transparent);
  background: color-mix(in srgb, var(--risk) 10%, transparent);
}
.flag.is-muted {
  color: var(--text-3);
}

.jm-card__skills {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px 12px;
}
.jm-bar {
  display: flex;
  gap: 3px;
  height: 8px;
  border-radius: 4px;
}
.jm-bar.is-empty {
  background: var(--surface-sunken);
}
.jm-bar i {
  flex: 1;
  min-width: 4px;
  border-radius: 3px;
}
.jm-bar i.is-have {
  background: var(--ok);
}
.jm-bar i.is-miss-req {
  background: var(--gap);
}
.jm-bar i.is-miss-pref {
  border: 1px solid color-mix(in srgb, var(--gap) 45%, transparent);
  background: repeating-linear-gradient(
    135deg,
    color-mix(in srgb, var(--gap) 74%, transparent) 0 3px,
    color-mix(in srgb, var(--gap) 16%, transparent) 3px 6px
  );
}
.jm-card__legend {
  display: flex;
  gap: 10px;
  font-size: 11px;
  white-space: nowrap;
}
.jm-card__legend .is-have {
  color: var(--ok);
}
.jm-card__legend .is-miss {
  color: var(--gap);
}
.jm-card__chips {
  grid-column: 1 / -1;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.jm-chip-more {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11px;
  font-weight: 500;
  line-height: 1;
  color: var(--text-3);
  white-space: nowrap;
}

/* 底部操作栏：对齐卡底，隔离卡片点击 */
.jm-card__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
.jm-card__date {
  min-width: 0;
  overflow: hidden;
  font-size: 11px;
  color: var(--text-3);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.jm-card__actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.jm-act {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 26px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.jm-act:hover:not(:disabled) {
  color: var(--text-1);
  border-color: var(--line-strong);
  background: var(--surface-hover);
}
.jm-act:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.jm-act.is-bookmarked {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 52%, transparent);
  background: color-mix(in srgb, var(--gap) 14%, var(--surface-sunken));
}
.jm-act.is-bookmarked:hover:not(:disabled) {
  color: var(--gap);
  border-color: color-mix(in srgb, var(--gap) 72%, transparent);
  background: color-mix(in srgb, var(--gap) 20%, var(--surface-sunken));
}
.jm-act.is-compared {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 62%, transparent);
  background: color-mix(in srgb, var(--brand) 14%, var(--surface-sunken));
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--brand) 26%, transparent);
}
.jm-act.is-compared:hover:not(:disabled) {
  color: var(--brand);
  border-color: var(--brand);
  background: color-mix(in srgb, var(--brand) 20%, var(--surface-sunken));
}

@media (max-width: 560px) {
  .jm-card__top {
    flex-wrap: wrap;
  }
  .jm-card__salary {
    width: 100%;
    flex-direction: row;
    align-items: center;
    justify-content: space-between;
  }
  .jm-card__salary :deep(.spb) {
    width: 50%;
  }
  .jm-card__foot {
    flex-wrap: wrap;
  }
}
</style>
