import { http, normalizePageResult, unwrap, withApiFallback } from '@/api/http';
import { delay, paginate, pipelineLatest } from '@/mock/data';
import type { OverviewMetrics, PageResult, PipelineLatest, PipelineStage, PipelineStageStatus } from '@/types';

type PipelineRunRow = Partial<{
  runId: number;
  pipelineName: string;
  stageName: string;
  status: string;
  inputPath: string;
  outputPath: string;
  rowCount: number;
  message: string;
  startedAt: string;
  finishedAt: string;
  createdAt: string;
  cleanPath: string;
  hdfsPath: string;
  sparkOutputPath: string;
  dataxTarget: string;
  syncedAt: string;
  observedStageCount: number;
  expectedStageCount: number;
  warnings: string[];
  stages: PipelineStageRaw[];
}>;

type PipelineStageRaw = Omit<Partial<PipelineStage>, 'status'> & {
  stageName?: string;
  status?: string | null;
};

const stageLabels: Record<string, string> = {
  clean: 'Clean JSONL',
  clean_jsonl: 'Clean JSONL',
  flume: 'Flume Spooldir',
  hdfs: 'HDFS',
  spark: 'Spark Analysis',
  datax: 'DataX Sync',
  mariadb: 'MariaDB',
};

const hdfsPath = 'hdfs:///job-insight/clean/v1/jobs_jsonl';
const sparkOutputPath = 'hdfs:///job-insight/analysis/v1';
const sparkTabularPath = 'hdfs:///job-insight/analysis_tabular/v1';

function normalizeStatus(status?: string | null): PipelineStageStatus {
  if (status === 'success' || status === 'running' || status === 'failed' || status === 'pending' || status === 'warning' || status === 'missing') {
    return status;
  }
  return 'pending';
}

function normalizeStageKey(stageName?: string, index = 0): string {
  const normalized = (stageName || '').trim();
  if (!normalized) return `stage-${index + 1}`;
  return normalized === 'clean_jsonl' ? 'clean' : normalized;
}

function normalizeStage(row: PipelineStageRaw, index: number, fallbackRowCount: number | null): PipelineStage {
  const rawKey = row.key || row.stageName || '';
  const normalizedKey = normalizeStageKey(rawKey, index);
  const rawStatus = row.status || '';
  const status = normalizeStatus(rawStatus);
  const rowCount = typeof row.rowCount === 'number'
    ? row.rowCount
    : status === 'success'
      ? fallbackRowCount
      : null;

  return {
    key: normalizedKey,
    name: row.name || stageLabels[rawKey] || stageLabels[normalizedKey] || row.stageName || normalizedKey,
    status,
    inputPath: row.inputPath || '-',
    outputPath: row.outputPath || '-',
    rowCount,
    startedAt: row.startedAt || '',
    finishedAt: row.finishedAt || undefined,
    message: row.message || (rawStatus === 'missing' ? '暂无该阶段运行日志' : '等待链路运行记录'),
    observed: typeof row.observed === 'boolean' ? row.observed : Boolean(rawStatus && rawStatus !== 'missing'),
    inferred: typeof row.inferred === 'boolean' ? row.inferred : Boolean(row.message?.toLowerCase().startsWith('inferred')),
  };
}

function toNumber(value: unknown): number | null {
  const numeric = Number(value ?? NaN);
  return Number.isFinite(numeric) ? numeric : null;
}

