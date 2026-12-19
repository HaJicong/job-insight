<script setup lang="ts">
/**
 * 全局答辩领航指令面板（Ctrl / ⌘ + K）：
 * 聚焦「舞台高光直达」「五步求职领航主线」「数仓调度与标签治理中心」三大分组，
 * 支持中英文/缩写即时检索、上下键循环选定、回车直达与管理员权限友好感知。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useMessage } from 'naive-ui';
import {
  ArrowRight,
  BookmarkCheck,
  Bot,
  BrainCircuit,
  CheckCircle2,
  Compass,
  Gauge,
  Layers,
  Lock,
  MonitorPlay,
  Radar,
  Route,
  ScanSearch,
  Search,
  ShieldCheck,
  Sparkles,
  Stethoscope,
  Target,
  Workflow,
  X,
} from 'lucide-vue-next';
import { useAuthStore } from '@/stores/auth';

const show = defineModel<boolean>('show', { default: false });

export interface CommandPaletteItem {
  id: string;
  group: string;
  title: string;
  subtitle: string;
  badge: string;
  keywords: string;
  icon: Component;
  adminOnly?: boolean;
  externalBlank?: boolean;
  to: string;
}

interface IndexedPaletteItem extends CommandPaletteItem {
  flatIdx: number;
}

interface PaletteGroupView {
  title: string;
  tag: string;
  tone: 'stage' | 'voyage' | 'gov';
  items: IndexedPaletteItem[];
}

const route = useRoute();
const router = useRouter();
const message = useMessage();
const auth = useAuthStore();

const query = ref('');
const activeIndex = ref(0);
const inputRef = ref<HTMLInputElement | null>(null);
const listRef = ref<HTMLElement | null>(null);

const GROUP_META: Record<string, { tag: string; tone: 'stage' | 'voyage' | 'gov' }> = {
  舞台高光直达: { tag: 'STAGE HIGHLIGHTS', tone: 'stage' },
  五步求职领航主线: { tag: '5-STEP VOYAGE', tone: 'voyage' },
  数仓调度与标签治理中心: { tag: 'DATA & LLM GOVERNANCE', tone: 'gov' },
};

const GROUP_ORDER = ['舞台高光直达', '五步求职领航主线', '数仓调度与标签治理中心'] as const;

const ITEMS: CommandPaletteItem[] = [
  // Group 1 · 舞台高光直达
  {
    id: 'stage-screen',
    group: '舞台高光直达',
    title: '3D 全国就业数据大屏',
    subtitle: 'WebGL 3D 飞线沙盘 · 全息雷达底座 · 城市/类别实时联动',
    badge: 'LIVE 大屏',
    keywords: '3d screen map 地图 大屏 飞线 武汉',
    icon: MonitorPlay,
    to: '/screen',
  },
  {
    id: 'stage-arch',
    group: '舞台高光直达',
    title: '五层 97 表大数据动态架构沙盘',
    subtitle: 'ODS→DIM→DWD→DWS→ADS 五层数仓与多模型证据全链路',
    badge: '97 表架构',
    keywords: '97 hive warehouse 架构 沙盘 数仓 landing 首页',
    icon: Layers,
    to: '/#arch-sandbox',
  },
  {
    id: 'stage-ast',
    group: '舞台高光直达',
    title: 'SQL 五层 AST 安全攻防实验室',
    subtitle: 'JSqlParser 语法树白名单 · 注入载荷实时拦截演示',
    badge: 'AST 防护',
    keywords: 'sql ast lab 注入 安全 护栏 实验室 text2sql',
    icon: ShieldCheck,
    to: '/app/ask?lab=1',
  },
  {
    id: 'stage-emerging',
    group: '舞台高光直达',
    title: 'AI 大模型与新兴技能溢价洞察',
    subtitle: 'AIGC / LLM / RAG 等新兴技能市场渗透率与薪资溢价',
    badge: 'D6 洞察',
    keywords: 'ai llm rag 新兴 大模型 溢价 insight',
    icon: Sparkles,
    to: '/app/insight?tab=emerging',
  },

  // Group 2 · 五步求职领航主线
  {
    id: 'nav-cockpit',
    group: '五步求职领航主线',
    title: '领航驾驶舱',
    subtitle: '个人求职全局概览、目标匹配度与下一步最值得学技能',
    badge: 'HUB',
    keywords: 'hub cockpit 驾驶舱 首页 概览',
    icon: Gauge,
    to: '/app/cockpit',
  },
  {
    id: 'nav-insight',
    group: '五步求职领航主线',
    title: '六维市场洞察中心',
    subtitle: '职位 / 薪资 / 技能星图 / 城市 / 行业 / AI 新兴六维穿透',
    badge: '01 · S6',
    keywords: '01 s6 insight 市场 洞察 六维 词云 星图 薪资',
    icon: Radar,
    to: '/app/insight',
  },
  {
    id: 'nav-lens',
    group: '五步求职领航主线',
    title: 'JD 显微镜 · 原文证据定位',
    subtitle: '粘贴或抽样真实 JD，双擎解析必备/加分技能与原文高亮',
    badge: '02 · S1',
    keywords: '02 s1 lens jd 透镜 显微镜 抽取 原文 证据 读岗位',
    icon: ScanSearch,
    to: '/app/lens',
  },
  {
    id: 'nav-check',
    group: '五步求职领航主线',
    title: '技能体检 · 一键应届画像与缺口试算',
    subtitle: '双层雷达对比目标市场，一键载入预设画像并试算缺口收益',
    badge: '03 · S2',
    keywords: '03 s2 check 体检 缺口 雷达 档案 预设 诊断',
    icon: Stethoscope,
    to: '/app/check',
  },
  {
    id: 'nav-roadmap',
    group: '五步求职领航主线',
    title: '个性化地铁学习路线图',
    subtitle: '按边际解锁岗位收益排序的多阶段技能进阶地铁图',
    badge: '04 · S3',
    keywords: '04 s3 roadmap 学习 路线 地铁 路径 规划',
    icon: Route,
    to: '/app/roadmap',
  },
  {
    id: 'nav-jobs',
    group: '五步求职领航主线',
    title: '逐岗匹配检索与五环证据溯源',
    subtitle: '按匹配度与阈值 θ 筛选可投岗位，展开五环标签来源链',
    badge: '05 · S4',
    keywords: '05 s4 jobs 岗位 匹配 投递 溯源',
    icon: Target,
    to: '/app/jobs',
  },
  {
    id: 'nav-shortlist',
    group: '五步求职领航主线',
    title: '意向备选池与多岗位横向对比',
    subtitle: '收藏追踪投递进度（收藏/投递/面试/Offer）并对比 2–4 岗技能矩阵',
    badge: 'S4+ · 备选',
    keywords: 's4+ shortlist bookmark 备选池 收藏 投递 面试 offer 对比 矩阵',
    icon: BookmarkCheck,
    to: '/app/shortlist',
  },
  {
    id: 'nav-ask',
    group: '五步求职领航主线',
    title: 'Text2SQL 智能问数助手',
    subtitle: '自然语言查 4 个只读语义视图，自动配图与口径解读',
    badge: 'S5 · 问数',
    keywords: 's5 ask agent 问数 对话 图表 text2sql',
    icon: Bot,
    to: '/app/ask',
  },

  // Group 3 · 数仓调度与标签治理中心
  {
    id: 'gov-pipeline',
    group: '数仓调度与标签治理中心',
    title: 'Azkaban 3 流 22 节点调度与 DQ 门禁',
    subtitle: '七泳道分层流光 DAG · 双引擎质量门禁 · 影子表原子回流',
    badge: 'S7 · DAG 调度',
    adminOnly: true,
    keywords: 's7 azkaban dag flow pipeline 调度 泳道 22 hive dq 治理',
    icon: Workflow,
    to: '/app/governance?tab=pipeline',
  },
  {
    id: 'gov-arena',
    group: '数仓调度与标签治理中心',
    title: '多大模型抽取竞技场',
    subtitle: '多模型 F1 / 定位率 / 耗时 Bootstrap 置信对比擂台',
    badge: 'S7 · 模型擂台',
    adminOnly: true,
    keywords: 's7 arena model llm 模型 擂台 竞技 对比 f1 治理',
    icon: BrainCircuit,
    to: '/app/governance?tab=arena',
  },
  {
    id: 'gov-review',
    group: '数仓调度与标签治理中心',
    title: '人工抽样校验工作台',
    subtitle: 'Wilson 95% 置信区间 · 0.90 验收线 · 审批回流免重调 LLM',
    badge: 'S7 · 校验工作台',
    adminOnly: true,
    keywords: 's7 review governance 校验 抽检 精度 wilson 治理 工作台',
    icon: CheckCircle2,
    to: '/app/governance?tab=review',
  },
];

const matchedRaw = computed(() => {
  const tokens = query.value.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (!tokens.length) return ITEMS;
  return ITEMS.filter((item) => {
    const haystack = `${item.title} ${item.subtitle} ${item.badge} ${item.group} ${item.keywords}`.toLowerCase();
    return tokens.every((t) => haystack.includes(t));
  });
});

const groupedViews = computed<PaletteGroupView[]>(() => {
  let cursor = 0;
  const groups: PaletteGroupView[] = [];
  for (const gName of GROUP_ORDER) {
    const subset = matchedRaw.value.filter((i) => i.group === gName);
    if (!subset.length) continue;
    const meta = GROUP_META[gName] ?? { tag: '', tone: 'voyage' as const };
    groups.push({
      title: gName,
      tag: meta.tag,
      tone: meta.tone,
      items: subset.map((item) => ({ ...item, flatIdx: cursor++ })),
    });
  }
  return groups;
});

const flatItems = computed<IndexedPaletteItem[]>(() => groupedViews.value.flatMap((g) => g.items));

function isCurrentRoute(item: CommandPaletteItem): boolean {
  if (item.to.startsWith('/#')) return false;
  return route.fullPath === item.to;
}

function scrollActiveIntoView() {
  void nextTick(() => {
    const el = listRef.value?.querySelector<HTMLElement>('[data-active="true"]');
    el?.scrollIntoView({ block: 'nearest' });
  });
}

let savedOverflow = '';
let overflowLocked = false;

function lockBodyScroll(lock: boolean) {
  if (typeof document === 'undefined') return;
  if (lock && !overflowLocked) {
    savedOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    overflowLocked = true;
  } else if (!lock && overflowLocked) {
    document.body.style.overflow = savedOverflow;
    overflowLocked = false;
  }
}

function closePalette() {
  show.value = false;
  lockBodyScroll(false);
}

function scrollToArch() {
  const el =
    document.getElementById('arch-sandbox') ??
    document.getElementById('arch') ??
    document.querySelector<HTMLElement>('.arch-sec');
  if (el) {
    el.scrollIntoView({ behavior: 'smooth', block: 'start' });
  } else {
    window.scrollTo({ top: 760, behavior: 'smooth' });
  }
}

async function executeItem(item: CommandPaletteItem) {
  if (item.adminOnly && auth.isAuthenticated && !auth.isAdmin) {
    closePalette();
    message.info('该模块为管理员专属视图，请切换管理员账号登录后访问');
    return;
  }
  if (item.adminOnly && !auth.isAuthenticated) {
    message.info('请先使用管理员账号登录以访问治理中心');
  }

  closePalette();

  if (item.externalBlank) {
    window.open(item.to, '_blank', 'noopener');
    return;
  }

  if (item.to === '/#arch-sandbox') {
    if (route.path === '/') {
      void nextTick(scrollToArch);
    } else {
      await router.push('/');
      window.setTimeout(scrollToArch, 120);
    }
    return;
  }

  await router.push(item.to);
}

watch(query, () => {
  activeIndex.value = 0;
  void nextTick(() => {
    if (listRef.value) listRef.value.scrollTop = 0;
  });
});

watch(show, async (open) => {
  lockBodyScroll(open);
  if (open) {
    query.value = '';
    activeIndex.value = 0;
    await nextTick();
    inputRef.value?.focus();
  }
});

function onGlobalKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault();
    e.stopPropagation();
    if (show.value) closePalette();
    else show.value = true;
    return;
  }

  if (!show.value || e.isComposing) return;

  const targetEl = e.target;
  const inOverlay = targetEl instanceof Element && Boolean(targetEl.closest('.cmd-overlay'));

  if (e.key === 'Escape') {
    e.preventDefault();
    e.stopPropagation();
    closePalette();
    return;
  }

  if (e.key === 'ArrowDown') {
    e.preventDefault();
    e.stopPropagation();
    if (flatItems.value.length) {
      activeIndex.value = (activeIndex.value + 1) % flatItems.value.length;
      scrollActiveIntoView();
    }
    return;
  }

  if (e.key === 'ArrowUp') {
    e.preventDefault();
    e.stopPropagation();
    if (flatItems.value.length) {
      activeIndex.value = (activeIndex.value - 1 + flatItems.value.length) % flatItems.value.length;
      scrollActiveIntoView();
    }
    return;
  }

  if (e.key === 'Enter') {
    if (targetEl instanceof Element && targetEl.closest('.cmd-overlay button')) return;
    e.preventDefault();
    e.stopPropagation();
    const target = flatItems.value[activeIndex.value];
    if (target) void executeItem(target);
    return;
  }

  if (!inOverlay) {
    e.stopPropagation();
  }
}

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeydown, true);
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGlobalKeydown, true);
  lockBodyScroll(false);
});
</script>

<template>
  <Teleport to="body">
    <Transition name="cmd-deck">
      <div
        v-if="show"
        class="cmd-overlay"
        tabindex="-1"
        role="dialog"
        aria-modal="true"
        aria-label="智岗罗盘答辩领航指令面板"
        @mousedown.self="closePalette"
      >
        <div class="cmd-modal">
          <span class="cmd-modal__specular" aria-hidden="true" />

          <!-- 顶部搜索舱 -->
          <div class="cmd-head">
            <span class="cmd-head__icon" aria-hidden="true">
              <Search :size="18" />
            </span>
            <input
              ref="inputRef"
              v-model="query"
              type="text"
              class="cmd-head__input"
              placeholder="输入模块、高光亮点或关键字（如：3D、97 表、AST、S2、DAG、擂台）…"
              autocomplete="off"
              spellcheck="false"
            />
            <button v-if="query" type="button" class="cmd-head__clear" aria-label="清空搜索" @click="query = ''; inputRef?.focus()">
              <X :size="14" />
            </button>
            <button type="button" class="cmd-head__esc num-cond" aria-label="关闭面板" @click="closePalette">ESC</button>
          </div>

          <!-- 分组指令列表 -->
          <div ref="listRef" class="cmd-body">
            <template v-if="groupedViews.length">
              <section v-for="grp in groupedViews" :key="grp.title" class="cmd-group" :data-tone="grp.tone">
                <header class="cmd-group__head">
                  <span class="cmd-group__title">{{ grp.title }}</span>
                  <span class="cmd-group__tag num-cond">{{ grp.tag }}</span>
                </header>

                <ul class="cmd-list" role="listbox">
                  <li
                    v-for="item in grp.items"
                    :key="item.id"
                    role="option"
                    :aria-selected="activeIndex === item.flatIdx"
                    :data-active="activeIndex === item.flatIdx"
                    class="cmd-item"
                    :class="{
                      'is-active': activeIndex === item.flatIdx,
                      'is-locked': item.adminOnly && !auth.isAdmin,
                    }"
                    @mousemove="activeIndex = item.flatIdx"
                    @click="executeItem(item)"
                  >
                    <span class="cmd-item__icon">
                      <component :is="item.icon" :size="18" :stroke-width="1.85" />
                    </span>

                    <div class="cmd-item__main">
                      <div class="cmd-item__top">
                        <span class="cmd-item__title">{{ item.title }}</span>
                        <span v-if="isCurrentRoute(item)" class="cmd-item__here">当前视图</span>
                      </div>
                      <p class="cmd-item__sub">{{ item.subtitle }}</p>
                    </div>

                    <div class="cmd-item__meta">
                      <span v-if="item.adminOnly && !auth.isAdmin" class="cmd-item__lock">
                        <Lock :size="11" />
                        <span>需管理员账号</span>
                      </span>
                      <span class="cmd-item__badge num-cond">{{ item.badge }}</span>
                      <ArrowRight :size="14" class="cmd-item__arrow" aria-hidden="true" />
                    </div>
                  </li>
                </ul>
              </section>
            </template>

            <div v-else class="cmd-empty">
              <Compass :size="28" class="cmd-empty__icon" />
              <p class="cmd-empty__title">未匹配到对应领航节点</p>
              <p class="cmd-empty__sub">试试检索「大屏」「97」「AST」「JD」「体检」「路线」「DAG」或「擂台」</p>
              <button type="button" class="cmd-empty__reset" @click="query = ''; inputRef?.focus()">重置检索词</button>
            </div>
          </div>

          <!-- 底部快捷键遥测栏 -->
          <footer class="cmd-foot">
            <div class="cmd-foot__keys">
              <span class="cmd-foot__hint"><kbd>↑↓</kbd> 选择</span>
              <span class="cmd-foot__dot">·</span>
              <span class="cmd-foot__hint"><kbd>↵</kbd> 直达</span>
              <span class="cmd-foot__dot">·</span>
              <span class="cmd-foot__hint"><kbd>ESC</kbd> 关闭</span>
            </div>
            <div class="cmd-foot__telemetry">
              <i class="cmd-foot__pulse" />
              <span>Ctrl + K 随时呼出答辩领航面板</span>
            </div>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.cmd-overlay {
  position: fixed;
  inset: 0;
  z-index: 2100;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: clamp(48px, 10vh, 104px) 16px 24px;
  background: rgba(0, 0, 0, 0.72);
  -webkit-backdrop-filter: blur(8px);
  backdrop-filter: blur(8px);
  outline: none;
}

.cmd-modal {
  position: relative;
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 640px;
  max-height: min(78vh, 660px);
  border-radius: 18px;
  border: 1px solid var(--line-strong);
  background: var(--surface-1, var(--bg-2));
  box-shadow: var(--shadow-pop), var(--specular-top);
  overflow: hidden;
}

.cmd-modal__specular {
  position: absolute;
  top: 0;
  left: 10%;
  right: 10%;
  height: 1px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, var(--brand) 42%, var(--line-strong)), transparent);
  opacity: 0.75;
  pointer-events: none;
}

/* 搜索栏 */
.cmd-head {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 15px 18px;
  border-bottom: 1px solid var(--line);
  background: var(--surface-sunken);
}
.cmd-head__icon {
  display: grid;
  place-items: center;
  color: var(--brand);
  flex-shrink: 0;
}
.cmd-head__input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text-1);
  font-family: var(--font-sans);
  font-size: 15px;
  line-height: 1.4;
}
.cmd-head__input::placeholder {
  color: var(--text-3);
}
.cmd-head__input:focus-visible {
  outline: none;
}
.cmd-head__clear {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border: 0;
  border-radius: 6px;
  background: var(--surface-2, var(--bg-2));
  color: var(--text-3);
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.cmd-head__clear:hover {
  color: var(--text-1);
  background: var(--surface-hover);
}
.cmd-head__esc {
  flex-shrink: 0;
  padding: 2px 8px;
  border: 1px solid var(--line-strong);
  border-radius: 6px;
  background: var(--surface-2, var(--bg-2));
  color: var(--text-3);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
  cursor: pointer;
  transition: color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease);
}
.cmd-head__esc:hover {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 50%, var(--line-strong));
}

