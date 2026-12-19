<script setup lang="ts">
/**
 * 智岗罗盘 · 全链路大数据与大模型动态架构沙盘（Landing 核心硬核背书区块）。
 * 动态呈现：源数据入仓 → Hive 五层 97 表数仓 → 多大模型证据定位引擎 → Azkaban 调度与质量闭环 → 云端智能应用矩阵。
 * 支持自动巡检轮播与点击/悬停检视每一层的真实工程指标，让答辩评委一眼看清全栈工作量。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { BrainCircuit, CheckCircle2, Cpu, Database, Layers, MonitorPlay, Play, Pause, ShieldCheck, Workflow } from 'lucide-vue-next';
import GlassCard from '@/components/common/GlassCard.vue';
import { prefersReducedMotion } from '@/utils/motion';

interface LayerMetric {
  label: string;
  value: string;
  note: string;
}

interface ArchStage {
  id: string;
  no: string;
  title: string;
  subtitle: string;
  badge: string;
  tone: 'brand' | 'violet' | 'ok' | 'gap';
  icon: typeof Database;
  summary: string;
  chips: string[];
  metrics: LayerMetric[];
}

const stages: ArchStage[] = [
  {
    id: 'ingest',
    no: 'STAGE 01',
    title: '多源采集与高速入仓',
    subtitle: 'DataX · MariaDB · HDFS ORC',
    badge: '20,000+ 岗位样本',
    tone: 'brand',
    icon: Database,
    summary: '多渠道招聘岗位文本经标准化清洗（34 字段明细契约）落入源业务库，通过 DataX 分布式同步写入 HDFS 双副本 ORC 存储层。',
    chips: ['智联 + 腾讯多源样本', '34 字段清洗规范', 'DataX 双向零丢失同步', 'HDFS ORC 列式压缩'],
    metrics: [
      { label: '标准样本规模', value: '20,000+', note: '境内有效去重招聘岗位明细' },
      { label: '入仓存储格式', value: 'HDFS ORC', note: 'Snappy/Zlib 列式存储 + 分区幂等覆盖' },
      { label: '同步容错率', value: '0 Error', note: 'DataX 吞吐限流与脏数据阈值门禁' },
    ],
  },
  {
    id: 'warehouse',
    no: 'STAGE 02',
    title: 'Hive 五层企业级数仓',
    subtitle: 'ODS → DIM → DWD → DWS → ADS',
    badge: '6 库 · 97 张外部表',
    tone: 'violet',
    icon: Layers,
    summary: '在三节点 Hadoop + YARN + Spark 集群上构建完整五层数仓与交换层：覆盖城市/行业/技能 23 大类种子维表、精确薪资分位与 Louvain 技能共现社区计算。',
    chips: ['ODS 贴源层 (5表)', 'DIM 公共维表 (11表)', 'DWD 明细宽表 (3表)', 'DWS 轻度汇总 (5表)', 'ADS 应用集市 (18表)', 'STG 交换校验 (55表)'],
    metrics: [
      { label: '数仓总表数', value: '97 张', note: '6 大项目数据库全外部表管理 (/jobinsight/wh)' },
      { label: '技能分类体系', value: '23 大类', note: '标准技能词表 + 别名归一 + 黑名单过滤' },
      { label: '一致性校验', value: '双擎比对', note: 'Hive SQL 与 Python 参考引擎指标交叉核验' },
    ],
  },
  {
    id: 'llm',
    no: 'STAGE 03',
    title: '多大模型证据抽取引擎',
    subtitle: 'Span Grounding · Multi-LLM Voting',
    badge: '零幻觉原文锚定',
    tone: 'brand',
    icon: BrainCircuit,
    summary: '拒绝黑盒幻觉：大模型抽取的每一项必备/加分技能必须在 JD 原文定位精确字符区间（Span Grounding），结合多模型投票与 Bootstrap 95% 置信区间盲评。',
    chips: ['原文 Span 证据定位', '多供应商模型投票', '新技能候选自动发现', 'Bootstrap 95% CI 评测'],
    metrics: [
      { label: '证据可追溯率', value: '100% 校验', note: '未命中原文证据的幻觉标签自动拦截降级' },
      { label: '评测方法学', value: 'Dev / Test', note: '分层金标准抽样 + 精确率/召回率/F1 竞技场' },
      { label: '成本与幂等', value: '增量缓存', note: '断点续跑不重复计费，支持词典双擎无缝切换' },
    ],
  },
  {
    id: 'schedule',
    no: 'STAGE 04',
    title: 'Azkaban 调度与回流',
    subtitle: '3 Flows · 22 Nodes · Shadow Swap',
    badge: '原子切换 · 人工把关',
    tone: 'gap',
    icon: Workflow,
    summary: '三条 Azkaban 调度流串联 22 个核心节点；DQ 质量断言分级拦截（Block/Warn）；管理员人工抽检与候选技能审批回流 Hive，经云端影子表 RENAME 毫秒级原子切换。',
    chips: ['主生产调度 Flow (22节点)', '多模型评测 Flow', '人工抽检回流 Flow', '影子表 RENAME 原子发布'],
    metrics: [
      { label: '核心调度节点', value: '22 Nodes', note: '7 大数仓阶段拓扑编排，支持单点 --from 续跑' },
      { label: '发布零停机', value: 'Shadow 表', note: 'GET_LOCK 并发锁 + 单条 RENAME 原子切换线上数据' },
      { label: '数据库最小权限', value: '4 账号隔离', note: 'reader / loader / app / admin 严格分权' },
    ],
  },
  {
    id: 'app',
    no: 'STAGE 05',
    title: '云端智能应用与纵深防御',
    subtitle: 'Spring Boot · Vue 3 · 3D · Text2SQL',
    badge: '五步领航 · 5 层 SQL 防线',
    tone: 'ok',
    icon: ShieldCheck,
    summary: '面向大学生提供「看市场→读岗位→技能体检→学习路线→岗位匹配」闭环服务；内置 JSqlParser AST 白名单五层防线问数助手与 1920×1080 WebGL 3D 实时洞察大屏。',
    chips: ['五步求职领航闭环', 'Text2SQL 五层 AST 安全防线', 'WebGL 3D 全国飞线大屏', 'S7 标签治理与模型竞技场'],
    metrics: [
      { label: 'Text2SQL 防护', value: '5 层纵深', note: '词法拦截 + AST 4视图白名单 + LIMIT 500 + 只读限时3s' },
      { label: '可视化维度', value: '6 维 + 3D', note: '类别/薪资/技能星图/城市机会/行业/AI新兴置信带' },
      { label: '路径规划算法', value: '边际解锁率', note: '按「新增可投岗位 × 市场权重 ÷ 学时成本」动态排期' },
    ],
  },
];

/** Hive 五层数仓表数量构成（与真实集群 97 张表严格一致） */
const warehouseBreakdown = [
  { layer: 'ODS 贴源', count: 5, color: 'var(--brand)' },
  { layer: 'DIM 维度', count: 11, color: 'var(--brand-2)' },
  { layer: 'DWD 明细', count: 3, color: 'var(--l1-ai_ml)' },
  { layer: 'DWS 汇总', count: 5, color: 'var(--l1-llm)' },
  { layer: 'ADS 集市', count: 18, color: 'var(--ok)' },
  { layer: 'STG 交换', count: 55, color: 'var(--gap)' },
];

