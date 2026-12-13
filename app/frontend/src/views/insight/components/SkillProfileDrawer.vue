<script setup lang="ts">
/**
 * 技能画像抽屉（/api/market/skills/{skillId}）：渗透率、必备占比、薪资中位数与溢价、应届友好率、
 * 门槛分布（必备 vs 加分）、Top 类别 / 城市 / 共现技能；底部「查看要求该技能的岗位」进入岗位列表钻取。
 * Props：show（v-model）、skillId
 * 事件：openJobs(skillId, name)、openSkill(skillId)（点共现技能切换画像）
 */
import { computed, ref, watch } from 'vue';
import { NButton, NDrawer, NDrawerContent, NTooltip } from 'naive-ui';
import { ArrowUpRight, BriefcaseBusiness, Info, RotateCw, Sparkles } from 'lucide-vue-next';
import EmptyState from '@/components/common/EmptyState.vue';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import SkillChip from '@/components/common/SkillChip.vue';
import { getSkillProfile } from '@/api/market';
import { ApiError } from '@/api/http';
import type { SkillProfile } from '@/api/types';
import { useDimsStore } from '@/stores/dims';
import { colorOfL1 } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';
import { categoryColor, groupColor, groupName } from '../shared';

const props = defineProps<{ show: boolean; skillId: string | null }>();
const emit = defineEmits<{ 'update:show': [boolean]; openJobs: [skillId: string, name: string]; openSkill: [skillId: string] }>();

const dims = useDimsStore();
const profile = ref<SkillProfile | null>(null);
const loading = ref(false);
const error = ref('');
const notFound = ref(false);
let seq = 0;

async function load() {
  const id = props.skillId;
  if (!id) return;
  const my = ++seq;
  loading.value = true;
  error.value = '';
  notFound.value = false;
  try {
    const res = await getSkillProfile(id);
    if (my === seq) profile.value = res;
  } catch (e) {
    if (my !== seq) return;
    profile.value = null;
    if (e instanceof ApiError && e.status === 404) notFound.value = true;
    else error.value = e instanceof Error ? e.message : String(e);
  } finally {
    if (my === seq) loading.value = false;
  }
}

watch(
  () => [props.show, props.skillId] as const,
  ([show, id]) => {
    if (show) {
      void dims.loadDims().catch(() => undefined);
      void dims.loadSkills().catch(() => undefined);
    }
    if (show && id && id !== profile.value?.skillId) void load();
  },
  { immediate: true },
);

const p = computed(() => profile.value);
const dictSkill = computed(() => (props.skillId ? dims.skillById.get(props.skillId) : undefined));
const effectiveL1 = computed(() => p.value?.categoryL1 ?? dictSkill.value?.categoryL1 ?? null);
const l1Color = computed(() => colorOfL1(effectiveL1.value));
const dictName = computed(() => dictSkill.value?.skillName);

const metrics = computed(() => {
  const s = p.value;
  if (!s) return [];
  return [
    {
      label: '需求渗透率',
      value: formatPercent(s.penAll),
      tone: 'brand',
      hint: '全国要求该技能的岗位数 ÷ 有技能标签的岗位数',
    },
    {
      label: '必备占比',
      value: formatPercent(s.reqRatio),
      tone: '',
      hint: '要求该技能的岗位中，把它列为「必备」的比例（区分门槛与加分）',
    },
    {
      label: '薪资中位数',
      value: formatSalary(s.salaryMedianWith),
      tone: 'brand',
      hint: '要求该技能、且有薪资的岗位的月薪中位数',
    },
    {
      label: '薪资溢价',
      value: s.premAll == null ? '样本不足' : formatSignedPercent(s.premAll),
      tone: s.premAll == null ? 'muted' : s.premAll >= 0 ? 'ok' : 'risk',
      hint: 'median(薪资｜要求该技能) ÷ median(薪资｜不要求) − 1；两侧样本都 ≥ 30 才计算',
    },
    {
      label: '应届友好率',
      value: formatPercent(s.freshRatio),
      tone: '',
      hint: '要求该技能的岗位中标注应届可投的比例',
    },
    {
      label: '关联岗位数',
      value: formatNumber(s.jobCnt),
      tone: '',
      hint: '要求该技能的去重岗位数',
    },
  ];
});

