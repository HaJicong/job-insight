<script setup lang="ts">
/**
 * 技能画像抽屉（/api/market/skills/{skillId}）：渗透率、必备占比、薪资中位数与溢价、应届友好率、
 * Top 类别 / 城市 / 共现技能；底部「查看要求该技能的岗位」进入岗位列表钻取。
 * Props：show（v-model）、skillId
 * 事件：openJobs(skillId, name)、openSkill(skillId)（点共现技能切换画像）
 */
import { computed, ref, watch } from 'vue';
import { NButton, NDrawer, NDrawerContent, NTooltip } from 'naive-ui';
import { BriefcaseBusiness, Info, RotateCw } from 'lucide-vue-next';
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
    if (show && id && id !== profile.value?.skillId) void load();
  },
  { immediate: true },
);

const p = computed(() => profile.value);
const l1Color = computed(() => colorOfL1(p.value?.categoryL1));
const dictName = computed(() => (props.skillId ? dims.skillById.get(props.skillId)?.skillName : undefined));

const metrics = computed(() => {
  const s = p.value;
  if (!s) return [];
  return [
    { label: '需求渗透率', value: formatPercent(s.penAll), hint: '全国要求该技能的岗位数 ÷ 有技能标签的岗位数' },
    { label: '必备占比', value: formatPercent(s.reqRatio), hint: '要求该技能的岗位中，把它列为「必备」的比例（区分门槛与加分）' },
    { label: '薪资中位数', value: formatSalary(s.salaryMedianWith), hint: '要求该技能、且有薪资的岗位的月薪中位数' },
    {
      label: '薪资溢价',
      value: s.premAll == null ? '样本不足' : formatSignedPercent(s.premAll),
      tone: s.premAll == null ? '' : s.premAll >= 0 ? 'ok' : 'risk',
      hint: 'median(薪资｜要求该技能) ÷ median(薪资｜不要求) − 1；两侧样本都 ≥ 30 才计算',
    },
    { label: '应届友好率', value: formatPercent(s.freshRatio), hint: '要求该技能的岗位中标注应届可投的比例' },
    { label: '岗位数', value: formatNumber(s.jobCnt), hint: '要求该技能的去重岗位数' },
  ];
});

const topCats = computed(() => (Array.isArray(p.value?.topCategories) ? p.value!.topCategories! : []));
const topCities = computed(() => (Array.isArray(p.value?.topCities) ? p.value!.topCities! : []));
const topCo = computed(() => (Array.isArray(p.value?.topCooccur) ? p.value!.topCooccur! : []));
const maxCityCnt = computed(() => Math.max(...topCities.value.map((c) => c.cnt), 1));

function openJobs() {
  if (props.skillId) emit('openJobs', props.skillId, p.value?.skillName ?? dictName.value ?? props.skillId);
}
</script>