const sectionRef = ref<HTMLElement | null>(null);
const activeIdx = ref(1); // 默认聚焦第 2 环「Hive 五层企业级数仓」，最抓评委眼球
const playing = ref(true);
const hovering = ref(false);
const inView = ref(false);
const active = computed(() => stages[activeIdx.value]!);
const pinXs = [100, 300, 500, 700, 900];

let timer: ReturnType<typeof setInterval> | null = null;
let observer: IntersectionObserver | null = null;

function canRun(): boolean {
  return playing.value && !hovering.value && inView.value && !prefersReducedMotion();
}

function selectStage(idx: number) {
  activeIdx.value = idx;
  if (canRun()) restartTimer();
}

function togglePlay() {
  playing.value = !playing.value;
  if (canRun()) restartTimer();
  else stopTimer();
}

function onHover(inZone: boolean) {
  hovering.value = inZone;
  if (inZone) stopTimer();
  else if (canRun()) restartTimer();
}

function restartTimer() {
  stopTimer();
  if (!canRun()) return;
  timer = setInterval(() => {
    activeIdx.value = (activeIdx.value + 1) % stages.length;
  }, 5200);
}

function stopTimer() {
  if (timer) clearInterval(timer);
  timer = null;
}

onMounted(() => {
  if (prefersReducedMotion()) {
    playing.value = false;
    return;
  }
  if (typeof IntersectionObserver !== 'undefined' && sectionRef.value) {
    observer = new IntersectionObserver(
      (entries) => {
        const visible = Boolean(entries[0]?.isIntersecting);
        if (visible === inView.value) return;
        inView.value = visible;
        if (visible && canRun()) restartTimer();
        else stopTimer();
      },
      { threshold: 0.05 },
    );
    observer.observe(sectionRef.value);
  } else {
    inView.value = true;
    restartTimer();
  }
});
onBeforeUnmount(() => {
  observer?.disconnect();
  observer = null;
  stopTimer();
});
</script>