/* 列表主体 */
.cmd-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 10px 10px 12px;
}
.cmd-group + .cmd-group {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid var(--line);
}
.cmd-group__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 10px 6px;
}
.cmd-group__title {
  font-size: 12px;
  font-weight: 700;
  color: var(--brand);
  letter-spacing: 0.04em;
}
.cmd-group[data-tone='voyage'] .cmd-group__title {
  color: var(--text-2);
}
.cmd-group[data-tone='gov'] .cmd-group__title {
  color: var(--l1-ai_ml);
}
.cmd-group__tag {
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.16em;
  color: var(--text-3);
  opacity: 0.78;
}

.cmd-list {
  display: flex;
  flex-direction: column;
  gap: 3px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.cmd-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 9px 12px;
  border: 1px solid transparent;
  border-radius: 12px;
  cursor: pointer;
  transition:
    background-color var(--dur-1) var(--ease),
    border-color var(--dur-1) var(--ease),
    box-shadow var(--dur-1) var(--ease);
}
.cmd-item.is-active {
  border-color: color-mix(in srgb, var(--brand) 36%, var(--line));
  background: var(--surface-2, var(--surface-hover));
  box-shadow: inset 2px 0 0 var(--brand);
}

.cmd-item__icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--brand);
  transition: color var(--dur-1) var(--ease), border-color var(--dur-1) var(--ease), background var(--dur-1) var(--ease);
}
.cmd-group[data-tone='gov'] .cmd-item__icon {
  color: var(--l1-ai_ml);
  border-color: color-mix(in srgb, var(--l1-ai_ml) 28%, var(--line));
}
.cmd-item.is-active .cmd-item__icon {
  color: var(--brand);
  border-color: color-mix(in srgb, var(--brand) 52%, transparent);
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 14%, var(--surface-sunken)));
}