const reqShare = computed(() => {
  const r = p.value?.reqRatio;
  if (r == null || !Number.isFinite(r)) return null;
  return Math.min(Math.max(r, 0), 1);
});

const topCats = computed(() => (Array.isArray(p.value?.topCategories) ? p.value!.topCategories! : []));
const topCities = computed(() => (Array.isArray(p.value?.topCities) ? p.value!.topCities! : []));
const topCo = computed(() => (Array.isArray(p.value?.topCooccur) ? p.value!.topCooccur! : []));
const maxCatPen = computed(() => Math.max(...topCats.value.map((c) => c.pen ?? 0), 0.01));
const maxCityCnt = computed(() => Math.max(...topCities.value.map((c) => c.cnt), 1));
const maxCoLift = computed(() => Math.max(...topCo.value.map((c) => c.lift ?? 0), 1));
const maxCoPair = computed(() => Math.max(...topCo.value.map((c) => c.pair ?? 0), 1));

const padRank = (n: number) => String(n).padStart(2, '0');
const coL1 = (id: string) => dims.skillById.get(id)?.categoryL1 ?? null;
const coColor = (id: string) => colorOfL1(coL1(id));
function coWidth(c: { lift?: number; pair?: number }): string {
  if (c.lift != null && Number.isFinite(c.lift)) {
    return `${Math.max(Math.min((c.lift / maxCoLift.value) * 100, 100), 10)}%`;
  }
  if (c.pair != null && Number.isFinite(c.pair)) {
    return `${Math.max(Math.min((c.pair / maxCoPair.value) * 100, 100), 10)}%`;
  }
  return '45%';
}

function openJobs() {
  if (props.skillId) emit('openJobs', props.skillId, p.value?.skillName ?? dictName.value ?? props.skillId);
}
</script>

