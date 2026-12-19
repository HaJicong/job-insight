<script setup lang="ts">
/**
 * F4 黄金技术栈组合推荐（GoldenStacksPanel）：
 * 基于 Louvain 技能共现社区 × Lift 提升度，推荐目标赛道下高协同、高溢价的技术栈组合，
 * 清晰标注已掌握与待补齐技能及共现锚点，并支持一键带入 What-If 模拟器试算。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { NButton } from 'naive-ui';
import { useDebounceFn } from '@vueuse/core';
import { AlertTriangle, Check, Layers, Play, Plus, Sparkles } from 'lucide-vue-next';
import { ApiError } from '@/api/http';
import type { GoldenStackItem, GoldenStackMissingSkill, GoldenStacksRes, ProfileSkill, RegionScope } from '@/api/types';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import { regionLabel } from '@/components/job/labels';
import { useCareerStore } from '@/stores/career';
import { formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';

const props = withDefaults(
  defineProps<{
    category: string;
    regionScope: RegionScope;
    educationLevel: string;
    theta?: number;
    skills?: ProfileSkill[];
    ready: boolean;
    compact?: boolean;
  }>(),
  { theta: undefined, skills: undefined, compact: false },
);

const emit = defineEmits<{
  simulateStack: [skillIds: string[]];
}>();

const career = useCareerStore();

const loading = ref(false);
const errorMsg = ref('');
const v04Unavailable = ref(false);
const data = ref<GoldenStacksRes | null>(null);

let seq = 0;
let lastKey = '';

function isV04Unavailable(err: unknown): boolean {
  if (err instanceof ApiError) return err.status === 404 || err.status === 503;
  if (err && typeof err === 'object' && 'status' in err) {
    const st = (err as { status?: unknown }).status;
    return st === 404 || st === 503;
  }
  return false;
}

const requestKey = computed(() =>
  JSON.stringify({
    c: props.category,
    r: props.regionScope,
    e: props.educationLevel,
    t: props.theta ?? null,
    s: (props.skills ?? []).map((x) => `${x.skillId}:${x.level}`).sort(),
  }),
);

async function load(force = false) {
  if (!props.ready) {
    seq += 1;
    loading.value = false;
    data.value = null;
    errorMsg.value = '';
    v04Unavailable.value = false;
    lastKey = '';
    return;
  }
  const key = requestKey.value;
  if (!force && key === lastKey && data.value) {
    if (loading.value) {
      seq += 1;
      loading.value = false;
    }
    return;
  }

  const my = ++seq;
  loading.value = true;
  errorMsg.value = '';
  v04Unavailable.value = false;

  try {
    const res = await career.fetchGoldenStacksCached(
      {
        category: props.category,
        regionScope: props.regionScope,
        educationLevel: props.educationLevel,
        theta: props.theta,
        skills: props.skills,
      },
      force,
    );
    if (my !== seq) return;
    data.value = res;
    lastKey = key;
  } catch (err) {
    if (my !== seq) return;
    if (isV04Unavailable(err)) {
      v04Unavailable.value = true;
    } else {
      errorMsg.value = err instanceof Error ? err.message : '黄金技术栈加载失败';
    }
  } finally {
    if (my === seq) loading.value = false;
  }
}

const debouncedLoad = useDebounceFn(() => void load(), 300);

watch([() => props.ready, requestKey], ([isReady]) => {
  if (!isReady) {
    seq += 1;
    loading.value = false;
    data.value = null;
    lastKey = '';
    return;
  }
  void debouncedLoad();
});

onMounted(() => {
  if (props.ready) void load();
});

const stacks = computed<GoldenStackItem[]>(() => (data.value?.stacks ?? []).slice(0, 4));

function missingTooltip(m: GoldenStackMissingSkill): string {
  const parts = [`${m.skillName} · 约 ${m.hours} 学时`];
  if (m.topAnchor && m.lift != null) {
    parts.push(`与 ${m.topAnchor} 共现 Lift ${m.lift.toFixed(1)}×`);
  }
  if (m.conf != null) {
    parts.push(
      m.topAnchor
        ? `含 ${m.topAnchor} 的岗位中 ${formatPercent(m.conf, 0)} 同时要求 ${m.skillName}`
        : `条件置信度 ${formatPercent(m.conf, 0)}`,
    );
  }
  if (m.pairCnt != null) parts.push(`共现 ${formatNumber(m.pairCnt)} 岗`);
  return parts.join(' · ');
}
</script>

<template>
  <div class="gs" :class="{ 'is-compact': compact }">
    <div v-if="!ready" class="gs__empty-box">
      <EmptyState
        :compact="compact"
        :icon="Layers"
        title="完善档案后查看黄金技术栈"
        description="基于 Louvain 技能社区与共现 Lift，发现目标赛道的高溢价组合技术栈。"
      />
    </div>

    <div v-else-if="v04Unavailable" class="gs__empty-box">
      <EmptyState :compact="compact" :icon="Layers" title="黄金技术栈暂不可用" description="该分析能力需后端 v0.4 接口就绪" />
    </div>

    <div v-else-if="errorMsg" class="gs__empty-box">
      <EmptyState :compact="compact" :icon="AlertTriangle" title="黄金技术栈加载失败" :description="errorMsg">
        <n-button size="small" @click="load(true)">重试</n-button>
      </EmptyState>
    </div>

    <template v-else>
      <div v-if="loading && !data" class="gs__grid">
        <SkeletonBlock v-for="n in (compact ? 2 : 4)" :key="n" :height="compact ? 176 : 210" radius="var(--radius-card)" />
      </div>

      <div v-else-if="!stacks.length" class="gs__empty-box">
        <EmptyState
          :compact="compact"
          :icon="Layers"
          title="当前赛道暂无显著共现技术栈"
          description="可切换目标岗位类别或放宽地区档查看技能社区组合建议。"
        />
      </div>

      <div v-else class="gs__wrap" :class="{ 'is-busy': loading }">
        <div v-if="!compact && data" class="gs__meta">
          <span>
            <Layers :size="13" />
            <span>
              <b>{{ data.categoryCn }}</b> · {{ regionLabel(data.regionScopeUsed ?? props.regionScope)
              }}<template v-if="data.regionFallback">（地区样本不足，已回退全国统计）</template
              ><template v-if="data.fallback"> · 全品类社区回退</template>
            </span>
          </span>
          <span class="gs__meta-hint">基于 Louvain 社区聚类 × 关联规则 Lift，展示前 {{ stacks.length }} 组高协同技术栈</span>
        </div>

        <div v-else-if="compact && data && (data.regionFallback || data.fallback)" class="gs__fallback-note">
          <AlertTriangle :size="12" />
          <span>
            <template v-if="data.regionFallback"
              >{{ regionLabel(data.regionScopeUsed ?? props.regionScope) }}（地区样本不足，已回退全国统计）</template
            ><template v-if="data.regionFallback && data.fallback"> · </template
            ><template v-if="data.fallback">全品类社区回退</template>
          </span>
        </div>

        <div class="gs__grid">
          <article v-for="s in stacks" :key="s.communityId" class="gs-card">
            <header class="gs-card__head">
              <div class="gs-card__title-block">
                <div class="gs-card__title-row">
                  <h4 class="gs-card__title">{{ s.communityLabel }}</h4>
                  <span v-if="s.bundlePremium != null && s.bundlePremium > 0" class="gs-card__prem num">
                    <Sparkles :size="11" />{{ formatSignedPercent(s.bundlePremium, 0) }} 组合溢价
                  </span>
                </div>
                <span class="gs-card__jobs num">覆盖 {{ formatNumber(s.stackJobCnt) }} 个相关岗位</span>
              </div>

              <div
                class="gs-card__salary"
                :title="s.singleMedianSalary != null ? `仅命中 1 项核心技能的互斥岗位中位月薪 ${formatSalary(s.singleMedianSalary)}` : undefined"
              >
                <strong class="num-cond">{{ formatSalary(s.stackMedianSalary) }}</strong>
                <small>组合中位月薪</small>
              </div>
            </header>

            <!-- 完成度进度条 -->
            <div class="gs-card__prog">
              <div class="gs-card__prog-head">
                <span>技术栈完成度</span>
                <b class="num">{{ formatPercent(s.completion, 0) }}</b>
              </div>
              <div class="gs-card__bar" role="progressbar" :aria-valuenow="Math.round(s.completion * 100)" aria-valuemin="0" aria-valuemax="100">
                <i :style="{ width: `${Math.max(0, Math.min(100, s.completion * 100))}%` }" />
              </div>
            </div>

            <!-- 已掌握技能 -->
            <div class="gs-card__group">
              <span class="gs-card__group-label num">已掌握（{{ s.ownedSkills.length }}）</span>
              <div v-if="s.ownedSkills.length" class="gs-card__chips">
                <SkillChip
                  v-for="sk in s.ownedSkills"
                  :key="sk.skillId"
                  :name="sk.skillName"
                  :l1="sk.categoryL1"
                  status="have"
                  size="sm"
                />
              </div>
              <span v-else class="gs-card__none">暂未掌握该技术栈核心技能</span>
            </div>

            <!-- 待补齐技能（带共现 Lift 锚点） -->
            <div class="gs-card__group">
              <span class="gs-card__group-label num">待补齐（{{ s.missingSkills.length }}）</span>
              <div v-if="s.missingSkills.length" class="gs-card__missing-list">
                <div
                  v-for="m in s.missingSkills"
                  :key="m.skillId"
                  class="gs-miss"
                  :title="missingTooltip(m)"
                >
                  <span class="gs-miss__main">
                    <Plus :size="12" :stroke-width="2.6" />
                    <b>{{ m.skillName }}</b>
                  </span>
                  <span v-if="m.topAnchor && m.lift != null" class="gs-miss__lift num">
                    与 {{ m.topAnchor }} 共现 · Lift {{ m.lift.toFixed(1) }}×
                  </span>
                  <span v-else-if="m.hours" class="gs-miss__lift num">
                    约 {{ m.hours }}h
                  </span>
                </div>
              </div>
              <span v-else class="gs-card__done"><Check :size="13" :stroke-width="2.8" />该技术栈关键技能已全部具备</span>
            </div>

            <!-- 底部指标与模拟 CTA -->
            <footer class="gs-card__foot">
              <span class="gs-card__stats num">
                补齐 <b>{{ s.missingHours }}h</b>
                <span class="sep">·</span>
                净解锁 <b class="is-ok">+{{ formatNumber(s.unlockJobs) }}</b> 岗
                <span class="sep">·</span>
                共现均值 Lift <b>{{ s.avgLift.toFixed(1) }}×</b>
              </span>

              <n-button
                size="small"
                :type="s.missingSkills.length ? 'primary' : 'default'"
                :secondary="!s.missingSkills.length"
                :disabled="!s.missingSkills.length"
                @click="emit('simulateStack', s.missingSkills.map((m) => m.skillId))"
              >
                <template #icon><Play :size="12" /></template>
                {{ s.missingSkills.length ? '一键带入模拟器试算' : '已掌握全栈' }}
              </n-button>
            </footer>
          </article>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.gs__empty-box {
  padding: 20px 24px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
}
.gs.is-compact .gs__empty-box {
  padding: 4px 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
}
.gs__wrap {
  display: flex;
  flex-direction: column;
  gap: 12px;
  transition: opacity var(--dur-2) var(--ease);
}
.gs__wrap.is-busy {
  opacity: 0.72;
}
.gs__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 12px;
  color: var(--text-2);
}
.gs__meta > span:first-child {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.gs__meta b {
  color: var(--text-1);
}
.gs__meta-hint {
  color: var(--text-3);
}
.gs__fallback-note {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 38%, var(--line));
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-sunken));
  font-size: 12px;
  line-height: 1.35;
  color: var(--text-2);
}
.gs__fallback-note svg {
  flex-shrink: 0;
  color: var(--gap);
}
.gs__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
@media (max-width: 920px) {
  .gs__grid { grid-template-columns: 1fr; }
}
.gs-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--shadow-card);
  transition:
    border-color var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease);
}
.gs.is-compact .gs-card {
  gap: 10px;
  padding: 14px 16px;
  background: var(--surface-2, var(--bg-2));
  box-shadow: none;
}
.gs-card:hover {
  border-color: var(--line-strong);
  background: var(--surface-2, var(--bg-2));
}
.gs.is-compact .gs-card:hover {
  border-color: var(--line-strong);
  background: var(--surface-hover, var(--surface-2, var(--bg-2)));
}
.gs-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.gs-card__title-block {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.gs-card__title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.gs-card__title {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 700;
  color: var(--text-1);
}
.gs-card__prem {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 46%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, var(--surface-sunken));
  font-size: 11px;
  font-weight: 600;
  color: var(--ok);
  white-space: nowrap;
}
.gs-card__jobs {
  font-size: 12px;
  color: var(--text-3);
}
.gs-card__salary {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  flex-shrink: 0;
  line-height: 1.05;
}
.gs-card__salary strong {
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--brand);
}
.gs-card__salary small {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-3);
}
.gs-card__prog {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.gs-card__prog-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  font-size: 11px;
  color: var(--text-3);
}
.gs-card__prog-head b {
  font-size: 12px;
  color: var(--text-1);
}
.gs-card__bar {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  box-shadow: inset 0 0 0 1px var(--line);
  overflow: hidden;
}
.gs-card__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--brand), var(--ok));
  transition: width var(--dur-2) var(--ease);
}
.gs-card__group {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.gs-card__group-label {
  font-size: 11px;
  font-weight: 600;
  color: var(--text-3);
}
.gs-card__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.gs-card__missing-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.gs-miss {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
  padding: 6px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  border-left: 2px solid color-mix(in srgb, var(--gap) 74%, var(--line));
  background: var(--surface-sunken);
  font-size: 12px;
  line-height: 1.3;
  cursor: help;
}
.gs-miss__main {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  color: var(--gap);
}
.gs-miss__main svg {
  flex-shrink: 0;
}
.gs-miss__main b {
  overflow: hidden;
  color: var(--text-1);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.gs-miss__lift {
  flex-shrink: 0;
  font-size: 11.5px;
  font-variant-numeric: tabular-nums;
  color: var(--text-2);
  white-space: nowrap;
}
@media (max-width: 480px) {
  .gs-miss {
    flex-wrap: wrap;
    gap: 4px 8px;
  }
}
.gs-card__none {
  font-size: 12px;
  color: var(--text-3);
}
.gs-card__done {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--ok);
}
.gs-card__foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}
.gs-card__stats {
  font-size: 12px;
  color: var(--text-2);
}
.gs-card__stats b {
  color: var(--text-1);
}
.gs-card__stats b.is-ok {
  color: var(--ok);
}
.gs-card__stats .sep {
  margin: 0 5px;
  color: var(--text-3);
}

/* ========== Obsidian Golden Stacks Overrides ========== */
html[data-theme='obsidian'] .gs-card__bar i {
  background: var(--brand);
}
</style>