.cmd-item__main {
  flex: 1;
  min-width: 0;
}
.cmd-item__top {
  display: flex;
  align-items: center;
  gap: 8px;
}
.cmd-item__title {
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cmd-item__here {
  flex-shrink: 0;
  padding: 0 6px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--ok) 42%, transparent);
  background: color-mix(in srgb, var(--ok) 12%, transparent);
  color: var(--ok);
  font-size: 10.5px;
  line-height: 18px;
}
.cmd-item__sub {
  margin: 2px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
  line-height: 1.38;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cmd-item.is-active .cmd-item__sub {
  color: var(--text-2);
}

.cmd-item__meta {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-shrink: 0;
}
.cmd-item__lock {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid color-mix(in srgb, var(--gap) 42%, transparent);
  background: var(--gap-soft, color-mix(in srgb, var(--gap) 12%, transparent));
  color: var(--gap);
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}
.cmd-item__badge {
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  color: var(--text-2);
  font-size: 11.5px;
  font-weight: 600;
  letter-spacing: 0.05em;
  white-space: nowrap;
}
.cmd-group[data-tone='stage'] .cmd-item__badge {
  border-color: color-mix(in srgb, var(--brand) 38%, transparent);
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 12%, transparent));
  color: var(--brand);
}
.cmd-item__arrow {
  color: var(--brand);
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity var(--dur-1) var(--ease), transform var(--dur-1) var(--ease);
}
.cmd-item.is-active .cmd-item__arrow {
  opacity: 1;
  transform: translateX(0);
}

