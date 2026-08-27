import { http, unwrap, useMock } from '@/api/http';
import { mockAgentChat } from '@/mock/data';
import type { AgentChartTarget, AgentChatRequest, AgentChatResult, CitedMetric } from '@/types';

function normalizeMetric(metric: CitedMetric | Record<string, unknown>, index: number): CitedMetric {
  if ('label' in metric && 'value' in metric && 'source' in metric) {
    return metric as CitedMetric;
  }
  const entries = Object.entries(metric).filter(([, value]) => value !== null && value !== undefined);
  const [firstKey, firstValue] = entries[0] || [`指标 ${index + 1}`, '-'];
  return {
    label: String(firstKey),
    value: String(firstValue),
    source: 'MariaDB 指标表',
  };
}

function normalizeAgentResult(result: AgentChatResult): AgentChatResult {
  return {
    ...result,
    chartTarget: normalizeChartTarget(result.chartTarget),
    citedMetrics: (result.citedMetrics || []).slice(0, 6).map(normalizeMetric),
  };
}

function normalizeChartTarget(target?: AgentChartTarget | Record<string, unknown> | null): AgentChartTarget | null {
  if (!target || typeof target !== 'object') return null;
  const rawRoute = typeof target.route === 'string' ? target.route : '';
  if (!rawRoute.startsWith('/')) return null;

  const [routePath, queryString] = rawRoute.split('?');
  const filters: Record<string, unknown> = {};
  if (queryString) {
    new URLSearchParams(queryString).forEach((value, key) => {
      filters[key] = value;
    });
  }
  if (target.filters && typeof target.filters === 'object') {
    Object.assign(filters, target.filters as Record<string, unknown>);
  }

  const tabFromQuery = typeof filters.tab === 'string' ? filters.tab : '';
  const tabFromTarget = typeof target.tab === 'string' && target.tab ? target.tab : '';
  const tab = tabFromTarget || tabFromQuery || null;
  if (tab) {
    filters.tab = tab;
  }

  return {
    route: routePath,
    tab,
    label: typeof target.label === 'string' && target.label ? target.label : undefined,
    filters: Object.keys(filters).length ? filters : null,
  };
}

export async function sendAgentMessage(payload: AgentChatRequest): Promise<AgentChatResult> {
  const result = useMock
    ? await mockAgentChat(payload)
    : await unwrap<AgentChatResult>(http.post('/api/agent/chat', payload));
  return normalizeAgentResult(result);
}