<template>
  <n-drawer :show="show" width="min(488px, 95vw)" placement="right" @update:show="emit('update:show', $event)">
    <n-drawer-content closable :native-scrollbar="false" body-content-style="padding: 16px 22px 22px">
      <template #header>
        <div class="skill-hero" :style="{ '--c': l1Color }">
          <span class="skill-hero__glow" aria-hidden="true" />
          <div class="skill-hero__eyebrow-row">
            <span class="skill-hero__pill">
              <i class="skill-hero__dot" aria-hidden="true" />
              <span class="eyebrow">SKILL PROFILE · 技能画像</span>
            </span>
            <span v-if="skillId" class="skill-hero__id">{{ skillId }}</span>
          </div>
          <h3 class="skill-title">{{ p?.skillName ?? dictName ?? skillId }}</h3>
          <div v-if="p" class="profile__tags">
            <span class="l1-badge">
              <i aria-hidden="true" />
              {{ p.categoryL1Cn || dims.l1Name(p.categoryL1) }}
            </span>
            <span
              v-if="p.emergingGroup && p.emergingGroup !== 'none'"
              class="tag is-emerging"
              :style="{ '--c': groupColor(p.emergingGroup) }"
            >
              <Sparkles :size="12" />
              AI 新兴 · {{ groupName(p.emergingGroup) }}
            </span>
            <span v-if="p.learnCost" class="tag is-cost" :title="`学习投入难度 ${p.learnCost} / 5`">
              学习成本
              <span class="cost-pips" aria-hidden="true">
                <i v-for="lv in 5" :key="lv" :class="{ 'is-on': lv <= (p.learnCost ?? 0) }" />
              </span>
              <b class="num">{{ p.learnCost }}/5</b>
            </span>
          </div>
        </div>
      </template>

      <div v-if="loading && !p" class="flex flex-col gap-3">
        <SkeletonBlock height="28px" width="60%" />
        <SkeletonBlock height="176px" radius="var(--radius-ctl)" />
        <SkeletonBlock height="210px" radius="var(--radius-ctl)" />
      </div>
      <EmptyState v-else-if="notFound" compact title="该技能暂无市场画像" description="字典中有这个技能，但本批数据里没有足够岗位计算画像" />
      <EmptyState v-else-if="error" compact title="技能画像加载失败" :description="error">
        <n-button size="small" secondary @click="load">
          <template #icon><RotateCw :size="14" /></template>
          重试
        </n-button>
      </EmptyState>
      <div v-else-if="p" class="profile" :class="{ 'is-loading': loading }" :style="{ '--c': l1Color }">
        <div class="metrics">
          <div v-for="m in metrics" :key="m.label" class="metric" :data-tone="m.tone || undefined">
            <span class="metric__label">
              <span class="truncate">{{ m.label }}</span>
              <n-tooltip placement="top" :style="{ maxWidth: '260px' }">
                <template #trigger>
                  <button type="button" class="metric__info" :aria-label="`${m.label}口径说明`">
                    <Info :size="12" />
                  </button>
                </template>
                {{ m.hint }}
              </n-tooltip>
            </span>
            <b class="metric__value num" :data-tone="m.tone || undefined">{{ m.value }}</b>
            <span class="metric__line" aria-hidden="true" />
          </div>
        </div>

        <section v-if="reqShare != null" class="level-card">
          <div class="level-card__head">
            <span class="level-card__title">岗位要求层级构成</span>
            <span class="level-card__legend num">
              <span class="is-req"><i></i>必备门槛 {{ formatPercent(reqShare, 0) }}</span>
              <span class="is-pref"><i></i>加分优先 {{ formatPercent(1 - reqShare, 0) }}</span>
            </span>
          </div>
          <div class="level-card__bar" role="img" :aria-label="`必备占比 ${formatPercent(reqShare, 0)}，加分占比 ${formatPercent(1 - reqShare, 0)}`">
            <span class="level-card__req" :style="{ width: `${reqShare * 100}%` }" />
            <span class="level-card__pref" :style="{ width: `${(1 - reqShare) * 100}%` }" />
          </div>
        </section>

        <section v-if="topCats.length" class="block">
          <div class="block__head">
            <h4>主要岗位类别 <small>类别内渗透率</small></h4>
            <span class="block__meta num">TOP {{ topCats.length }}</span>
          </div>
          <ul class="bars">
            <li v-for="(c, idx) in topCats" :key="c.code" class="bars__row" :style="{ '--c': categoryColor(c.code) }">
              <span class="bars__rank num" :class="{ 'is-top': idx < 3 }">{{ padRank(idx + 1) }}</span>
              <span class="bars__name" :title="c.name">{{ c.name }}</span>
              <span class="bars__track">
                <b :style="{ width: `${Math.max((Math.min(c.pen, 1) / maxCatPen) * 100, 6)}%` }" />
              </span>
              <span class="bars__val num">
                {{ formatPercent(c.pen, 0) }}<em>· {{ formatNumber(c.cnt) }}</em>
              </span>
            </li>
          </ul>
        </section>

        <section v-if="topCities.length" class="block">
          <div class="block__head">
            <h4>主要城市分布 <small>需求岗位数</small></h4>
            <span class="block__meta num">TOP {{ topCities.length }}</span>
          </div>
          <ul class="bars">
            <li v-for="(c, idx) in topCities" :key="c.city" class="bars__row is-city" :style="{ '--c': l1Color }">
              <span class="bars__rank num" :class="{ 'is-top': idx < 3 }">{{ padRank(idx + 1) }}</span>
              <span class="bars__name" :title="c.city">{{ c.city }}</span>
              <span class="bars__track">
                <b :style="{ width: `${Math.max((c.cnt / maxCityCnt) * 100, 6)}%` }" />
              </span>
              <span class="bars__val num">{{ formatNumber(c.cnt) }}</span>
            </li>
          </ul>
        </section>

        <section v-if="topCo.length" class="block">
          <div class="block__head">
            <h4>常一起出现 <small>lift = 实际共现 ÷ 独立期望，点击切换画像</small></h4>
            <span class="block__meta num">共现绑定</span>
          </div>
          <div class="co-list">
            <button
              v-for="(c, idx) in topCo"
              :key="c.id"
              type="button"
              class="co-row"
              :style="{ '--c': coColor(c.id) }"
              :title="`点击切换查看「${c.name}」的技能画像`"
              @click="emit('openSkill', c.id)"
            >
              <span class="bars__rank num" :class="{ 'is-top': idx < 3 }">{{ padRank(idx + 1) }}</span>
              <span class="co-row__chip">
                <SkillChip :name="c.name" :l1="coL1(c.id)" size="sm" />
              </span>
              <span class="bars__track">
                <b :style="{ width: coWidth(c) }" />
              </span>
              <span class="co-row__meta num">
                <strong v-if="c.lift != null" class="co-row__lift">×{{ c.lift.toFixed(1) }}</strong>
                <em v-if="c.pair != null" class="co-row__pair">{{ formatNumber(c.pair) }}岗</em>
                <ArrowUpRight :size="13" class="co-row__arrow" aria-hidden="true" />
              </span>
            </button>
          </div>
        </section>
      </div>

      <template #footer>
        <n-button type="primary" block class="jobs-cta" :disabled="!skillId" @click="openJobs">
          <template #icon><BriefcaseBusiness :size="16" /></template>
          查看要求该技能的{{ p?.jobCnt ? ` ${formatNumber(p.jobCnt)} 个` : '' }}岗位
        </n-button>
      </template>
    </n-drawer-content>
  </n-drawer>
