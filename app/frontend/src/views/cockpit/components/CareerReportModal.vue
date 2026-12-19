<script setup lang="ts">
/**
 * 个人职业竞争力诊断与冲刺报告弹窗：
 * - 打开时按 profileVersion / plan / shortlist 状态缓存调用 GET /api/career/report。
 * - 支持一键复制 Markdown、下载 .md 报告、打开独立浅色排版打印/另存 PDF 窗口（全部动态字段经 escapeHtml 转义）。
 */
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { useRouter } from 'vue-router';
import { NButton, NModal, useMessage } from 'naive-ui';
import {
  AlertTriangle,
  BookmarkCheck,
  Check,
  Compass,
  Copy,
  Download,
  FileText,
  Layers,
  Printer,
  RefreshCw,
  Route,
  Sparkles,
  Target,
} from 'lucide-vue-next';
import { getCareerReport } from '@/api/career';
import type { BookmarkItem, BookmarkStatus, CareerReportRes } from '@/api/types';
import SkeletonBlock from '@/components/common/SkeletonBlock.vue';
import { regionLabel } from '@/components/job/labels';
import { useCareerStore } from '@/stores/career';
import { useDimsStore } from '@/stores/dims';
import { useShortlistStore } from '@/stores/shortlist';
import { isObsidian } from '@/theme/mode';
import { colorOfL1 } from '@/theme/skillColors';
import { escapeHtml } from '@/utils/escape';
import { formatDateTime, formatNumber, formatPercent, formatSalary, formatSignedPercent } from '@/utils/format';

const show = defineModel<boolean>('show', { default: false });
const props = defineProps<{ theta?: number }>();

const router = useRouter();
const message = useMessage();
const career = useCareerStore();
const dims = useDimsStore();
const shortlist = useShortlistStore();

const loading = ref(false);
const error = ref('');
const report = shallowRef<CareerReportRes | null>(null);
const loadedKey = ref('');
const copied = ref(false);

let reqSeq = 0;
let alive = true;
let copyTimer: number | null = null;

onBeforeUnmount(() => {
  alive = false;
  if (copyTimer !== null) {
    window.clearTimeout(copyTimer);
    copyTimer = null;
  }
});

const STATUS_LABELS: Record<BookmarkStatus, string> = {
  saved: '已收藏',
  applied: '已投递',
  interview: '面试中',
  offer: '已拿 Offer',
};

const FUNNEL_STAGES: Array<{ key: BookmarkStatus; label: string; tone: 'brand' | 'violet' | 'gap' | 'ok' }> = [
  { key: 'saved', label: '已收藏', tone: 'brand' },
  { key: 'applied', label: '已投递', tone: 'violet' },
  { key: 'interview', label: '面试中', tone: 'gap' },
  { key: 'offer', label: '已拿 Offer', tone: 'ok' },
];

const cacheKey = computed(() => {
  const c = shortlist.counts;
  return `${career.profileVersion}|${career.plan?.id ?? 0}|${career.plan?.createdAt ?? ''}|${c.all}:${c.saved}:${c.applied}:${c.interview}:${c.offer}|${props.theta ?? 'default'}`;
});

async function loadReport(force = false) {
  const key = cacheKey.value;
  if (!force && report.value && loadedKey.value === key && !error.value) {
    return;
  }
  const mySeq = ++reqSeq;
  loading.value = true;
  error.value = '';
  try {
    const res = await getCareerReport(props.theta);
    if (!alive || mySeq !== reqSeq) return;
    report.value = res;
    loadedKey.value = key;
  } catch (e: unknown) {
    if (!alive || mySeq !== reqSeq) return;
    error.value = e instanceof Error ? e.message : '生成个人诊断报告失败，请稍后重试';
    if (report.value) {
      message.error(error.value);
    }
  } finally {
    if (alive && mySeq === reqSeq) {
      loading.value = false;
    }
  }
}

watch(show, (open) => {
  if (open) {
    void loadReport(false);
  }
});

const targetText = computed(() => {
  const r = report.value;
  if (!r) return '';
  const catCn = r.diagnosis.group?.categoryCn || dims.categoryName(r.profile.target.category) || r.profile.target.category;
  const reg = regionLabel(r.profile.target.regionScope);
  return `${catCn} · ${reg} · ${r.profile.target.educationLevel}`;
});

const proficientCount = computed(() => report.value?.profile.skills.filter((s) => s.level === 'proficient').length ?? 0);
const topGaps = computed(() => report.value?.diagnosis.gaps.slice(0, 5) ?? []);
const topTracks = computed(() => report.value?.topTracks.slice(0, 3) ?? []);
const topStacks = computed(() => report.value?.goldenStacks.slice(0, 2) ?? []);
const topBookmarks = computed(() => report.value?.bookmarks.items.slice(0, 5) ?? []);

const planSummary = computed(() => {
  const plan = report.value?.plan;
  if (!plan) return null;
  const stages = plan.stages ?? [];
  let total = 0;
  let done = 0;
  for (const st of stages) {
    for (const it of st.items ?? []) {
      total += 1;
      if (it.done) done += 1;
    }
  }
  const pct = total > 0 ? Math.round((done / total) * 100) : 0;
  return { plan, stages, total, done, pct };
});

function matchBadgeTone(item: BookmarkItem): 'is-ok' | 'is-gap' | 'is-risk' | 'is-muted' {
  if (item.eduOk === false) return 'is-risk';
  if (item.matchScore == null) return 'is-muted';
  return item.matchScore >= (report.value?.theta ?? 0.6) ? 'is-ok' : 'is-gap';
}

function goProfileCheck() {
  show.value = false;
  void router.push('/app/check');
}