/* 空状态 */
.cmd-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 36px 20px;
  text-align: center;
}
.cmd-empty__icon {
  color: var(--brand);
  opacity: 0.7;
  margin-bottom: 10px;
}
.cmd-empty__title {
  margin: 0;
  font-size: var(--fs-14);
  font-weight: 600;
  color: var(--text-1);
}
.cmd-empty__sub {
  margin: 4px 0 14px;
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cmd-empty__reset {
  padding: 5px 14px;
  border: 1px solid color-mix(in srgb, var(--brand) 42%, transparent);
  border-radius: 999px;
  background: var(--brand-soft, color-mix(in srgb, var(--brand) 12%, transparent));
  color: var(--brand);
  font-size: var(--fs-12);
  cursor: pointer;
  transition: background var(--dur-1) var(--ease);
}
.cmd-empty__reset:hover {
  background: color-mix(in srgb, var(--brand) 20%, transparent);
}

/* 底部操作提示与遥测栏 */
.cmd-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 18px;
  border-top: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: var(--fs-12);
  color: var(--text-3);
}
.cmd-foot__keys {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.cmd-foot__hint {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.cmd-foot__hint kbd {
  padding: 1px 6px;
  border: 1px solid var(--line-strong);
  border-radius: 5px;
  background: var(--surface-2, var(--bg-2));
  font-family: var(--font-num);
  font-size: 11px;
  color: var(--text-2);
}
.cmd-foot__dot {
  opacity: 0.5;
}
.cmd-foot__telemetry {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-family: var(--font-num-cond);
  letter-spacing: 0.05em;
  color: var(--text-2);
  white-space: nowrap;
}
.cmd-foot__pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
}

/* 过渡动效 */
.cmd-deck-enter-active,
.cmd-deck-leave-active {
  transition: opacity var(--dur-2) var(--ease);
}
.cmd-deck-enter-active .cmd-modal,
.cmd-deck-leave-active .cmd-modal {
  transition:
    transform var(--dur-2) var(--ease-out-expo),
    opacity var(--dur-2) var(--ease);
}
.cmd-deck-enter-from,
.cmd-deck-leave-to {
  opacity: 0;
}
.cmd-deck-enter-from .cmd-modal,
.cmd-deck-leave-to .cmd-modal {
  opacity: 0;
  transform: translateY(-10px) scale(0.97);
}

@media (max-width: 640px) {
  .cmd-overlay {
    padding-top: 24px;
  }
  .cmd-item__sub {
    white-space: normal;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
  }
  .cmd-item__lock span {
    display: none;
  }
  .cmd-foot__telemetry {
    display: none;
  }
}

/* ========== Round 4: Obsidian CommandPalette Overrides ========== */
html[data-theme='obsidian'] .cmd-overlay {
  -webkit-backdrop-filter: none;
  backdrop-filter: none;
  background: rgba(0, 0, 0, 0.78);
}
html[data-theme='obsidian'] .cmd-modal {
  border-radius: var(--radius-card);
  background: var(--bg-2);
  border-color: var(--line-strong);
  box-shadow: var(--shadow-pop);
}
html[data-theme='obsidian'] .cmd-modal__specular {
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.18), transparent);
  opacity: 1;
}
html[data-theme='obsidian'] .cmd-head {
  background: var(--surface-2);
}
html[data-theme='obsidian'] .cmd-head__icon {
  color: var(--text-2);
}
html[data-theme='obsidian'] .cmd-head__esc {
  border-color: var(--line-strong);
  border-radius: 5px;
  background: var(--surface-sunken);
  box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.08);
  font-family: var(--font-mono);
  font-size: 10.5px;
  color: var(--text-3);
}
html[data-theme='obsidian'] .cmd-head__esc:hover {
  color: var(--text-1);
  border-color: var(--line-strong);
}
html[data-theme='obsidian'] .cmd-group__title,
html[data-theme='obsidian'] .cmd-group[data-tone='stage'] .cmd-group__title,
html[data-theme='obsidian'] .cmd-group[data-tone='voyage'] .cmd-group__title,
html[data-theme='obsidian'] .cmd-group[data-tone='gov'] .cmd-group__title {
  color: var(--text-3);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}