</template>

<style scoped>
/* ---------- 头部全息背光区 ---------- */
.skill-hero {
  --c: var(--brand);
  position: relative;
  min-width: 0;
  padding: 2px 0 4px;
}
.skill-hero__glow {
  position: absolute;
  inset: -20px -26px -18px -26px;
  background:
    radial-gradient(85% 130% at 8% 0%, color-mix(in srgb, var(--c) 26%, transparent), transparent 68%),
    radial-gradient(65% 100% at 92% 0%, rgba(124, 140, 255, 0.14), transparent 72%);
  pointer-events: none;
  z-index: 0;
}
.skill-hero > *:not(.skill-hero__glow) {
  position: relative;
  z-index: 1;
}
.skill-hero__eyebrow-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.skill-hero__pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 9px 2px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--c) 38%, transparent);
  background: color-mix(in srgb, var(--c) 11%, rgba(6, 10, 20, 0.5));
}
.skill-hero__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 8px var(--c);
}
.skill-hero__id {
  padding: 1px 7px;
  border-radius: 6px;
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--text-3);
  background: rgba(5, 9, 19, 0.55);
  border: 1px solid rgba(130, 175, 255, 0.16);
}
.skill-title {
  margin: 0;
  font-size: var(--fs-28);
  font-weight: 800;
  line-height: 36px;
  letter-spacing: 0.01em;
  color: var(--text-1);
  text-shadow: 0 0 26px color-mix(in srgb, var(--c) 58%, transparent);
  word-break: break-word;
}
.profile__tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 7px;
  margin-top: 10px;
}
.l1-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: var(--fs-12);
  font-weight: 600;
  color: var(--text-1);
  background: color-mix(in srgb, var(--c) 18%, rgba(10, 16, 32, 0.72));
  border: 1px solid color-mix(in srgb, var(--c) 52%, transparent);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.14),
    0 0 14px color-mix(in srgb, var(--c) 28%, transparent);
}
.l1-badge i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--c);
  box-shadow: 0 0 8px var(--c);
}
.tag {
  --c: var(--text-2);
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: var(--fs-12);
  font-weight: 500;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 13%, rgba(8, 14, 28, 0.65));
  border: 1px solid color-mix(in srgb, var(--c) 36%, transparent);
}
.tag.is-emerging {
  font-weight: 600;
  box-shadow: 0 0 14px color-mix(in srgb, var(--c) 26%, transparent);
}
.tag.is-cost {
  color: var(--text-2);
  background: rgba(8, 14, 28, 0.68);
  border-color: rgba(130, 175, 255, 0.22);
}
.tag.is-cost b {
  font-weight: 600;
  color: var(--text-1);
}
.cost-pips {
  display: inline-flex;
  align-items: center;
  gap: 2.5px;
  margin: 0 1px;
}
.cost-pips i {
  width: 4px;
  height: 9px;
  border-radius: 2px;
  background: rgba(130, 175, 255, 0.2);
}
.cost-pips i.is-on {
  background: var(--gap);
  box-shadow: 0 0 6px rgba(255, 181, 71, 0.55);
}

/* ---------- 主体容器 ---------- */
.profile {
  --c: var(--brand);
  display: flex;
  flex-direction: column;
  gap: 16px;
  transition: opacity var(--dur-2) var(--ease);
}
.profile.is-loading {
  opacity: 0.5;
}

