/**
 * 数据大屏两侧面板的 ECharts 配置（1920×1080 设计稿尺寸，字号比业务页大一档）。
 * 只放纯函数：输入接口数据，输出 option；颜色只取令牌与技能大类色板。
 */
import type { CategoryDist, CooccurGraph, EmergingTrend, IndustryDist, SalaryCross, SkillRank } from '@/api/types';
import { alpha, cssVar, mix } from '@/theme/cssVar';
import { colorOfL1, salaryColor } from '@/theme/skillColors';
import { formatNumber, formatPercent, formatSalary } from '@/utils/format';
import { escapeHtml } from '@/utils/escape';
import {
  asOption,
  categoryColor,
  communityColor,
  emergingGroups,
  graphLayout,
  groupColor,
  groupName,
  hatchDecal,
  isBaseline,
  labelOnSalary,
  extent,
  tipRow,
  tipTitle,
} from '@/views/insight/shared';

const num = () => cssVar('--font-num');

/** 岗位类别玫瑰（支持点击选中某类别高亮联动，右侧图例由页面用 HTML 画） */
export function roseOption(rows: CategoryDist[], activeCode: string | null = null, obsidian = false) {
  const borderCut = obsidian ? cssVar('--surface-1') : cssVar('--bg-0');
  return asOption({
    tooltip: {
      formatter: (p: { data: { r: CategoryDist } }) =>
        tipTitle(p.data.r.categoryCn ?? p.data.r.jobCategory) +
        tipRow(categoryColor(p.data.r.jobCategory), '岗位数', `${formatNumber(p.data.r.jobCnt)}（${formatPercent(p.data.r.share)}）`) +
        tipRow(cssVar('--salary-2'), '薪资中位数', formatSalary(p.data.r.salaryMedian)) +
        `<div style="margin-top:4px;font-size:11px;color:${escapeHtml(cssVar('--brand'))}">点击联动右侧技能词云与星图</div>`,
    },
    series: [
      {
        id: 'rose',
        type: 'pie',
        roseType: 'area',
        radius: ['18%', '92%'],
        center: ['50%', '50%'],
        selectedMode: false,
        label: { show: false },
        itemStyle: {
          borderRadius: 5,
          borderColor: borderCut,
          borderWidth: 1.5,
          shadowBlur: obsidian ? 0 : 18,
          shadowColor: obsidian ? 'transparent' : alpha(cssVar('--brand'), 0.3),
        },
        data: rows.map((r) => {
          const isSelected = activeCode === r.jobCategory;
          const isDimmed = activeCode != null && !isSelected;
          const c = categoryColor(r.jobCategory);
          return {
            name: r.categoryCn ?? r.jobCategory,
            value: r.jobCnt,
            r,
            selected: isSelected,
            itemStyle: {
              color: c,
              opacity: isDimmed ? 0.32 : 1,
              borderColor: isSelected ? '#ffffff' : borderCut,
              borderWidth: isSelected ? 2 : 1.5,
              shadowBlur: obsidian ? (isSelected ? 8 : 0) : isSelected ? 26 : 16,
              shadowColor: obsidian ? (isSelected ? alpha(c, 0.45) : 'transparent') : isSelected ? c : alpha(cssVar('--brand'), 0.25),
            },
          };
        }),
      },
    ],
  });
}