html[data-theme='obsidian'] .cmd-group__tag {
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.1em;
  text-transform: uppercase;
  opacity: 0.72;
}
html[data-theme='obsidian'] .cmd-item {
  border-radius: 8px;
}
html[data-theme='obsidian'] .cmd-item.is-active {
  border-color: rgba(45, 212, 230, 0.34);
  background: rgba(255, 255, 255, 0.06);
  box-shadow: inset 2px 0 0 var(--brand);
}
html[data-theme='obsidian'] .cmd-item__icon,
html[data-theme='obsidian'] .cmd-group[data-tone='gov'] .cmd-item__icon {
  border-radius: 8px;
  border-color: var(--line);
  background: var(--surface-2);
  color: var(--text-2);
}
html[data-theme='obsidian'] .cmd-item.is-active .cmd-item__icon,
html[data-theme='obsidian'] .cmd-group[data-tone='gov'] .cmd-item.is-active .cmd-item__icon {
  color: var(--brand);
  border-color: rgba(45, 212, 230, 0.45);
  background: var(--brand-soft);
}
html[data-theme='obsidian'] .cmd-item__badge,
html[data-theme='obsidian'] .cmd-group[data-tone='stage'] .cmd-item__badge {
  border-color: var(--line);
  background: var(--surface-2);
  color: var(--text-2);
}
html[data-theme='obsidian'] .cmd-item.is-active .cmd-item__badge,
html[data-theme='obsidian'] .cmd-group[data-tone='stage'] .cmd-item.is-active .cmd-item__badge {
  border-color: rgba(45, 212, 230, 0.36);
  background: var(--brand-soft);
  color: var(--brand);
}
html[data-theme='obsidian'] .cmd-foot {
  background: var(--surface-2);
}
html[data-theme='obsidian'] .cmd-foot__hint kbd {
  border-color: var(--line-strong);
  border-radius: 4px;
  background: var(--surface-sunken);
  box-shadow: inset 0 -1px 0 rgba(255, 255, 255, 0.08);
  font-family: var(--font-mono);
  font-size: 10.5px;
  color: var(--text-3);
}
</style>