/* ---------- 玻璃指标砖 (KPI Glass Tiles) ---------- */
.metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
@media (max-width: 430px) {
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.metric {
  --m-c: rgba(130, 175, 255, 0.45);
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 6px;
  padding: 11px 12px 10px;
  border-radius: var(--radius-ctl);
  border: 1px solid rgba(130, 175, 255, 0.18);
  background:
    radial-gradient(120% 100% at 0% 0%, color-mix(in srgb, var(--m-c) 10%, transparent), transparent 65%),
    linear-gradient(180deg, rgba(17, 29, 54, 0.82), rgba(9, 16, 31, 0.86));
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.09);
  overflow: hidden;
  transition:
    border-color var(--dur-1) var(--ease),
    transform var(--dur-1) var(--ease);
}
.metric:hover {
  transform: translateY(-1px);
  border-color: color-mix(in srgb, var(--m-c) 62%, transparent);
}
.metric[data-tone='brand'] {
  --m-c: var(--brand);
}
.metric[data-tone='ok'] {
  --m-c: var(--ok);
  border-color: rgba(61, 220, 151, 0.32);
}
.metric[data-tone='risk'] {
  --m-c: var(--risk);
  border-color: rgba(255, 93, 115, 0.3);
}
.metric__label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  min-width: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.metric__info {
  display: inline-grid;
  place-items: center;
  flex-shrink: 0;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-3);
  cursor: help;
  transition: color var(--dur-1) var(--ease);
}
.metric__info:hover {
  color: var(--brand);
}
.metric__value {
  font-family: var(--font-num-cond);
  font-size: 24px;
  font-weight: 700;
  letter-spacing: 0.02em;
  line-height: 28px;
  color: var(--text-1);
  text-shadow: 0 0 18px rgba(45, 212, 230, 0.2);
}
.metric__value[data-tone='brand'] {
  text-shadow: 0 0 20px rgba(45, 212, 230, 0.38);
}
.metric__value[data-tone='ok'] {
  color: var(--ok);
  text-shadow: 0 0 20px rgba(61, 220, 151, 0.42);
}
.metric__value[data-tone='risk'] {
  color: var(--risk);
  text-shadow: 0 0 18px rgba(255, 93, 115, 0.36);
}
.metric__value[data-tone='muted'] {
  font-family: var(--font-sans);
  font-size: var(--fs-14);
  font-weight: 500;
  color: var(--text-3);
  text-shadow: none;
}
.metric__line {
  height: 2px;
  width: 44%;
  border-radius: 999px;
  background: linear-gradient(90deg, var(--m-c), transparent);
  opacity: 0.75;
  transition: width var(--dur-2) var(--ease);
}
.metric:hover .metric__line {
  width: 84%;
}

/* ---------- 必备 vs 加分 门槛分布条 ---------- */
.level-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 11px 14px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid rgba(130, 175, 255, 0.16);
  background: rgba(8, 14, 28, 0.62);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.06);
}
.level-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
  font-size: var(--fs-12);
}
.level-card__title {
  font-weight: 600;
  color: var(--text-2);
}
.level-card__legend {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  color: var(--text-2);
}
.level-card__legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.level-card__legend i {
  width: 7px;
  height: 7px;
  border-radius: 2px;
}
.level-card__legend .is-req {
  color: var(--text-1);
  font-weight: 600;
}
.level-card__legend .is-req i {
  background: var(--c);
  box-shadow: 0 0 8px var(--c);
}
.level-card__legend .is-pref {
  color: var(--text-3);
}
.level-card__legend .is-pref i {
  background: rgba(124, 140, 255, 0.55);
}
.level-card__bar {
  display: flex;
  gap: 3px;
  height: 7px;
  border-radius: 999px;
  overflow: hidden;
  background: rgba(5, 9, 19, 0.72);
}
.level-card__req {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, color-mix(in srgb, var(--c) 45%, transparent), var(--c));
  box-shadow: 0 0 10px color-mix(in srgb, var(--c) 45%, transparent);
  transition: width var(--dur-2) var(--ease);
}
.level-card__pref {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, rgba(124, 140, 255, 0.25), rgba(124, 140, 255, 0.55));
  transition: width var(--dur-2) var(--ease);
}