/** 学历 × 经验薪资中位数热力（小样本格斜纹、不着色；全行不足 30 样本的学历档自动隐藏） */
export function crossOption(rows: SalaryCross[], obsidian = false) {
  const allEdus = [...new Map(rows.map((r) => [r.educationLevel, r.eduSort ?? 99])).entries()].sort((a, b) => a[1] - b[1]).map(([e]) => e);
  const isValid = (r: SalaryCross) => !r.smallSample && (r.n ?? 0) >= 30 && r.median != null;
  const allOk = rows.filter(isValid);
  const validEdus = new Set(allOk.map((r) => r.educationLevel));
  const edus = validEdus.size > 0 ? allEdus.filter((e) => validEdus.has(e)) : allEdus;
  const keepEdu = new Set(edus);
  const exps = [...new Map(rows.map((r) => [r.expBucket, { label: r.expLabel || r.expBucket, sort: r.expSort ?? 99 }])).entries()].sort(
    (a, b) => a[1].sort - b[1].sort,
  );
  const xi = new Map(exps.map(([code], i) => [code, i]));
  const yi = new Map(edus.map((e, i) => [e, i]));
  const ok = allOk.filter((r) => keepEdu.has(r.educationLevel));
  const low = rows.filter((r) => keepEdu.has(r.educationLevel) && !isValid(r));
  const [lo, hi] = extent(ok.map((r) => r.median!));
  const span = hi - lo || 1;
  const shortExp = (l: string) => l.replace('经验', '').replace(/\s/g, '');
  const cellBorder = obsidian ? cssVar('--surface-1') : cssVar('--bg-0');
  return asOption({
    grid: obsidian ? { left: 2, right: 2, top: 4, bottom: 2, containLabel: true } : { left: 4, right: 4, top: 4, bottom: 4, containLabel: true },
    tooltip: {
      formatter: (p: { data: { r: SalaryCross } }) => {
        const r = p.data.r;
        const head = tipTitle(`${r.educationLevel} × ${r.expLabel ?? r.expBucket}`);
        return !isValid(r)
          ? `${head}样本不足（n=${escapeHtml(formatNumber(r.n))}）`
          : `${head}中位数 ${escapeHtml(formatSalary(r.median, false))}（n=${escapeHtml(formatNumber(r.n))}）`;
      },
    },
    xAxis: { type: 'category', data: exps.map(([, v]) => shortExp(v.label)), axisLabel: { color: cssVar('--text-2'), fontSize: obsidian ? 10.5 : 11, interval: 0 }, axisLine: { show: false } },
    yAxis: { type: 'category', data: edus, axisLabel: { color: cssVar('--text-2'), fontSize: obsidian ? 11 : 12 }, axisLine: { show: false } },
    visualMap: [
      { type: 'continuous', show: false, seriesIndex: 0, min: lo, max: hi, inRange: { color: salaryStopsList() } },
      { type: 'continuous', show: false, seriesIndex: 1, min: 0, max: 1, inRange: { color: [alpha(cssVar('--text-3'), 0.1), alpha(cssVar('--text-3'), 0.1)] } },
    ],
    series: [
      {
        type: 'heatmap',
        itemStyle: { borderColor: cellBorder, borderWidth: 2, borderRadius: 3 },
        ...(obsidian ? { emphasis: { itemStyle: { shadowBlur: 0, borderColor: '#ffffff', borderWidth: 1.5 } } } : {}),
        label: { show: true, fontFamily: num(), fontWeight: 600, fontSize: obsidian ? 11 : 12, formatter: (p: { data: { r: SalaryCross } }) => formatSalary(p.data.r.median) },
        data: ok.map((r) => ({ value: [xi.get(r.expBucket), yi.get(r.educationLevel), r.median], r, label: { color: labelOnSalary((r.median! - lo) / span) } })),
      },
      {
        type: 'heatmap',
        itemStyle: { borderColor: cellBorder, borderWidth: 2, borderRadius: 3, decal: hatchDecal() },
        label: { show: false },
        data: low.map((r) => ({ value: [xi.get(r.expBucket), yi.get(r.educationLevel), 0], r })),
      },
    ],
  });
}

const salaryStopsList = () => ['--salary-0', '--salary-1', '--salary-2', '--salary-3'].map(cssVar);