<template>
  <section ref="sectionRef" class="arch-sec" aria-label="全链路大数据与大模型架构沙盘">
    <div class="arch-sec__inner" @mouseenter="onHover(true)" @mouseleave="onHover(false)">
      <div class="arch-sec__head">
        <div>
          <p class="eyebrow">Full-Stack Big Data &amp; LLM Architecture</p>
          <h2 class="arch-sec__title">五层数仓 × 多大模型 × 调度回流：全链路工程沙盘</h2>
          <p class="arch-sec__desc">从三节点 Hadoop/Hive/Spark 分布式数仓（6 库 97 表）到大模型原文证据锚定与云端毫秒级影子表切换，点击任一舱段检视底层技术指标。</p>
        </div>
        <div class="arch-sec__controls">
          <button type="button" class="arch-ctl" :aria-label="playing ? '暂停自动巡检' : '开启自动巡检'" @click="togglePlay">
            <Pause v-if="playing" :size="14" />
            <Play v-else :size="14" />
            <span>{{ playing ? '自动巡检中' : '已锁定检视' }}</span>
          </button>
          <a href="/screen" target="_blank" rel="noopener" class="arch-ctl arch-ctl--hot">
            <MonitorPlay :size="14" />
            <span>全屏 3D 数据大屏</span>
          </a>
        </div>
      </div>

      <!-- 顶部五段流光管道节点（独立总线 + 5 根垂直引出插针，不与卡片上浮冲突） -->
      <div class="pipeline" role="tablist" aria-label="架构五阶段">
        <svg class="pipeline__svg" viewBox="0 0 1000 38" preserveAspectRatio="none" aria-hidden="true">
          <defs>
            <linearGradient id="arch-pipe-grad" x1="0" y1="0" x2="1" y2="0">
              <stop offset="0" style="stop-color: var(--brand)" />
              <stop offset="0.5" style="stop-color: var(--brand-2)" />
              <stop offset="1" style="stop-color: var(--ok)" />
            </linearGradient>
          </defs>
          <line x1="100" y1="10" x2="900" y2="10" class="pipeline__track" />
          <line x1="100" y1="10" x2="900" y2="10" class="pipeline__glow" />
          <g v-for="(px, idx) in pinXs" :key="px" class="pipeline__pin" :class="{ 'is-active': activeIdx === idx }">
            <line :x1="px" y1="10" :x2="px" y2="36" class="pipeline__stem" />
            <circle :cx="px" cy="10" r="4.5" class="pipeline__dot" />
          </g>
        </svg>

        <div class="pipeline__grid">
          <button
            v-for="(s, i) in stages"
            :key="s.id"
            type="button"
            role="tab"
            :aria-selected="activeIdx === i"
            class="stage-node"
            :data-tone="s.tone"
            :class="{ 'is-active': activeIdx === i, 'is-passed': i <= activeIdx }"
            @click="selectStage(i)"
            @mouseenter="selectStage(i)"
          >
            <div class="stage-node__top">
              <span class="stage-node__no num-cond">{{ s.no }}</span>
              <span class="stage-node__badge">{{ s.badge }}</span>
            </div>
            <div class="stage-node__main">
              <span class="stage-node__icon"><component :is="s.icon" :size="19" :stroke-width="1.8" /></span>
              <div class="min-w-0">
                <h3 class="stage-node__title">{{ s.title }}</h3>
                <p class="stage-node__sub">{{ s.subtitle }}</p>
              </div>
            </div>
            <span class="stage-node__bar" aria-hidden="true"><i :class="{ 'is-running': playing && !hovering && inView && activeIdx === i }" /></span>
          </button>
        </div>
      </div>

      <!-- 底部检视详情舱 -->
      <Transition name="arch-swap" mode="out-in">
        <GlassCard :key="active.id" :tone="active.tone" padding="lg" class="inspector">
          <div class="inspector__grid">
            <div class="inspector__info">
              <div class="inspector__eyebrow">
                <Cpu :size="14" />
                <span class="num-cond">{{ active.no }}</span>
                <i>·</i>
                <span>{{ active.subtitle }}</span>
              </div>
              <h3 class="inspector__title">{{ active.title }}</h3>
              <p class="inspector__summary">{{ active.summary }}</p>

              <ul class="inspector__chips">
                <li v-for="c in active.chips" :key="c">
                  <CheckCircle2 :size="13" />
                  <span>{{ c }}</span>
                </li>
              </ul>

              <!-- 当处于 Stage 02（数仓）时额外展示 97 张表的分层能量条 -->
              <div v-if="active.id === 'warehouse'" class="wh-bar">
                <div class="wh-bar__head">
                  <span>Hive 6 库 · 97 张外部表分层分布</span>
                  <b class="num">/jobinsight/wh/*</b>
                </div>
                <div class="wh-bar__track" aria-hidden="true">
                  <span
                    v-for="w in warehouseBreakdown"
                    :key="w.layer"
                    class="wh-bar__seg"
                    :style="{ flexGrow: w.count, '--c': w.color }"
                    :title="`${w.layer}：${w.count} 张表`"
                  />
                </div>
                <div class="wh-bar__legend">
                  <span v-for="w in warehouseBreakdown" :key="w.layer">
                    <i :style="{ background: w.color }" />{{ w.layer }} <b class="num">{{ w.count }}</b>
                  </span>
                </div>
              </div>
            </div>

            <div class="inspector__metrics">
              <div v-for="m in active.metrics" :key="m.label" class="metric-box">
                <span class="metric-box__label">{{ m.label }}</span>
                <strong class="metric-box__val num-cond">{{ m.value }}</strong>
                <span class="metric-box__note">{{ m.note }}</span>
              </div>
            </div>
          </div>
        </GlassCard>
      </Transition>
    </div>
  </section>
</template>

<style scoped>
.arch-sec {
  position: relative;
  padding: 76px clamp(16px, 4vw, 56px) 32px;
  background:
    radial-gradient(60% 50% at 50% 0%, var(--aurora-cyan), transparent 70%),
    radial-gradient(50% 60% at 85% 60%, var(--aurora-indigo), transparent 70%);
}
.arch-sec__inner {
  position: relative;
  max-width: var(--content-max);
  margin: 0 auto;
}
.arch-sec__head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 20px;
}
.arch-sec__title {
  margin: 10px 0 8px;
  font-size: clamp(26px, 2.8vw, 38px);
  font-weight: 800;
  line-height: 1.25;
  color: var(--text-1);
}
.arch-sec__desc {
  max-width: 820px;
  margin: 0;
  font-size: var(--fs-16);
  color: var(--text-2);
}
.arch-sec__controls {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.arch-ctl {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 36px;
  padding: 0 14px;
  border-radius: 999px;
  border: 1px solid var(--line-strong);
  background: var(--surface-1, var(--surface));
  color: var(--text-2);
  font-size: var(--fs-12);
  font-weight: 600;
  text-decoration: none;
  cursor: pointer;
  transition: all var(--dur-1) var(--ease);
}
.arch-ctl:hover {
  color: var(--text-1);
  border-color: var(--brand);
  background: var(--surface-2, var(--bg-2));
  box-shadow: 0 0 12px color-mix(in srgb, var(--brand) 22%, transparent);
}
.arch-ctl--hot {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 42%, transparent);
  background: var(--surface-2, var(--bg-2));
}

/* ---------- 五阶段管道 ---------- */
.pipeline {
  position: relative;
  margin-top: 32px;
}
.pipeline__svg {
  display: block;
  width: 100%;
  height: 38px;
  margin-bottom: 2px;
  overflow: visible;
  pointer-events: none;
}
.pipeline__track {
  stroke: var(--line-strong);
  stroke-width: 2;
  stroke-dasharray: 5 7;
}
.pipeline__glow {
  stroke: url(#arch-pipe-grad);
  stroke-width: 2.5;
  opacity: 0.55;
}
.pipeline__stem {
  stroke: var(--line-strong);
  stroke-width: 1.6;
  stroke-dasharray: 3 3;
  transition: stroke var(--dur-2) var(--ease);
}
.pipeline__dot {
  fill: var(--bg-1);
  stroke: var(--brand);
  stroke-width: 2;
  transition: all var(--dur-2) var(--ease);
}
.pipeline__pin.is-active .pipeline__stem {
  stroke: var(--brand);
  stroke-dasharray: none;
}
.pipeline__pin.is-active .pipeline__dot {
  fill: #ffffff;
  stroke: var(--brand);
  filter: drop-shadow(0 0 6px color-mix(in srgb, var(--brand) 65%, transparent));
}

.pipeline__grid {
  position: relative;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 14px;
}
.stage-node {
  --c: var(--brand);
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 15px 16px 14px;
  border-radius: var(--radius-card);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
  box-shadow: var(--specular-top);
  text-align: left;
  cursor: pointer;
  overflow: hidden;
  transition:
    transform var(--dur-2) var(--ease),
    border-color var(--dur-2) var(--ease),
    box-shadow var(--dur-2) var(--ease),
    background var(--dur-2) var(--ease);
}
.stage-node::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 2px;
  background: linear-gradient(90deg, transparent, var(--c), transparent);
  opacity: 0;
  transition: opacity var(--dur-2) var(--ease);
  pointer-events: none;
}
.stage-node[data-tone='violet'] { --c: var(--brand-2); }
.stage-node[data-tone='ok'] { --c: var(--ok); }
.stage-node[data-tone='gap'] { --c: var(--gap); }