async function copyMarkdown() {
  const md = report.value?.markdown;
  if (!md) return;
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(md);
    } else {
      const ta = document.createElement('textarea');
      ta.value = md;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
    }
    copied.value = true;
    if (copyTimer !== null) window.clearTimeout(copyTimer);
    copyTimer = window.setTimeout(() => {
      copied.value = false;
      copyTimer = null;
    }, 1800);
    message.success('Markdown 报告已复制到剪贴板');
  } catch {
    message.error('复制失败，请尝试下载 .md 文件');
  }
}

function downloadMarkdown() {
  const r = report.value;
  if (!r?.markdown) return;
  const safeDt = (r.dt || '').replace(/[^0-9A-Za-z_-]/g, '');
  const filename = `jobcompass-career-report-${safeDt || 'latest'}.md`;
  const blob = new Blob([r.markdown], { type: 'text/markdown;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  message.success(`已导出 ${filename}`);
}

function buildPrintHtml(r: CareerReportRes): string {
  const catCn = r.diagnosis.group?.categoryCn || dims.categoryName(r.profile.target.category) || r.profile.target.category;
  const reg = regionLabel(r.profile.target.regionScope);
  const targetStr = `${catCn} · ${reg} · ${r.profile.target.educationLevel}`;
  const profSkills = r.profile.skills ?? [];
  const profCnt = profSkills.filter((s) => s.level === 'proficient').length;
  const famCnt = profSkills.length - profCnt;
  const bmCounts = r.bookmarks?.counts ?? { all: 0, saved: 0, applied: 0, interview: 0, offer: 0 };
  const gaps = (r.diagnosis.gaps ?? []).slice(0, 5);
  const strengths = r.diagnosis.strengths ?? [];
  const tracks = (r.topTracks ?? []).slice(0, 3);
  const stacks = (r.goldenStacks ?? []).slice(0, 2);
  const bmItems = (r.bookmarks?.items ?? []).slice(0, 5);

  const strengthsHtml = strengths.length
    ? `<div class="chips">${strengths
        .map((s) => `<span class="chip">${escapeHtml(s.skillName)}</span>`)
        .join('')}</div>`
    : `<p class="muted">暂无命中目标核心技能，建议前往技能体检完善个人技能档案。</p>`;

  const gapsHtml = gaps.length
    ? `<table>
        <thead>
          <tr>
            <th class="w-rank">#</th>
            <th>缺口技能</th>
            <th class="num">岗位渗透率</th>
            <th class="num">预计解锁</th>
            <th class="num">预计学时</th>
          </tr>
        </thead>
        <tbody>
          ${gaps
            .map(
              (g, i) => `<tr>
                <td class="num">${i + 1}</td>
                <td><strong>${escapeHtml(g.skillName)}</strong></td>
                <td class="num">${escapeHtml(formatPercent(g.pen, 1))}</td>
                <td class="num accent-gap">+${escapeHtml(formatNumber(g.unlock))}</td>
                <td class="num">${escapeHtml(String((g.learnCost ?? 3) * 15))}h</td>
              </tr>`,
            )
            .join('')}
        </tbody>
      </table>`
    : `<p class="muted">当前目标方向暂无待补齐的高优先级缺口。</p>`;

  const tracksHtml = tracks.length
    ? `<table>
        <thead>
          <tr>
            <th class="w-rank">#</th>
            <th>方向赛道</th>
            <th class="num">匹配度</th>
            <th class="num">当前可投</th>
            <th class="num">赛道中位月薪</th>
            <th class="num">补齐后可投</th>
          </tr>
        </thead>
        <tbody>
          ${tracks
            .map(
              (tr, i) => `<tr>
                <td class="num">${i + 1}</td>
                <td><strong>${escapeHtml(tr.categoryCn || tr.category)}</strong>${
                  tr.recommended ? ' <span class="badge-ok">推荐</span>' : ''
                }</td>
                <td class="num">${escapeHtml(formatPercent(tr.match, 1))}</td>
                <td class="num">${escapeHtml(formatNumber(tr.eligible))} / ${escapeHtml(formatNumber(tr.totalInGroup))}</td>
                <td class="num">${escapeHtml(formatSalary(tr.trackMedianSalary, false))}</td>
                <td class="num">${escapeHtml(formatNumber(tr.eligibleAfterSprint))}（${escapeHtml(String(tr.sprintHours))}h）</td>
              </tr>`,
            )
            .join('')}
        </tbody>
      </table>`
    : `<p class="muted">暂无全赛道适配横评数据。</p>`;

  const stacksHtml = stacks.length
    ? `<div class="stack-grid">${stacks
        .map((st) => {
          const ownedNames = (st.ownedSkills ?? []).map((s) => s.skillName).join('、') || '暂无';
          const missNames = (st.missingSkills ?? []).map((s) => s.skillName).join('、') || '已全部掌握';
          const prem = st.bundlePremium != null ? formatSignedPercent(st.bundlePremium, 1) : '—';
          return `<div class="subcard">
            <div class="subcard-head">
              <strong>${escapeHtml(st.communityLabel)}</strong>
              <span class="badge-brand num">完成度 ${escapeHtml(formatPercent(st.completion, 0))}</span>
            </div>
            <p class="kv"><span>已掌握：</span>${escapeHtml(ownedNames)}</p>
            <p class="kv"><span>待补齐：</span>${escapeHtml(missNames)}</p>
            <p class="kv num">
              <span>补齐收益：</span>+${escapeHtml(formatNumber(st.unlockJobs))} 岗 · ${escapeHtml(String(st.missingHours))}h
              &nbsp;|&nbsp;<span>中位月薪：</span>${escapeHtml(formatSalary(st.stackMedianSalary, false))}（溢价 ${escapeHtml(prem)}）
            </p>
          </div>`;
        })
        .join('')}</div>`
    : `<p class="muted">当前方向暂无足够的共现社区数据生成黄金技术栈。</p>`;

  let planHtml = `<p class="muted">尚未生成个人学习路线，可在「冲刺学习路线」页一键排期。</p>`;
  if (r.plan) {
    const stages = r.plan.stages ?? [];
    let totalItems = 0;
    let doneItems = 0;
    for (const st of stages) {
      for (const it of st.items ?? []) {
        totalItems += 1;
        if (it.done) doneItems += 1;
      }
    }
    const stageRows = stages
      .map((st) => {
        const itemsText = (st.items ?? [])
          .map((it) => `${it.done ? '✓' : '○'} ${escapeHtml(it.skillName)}`)
          .join('　');
        return `<li>
          <div class="stage-meta">
            <strong>第 ${escapeHtml(String(st.index))} 阶段（第 ${escapeHtml(String(st.weekFrom))}–${escapeHtml(String(st.weekTo))} 周 · ${escapeHtml(String(st.hours))}h）</strong>
            <span class="num muted">阶段末可投 ${escapeHtml(formatNumber(st.eligibleAfter))} 岗</span>
          </div>
          <div class="stage-items">${itemsText || '—'}</div>
        </li>`;
      })
      .join('');
    planHtml = `<p class="kv num">
        <span>周期设置：</span>${escapeHtml(String(r.plan.weeks))} 周 × ${escapeHtml(String(r.plan.hoursPerWeek))} 学时/周
        &nbsp;|&nbsp;<span>当前进度：</span><strong>${escapeHtml(String(doneItems))} / ${escapeHtml(String(totalItems))}</strong> 项
      </p>
      <ul class="stage-list">${stageRows}</ul>`;
  }

  const bmTableHtml = bmItems.length
    ? `<table>
        <thead>
          <tr>
            <th>职位名称</th>
            <th>企业 / 城市</th>
            <th class="num">薪资</th>
            <th class="num">匹配度</th>
            <th>状态</th>
          </tr>
        </thead>
        <tbody>
          ${bmItems
            .map(
              (it) => `<tr>
                <td><strong>${escapeHtml(it.jobTitle || it.jobId)}</strong></td>
                <td>${escapeHtml(it.companyName || '—')} · ${escapeHtml(it.city || '—')}</td>
                <td class="num">${escapeHtml(it.salaryText || '—')}</td>
                <td class="num">${escapeHtml(it.matchScore != null ? formatPercent(it.matchScore, 0) : '—')}</td>
                <td><span class="badge-neutral">${escapeHtml(STATUS_LABELS[it.status] ?? it.status)}</span></td>
              </tr>`,
            )
            .join('')}
        </tbody>
      </table>`
    : `<p class="muted">备选池暂未收藏意向岗位。</p>`;

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <title>个人职业竞争力诊断报告 · 智岗罗盘</title>
  <style>
    @page { size: A4; margin: 14mm 14mm; }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      padding: 24px 28px 36px;
      color: #0f172a;
      background: #ffffff;
      font-family: 'PingFang SC', 'Microsoft YaHei', 'Noto Sans SC', system-ui, -apple-system, sans-serif;
      font-size: 12.5px;
      line-height: 1.55;
    }
    .num { font-variant-numeric: tabular-nums; }
    .no-print {
      display: flex;
      justify-content: flex-end;
      gap: 8px;
      margin-bottom: 14px;
      padding-bottom: 10px;
      border-bottom: 1px dashed #cbd5e1;
    }
    .print-btn {
      padding: 6px 14px;
      border: 1px solid #0284c7;
      border-radius: 6px;
      background: #0284c7;
      color: #ffffff;
      font-size: 12.5px;
      font-weight: 600;
      cursor: pointer;
    }
    .header {
      padding-bottom: 12px;
      border-bottom: 2px solid #0f172a;
      margin-bottom: 16px;
    }
    .eyebrow {
      font-size: 10.5px;
      letter-spacing: 0.14em;
      text-transform: uppercase;
      color: #0284c7;
      font-weight: 700;
      margin: 0 0 4px;
    }
    h1 {
      margin: 0;
      font-size: 21px;
      line-height: 1.3;
      color: #0f172a;
    }
    .meta {
      margin: 6px 0 0;
      color: #475569;
      font-size: 11.5px;
    }
    .kpi-grid {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: 10px;
      margin-bottom: 16px;
    }
    .kpi {
      padding: 10px 12px;
      border: 1px solid #e2e8f0;
      border-radius: 8px;
      background: #f8fafc;
    }
    .kpi-label { font-size: 11px; color: #64748b; }
    .kpi-val { font-size: 19px; font-weight: 700; color: #0f172a; margin-top: 2px; }
    .kpi-sub { font-size: 11px; color: #64748b; margin-top: 2px; }
    .section {
      margin-bottom: 16px;
      break-inside: avoid;
    }
    h2 {
      margin: 0 0 8px;
      font-size: 14px;
      font-weight: 700;
      color: #0f172a;
      padding-left: 8px;
      border-left: 3px solid #0284c7;
    }
    .quote {
      margin: 0 0 10px;
      padding: 10px 12px;
      border-left: 3px solid #0ea5e9;
      background: #f0f9ff;
      color: #1e293b;
      border-radius: 0 6px 6px 0;
    }
    .chips { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 10px; }
    .chip {
      display: inline-block;
      padding: 2px 8px;
      border-radius: 999px;
      border: 1px solid #cbd5e1;
      background: #f8fafc;
      font-size: 11px;
      color: #334155;
    }
    table {
      width: 100%;
      border-collapse: collapse;
      font-size: 12px;
    }
    th, td {
      padding: 6px 8px;
      border-bottom: 1px solid #e2e8f0;
      text-align: left;
      vertical-align: middle;
    }
    th {
      background: #f8fafc;
      color: #475569;
      font-weight: 600;
      font-size: 11px;
    }
    th.num, td.num { text-align: right; }
    .w-rank { width: 32px; }
    .accent-gap { color: #b45309; font-weight: 700; }
    .badge-ok, .badge-brand, .badge-neutral {
      display: inline-block;
      padding: 1px 6px;
      border-radius: 999px;
      font-size: 10.5px;
      font-weight: 600;
    }
    .badge-ok { background: #dcfce7; color: #166534; }
    .badge-brand { background: #e0f2fe; color: #0369a1; }
    .badge-neutral { background: #f1f5f9; color: #334155; }
    .stack-grid {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: 10px;
    }
    .subcard {
      padding: 10px 12px;
      border: 1px solid #e2e8f0;
      border-radius: 8px;
      background: #fafafa;
    }
    .subcard-head {
      display: flex;
      justify-content: space-between;
      align-items: center;
      gap: 8px;
      margin-bottom: 6px;
    }
    .kv { margin: 3px 0; font-size: 11.5px; color: #334155; }
    .kv span { color: #64748b; }
    .stage-list {
      margin: 8px 0 0;
      padding: 0;
      list-style: none;
      display: flex;
      flex-direction: column;
      gap: 6px;
    }
    .stage-list li {
      padding: 7px 10px;
      border: 1px solid #e2e8f0;
      border-radius: 6px;
      background: #f8fafc;
    }
    .stage-meta {
      display: flex;
      justify-content: space-between;
      gap: 8px;
      margin-bottom: 3px;
    }
    .stage-items { font-size: 11.5px; color: #334155; }
    .funnel-strip {
      display: grid;
      grid-template-columns: repeat(4, minmax(0, 1fr));
      gap: 8px;
      margin-bottom: 10px;
    }
    .funnel-cell {
      padding: 7px 10px;
      border: 1px solid #e2e8f0;
      border-radius: 6px;
      text-align: center;
      background: #f8fafc;
    }
    .funnel-cell b { display: block; font-size: 16px; color: #0f172a; }
    .funnel-cell span { font-size: 11px; color: #64748b; }
    .muted { color: #64748b; margin: 4px 0; }
    .footer {
      margin-top: 20px;
      padding-top: 10px;
      border-top: 1px solid #e2e8f0;
      font-size: 11px;
      color: #64748b;
      display: flex;
      justify-content: space-between;
    }
    @media print {
      body { padding: 0; }
      .no-print { display: none !important; }
    }
  </style>
</head>
<body>
  <div class="no-print">
    <button id="jc-print-btn" type="button" class="print-btn">打印 / 另存 PDF</button>
  </div>
  <header class="header">
    <p class="eyebrow">JOBCOMPASS · CAREER DIAGNOSTIC REPORT</p>
    <h1>个人职业竞争力诊断与冲刺报告</h1>
    <p class="meta">
      求职目标：<strong>${escapeHtml(targetStr)}</strong>
      &nbsp;|&nbsp;数据批次：${escapeHtml(r.dt || r.batchId || '最新')}
      &nbsp;|&nbsp;匹配阈值 θ = ${escapeHtml(formatPercent(r.theta, 0))}
      &nbsp;|&nbsp;生成时间：${escapeHtml(formatDateTime(r.generatedAt))}
    </p>
  </header>

  <section class="kpi-grid">
    <div class="kpi">
      <div class="kpi-label">群体匹配度</div>
      <div class="kpi-val num">${escapeHtml(formatPercent(r.diagnosis.match, 1))}</div>
      <div class="kpi-sub">样本 ${escapeHtml(formatNumber(r.diagnosis.group?.nGroup ?? 0))} 岗</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">当前可投岗位</div>
      <div class="kpi-val num">${escapeHtml(formatNumber(r.diagnosis.eligible))}</div>
      <div class="kpi-sub">目标群共 ${escapeHtml(formatNumber(r.diagnosis.totalInGroup))} 个</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">档案技能数</div>
      <div class="kpi-val num">${escapeHtml(String(profSkills.length))} 项</div>
      <div class="kpi-sub">熟练 ${escapeHtml(String(profCnt))} · 了解 ${escapeHtml(String(famCnt))}</div>
    </div>
    <div class="kpi">
      <div class="kpi-label">意向备选池</div>
      <div class="kpi-val num">${escapeHtml(String(bmCounts.all))} 岗</div>
      <div class="kpi-sub">投递 ${escapeHtml(String(bmCounts.applied))} · 面试 ${escapeHtml(String(bmCounts.interview))} · Offer ${escapeHtml(String(bmCounts.offer))}</div>
    </div>
  </section>

  <section class="section">
    <h2>1. 核心诊断摘要与 Top 5 高优先级缺口</h2>
    ${r.diagnosis.summary?.text ? `<blockquote class="quote">${escapeHtml(r.diagnosis.summary.text)}</blockquote>` : ''}
    ${strengthsHtml}
    ${gapsHtml}
  </section>

  <section class="section">
    <h2>2. 全赛道适配 Top 3 建议</h2>
    ${tracksHtml}
  </section>

  <section class="section">
    <h2>3. 黄金技术栈组合推荐</h2>
    ${stacksHtml}
  </section>

  <section class="section">
    <h2>4. 当前冲刺学习路线进度</h2>
    ${planHtml}
  </section>

  <section class="section">
    <h2>5. 意向备选池与投递漏斗</h2>
    <div class="funnel-strip">
      <div class="funnel-cell"><b class="num">${escapeHtml(String(bmCounts.saved))}</b><span>已收藏</span></div>
      <div class="funnel-cell"><b class="num">${escapeHtml(String(bmCounts.applied))}</b><span>已投递</span></div>
      <div class="funnel-cell"><b class="num">${escapeHtml(String(bmCounts.interview))}</b><span>面试中</span></div>
      <div class="funnel-cell"><b class="num">${escapeHtml(String(bmCounts.offer))}</b><span>已拿 Offer</span></div>
    </div>
    ${bmTableHtml}
  </section>

  <footer class="footer">
    <span>智岗罗盘 JobCompass · 个人求职诊断报告</span>
    <span>生成于 ${escapeHtml(formatDateTime(r.generatedAt))}</span>
  </footer>
</body>
</html>`;
}

function printReport() {
  const r = report.value;
  if (!r) return;
  const win = window.open('', '_blank', 'width=940,height=780');
  if (!win) {
    message.warning('浏览器拦截了打印窗口，请允许弹窗后重试');
    return;
  }
  const html = buildPrintHtml(r);
  win.document.open();
  win.document.write(html);
  win.document.close();
  win.document.getElementById('jc-print-btn')?.addEventListener('click', () => {
    win.print();
  });
  win.focus();
  win.setTimeout(() => {
    win.print();
  }, 200);
}
</script>

<template>
  <n-modal
    v-model:show="show"
    preset="card"
    class="crm"
    :style="{ width: 'min(820px, calc(100vw - 24px))' }"
    :bordered="!isObsidian"
    :mask-closable="true"
  >
    <template #header>
      <div class="crm__head">
        <div class="crm__title-wrap">
          <span class="crm__title-icon"><FileText :size="16" /></span>
          <div class="crm__title-copy">
            <h3 class="crm__title">个人求职诊断与冲刺报告</h3>
            <p class="crm__subtitle">
              {{ report ? `${targetText} · 批次 ${report.dt || report.batchId || '最新'}` : '聚合技能体检、赛道横评、学习路线与意向备选池' }}
            </p>
          </div>
        </div>
        <div class="crm__actions">
          <n-button size="small" quaternary :loading="loading" title="重新生成报告" @click="loadReport(true)">
            <template #icon><RefreshCw :size="14" /></template>
          </n-button>
          <n-button size="small" secondary :disabled="loading || !report" @click="copyMarkdown">
            <template #icon>
              <Check v-if="copied" :size="14" />
              <Copy v-else :size="14" />
            </template>
            {{ copied ? '已复制' : '复制 Markdown' }}
          </n-button>
          <n-button size="small" secondary :disabled="loading || !report" @click="downloadMarkdown">
            <template #icon><Download :size="14" /></template>
            下载 .md 报告
          </n-button>
          <n-button size="small" type="primary" :disabled="loading || !report" @click="printReport">
            <template #icon><Printer :size="14" /></template>
            打印 / 另存 PDF
          </n-button>
        </div>
      </div>
    </template>

    <div class="crm__body">
      <!-- 骨架加载 -->
      <div v-if="loading && !report" class="crm__skeleton">
        <SkeletonBlock :height="76" />
        <SkeletonBlock :lines="4" :height="18" />
        <div class="crm__two-col">
          <SkeletonBlock :height="156" />
          <SkeletonBlock :height="156" />
        </div>
        <SkeletonBlock :height="120" />
      </div>

      <!-- 错误重试 -->
      <div v-else-if="error && !report" class="crm__error" role="alert">
        <AlertTriangle :size="20" />
        <div class="crm__error-copy">
          <b>诊断报告生成失败</b>
          <span>{{ error }}</span>
        </div>
        <n-button size="small" type="primary" @click="loadReport(true)">重试</n-button>
      </div>

      <!-- 报告主体 -->
      <template v-else-if="report">
        <div v-if="!report.profile.skills.length" class="crm__hint">
          <span>当前技能档案为空，完善个人技能后报告诊断将更贴合你的真实竞争力。</span>
          <n-button size="tiny" secondary @click="goProfileCheck">去技能体检</n-button>
        </div>

        <!-- 1. 顶栏汇总条 -->
        <section class="crm__strip">
          <div class="crm__strip-meta">
            <span class="crm__strip-target"><Compass :size="13" />{{ targetText }}</span>
            <span class="crm__strip-batch num">
              批次 {{ report.dt || report.batchId || '最新' }} · θ = {{ formatPercent(report.theta, 0) }} · {{ formatDateTime(report.generatedAt) }}
            </span>
          </div>
          <div class="crm__kpis">
            <div class="crm__kpi">
              <span class="crm__kpi-k">群体匹配度</span>
              <b class="crm__kpi-v num" :class="report.diagnosis.match >= report.theta ? 'is-ok' : 'is-brand'">
                {{ formatPercent(report.diagnosis.match, 1) }}
              </b>
              <span class="crm__kpi-s num">样本 {{ formatNumber(report.diagnosis.group?.nGroup ?? 0) }} 岗</span>
            </div>
            <div class="crm__kpi">
              <span class="crm__kpi-k">当前可投岗位</span>
              <b class="crm__kpi-v num">
                {{ formatNumber(report.diagnosis.eligible) }}<small> / {{ formatNumber(report.diagnosis.totalInGroup) }}</small>
              </b>
              <span class="crm__kpi-s">满足匹配度与学历</span>
            </div>
            <div class="crm__kpi">
              <span class="crm__kpi-k">已登记技能</span>
              <b class="crm__kpi-v num">{{ report.profile.skills.length }}<small> 项</small></b>
              <span class="crm__kpi-s num">熟练 {{ proficientCount }} · 了解 {{ report.profile.skills.length - proficientCount }}</span>
            </div>
            <div class="crm__kpi">
              <span class="crm__kpi-k">意向备选池</span>
              <b class="crm__kpi-v num">{{ report.bookmarks.counts.all }}<small> 岗</small></b>
              <span class="crm__kpi-s num">
                投递 {{ report.bookmarks.counts.applied }} · 面试 {{ report.bookmarks.counts.interview }} · Offer {{ report.bookmarks.counts.offer }}
              </span>
            </div>
          </div>
        </section>

        <!-- 2. 诊断摘要与 Top 5 高优先级缺口 -->
        <section class="crm__card">
          <div class="crm__sec-head">
            <h4><Sparkles :size="14" />诊断摘要与 Top 5 优先缺口</h4>
            <span class="crm__tag">{{ report.diagnosis.summary.method === 'llm' ? '大模型诊断' : '规则汇总' }}</span>
          </div>
          <blockquote v-if="report.diagnosis.summary.text" class="crm__quote">
            {{ report.diagnosis.summary.text }}
          </blockquote>
          <div v-if="report.diagnosis.strengths.length" class="crm__strengths">
            <span class="crm__strengths-k">已具备优势：</span>
            <span v-for="s in report.diagnosis.strengths.slice(0, 8)" :key="s.skillId" class="crm__chip">
              <i :style="{ background: colorOfL1(s.categoryL1) }" />{{ s.skillName }}
            </span>
            <span v-if="report.diagnosis.strengths.length > 8" class="crm__more num">
              +{{ report.diagnosis.strengths.length - 8 }}
            </span>
          </div>
          <div v-if="topGaps.length" class="crm__table-wrap">
            <table class="crm__table">
              <thead>
                <tr>
                  <th class="is-rank">#</th>
                  <th>缺口技能</th>
                  <th class="is-num">渗透率</th>
                  <th class="is-num">预计解锁</th>
                  <th class="is-num">预计学时</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(g, idx) in topGaps" :key="g.skillId">
                  <td class="is-rank num">{{ idx + 1 }}</td>
                  <td>
                    <span class="crm__skill-cell">
                      <i :style="{ background: colorOfL1(g.categoryL1) }" />
                      <b>{{ g.skillName }}</b>
                    </span>
                  </td>
                  <td class="is-num num">{{ formatPercent(g.pen, 1) }}</td>
                  <td class="is-num num is-gap">+{{ formatNumber(g.unlock) }}</td>
                  <td class="is-num num">{{ (g.learnCost ?? 3) * 15 }}h</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="crm__empty">当前目标方向暂无待补齐的高优先级技能缺口。</p>
        </section>

        <!-- 3. 全赛道适配 Top 3 & 黄金技术栈 Top 2 -->
        <div class="crm__two-col">
          <section class="crm__card">
            <div class="crm__sec-head">
              <h4><Target :size="14" />推荐方向 Top 3</h4>
              <span class="crm__sec-sub">全赛道横评</span>
            </div>
            <ul v-if="topTracks.length" class="crm__list">
              <li v-for="(tr, idx) in topTracks" :key="tr.category" class="crm__track">
                <div class="crm__track-top">
                  <span class="crm__rank num">{{ idx + 1 }}</span>
                  <b class="crm__track-name">{{ tr.categoryCn || tr.category }}</b>
                  <span v-if="tr.recommended" class="crm__pill is-ok">推荐</span>
                  <span class="crm__track-match num">{{ formatPercent(tr.match, 0) }}</span>
                </div>
                <div class="crm__track-sub num">
                  <span>可投 {{ formatNumber(tr.eligible) }}/{{ formatNumber(tr.totalInGroup) }}</span>
                  <span>中位 {{ formatSalary(tr.trackMedianSalary) }}</span>
                  <span>冲刺后 {{ formatNumber(tr.eligibleAfterSprint) }} 岗（{{ tr.sprintHours }}h）</span>
                </div>
              </li>
            </ul>
            <p v-else class="crm__empty">暂无赛道横评数据。</p>
          </section>

          <section class="crm__card">
            <div class="crm__sec-head">
              <h4><Layers :size="14" />黄金技术栈 Top 2</h4>
              <span class="crm__sec-sub">共现高溢价组合</span>
            </div>
            <ul v-if="topStacks.length" class="crm__list">
              <li v-for="st in topStacks" :key="st.communityId" class="crm__stack">
                <div class="crm__stack-top">
                  <b class="crm__stack-name">{{ st.communityLabel }}</b>
                  <span class="crm__pill is-brand num">完成 {{ formatPercent(st.completion, 0) }}</span>
                </div>
                <p class="crm__stack-skills">
                  <span>待补：</span>
                  <template v-if="st.missingSkills.length">
                    {{ st.missingSkills.map((x) => x.skillName).join('、') }}
                  </template>
                  <template v-else>已全部掌握</template>
                </p>
                <div class="crm__stack-foot num">
                  <span class="is-gap">+{{ formatNumber(st.unlockJobs) }} 岗 · {{ st.missingHours }}h</span>
                  <span>
                    中位 {{ formatSalary(st.stackMedianSalary) }}
                    <template v-if="st.bundlePremium != null">（{{ formatSignedPercent(st.bundlePremium, 1) }}）</template>
                  </span>
                </div>
              </li>
            </ul>
            <p v-else class="crm__empty">当前方向暂无足够社区共现数据。</p>
          </section>
        </div>

        <!-- 4. 学习路线进度 & 备选池漏斗 -->
        <div class="crm__two-col">
          <section class="crm__card">
            <div class="crm__sec-head">
              <h4><Route :size="14" />当前学习路线进度</h4>
              <span v-if="planSummary" class="crm__sec-sub num">
                {{ planSummary.done }} / {{ planSummary.total }} 项（{{ planSummary.pct }}%）
              </span>
            </div>
            <template v-if="planSummary">
              <div class="crm__bar" role="progressbar" :aria-valuenow="planSummary.pct" aria-valuemin="0" aria-valuemax="100">
                <span :style="{ width: `${planSummary.pct}%` }" />
              </div>
              <p class="crm__plan-meta num">
                {{ planSummary.plan.weeks }} 周 × {{ planSummary.plan.hoursPerWeek }} 学时/周 · 起点可投 {{ formatNumber(planSummary.plan.baseline) }} 岗
              </p>
              <ul class="crm__stages">
                <li v-for="st in planSummary.stages" :key="st.index" class="crm__stage">
                  <div class="crm__stage-head">
                    <b>第 {{ st.index }} 阶段</b>
                    <span class="num">W{{ st.weekFrom }}–W{{ st.weekTo }} · {{ st.hours }}h · 末可投 {{ formatNumber(st.eligibleAfter) }}</span>
                  </div>
                  <div class="crm__stage-items">
                    <span
                      v-for="it in st.items"
                      :key="it.skillId"
                      class="crm__stage-chip"
                      :class="{ 'is-done': it.done }"
                    >
                      {{ it.done ? '✓' : '·' }} {{ it.skillName }}
                    </span>
                  </div>
                </li>
              </ul>
            </template>
            <p v-else class="crm__empty">尚未生成学习路线，可在「学习路线」页一键排期。</p>
          </section>

          <section class="crm__card">
            <div class="crm__sec-head">
              <h4><BookmarkCheck :size="14" />意向备选池漏斗</h4>
              <span class="crm__sec-sub num">共 {{ report.bookmarks.counts.all }} 个</span>
            </div>
            <div class="crm__funnel">
              <div v-for="st in FUNNEL_STAGES" :key="st.key" class="crm__funnel-cell" :data-tone="st.tone">
                <b class="num">{{ report.bookmarks.counts[st.key] }}</b>
                <span>{{ st.label }}</span>
              </div>
            </div>
            <ul v-if="topBookmarks.length" class="crm__bms">
              <li v-for="bm in topBookmarks" :key="bm.jobId" class="crm__bm">
                <div class="crm__bm-main">
                  <b :title="bm.jobTitle || bm.jobId">{{ bm.jobTitle || bm.jobId }}</b>
                  <span>{{ bm.companyName || '未知企业' }} · {{ bm.city || '未知城市' }}</span>
                </div>
                <div class="crm__bm-tags">
                  <span v-if="bm.matchScore != null" class="crm__pill num" :class="matchBadgeTone(bm)">
                    {{ formatPercent(bm.matchScore, 0) }}
                  </span>
                  <span class="crm__pill is-neutral">{{ STATUS_LABELS[bm.status] ?? bm.status }}</span>
                </div>
              </li>
            </ul>
            <p v-else class="crm__empty">备选池暂未收藏意向岗位。</p>
          </section>
        </div>
      </template>
    </div>
  </n-modal>
</template>

<style scoped>
.crm__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  width: 100%;
  padding-right: 12px;
}
.crm__title-wrap {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1 1 240px;
  min-width: 0;
}
.crm__title-copy {
  min-width: 0;
  flex: 1;
}
.crm__title-icon {
  display: grid;
  place-items: center;
  flex-shrink: 0;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-ctl);
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 12%, var(--surface-sunken));
  border: 1px solid color-mix(in srgb, var(--brand) 30%, var(--line));
}
.crm__title {
  margin: 0;
  font-size: var(--fs-16);
  font-weight: 600;
  line-height: 22px;
  color: var(--text-1);
}
.crm__subtitle {
  margin: 1px 0 0;
  font-size: var(--fs-12);
  color: var(--text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crm__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.crm__body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-height: 72vh;
  padding-right: 2px;
  overflow-y: auto;
}
.crm__skeleton {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.crm__error {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--risk) 45%, var(--line));
  background: color-mix(in srgb, var(--risk) 8%, var(--surface-sunken));
  color: var(--risk);
}
.crm__error-copy {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.crm__error-copy b {
  font-size: var(--fs-14);
}
.crm__error-copy span {
  font-size: var(--fs-12);
  color: var(--text-2);
}
.crm__hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  border-radius: var(--radius-ctl);
  border: 1px solid color-mix(in srgb, var(--gap) 40%, var(--line));
  background: color-mix(in srgb, var(--gap) 8%, var(--surface-sunken));
  font-size: var(--fs-12);
  color: var(--text-2);
}

/* 1. Top summary strip */
.crm__strip {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.crm__strip-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  font-size: var(--fs-12);
}
.crm__strip-target {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-weight: 600;
  color: var(--text-1);
}
.crm__strip-target svg {
  color: var(--brand);
}
.crm__strip-batch {
  color: var(--text-3);
}
.crm__kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}
.crm__kpi {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-1, var(--surface));
}
.crm__kpi-k {
  font-size: 11px;
  color: var(--text-3);
}
.crm__kpi-v {
  font-size: var(--fs-20);
  font-weight: 700;
  line-height: 24px;
  color: var(--text-1);
}
.crm__kpi-v.is-ok { color: var(--ok); }
.crm__kpi-v.is-brand { color: var(--brand); }
.crm__kpi-v small {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-3);
}
.crm__kpi-s {
  font-size: 11px;
  color: var(--text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* Section cards */
.crm__card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  border-radius: var(--radius-ctl);
  border: 1px solid var(--line);
  background: var(--surface-2, var(--surface-sunken));
  min-width: 0;
}
.crm__two-col {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.crm__sec-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.crm__sec-head h4 {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}
.crm__sec-head h4 svg {
  color: var(--brand);
}
.crm__sec-sub {
  font-size: 11.5px;
  color: var(--text-3);
}
.crm__tag {
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11px;
  color: var(--text-2);
}
.crm__quote {
  margin: 0;
  padding: 9px 12px;
  border-left: 2px solid var(--brand);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
  background: color-mix(in srgb, var(--brand) 7%, var(--surface-sunken));
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text-1);
}
.crm__strengths {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.crm__strengths-k {
  font-size: 11.5px;
  color: var(--text-3);
}
.crm__chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-sunken);
  font-size: 11.5px;
  color: var(--text-2);
}
.crm__chip i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
}
.crm__more {
  font-size: 11.5px;
  color: var(--text-3);
}

/* Gaps table */
.crm__table-wrap {
  overflow-x: auto;
}
.crm__table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12.5px;
}
.crm__table th,
.crm__table td {
  padding: 6px 8px;
  border-bottom: 1px solid var(--line);
  text-align: left;
}
.crm__table th {
  font-size: 11.5px;
  font-weight: 500;
  color: var(--text-3);
}
.crm__table tbody tr:last-child td {
  border-bottom: 0;
}
.crm__table .is-rank {
  width: 28px;
  color: var(--text-3);
}
.crm__table .is-num {
  text-align: right;
  white-space: nowrap;
}
.crm__table td.is-gap {
  font-weight: 600;
  color: var(--gap);
}
.crm__skill-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text-1);
}
.crm__skill-cell i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex-shrink: 0;
}

/* Tracks & Golden Stacks */
.crm__list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.crm__track,
.crm__stack {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.crm__track-top,
.crm__stack-top {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.crm__rank {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: color-mix(in srgb, var(--brand) 14%, transparent);
  color: var(--brand);
  font-size: 11px;
  font-weight: 700;
  flex-shrink: 0;
}
.crm__track-name,
.crm__stack-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-size: 12.5px;
  color: var(--text-1);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crm__track-match {
  font-size: 13px;
  font-weight: 700;
  color: var(--brand);
  flex-shrink: 0;
}
.crm__track-sub,
.crm__stack-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 10px;
  font-size: 11.5px;
  color: var(--text-2);
}
.crm__stack-skills {
  margin: 0;
  font-size: 11.5px;
  color: var(--text-2);
  line-height: 1.45;
}
.crm__stack-skills span {
  color: var(--text-3);
}
.crm__stack-foot .is-gap {
  color: var(--gap);
  font-weight: 600;
}

/* Plan progress */
.crm__bar {
  height: 5px;
  border-radius: 999px;
  background: var(--surface-sunken);
  border: 1px solid var(--line);
  overflow: hidden;
}
.crm__bar span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--brand);
  transition: width var(--dur-2) var(--ease);
}
.crm__plan-meta {
  margin: 0;
  font-size: 11.5px;
  color: var(--text-3);
}
.crm__stages {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.crm__stage {
  padding: 7px 9px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.crm__stage-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 4px;
  font-size: 11.5px;
}
.crm__stage-head b {
  color: var(--text-1);
}
.crm__stage-head span {
  color: var(--text-3);
}
.crm__stage-items {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 6px;
}
.crm__stage-chip {
  font-size: 11px;
  color: var(--text-2);
}
.crm__stage-chip.is-done {
  color: var(--ok);
}

/* Shortlist funnel inside modal */
.crm__funnel {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 6px;
}
.crm__funnel-cell {
  --tone: var(--brand);
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 6px 4px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.crm__funnel-cell[data-tone='violet'] { --tone: var(--brand-2); }
.crm__funnel-cell[data-tone='gap'] { --tone: var(--gap); }
.crm__funnel-cell[data-tone='ok'] { --tone: var(--ok); }
.crm__funnel-cell b {
  font-size: 15px;
  line-height: 20px;
  color: var(--tone);
}
.crm__funnel-cell span {
  font-size: 11px;
  color: var(--text-3);
}
.crm__bms {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.crm__bm {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 8px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
  background: var(--surface-sunken);
}
.crm__bm-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.crm__bm-main b {
  font-size: 12px;
  color: var(--text-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crm__bm-main span {
  font-size: 11px;
  color: var(--text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crm__bm-tags {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

/* Shared compact pills */
.crm__pill {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}
.crm__pill.is-ok {
  color: var(--ok);
  background: color-mix(in srgb, var(--ok) 14%, transparent);
}
.crm__pill.is-brand {
  color: var(--brand);
  background: color-mix(in srgb, var(--brand) 14%, transparent);
}
.crm__pill.is-gap {
  color: var(--gap);
  background: color-mix(in srgb, var(--gap) 14%, transparent);
}
.crm__pill.is-risk {
  color: var(--risk);
  background: color-mix(in srgb, var(--risk) 14%, transparent);
}
.crm__pill.is-muted,
.crm__pill.is-neutral {
  color: var(--text-2);
  background: var(--surface-1, var(--surface));
  border: 1px solid var(--line);
  font-weight: 500;
}
.crm__empty {
  margin: 0;
  font-size: var(--fs-12);
  color: var(--text-3);
}

@media (max-width: 680px) {
  .crm__kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .crm__two-col {
    grid-template-columns: 1fr;
  }
}
</style>