/** 行业矩形树：面积 = 岗位数，颜色 = 薪资中位数 */
export function industryOption(rows: IndustryDist[], obsidian = false) {
  const list = rows.filter((r) => (r.jobCnt ?? 0) > 0);
  const total = list.reduce((a, r) => a + (r.jobCnt ?? 0), 0) || 1;
  const [lo, hi] = extent(list.map((r) => r.salaryMedian).filter((v): v is number => v != null));
  const span = hi - lo || 1;
  return asOption({
    tooltip: {
      formatter: (p: { data?: { r?: IndustryDist } }) => {
        const r = p?.data?.r;
        if (!r) return '';
        return (
          tipTitle(r.industryL1) +
          tipRow(cssVar('--brand'), '岗位数', `${formatNumber(r.jobCnt)}（${formatPercent(r.share)}）`) +
          tipRow(salaryColor((((r.salaryMedian ?? lo) - lo) / span)), '薪资中位数', formatSalary(r.salaryMedian))
        );
      },
    },
    series: [
      {
        type: 'treemap',
        top: 0,
        left: 0,
        right: 0,
        bottom: 0,
        roam: false,
        nodeClick: false,
        breadcrumb: { show: false },
        squareRatio: 1,
        itemStyle: { borderColor: obsidian ? cssVar('--surface-1') : cssVar('--bg-0'), borderWidth: 2, gapWidth: 2, borderRadius: obsidian ? 3 : 4 },
        ...(obsidian ? { emphasis: { itemStyle: { shadowBlur: 0, borderColor: 'rgba(255,255,255,0.45)' } } } : {}),
        label: {
          show: true,
          fontSize: 13,
          fontWeight: 600,
          lineHeight: 17,
          padding: [2, 4],
          overflow: 'none',
          formatter: (p: { name?: string; data?: { r?: IndustryDist } }) => {
            const r = p?.data?.r;
            if (!r) return p?.name ?? '';
            return `${p.name ?? ''}\n{v|${formatSalary(r.salaryMedian)}}`;
          },
          rich: { v: { fontSize: 11, fontFamily: num() } },
        },
        data: list.map((r) => {
          const share = (r.jobCnt ?? 0) / total;
          const t = ((r.salaryMedian ?? lo) - lo) / span;
          const c = labelOnSalary(t);
          // 面积不足 4.5% 的小块隐藏文字，避免出现单字残缺（悬停仍展示完整行业与薪资）
          if (share < 0.045) {
            return { name: r.industryL1, value: r.jobCnt, r, itemStyle: { color: salaryColor(t) }, label: { show: false } };
          }
          // 中等块（4.5%–9%）仅展示简洁行业名，不显示薪资副行
          if (share < 0.09) {
            const parts = r.industryL1.split('/').filter(Boolean);
            const concise = r.industryL1.length > 4 && parts.length > 1 ? parts.slice(0, 2).join('\n') : r.industryL1;
            return {
              name: r.industryL1,
              value: r.jobCnt,
              r,
              itemStyle: { color: salaryColor(t) },
              label: { show: true, color: c, fontSize: 11, fontWeight: 600, lineHeight: 14, overflow: 'none', formatter: () => concise },
            };
          }
          return { name: r.industryL1, value: r.jobCnt, r, itemStyle: { color: salaryColor(t) }, label: { show: true, color: c, overflow: 'none', rich: { v: { color: c } } } };
        }),
      },
    ],
  });
}

/** 技能词云：字号 ∝ √渗透率，颜色 = 技能大类 */
export function cloudOption(rows: SkillRank[], obsidian = false) {
  const topRank = new Map<string, number>();
  let minPen = 0;
  let penSpan = 1;
  if (obsidian) {
    const catWeight = new Map<string, number>();
    for (const r of rows) {
      const cat = r.categoryL1;
      if (!cat || cat === 'other') continue;
      const w = (r.jobCnt ?? 0) > 0 ? r.jobCnt! : (r.pen ?? 0);
      catWeight.set(cat, (catWeight.get(cat) ?? 0) + w);
    }
    [...catWeight.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, 5)
      .forEach(([cat], idx) => topRank.set(cat, idx));
    const [lo, hi] = extent(rows.map((r) => r.pen ?? 0));
    minPen = lo;
    penSpan = hi - lo || 1;
  }
  const wordColor = (r: SkillRank): string => {
    if (!obsidian) return colorOfL1(r.categoryL1);
    const rank = r.categoryL1 ? topRank.get(r.categoryL1) : undefined;
    if (rank !== undefined) {
      return mix(mix(colorOfL1(r.categoryL1), '#cbd5e1', 0.08), '#5b6b84', rank * 0.11);
    }
    return mix('#5b6b84', '#94a3b8', Math.sqrt(Math.max(0, ((r.pen ?? 0) - minPen) / penSpan)));
  };
  return asOption({
    tooltip: {
      formatter: (p: { data: { r: SkillRank } }) =>
        tipTitle(p.data.r.skillName ?? p.data.r.skillId) + tipRow(wordColor(p.data.r), '渗透率', formatPercent(p.data.r.pen)),
    },
    series: [
      {
        type: 'wordCloud',
        shape: 'circle',
        keepAspect: false,
        left: 'center',
        top: 'center',
        width: '100%',
        height: '100%',
        sizeRange: obsidian ? [11, 34] : [12, 40],
        rotationRange: [0, 0],
        gridSize: obsidian ? 3 : 4,
        drawOutOfBound: false,
        shrinkToFit: false,
        layoutAnimation: false,
        textStyle: { fontFamily: cssVar('--font-sans'), fontWeight: 600 },
        emphasis: {
          focus: 'self',
          textStyle: obsidian
            ? { textShadowBlur: 0, textShadowColor: 'transparent' }
            : { textShadowBlur: 12, textShadowColor: alpha(cssVar('--brand'), 0.8) },
        },
        data: rows.map((r) => ({ name: r.skillName ?? r.skillId, value: Math.sqrt(r.pen ?? 0), r, textStyle: { color: wordColor(r) } })),
      },
    ],
  });
}