/* ---------- 分布区块与全息能量条 ---------- */
.block {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 13px 14px 14px;
  border-radius: 12px;
  border: 1px solid rgba(130, 175, 255, 0.15);
  background:
    radial-gradient(120% 90% at 0% 0%, rgba(45, 212, 230, 0.04), transparent 60%),
    rgba(11, 19, 36, 0.64);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.06);
}
.block__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.block h4 {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.block h4 small {
  margin-left: 6px;
  font-size: var(--fs-12);
  font-weight: 400;
  color: var(--text-3);
}
.block__meta {
  flex-shrink: 0;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--text-3);
}

.bars {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.bars__row {
  --c: var(--brand);
  display: grid;
  grid-template-columns: 24px 102px minmax(0, 1fr) 92px;
  align-items: center;
  gap: 8px;
  padding: 4px 6px;
  border-radius: 8px;
  font-size: var(--fs-12);
  transition: background var(--dur-1) var(--ease);
}
.bars__row.is-city {
  grid-template-columns: 24px 76px minmax(0, 1fr) 68px;
}
.bars__row:hover {
  background: rgba(28, 44, 78, 0.48);
}

.bars__rank {
  display: grid;
  place-items: center;
  width: 22px;
  height: 20px;
  border-radius: 5px;
  font-size: 11px;
  font-weight: 700;
  color: var(--text-3);
  background: rgba(5, 9, 19, 0.55);
  border: 1px solid rgba(130, 175, 255, 0.14);
}
.bars__rank.is-top {
  color: var(--c);
  background: color-mix(in srgb, var(--c) 14%, rgba(5, 9, 19, 0.6));
  border-color: color-mix(in srgb, var(--c) 42%, transparent);
}

.bars__name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-2);
  font-weight: 500;
}
.bars__row:hover .bars__name {
  color: var(--text-1);
}

.bars__track {
  position: relative;
  height: 7px;
  border-radius: 999px;
  background: rgba(5, 9, 19, 0.72);
  box-shadow: inset 0 1px 2px rgba(0, 0, 0, 0.45);
  overflow: hidden;
}
.bars__track b {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, color-mix(in srgb, var(--c) 40%, transparent), var(--c));
  box-shadow: 0 0 10px color-mix(in srgb, var(--c) 42%, transparent);
  transition: width var(--dur-2) var(--ease);
}

.bars__val {
  text-align: right;
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
}
.bars__val em {
  margin-left: 4px;
  font-weight: 400;
  font-style: normal;
  color: var(--text-3);
}

/* ---------- 共现技能交互行 (Clickable Co-occurring Skill Rows) ---------- */
.co-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.co-row {
  --c: var(--brand);
  display: grid;
  grid-template-columns: 24px minmax(88px, 122px) minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 5px 8px 5px 6px;
  border-radius: 9px;
  border: 1px solid rgba(130, 175, 255, 0.12);
  background: rgba(7, 13, 26, 0.46);
  color: var(--text-1);
  text-align: left;
  cursor: pointer;
  transition:
    transform var(--dur-1) var(--ease),
    background var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.co-row:hover {
  transform: translateX(2px);
  border-color: color-mix(in srgb, var(--c) 52%, transparent);
  background:
    radial-gradient(100% 120% at 0% 50%, color-mix(in srgb, var(--c) 14%, transparent), transparent 70%),
    rgba(24, 38, 68, 0.78);
  box-shadow: 0 0 16px -4px color-mix(in srgb, var(--c) 32%, transparent);
}
.co-row:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 1px;
}
.co-row__chip {
  min-width: 0;
  display: flex;
}
.co-row__meta {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  font-size: var(--fs-12);
  white-space: nowrap;
}
.co-row__lift {
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  color: var(--ok);
  background: rgba(61, 220, 151, 0.12);
  border: 1px solid rgba(61, 220, 151, 0.28);
}
.co-row__pair {
  font-style: normal;
  font-size: 11px;
  color: var(--text-3);
}
.co-row__arrow {
  color: var(--text-3);
  opacity: 0.6;
  transition:
    color var(--dur-1) var(--ease),
    opacity var(--dur-1) var(--ease),
    transform var(--dur-1) var(--ease);
}
.co-row:hover .co-row__arrow {
  color: var(--c);
  opacity: 1;
  transform: translate(1px, -1px);
}

.jobs-cta {
  height: 40px;
  font-weight: 600;
  letter-spacing: 0.02em;
  box-shadow: 0 0 22px rgba(45, 212, 230, 0.25);
}
</style>