<template>
  <n-drawer :show="show" :width="460" placement="right" @update:show="emit('update:show', $event)">
    <n-drawer-content closable :native-scrollbar="false" body-content-style="padding: 18px 22px 22px">
      <template #header>
        <div class="min-w-0">
          <p class="eyebrow">技能画像</p>
          <h3 class="skill-title" :style="{ '--c': l1Color }">{{ p?.skillName ?? dictName ?? skillId }}</h3>
        </div>
      </template>

      <div v-if="loading && !p" class="flex flex-col gap-3">
        <SkeletonBlock height="28px" width="60%" />
        <SkeletonBlock height="168px" radius="var(--radius-ctl)" />
        <SkeletonBlock height="200px" radius="var(--radius-ctl)" />
      </div>
      <EmptyState v-else-if="notFound" compact title="该技能暂无市场画像" description="字典中有这个技能，但本批数据里没有足够岗位计算画像" />
      <EmptyState v-else-if="error" compact title="技能画像加载失败" :description="error">
        <n-button size="small" secondary @click="load">
          <template #icon><RotateCw :size="14" /></template>
          重试
        </n-button>
      </EmptyState>
      <div v-else-if="p" class="profile" :class="{ 'is-loading': loading }">
        <div class="profile__tags">
          <SkillChip :name="p.categoryL1Cn || dims.l1Name(p.categoryL1)" :l1="p.categoryL1" size="sm" />
          <span v-if="p.emergingGroup && p.emergingGroup !== 'none'" class="tag" :style="{ '--c': groupColor(p.emergingGroup) }">
            新兴技能 · {{ groupName(p.emergingGroup) }}
          </span>
          <span v-if="p.learnCost" class="tag">学习成本 {{ p.learnCost }}/5</span>
        </div>

        <div class="metrics">
          <div v-for="m in metrics" :key="m.label" class="metric">
            <span class="metric__label">
              {{ m.label }}
              <n-tooltip placement="top" :style="{ maxWidth: '260px' }">
                <template #trigger><Info :size="12" class="metric__info" /></template>
                {{ m.hint }}
              </n-tooltip>
            </span>
            <b class="metric__value num" :data-tone="m.tone">{{ m.value }}</b>
          </div>
        </div>

        <section v-if="topCats.length" class="block">
          <h4>主要岗位类别 <small>类别内渗透率</small></h4>
          <ul class="bars">
            <li v-for="c in topCats" :key="c.code">
              <span class="bars__name">{{ c.name }}</span>
              <span class="bars__track"><b :style="{ width: `${Math.min(c.pen, 1) * 100}%`, background: categoryColor(c.code) }" /></span>
              <span class="bars__val num">{{ formatPercent(c.pen, 0) }}<em>· {{ formatNumber(c.cnt) }}</em></span>
            </li>
          </ul>
        </section>

        <section v-if="topCities.length" class="block">
          <h4>主要城市 <small>岗位数</small></h4>
          <ul class="bars">
            <li v-for="c in topCities" :key="c.city">
              <span class="bars__name">{{ c.city }}</span>
              <span class="bars__track"><b :style="{ width: `${(c.cnt / maxCityCnt) * 100}%` }" /></span>
              <span class="bars__val num">{{ formatNumber(c.cnt) }}</span>
            </li>
          </ul>
        </section>

        <section v-if="topCo.length" class="block">
          <h4>常一起出现 <small>lift = 实际共现 ÷ 独立时的期望，越大越「绑定」</small></h4>
          <div class="co">
            <SkillChip
              v-for="c in topCo"
              :key="c.id"
              :name="c.name"
              :l1="dims.skillById.get(c.id)?.categoryL1"
              :suffix="c.lift != null ? `×${c.lift.toFixed(1)}` : ''"
              size="sm"
              clickable
              @click="emit('openSkill', c.id)"
            />
          </div>
        </section>
      </div>

      <template #footer>
        <n-button type="primary" block :disabled="!skillId" @click="openJobs">
          <template #icon><BriefcaseBusiness :size="16" /></template>
          查看要求该技能的岗位
        </n-button>
      </template>
    </n-drawer-content>
  </n-drawer>
</template>

<style scoped>
.skill-title {
  margin: 2px 0 0;
  font-size: var(--fs-28);
  font-weight: 700;
  line-height: 36px;
  color: var(--text-1);
  text-shadow: 0 0 22px color-mix(in srgb, var(--c) 55%, transparent);
}
.profile {
  display: flex;
  flex-direction: column;
  gap: 18px;
  transition: opacity var(--dur-2) var(--ease);
}
.profile.is-loading {
  opacity: 0.5;
}
.profile__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.tag {
  --c: var(--text-3);
  display: inline-flex;
  align-items: center;
  padding: 0 10px;
  border-radius: 999px;
  font-size: var(--fs-12);
  line-height: 24px;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 12%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--c) 30%, transparent);
}
.metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 1px;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--radius-ctl);
  background: var(--line);
}
.metric {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px;
  background: var(--bg-2);
}
.metric__label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.metric__info {
  cursor: help;
}
.metric__value {
  font-size: var(--fs-20);
  font-weight: 600;
  line-height: 28px;
  color: var(--text-1);
}
.metric__value[data-tone='ok'] { color: var(--ok); }
.metric__value[data-tone='risk'] { color: var(--risk); }
.block h4 {
  margin: 0 0 10px;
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
.bars {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.bars li {
  display: grid;
  grid-template-columns: 112px minmax(0, 1fr) 92px;
  align-items: center;
  gap: 10px;
  font-size: var(--fs-12);
}
.bars__name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-2);
}
.bars__track {
  height: 6px;
  border-radius: 999px;
  background: var(--surface-sunken);
  overflow: hidden;
}
.bars__track b {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--grad-brand);
}
.bars__val {
  text-align: right;
  color: var(--text-1);
}
.bars__val em {
  margin-left: 4px;
  font-style: normal;
  color: var(--text-3);
}
.co {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
</style>