.stage-node:hover {
  transform: translateY(-2px);
  border-color: var(--line-strong);
  background: var(--surface-2, var(--surface-hover));
}
.stage-node.is-active {
  transform: translateY(-3px);
  border-color: color-mix(in srgb, var(--c) 45%, var(--line-strong));
  background: var(--surface-strong);
  box-shadow: var(--shadow-card);
}
.stage-node.is-active::before {
  opacity: 1;
}
.stage-node__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.stage-node__no {
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.14em;
  color: var(--c);
}
.stage-node__badge {
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  color: var(--text-1);
  background: color-mix(in srgb, var(--c) 16%, transparent);
  border: 1px solid color-mix(in srgb, var(--c) 36%, transparent);
  white-space: nowrap;
}
.stage-node__main {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}
.stage-node__icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 14%, transparent);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--c) 35%, transparent);
}
.stage-node.is-active .stage-node__icon {
  color: var(--text-on-brand);
  background: var(--c);
  box-shadow: none;
}
.stage-node__title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  line-height: 1.3;
  color: var(--text-1);
}
.stage-node__sub {
  margin: 3px 0 0;
  font-family: var(--font-num-cond);
  font-size: 12px;
  line-height: 1.35;
  letter-spacing: 0.04em;
  color: var(--text-3);
  overflow: hidden;
  white-space: normal;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
}
.stage-node__bar {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 2px;
  background: var(--line);
}
.stage-node__bar i {
  display: block;
  width: 100%;
  height: 100%;
  background: var(--c);
  transform-origin: left;
  transform: scaleX(0);
}
.stage-node.is-active .stage-node__bar i {
  transform: scaleX(1);
}
.stage-node.is-active .stage-node__bar i.is-running {
  animation: stage-timer 5.2s linear forwards;
}
@keyframes stage-timer {
  from { transform: scaleX(0); }
  to { transform: scaleX(1); }
}