/** AI 新兴技能渗透：各组整体折线 + Wilson 95% 置信带 */
export function trendOption(rows: EmergingTrend[], obsidian = false) {
  const windows = [...new Map(rows.map((r) => [r.windowId, { id: r.windowId, label: r.windowLabel ?? r.windowId, sort: r.sortNo ?? 99, n: r.nJobs }])).values()].sort(
    (a, b) => a.sort - b.sort,
  );
  const series: Record<string, unknown>[] = [];
  const groups = emergingGroups.filter((g) => rows.some((r) => r.emergingGroup === g));
  groups.forEach((g) => {
    const pts = windows.map((w) => rows.find((r) => r.windowId === w.id && r.emergingGroup === g && r.skillId === '_ALL_') ?? null);
    const color = groupColor(g);
    const stack = `ci-${g}`;
    series.push(
      { id: `${g}-lo`, type: 'line', stack, symbol: 'none', silent: true, lineStyle: { opacity: 0 }, tooltip: { show: false }, data: pts.map((p) => p?.ciLow ?? null) },
      {
        id: `${g}-band`,
        type: 'line',
        stack,
        symbol: 'none',
        silent: true,
        lineStyle: { opacity: 0 },
        areaStyle: { color: alpha(color, isBaseline(g) ? (obsidian ? 0.06 : 0.08) : obsidian ? 0.12 : 0.18) },
        tooltip: { show: false },
        data: pts.map((p) => (p?.ciHigh != null && p.ciLow != null ? p.ciHigh - p.ciLow : null)),
      },
      {
        id: g,
        name: groupName(g),
        type: 'line',
        symbol: 'circle',
        symbolSize: obsidian ? 4.5 : 6,
        showSymbol: true,
        itemStyle: obsidian ? { color, borderColor: '#14161b', borderWidth: 1.5 } : { color },
        lineStyle: {
          color,
          width: obsidian ? (isBaseline(g) ? 1.25 : 2) : isBaseline(g) ? 1.5 : 2.5,
          type: isBaseline(g) ? 'dashed' : 'solid',
          shadowBlur: obsidian ? 0 : isBaseline(g) ? 0 : 8,
          shadowColor: obsidian ? 'transparent' : color,
        },
        data: pts.map((p) => (p ? { value: p.pen, p } : null)),
      },
    );
  });
  const shortLabel = (l: string) => l.replace(/20(\d\d)-/g, '$1.').replace('～', '–');
  return asOption({
    legend: { top: 0, left: 0, itemGap: obsidian ? 8 : 12, textStyle: { fontSize: obsidian ? 11 : 12, color: cssVar('--text-2') }, data: groups.map(groupName) },
    grid: { left: 4, right: 10, top: 30, bottom: 2, containLabel: true },
    tooltip: {
      trigger: 'axis',
      formatter: (ps: { seriesName: string; color: string; data: { p?: EmergingTrend } | null }[]) => {
        const valid = ps.filter((p) => p.data?.p);
        if (!valid.length) return '';
        const w = valid[0]!.data!.p!;
        return (
          tipTitle(`${w.windowLabel}（n=${formatNumber(w.nJobs)}）`) +
          valid.map((p) => tipRow(p.color, p.seriesName, `${formatPercent(p.data!.p!.pen)} [${formatPercent(p.data!.p!.ciLow)}, ${formatPercent(p.data!.p!.ciHigh)}]`)).join('')
        );
      },
    },
    xAxis: { type: 'category', boundaryGap: true, data: windows.map((w) => shortLabel(w.label)), axisLabel: { color: cssVar('--text-2'), fontSize: obsidian ? 10.5 : 11, interval: 0 } },
    yAxis: { type: 'value', splitNumber: 3, axisLabel: { formatter: (v: number) => formatPercent(v, 0), fontSize: 11 } },
    series,
  });
}

/**
 * 小面板里把星图摊满：每个轴上取「名次位置」与「线性位置」各半，保留左右、上下的先后次序（簇仍聚在一起），
 * 同时避免少数离群节点把其余节点挤到一角；再按面板宽高比拉伸。
 */