function normalizePipelineLatest(row: PipelineLatest | PipelineRunRow | Record<string, never>, observedRows?: number | null): PipelineLatest {
  const data = row as PipelineRunRow;
  const loggedRows = toNumber(data.rowCount);
  const calibratedRows = observedRows && observedRows > (loggedRows ?? 0) ? observedRows : loggedRows;

  if (Array.isArray(data.stages)) {
    return {
      runId: data.runId ?? 0,
      pipelineName: data.pipelineName || 'full_chain',
      status: normalizeStatus(data.status),
      cleanPath: data.cleanPath || 'data/clean/clean_jobs_mixed_20000.jsonl',
      hdfsPath: data.hdfsPath || (data.inputPath?.startsWith('hdfs://') ? data.inputPath : hdfsPath),
      sparkOutputPath: data.sparkOutputPath || sparkOutputPath,
      dataxTarget: data.dataxTarget || data.outputPath || 'mariadb://master:3306/job_insight',
      rowCount: calibratedRows,
      syncedAt: data.syncedAt || data.finishedAt || data.startedAt || data.createdAt || '',
      observedStageCount: data.observedStageCount,
      expectedStageCount: data.expectedStageCount,
      warnings: data.warnings || [],
      stages: data.stages.map((stage, index) => normalizeStage(stage, index, calibratedRows)),
    };
  }

  const status = normalizeStatus(data.status);
  const rowCount = calibratedRows ?? 0;
  const startedAt = data.startedAt || data.createdAt || '';
  const finishedAt = data.finishedAt || data.createdAt || '';
  const message = data.message || '等待链路运行记录';

  return {
    runId: data.runId ?? 0,
    pipelineName: data.pipelineName || 'full_chain',
    status,
    cleanPath: 'data/clean/clean_jobs_mixed_20000.jsonl',
    hdfsPath: data.inputPath?.startsWith('hdfs://') ? data.inputPath : hdfsPath,
    sparkOutputPath,
    dataxTarget: data.outputPath || 'mariadb://master:3306/job_insight',
    rowCount,
    syncedAt: finishedAt || startedAt,
    observedStageCount: status === 'pending' ? 0 : 6,
    expectedStageCount: 6,
    warnings: [],
    stages: [
      { key: 'clean', name: 'Clean JSONL', status, inputPath: 'data/sample/jobs_sample_balanced_600.jsonl', outputPath: 'data/clean/clean_jobs_sample_balanced_600.jsonl', rowCount, startedAt, finishedAt, message: '清洗产出标准 clean JSONL' },
      { key: 'flume', name: 'Flume Spooldir', status, inputPath: '/home/hadoop/job-insight/spool/clean', outputPath: hdfsPath, rowCount, startedAt, finishedAt, message: 'spooldir 采集到 HDFS' },
      { key: 'hdfs', name: 'HDFS', status, inputPath: 'VM local clean JSONL', outputPath: hdfsPath, rowCount, startedAt, finishedAt, message: 'HDFS clean 目录可供 Spark 读取' },
      { key: 'spark', name: 'Spark Analysis', status, inputPath: hdfsPath, outputPath: sparkOutputPath, rowCount, startedAt, finishedAt, message: 'Spark 生成指标层' },
      { key: 'datax', name: 'DataX Sync', status, inputPath: sparkTabularPath, outputPath: data.outputPath || 'mariadb://master:3306/job_insight', rowCount, startedAt, finishedAt, message },
      { key: 'mariadb', name: 'MariaDB', status, inputPath: 'DataX writer', outputPath: 'job_insight analysis_* tables', rowCount, startedAt, finishedAt, message: '后端读取 master MariaDB 指标库' },
    ],
  };
}

export async function getPipelineLatest(): Promise<PipelineLatest> {
  const data = await withApiFallback(
    () => unwrap<PipelineLatest | PipelineRunRow | Record<string, never>>(http.get('/api/pipeline/latest')),
    () => delay(pipelineLatest),
    { key: 'pipeline-latest', label: '数据链路状态' },
  );

  const observedRows = await getObservedRows();
  return normalizePipelineLatest(data, observedRows);
}

export async function getPipelineRuns(page = 1, pageSize = 10): Promise<PageResult<PipelineStage>> {
  const data = await withApiFallback(
    () => unwrap<PageResult<PipelineStage> | { page?: number; pageSize?: number; items?: PipelineStage[] }>(http.get('/api/pipeline/runs', { params: { page, pageSize } })),
    () => delay(paginate(pipelineLatest.stages, page, pageSize)),
    { key: 'pipeline-runs', label: '数据链路运行记录' },
  );
  return normalizePageResult(data);
}

async function getObservedRows(): Promise<number | null> {
  try {
    const overview = await unwrap<OverviewMetrics>(http.get('/api/overview'));
    return toNumber(overview.totalRows);
  } catch {
    return null;
  }
}