/* ---------- 详情检视舱 ---------- */
.inspector {
  margin-top: 18px;
}
.inspector__grid {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr);
  gap: 28px;
  align-items: center;
}
.inspector__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.1em;
  color: var(--brand);
}
.inspector__eyebrow i {
  font-style: normal;
  color: var(--text-3);
}
.inspector__title {
  margin: 6px 0 8px;
  font-size: 24px;
  font-weight: 800;
  color: var(--text-1);
}
.inspector__summary {
  margin: 0;
  font-size: var(--fs-14);
  line-height: 1.75;
  color: var(--text-2);
}
.inspector__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 16px 0 0;
  padding: 0;
  list-style: none;
}
.inspector__chips li {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 11px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 12px;
  color: var(--text-1);
}
.inspector__chips svg {
  color: var(--ok);
  flex-shrink: 0;
}

/* 数仓 97 表构成条 */
.wh-bar {
  margin-top: 16px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.wh-bar__head {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-2);
  margin-bottom: 8px;
}
.wh-bar__head b {
  font-family: var(--font-mono);
  color: var(--brand);
  font-weight: 500;
}
.wh-bar__track {
  display: flex;
  gap: 3px;
  height: 8px;
  border-radius: 999px;
  overflow: hidden;
}
.wh-bar__seg {
  height: 100%;
  border-radius: 3px;
  background: var(--c);
}
.wh-bar__legend {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin-top: 8px;
  font-size: 11px;
  color: var(--text-2);
}
.wh-bar__legend span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.wh-bar__legend i {
  width: 7px;
  height: 7px;
  border-radius: 2px;
}
.wh-bar__legend b {
  color: var(--text-1);
}