function spread(pos: Map<string, [number, number]>, aspect: number): Map<string, [number, number]> {
  const ids = [...pos.keys()];
  const axis = (k: 0 | 1) => {
    const vals = ids.map((id) => pos.get(id)![k]);
    const [lo, hi] = extent(vals);
    const order = vals.map((v, i) => [v, i] as const).sort((a, b) => a[0] - b[0]);
    const rankPos = new Array<number>(vals.length);
    order.forEach(([, i], r) => (rankPos[i] = vals.length > 1 ? r / (vals.length - 1) : 0.5));
    return vals.map((v, i) => 0.5 * rankPos[i]! + 0.5 * (hi > lo ? (v - lo) / (hi - lo) : 0.5));
  };
  const xs = axis(0);
  const ys = axis(1);
  return new Map(ids.map((id, i) => [id, [xs[i]! * aspect, ys[i]!]]));
}

/** 技能共现迷你星图：取渗透率前 limit 个节点与它们之间的边，后端坐标固定布局 */
export function miniGraphOption(graph: CooccurGraph, limit = 48, aspect = 1.8, obsidian = false) {
  const nodes = [...graph.nodes].sort((a, b) => (b.pen ?? 0) - (a.pen ?? 0)).slice(0, limit);
  const keep = new Set(nodes.map((n) => n.skillId));
  const links = graph.links.filter((l) => keep.has(l.skillA) && keep.has(l.skillB));
  const pos = spread(graphLayout(nodes), aspect);
  const communities = [...new Set(graph.nodes.map((n) => n.communityId ?? -1))].sort((a, b) => a - b);
  const maxPen = Math.max(...nodes.map((n) => n.pen ?? 0), 0.0001);
  const maxLift = Math.max(...links.map((l) => Math.log2(Math.max(l.lift ?? 1, 1))), 1);
  return asOption({
    tooltip: {
      formatter: (p: { dataType: string; data: { n?: { skillName?: string; pen?: number; communityLabel?: string }; l?: { aName?: string; bName?: string; lift?: number } } }) => {
        if (p.dataType === 'edge') return p.data.l ? `${escapeHtml(p.data.l.aName)} ⇄ ${escapeHtml(p.data.l.bName)}<br/>lift ${(p.data.l.lift ?? 0).toFixed(2)}` : '';
        const n = p.data.n;
        return n ? tipTitle(n.skillName ?? '') + `渗透率 ${escapeHtml(formatPercent(n.pen))}<br/>技能栈 ${escapeHtml(n.communityLabel ?? '—')}` : '';
      },
    },
    series: [
      {
        type: 'graph',
        layout: 'none',
        top: '10%',
        bottom: '10%',
        left: '8%',
        right: '18%',
        roam: false,
        draggable: false,
        lineStyle: { color: 'source', curveness: 0.2 },
        label: { position: 'right', distance: 5, padding: [2, 4], overflow: 'none', fontSize: 11, color: cssVar('--text-1'), textShadowColor: obsidian ? cssVar('--surface-1') : cssVar('--bg-0'), textShadowBlur: obsidian ? 3 : 4 },
        labelLayout: { hideOverlap: true },
        emphasis: {
          focus: 'adjacency',
          label: { show: true },
          lineStyle: { width: 2.5, opacity: 0.9 },
          ...(obsidian ? { itemStyle: { shadowBlur: 0, borderColor: '#ffffff', borderWidth: 1.5 } } : {}),
        },
        blur: { itemStyle: { opacity: 0.12 }, lineStyle: { opacity: 0.03 } },
        data: nodes.map((n, i) => {
          const color = communityColor(communities.indexOf(n.communityId ?? -1));
          const [x, y] = pos.get(n.skillId) ?? [0, 0];
          return {
            id: n.skillId,
            name: n.skillName ?? n.skillId,
            x,
            y,
            n,
            symbolSize: 5 + Math.sqrt((n.pen ?? 0) / maxPen) * 22,
            itemStyle: obsidian
              ? { color, borderColor: '#14161b', borderWidth: i < 6 ? 1.5 : 0, shadowBlur: 0, shadowColor: 'transparent' }
              : { color, shadowBlur: 16, shadowColor: color },
            label: { show: i < 10, position: x > aspect * 0.85 ? 'left' : 'right' },
          };
        }),
        links: links.map((l) => {
          const t = Math.log2(Math.max(l.lift ?? 1, 1)) / maxLift;
          return { source: l.skillA, target: l.skillB, l, lineStyle: { width: 0.4 + t * 2.4, opacity: 0.15 + t * 0.4 } };
        }),
      },
    ],
  });
}
