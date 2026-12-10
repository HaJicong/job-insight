<script setup lang="ts">
/**
 * 技能证据来源链：原文证据 → 抽取（方式 + 模型）→ 提示词版本 → 归一规则 → 人工校验。
 * 「标签可追溯」的可视化证明：每个技能标签从哪句原文来、谁抽的、按哪版提示词、经哪条别名规则归一、是否被人工抽检。
 * Props：skill（契约 JobSkill）
 * 容器宽度 < 560px 时自动改为纵向排列（容器查询）。
 */
import { computed } from 'vue';
import { Cpu, FileCode2, GitMerge, Quote, ShieldCheck } from 'lucide-vue-next';
import type { JobSkill } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { extractMethodLabel, reviewStatusOf } from './labels';

const props = defineProps<{ skill: JobSkill }>();

const color = computed(() => colorOfL1(props.skill.categoryL1));
const review = computed(() => reviewStatusOf(props.skill.reviewStatus));

const nodes = computed(() => {
  const s = props.skill;
  const renamed = Boolean(s.skillRaw && s.skillRaw !== s.skillName);
  return [
    {
      key: 'evidence',
      icon: Quote,
      title: '原文证据',
      value: s.evidence ? `「${s.evidence}」` : '未记录证据',
      note: s.grounded ? '已在原文中定位' : '未能在原文中定位',
      tone: s.grounded ? 'ok' : 'gap',
    },
    {
      key: 'extract',
      icon: Cpu,
      title: '抽取',
      value: extractMethodLabel(s.extractMethod),
      note: s.model ? `模型 ${s.model}` : '未记录模型',
      tone: 'brand',
    },
    {
      key: 'prompt',
      icon: FileCode2,
      title: '提示词版本',
      value: s.promptVersion || '未记录',
      note: '与批处理同一份提示词',
      tone: 'brand',
    },
    {
      key: 'normalize',
      icon: GitMerge,
      title: '归一',
      value: renamed ? `${s.skillRaw} → ${s.skillName}` : s.skillName,
      note: s.aliasRuleId ? `别名规则 ${s.aliasRuleId}` : renamed ? '未记录规则号' : '直接命中标准名',
      tone: 'brand',
    },
    {
      key: 'review',
      icon: ShieldCheck,
      title: '人工校验',
      value: review.value.text,
      note: s.reviewStatus === 'unreviewed' || !s.reviewStatus ? '可在治理中心抽样校验' : '已纳入精度统计',
      tone: review.value.tone,
    },
  ] as const;
});
</script>

<template>
  <div class="chain-wrap">
    <ol class="chain" :style="{ '--c': color }">
      <li v-for="(n, i) in nodes" :key="n.key" class="chain__node" :data-tone="n.tone" :style="{ '--i': i }">
        <span class="chain__icon"><component :is="n.icon" :size="14" :stroke-width="2" /></span>
        <div class="chain__body">
          <span class="chain__title">{{ i + 1 }} · {{ n.title }}</span>
          <span class="chain__value" :class="{ 'is-mono': n.key === 'prompt' }" :title="n.value">{{ n.value }}</span>
          <span class="chain__note">{{ n.note }}</span>
        </div>
      </li>
    </ol>
  </div>
</template>

<style scoped>
.chain-wrap {
  container-type: inline-size;
}
.chain {
  position: relative;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
/* 串联轨道：左到右一次性画出 */
.chain::before {
  content: '';
  position: absolute;
  top: 14px;
  left: 14px;
  right: 14px;
  height: 2px;
  border-radius: 2px;
  background: linear-gradient(90deg, var(--c), var(--brand-2));
  opacity: 0.55;
  transform-origin: left;
  animation: chain-draw 700ms var(--ease) both;
}
.chain__node {
  --tone: var(--brand);
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  animation: chain-in 420ms var(--ease) both;
  animation-delay: calc(var(--i) * 90ms + 120ms);
}
.chain__node[data-tone='ok'] { --tone: var(--ok); }
.chain__node[data-tone='gap'] { --tone: var(--gap); }
.chain__node[data-tone='risk'] { --tone: var(--risk); }
.chain__node[data-tone='muted'] { --tone: var(--text-3); }
.chain__icon {
  position: relative;
  z-index: 1;
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  color: var(--tone);
  background: var(--bg-1);
  box-shadow: inset 0 0 0 1.5px color-mix(in srgb, var(--tone) 70%, transparent), 0 0 12px color-mix(in srgb, var(--tone) 30%, transparent);
}
.chain__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.chain__title {
  font-size: 11px;
  letter-spacing: 0.04em;
  color: var(--text-3);
}
.chain__value {
  display: -webkit-box;
  overflow: hidden;
  font-size: var(--fs-12);
  line-height: 18px;
  color: var(--text-1);
  word-break: break-all;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
}
.chain__value.is-mono {
  font-family: var(--font-mono);
  font-size: 11px;
}
.chain__note {
  font-size: 11px;
  line-height: 16px;
  color: var(--tone);
}
.chain__node[data-tone='muted'] .chain__note,
.chain__node[data-tone='brand'] .chain__note {
  color: var(--text-3);
}
/* 窄容器：纵向时间线 */
@container (max-width: 560px) {
  .chain {
    grid-template-columns: 1fr;
    gap: 12px;
  }
  .chain::before {
    top: 14px;
    bottom: 14px;
    left: 14px;
    right: auto;
    width: 2px;
    height: auto;
    background: linear-gradient(180deg, var(--c), var(--brand-2));
    transform-origin: top;
    animation-name: chain-draw-v;
  }
  .chain__node {
    flex-direction: row;
    align-items: flex-start;
    gap: 12px;
  }
}
@keyframes chain-draw {
  from { transform: scaleX(0); }
}
@keyframes chain-draw-v {
  from { transform: scaleY(0); }
}
@keyframes chain-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
}
</style>