.inspector__metrics {
  display: grid;
  grid-template-columns: 1fr;
  gap: 10px;
}
.metric-box {
  display: grid;
  grid-template-columns: auto 1fr;
  grid-template-areas:
    'val label'
    'val note';
  column-gap: 16px;
  align-items: center;
  padding: 12px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.metric-box__val {
  grid-area: val;
  min-width: 108px;
  font-size: 32px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  line-height: 1.05;
  color: var(--brand);
}
.metric-box__label {
  grid-area: label;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}
.metric-box__note {
  grid-area: note;
  font-size: 12px;
  color: var(--text-3);
}

.arch-swap-enter-active,
.arch-swap-leave-active {
  transition:
    opacity 220ms var(--ease),
    transform 220ms var(--ease);
}
.arch-swap-enter-from {
  opacity: 0;
  transform: translateY(8px);
}
.arch-swap-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

@media (max-width: 1120px) {
  .pipeline__svg { display: none; }
  .pipeline__grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .inspector__grid { grid-template-columns: 1fr; }
}
@media (max-width: 640px) {
  .pipeline__grid { grid-template-columns: 1fr; }
  .metric-box { grid-template-columns: 1fr; grid-template-areas: 'label' 'val' 'note'; gap: 2px; }
}

/* ========== Round 4: Obsidian ArchitectureSandbox Overrides ========== */
html[data-theme='obsidian'] .arch-sec__title {
  font-weight: 700;
  letter-spacing: -0.01em;
}
html[data-theme='obsidian'] .inspector__title {
  font-weight: 700;
  letter-spacing: -0.01em;
}
html[data-theme='obsidian'] .arch-ctl:hover {
  border-color: var(--line-strong);
  box-shadow: 0 4px 14px -4px rgba(0, 0, 0, 0.52);
}
html[data-theme='obsidian'] .arch-ctl--hot:hover {
  border-color: var(--brand);
}
html[data-theme='obsidian'] .pipeline__track {
  stroke: var(--line);
  stroke-width: 1;
  stroke-dasharray: none;
}
html[data-theme='obsidian'] .pipeline__glow {
  stroke: var(--line-strong);
  stroke-width: 1;
  opacity: 0.72;
}
html[data-theme='obsidian'] .pipeline__stem {
  stroke: var(--line);
  stroke-width: 1;
  stroke-dasharray: 2 3;
}
html[data-theme='obsidian'] .pipeline__dot {
  fill: var(--bg-1);
  stroke: var(--line-strong);
  stroke-width: 1.5;
}
html[data-theme='obsidian'] .pipeline__pin.is-active .pipeline__stem {
  stroke: var(--brand);
  stroke-width: 1.5;
  stroke-dasharray: none;
}
html[data-theme='obsidian'] .pipeline__pin.is-active .pipeline__dot {
  fill: var(--brand);
  stroke: var(--bg-0);
  stroke-width: 1.5;
  filter: none;
}
</style>
