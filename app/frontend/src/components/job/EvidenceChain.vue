<script setup lang="ts">
/**
 * 技能证据来源链（5 节点全息玻璃溯源卡片流水线）：
 * 01 原文证据 → 02 抽取（方式 + 模型）→ 03 提示词版本 → 04 归一规则 → 05 人工校验。
 * 「标签可追溯」的可视化证明：每个技能标签从哪句原文来、谁抽的、按哪版提示词、经哪条别名规则归一、是否被人工抽检。
 * Props：skill（契约 JobSkill）
 * 容器宽度 ≤ 560px 时自动改为纵向时间线（容器查询）。
 */
import { computed, type Component } from 'vue';
import { Cpu, FileCode2, GitMerge, Quote, ShieldCheck } from 'lucide-vue-next';
import type { JobSkill } from '@/api/types';
import { colorOfL1 } from '@/theme/skillColors';
import { extractMethodLabel, reviewStatusOf, type ReviewTone } from './labels';

const props = defineProps<{ skill: JobSkill }>();

const color = computed(() => colorOfL1(props.skill.categoryL1));
const review = computed(() => reviewStatusOf(props.skill.reviewStatus));

interface ChainNode {
  key: string;
  step: string;
  icon: Component;
  title: string;
  value: string;
  note: string;
  badge?: string;
  tone: ReviewTone;
}

const nodes = computed<ChainNode[]>(() => {
  const s = props.skill;
  const renamed = Boolean(s.skillRaw && s.skillRaw !== s.skillName);
  const aliased = renamed || Boolean(s.aliasRuleId);
  const reviewed = Boolean(s.reviewStatus && s.reviewStatus !== 'unreviewed');
  return [
    {
      key: 'evidence',
      step: '01',
      icon: Quote,
      title: '原文证据',
      value: s.evidence ? `「${s.evidence}」` : '未记录证据',
      note: s.spans?.length ? `字符区间 [${s.spans[0][0]}, ${s.spans[0][1]})` : s.grounded ? '原文片段命中' : '未匹配到原文区间',
      badge: s.grounded ? '已在原文中定位' : '未能在原文定位',
      tone: s.grounded ? 'ok' : 'gap',
    },
    {
      key: 'extract',
      step: '02',
      icon: Cpu,
      title: '抽取',
      value: extractMethodLabel(s.extractMethod),
      note: s.model ? `模型 ${s.model}` : '规则 / 字典流水线',
      tone: 'brand',
    },
    {
      key: 'prompt',
      step: '03',
      icon: FileCode2,
      title: '提示词',
      value: s.promptVersion || '未记录',
      note: '批流同源提示词规范',
      tone: 'brand',
    },
    {
      key: 'normalize',
      step: '04',
      icon: GitMerge,
      title: '归一',
      value: renamed ? `${s.skillRaw} → ${s.skillName}` : s.skillName,
      note: s.aliasRuleId ? `规则 #${s.aliasRuleId}` : renamed ? '字典别名映射' : '直接命中标准词',
      badge: aliased ? '别名归一' : undefined,
      tone: 'brand',
    },
    {
      key: 'review',
      step: '05',
      icon: ShieldCheck,
      title: '人工校验',
      value: review.value.text,
      note: reviewed ? '已纳入抽样精度统计' : '可在治理中心抽样核验',
      badge: reviewed ? review.value.text : '待抽样核验',
      tone: review.value.tone,
    },
  ];
});
</script>

<template>
  <div class="chain-wrap">
    <ol class="chain" :style="{ '--c': color }">
      <li v-for="(n, i) in nodes" :key="n.key" class="chain__node" :data-tone="n.tone" :style="{ '--i': i }">
        <span class="chain__top-bar" aria-hidden="true" />
        <div class="chain__head">
          <span class="chain__icon"><component :is="n.icon" :size="13" :stroke-width="2.1" /></span>
          <span class="chain__step num">{{ n.step }}</span>
          <span class="chain__title">{{ n.title }}</span>
        </div>
        <div class="chain__body">
          <span class="chain__value" :class="{ 'is-mono': n.key === 'prompt' }" :title="n.value">{{ n.value }}</span>
          <span class="chain__note">{{ n.note }}</span>
          <span v-if="n.badge" class="chain__badge" :title="n.badge">{{ n.badge }}</span>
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
/* 串联导轨：左到右画出底轨 */
.chain::before {
  content: '';
  position: absolute;
  top: 24px;
  left: 20px;
  right: 20px;
  z-index: 0;
  height: 2px;
  border-radius: 2px;
  background: linear-gradient(90deg, var(--ok), var(--c) 45%, var(--brand-2));
  opacity: 0.45;
  transform-origin: left;
  animation: chain-draw 700ms var(--ease) both;
}
/* 彗星流光脉冲：沿水平串联导轨自左向右滑行 */
.chain::after {
  content: '';
  position: absolute;
  top: 23px;
  left: 20px;
  right: 20px;
  z-index: 0;
  height: 4px;
  border-radius: 999px;
  background-image: linear-gradient(
    90deg,
    transparent 0%,
    transparent 36%,
    rgba(45, 212, 230, 0.25) 45%,
    #eef4fc 50%,
    var(--brand) 54%,
    transparent 64%,
    transparent 100%
  );
  background-size: 220% 100%;
  background-repeat: no-repeat;
  filter: drop-shadow(0 0 6px var(--brand));
  pointer-events: none;
  animation: chain-pulse 3.2s linear infinite;
}
.chain__node {
  --tone: var(--brand);
  position: relative;
  z-index: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 10px 10px 10px;
  border-radius: 10px;
  border: 1px solid color-mix(in srgb, var(--tone) 34%, var(--line));
  background:
    radial-gradient(120% 80% at 50% 0%, color-mix(in srgb, var(--tone) 15%, transparent), transparent 68%),
    rgba(11, 19, 37, 0.86);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.08),
    0 8px 20px -10px rgba(0, 0, 0, 0.55);
  overflow: hidden;
  animation: chain-in 420ms var(--ease) both;
  animation-delay: calc(var(--i) * 85ms + 100ms);
  transition:
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.chain__node:hover {
  border-color: color-mix(in srgb, var(--tone) 62%, #fff);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.14),
    0 0 18px -6px color-mix(in srgb, var(--tone) 48%, transparent);
}
.chain__node[data-tone='ok'] { --tone: var(--ok); }
.chain__node[data-tone='gap'] { --tone: var(--gap); }
.chain__node[data-tone='risk'] { --tone: var(--risk); }
.chain__node[data-tone='muted'] { --tone: var(--text-3); }

/* 顶部 2px 发光条 */
.chain__top-bar {
  position: absolute;
  top: 0;
  left: 10px;
  right: 10px;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, var(--tone), transparent);
  box-shadow: 0 0 10px color-mix(in srgb, var(--tone) 75%, transparent);
  pointer-events: none;
}

.chain__head {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}
.chain__icon {
  position: relative;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  color: var(--tone);
  background: color-mix(in srgb, var(--tone) 12%, var(--bg-1));
  box-shadow:
    inset 0 0 0 1.5px color-mix(in srgb, var(--tone) 68%, transparent),
    0 0 10px color-mix(in srgb, var(--tone) 28%, transparent);
}
.chain__step {
  flex-shrink: 0;
  padding: 1px 5px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--tone) 38%, transparent);
  background: color-mix(in srgb, var(--tone) 12%, rgba(6, 10, 20, 0.65));
  font-family: var(--font-mono);
  font-size: 10px;
  font-weight: 600;
  line-height: 14px;
  color: var(--tone);
}
.chain__title {
  overflow: hidden;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.03em;
  color: var(--text-2);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.chain__body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.chain__value {
  display: -webkit-box;
  overflow: hidden;
  font-size: var(--fs-12);
  font-weight: 500;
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
  line-height: 15px;
  color: var(--text-3);
}
.chain__badge {
  align-self: flex-start;
  max-width: 100%;
  overflow: hidden;
  margin-top: auto;
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--tone) 46%, transparent);
  background: color-mix(in srgb, var(--tone) 14%, rgba(6, 10, 20, 0.6));
  font-size: 10px;
  font-weight: 600;
  line-height: 16px;
  color: var(--tone);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.chain__node[data-tone='muted'] .chain__badge {
  color: var(--text-2);
  border-color: var(--line-strong);
  background: rgba(120, 160, 255, 0.08);
}

/* 窄容器：纵向全息时间线 */
@container (max-width: 560px) {
  .chain {
    grid-template-columns: 1fr;
    gap: 10px;
  }
  .chain::before {
    top: 20px;
    bottom: 20px;
    left: 23px;
    right: auto;
    width: 2px;
    height: auto;
    background: linear-gradient(180deg, var(--ok), var(--c) 45%, var(--brand-2));
    transform-origin: top;
    animation-name: chain-draw-v;
  }
  .chain::after {
    display: none;
  }
  .chain__node {
    gap: 6px;
    padding: 10px 12px;
  }
  .chain__body {
    flex-direction: row;
    flex-wrap: wrap;
    align-items: center;
    gap: 4px 10px;
    padding-left: 31px;
  }
  .chain__value {
    width: 100%;
  }
  .chain__badge {
    margin-top: 0;
    margin-left: auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .chain::after {
    display: none;
  }
}

@keyframes chain-draw {
  from { transform: scaleX(0); }
}
@keyframes chain-draw-v {
  from { transform: scaleY(0); }
}
@keyframes chain-pulse {
  0% { background-position: 130% 0; }
  100% { background-position: -90% 0; }
}
@keyframes chain-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
}
</style>
