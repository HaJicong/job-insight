<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { AlertCircle, CheckCircle2, Clock3, Code2, Copy, Database, DatabaseZap, FileCode2, FileJson, Loader2, RefreshCw, ServerCog, Workflow } from 'lucide-vue-next';
import { useMessage } from 'naive-ui';
import { getPipelineLatest } from '@/api/pipeline';
import ErrorBanner from '@/components/common/ErrorBanner.vue';
import PageHeader from '@/components/common/PageHeader.vue';
import StatusPill from '@/components/common/StatusPill.vue';
import FlowPulseLine from '@/components/effects/FlowPulseLine.vue';
import GlowBorderCard from '@/components/effects/GlowBorderCard.vue';
import type { PipelineLatest, PipelineStage } from '@/types';
import { getErrorMessage } from '@/utils/errors';

const message = useMessage();
const loading = ref(false);
const errorMessage = ref('');
const pipeline = ref<PipelineLatest | null>(null);
const codeDrawerVisible = ref(false);
const selectedStageKey = ref<string | null>(null);

type StageCodeBlock = {
  title: string;
  language: string;
  file: string;
  code: string;
};

type StageCodeInfo = {
  name: string;
  summary: string;
  files: string[];
  blocks: StageCodeBlock[];
};

const stageIcons = {
  clean: FileJson,
  flume: Workflow,
  hdfs: DatabaseZap,
  spark: ServerCog,
  datax: Database,
  mariadb: Database,
};

const stageCodeCatalog: Record<string, StageCodeInfo> = {
  clean: {
    name: 'Clean JSONL',
    summary: '把 raw/SQLite 招聘数据清洗成 34 字段 clean schema，重算岗位类别、薪资、城市、技能、AI/LLM/应届友好标记，并输出 Spark 可读 JSONL。',
    files: [
      'cleaner/src/jobclean/cli.py',
      'cleaner/src/jobclean/pipeline.py',
      'cleaner/src/jobclean/exporters/clean_schema.py',
      'cleaner/README.md',
    ],
    blocks: [
      {
        title: '清洗任务入口',
        language: 'powershell',
        file: 'cleaner/README.md',
        code: `cd G:\\Projection\\BigData\\大二下实训\\job-insight\\cleaner
$env:PYTHONPATH = "src"
python -m jobclean clean \`
  --db G:\\Projection\\BigData\\大二下实训\\job-insight-local-data\\raw\\jobs_mixed_sample_20000.sqlite3 \`
  --output output\\enriched_jobs.json \`
  --clean-schema-output output\\clean_jobs.jsonl \`
  --report output\\clean_report.json`,
      },
      {
        title: 'clean schema 产出要点',
        language: 'text',
        file: 'cleaner/src/jobclean/exporters/clean_schema.py',
        code: `clean_jobs.jsonl
- 34 字段明细层
- skills 在 JSONL 中保留数组结构
- salary_min / salary_max / salary_avg 统一为月薪元
- is_ai_related / is_llm_related / is_fresh_graduate_friendly 供 Spark 聚合`,
      },
    ],
  },
  flume: {
    name: 'Flume Spooldir',
    summary: '正式入湖链路采用 Flume spooldir source，把 VM 本地 clean JSONL 原子投递到 HDFS sink。',
    files: [
      'scripts/flume/clean_jobs_spooldir_to_hdfs.conf.template',
      'scripts/flume/run_clean_jobs_flume_agent.sh',
      'scripts/flume/stage_clean_jobs_for_flume.sh',
    ],
    blocks: [
      {
        title: 'spooldir source + HDFS sink',
        language: 'properties',
        file: 'scripts/flume/clean_jobs_spooldir_to_hdfs.conf.template',
        code: `a1.sources.r1.type = spooldir
a1.sources.r1.spoolDir = TODO_LOCAL_PROJECT_ROOT/runtime/flume/spool/clean_jobs
a1.sources.r1.fileSuffix = .COMPLETED
a1.sources.r1.deserializer = LINE
a1.sources.r1.deserializer.maxLineLength = 1048576

a1.sinks.k1.type = hdfs
a1.sinks.k1.hdfs.path = TODO_HDFS_CLEAN_DIR
a1.sinks.k1.hdfs.filePrefix = clean_jobs
a1.sinks.k1.hdfs.fileSuffix = .jsonl
a1.sinks.k1.hdfs.fileType = DataStream`,
      },
      {
        title: '原子投递 clean JSONL',
        language: 'bash',
        file: 'scripts/flume/stage_clean_jobs_for_flume.sh',
        code: `LOCAL_CLEAN_FILE="\${LOCAL_CLEAN_FILE:-\${LOCAL_PROJECT_ROOT}/data/clean/clean_jobs_mixed_20000.jsonl}"
SPOOLDIR="\${SPOOLDIR:-\${LOCAL_PROJECT_ROOT}/runtime/flume/spool/clean_jobs}"
SOURCE_LINES="$(wc -l < "\${LOCAL_CLEAN_FILE}" | tr -d ' ')"

cp "\${LOCAL_CLEAN_FILE}" "\${TMP_FILE}"
TMP_LINES="$(wc -l < "\${TMP_FILE}" | tr -d ' ')"
[ "\${TMP_LINES}" = "\${SOURCE_LINES}" ] || exit 3
mv "\${TMP_FILE}" "\${TARGET_FILE}"`,
      },
    ],
  },
  hdfs: {
    name: 'HDFS',
    summary: '承接 Flume 写入后的 clean 明细目录，并提供行数、文件大小、抽样读取等校验命令；直接 put 仅作为排障兜底。',
    files: [
      'scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh',
      'docs/env/HADOOP_COMMANDS.md',
    ],
    blocks: [
      {
        title: 'HDFS 目录与校验',
        language: 'bash',
        file: 'scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh',
        code: `HDFS_PROJECT_ROOT="\${HDFS_PROJECT_ROOT:-/job-insight}"
HDFS_CLEAN_DIR="\${HDFS_CLEAN_DIR:-\${HDFS_PROJECT_ROOT}/clean/v1/jobs_jsonl}"
HDFS_TARGET_FILE="\${HDFS_TARGET_FILE:-\${HDFS_CLEAN_DIR}/clean_jobs_mixed_20000.jsonl}"

hdfs dfs -mkdir -p "\${HDFS_CLEAN_DIR}"
hdfs dfs -ls "\${HDFS_CLEAN_DIR}"
hdfs dfs -du -h "\${HDFS_TARGET_FILE}"
HDFS_LINES="$(hdfs dfs -cat "\${HDFS_TARGET_FILE}" | wc -l | tr -d ' ')"`,
      },
    ],
  },
  spark: {
    name: 'Spark Analysis',
    summary: 'Spark 读取 HDFS clean JSONL，产出指标 JSON、DataX 可同步 CSV，以及 clean_jobs 明细 TSV。',
    files: [
      'scripts/spark/run_min_metrics.sh',
      'spark-analysis/src/main/python/job_insight_min_metrics.py',
    ],
    blocks: [
      {
        title: '提交 Spark 任务',
        language: 'bash',
        file: 'scripts/spark/run_min_metrics.sh',
        code: `INPUT_PATH="\${INPUT_PATH:-hdfs:///job-insight/clean/v1/jobs_jsonl}"
OUTPUT_ROOT="\${OUTPUT_ROOT:-hdfs:///job-insight/analysis/v1}"
TABULAR_OUTPUT_ROOT="\${TABULAR_OUTPUT_ROOT:-hdfs:///job-insight/analysis_tabular/v1}"
CLEAN_TABULAR_OUTPUT_ROOT="\${CLEAN_TABULAR_OUTPUT_ROOT:-hdfs:///job-insight/clean_tabular/v1}"

"\${SPARK_HOME}/bin/spark-submit" \\
  --master "\${SPARK_MASTER}" \\
  "\${JOB_SCRIPT}" \\
  --input "\${INPUT_PATH}" \\
  --output "\${OUTPUT_ROOT}" \\
  --tabular-output "\${TABULAR_OUTPUT_ROOT}" \\
  --clean-tabular-output "\${CLEAN_TABULAR_OUTPUT_ROOT}"`,
      },
      {
        title: '核心聚合逻辑',
        language: 'python',
        file: 'spark-analysis/src/main/python/job_insight_min_metrics.py',
        code: `df = spark.read.json(args.input).cache()

run_summary = normalized.agg(
    F.count("*").alias("total_rows"),
    F.countDistinct("job_id").alias("distinct_job_ids"),
    F.count("salary_avg").alias("salary_record_count"),
    F.sum(F.when(F.col("is_ai_related") == 1, 1).otherwise(0)).alias("ai_related_count"),
    F.sum(F.when(F.col("is_llm_related") == 1, 1).otherwise(0)).alias("llm_related_count"),
)

skill_frequency = (
    skill_rows.groupBy("skill")
    .agg(F.count("*").alias("skill_count"))
    .orderBy(F.desc("skill_count"), F.asc("skill"))
)`,
      },
    ],
  },
  datax: {
    name: 'DataX Sync',
    summary: 'DataX 根据 Spark 的 tabular 输出动态生成 job JSON，把指标表和 clean_jobs 同步到 MariaDB；密码只从环境变量读取。',
    files: [
      'scripts/datax/generate_analysis_jobs.py',
      'scripts/datax/run_analysis_to_mysql.sh',
      'scripts/datax/create_analysis_tables.sql',
    ],
    blocks: [
      {
        title: '生成并执行 DataX jobs',
        language: 'bash',
        file: 'scripts/datax/run_analysis_to_mysql.sh',
        code: `if [ -z "\${MYSQL_PASSWORD:-}" ]; then
  echo "ERROR: MYSQL_PASSWORD is not set. Do not write passwords into repository files." >&2
  exit 1
fi

python3 scripts/datax/generate_analysis_jobs.py \\
  --output-dir "\${JOB_DIR}" \\
  --hdfs-root "\${HDFS_ANALYSIS_TABULAR_ROOT}" \\
  --clean-hdfs-root "\${HDFS_CLEAN_TABULAR_ROOT}" \\
  --mysql-host "\${MYSQL_HOST}" \\
  --mysql-db "\${MYSQL_DB}" \\
  --mysql-user "\${MYSQL_USER}" \\
  --mysql-password "\${MYSQL_PASSWORD}"

for job in "\${JOB_DIR}"/*.json; do
  python "\${DATAX_HOME}/bin/datax.py" "\${job}"
done`,
      },
    ],
  },
  mariadb: {
    name: 'MariaDB',
    summary: 'MariaDB 保存 clean_jobs 明细和 analysis_* 指标表，后端 API 从这些表读取工作台、分析中心和链路状态。',
    files: [
      'sql/schema.sql',
      'sql/seed.sql',
      'backend/src/main/java/com/jobinsight/backend/mapper/AnalysisMapper.java',
      'backend/src/main/java/com/jobinsight/backend/mapper/SystemMapper.java',
    ],
    blocks: [
      {
        title: '核心表结构',
        language: 'sql',
        file: 'sql/schema.sql',
        code: `CREATE TABLE IF NOT EXISTS clean_jobs (...);
CREATE TABLE IF NOT EXISTS analysis_run_summary (...);
CREATE TABLE IF NOT EXISTS analysis_skill_frequency (...);
CREATE TABLE IF NOT EXISTS data_pipeline_run_log (...);

SELECT COUNT(*) FROM clean_jobs;
SELECT * FROM analysis_run_summary ORDER BY synced_at DESC LIMIT 1;`,
      },
      {
        title: '后端读取链路日志',
        language: 'sql',
        file: 'backend/src/main/java/com/jobinsight/backend/mapper/SystemMapper.java',
        code: `SELECT run_id AS runId,
       pipeline_name AS pipelineName,
       stage_name AS stageName,
       status,
       input_path AS inputPath,
       output_path AS outputPath,
       row_count AS rowCount,
       message,
       started_at AS startedAt,
       finished_at AS finishedAt
FROM data_pipeline_run_log
ORDER BY COALESCE(finished_at, created_at) DESC
LIMIT #{limit}`,
      },
    ],
  },
};

const summaryCards = computed(() => [
  { label: '最近运行状态', value: statusLabel(pipeline.value?.status), accent: statusAccent(pipeline.value?.status) },
  { label: '同步行数', value: pipeline.value?.rowCount ?? '-', accent: 'text-emerald-100' },
  { label: '阶段记录', value: stageCoverage.value, accent: stageCoverageAccent.value },
  { label: '运行编号', value: pipeline.value?.runId ?? '-', accent: 'text-amber-300' },
]);

const dataxStatus = computed(() => pipeline.value?.stages.find((stage) => stage.key === 'datax')?.status || 'pending');
const stageCoverage = computed(() => {
  const observed = pipeline.value?.observedStageCount ?? pipeline.value?.stages.filter((stage) => stage.observed !== false).length ?? 0;
  const expected = pipeline.value?.expectedStageCount ?? pipeline.value?.stages.length ?? 0;
  return expected ? `${observed}/${expected}` : '-';
});
const stageCoverageAccent = computed(() => {
  const observed = pipeline.value?.observedStageCount ?? 0;
  const expected = pipeline.value?.expectedStageCount ?? 0;
  return expected > 0 && observed < expected ? 'text-amber-200' : 'text-emerald-100';
});
const pipelineWarnings = computed(() => pipeline.value?.warnings?.filter(Boolean) || []);
const selectedStageCode = computed(() => selectedStageKey.value ? stageCodeCatalog[selectedStageKey.value] : null);

async function loadData() {
  loading.value = true;
  try {
    pipeline.value = await getPipelineLatest();
    errorMessage.value = '';
  } catch (error) {
    errorMessage.value = getErrorMessage(error, '数据链路状态加载失败');
    message.error(errorMessage.value);
  } finally {
    loading.value = false;
  }
}

function copyPath(path?: string) {
  if (!path) return;
  void navigator.clipboard.writeText(path);
  message.success('路径已复制');
}

function openStageCode(stage: PipelineStage) {
  selectedStageKey.value = stage.key;
  codeDrawerVisible.value = true;
}

function copyCodeBlock(block: StageCodeBlock) {
  void navigator.clipboard.writeText(block.code);
  message.success('代码片段已复制');
}

function iconFor(stage: PipelineStage) {
  return stageIcons[stage.key as keyof typeof stageIcons] || DatabaseZap;
}

function statusLabel(status?: PipelineStage['status']) {
  const labels = {
    success: '成功',
    running: '运行中',
    failed: '失败',
    pending: '等待',
    warning: '预警',
    missing: '缺日志',
  };
  return labels[status || 'pending'];
}

function statusAccent(status?: PipelineStage['status']) {
  const accents = {
    success: 'text-emerald-300',
    running: 'text-emerald-100',
    failed: 'text-rose-300',
    pending: 'text-slate-300',
    warning: 'text-amber-200',
    missing: 'text-amber-200',
  };
  return accents[status || 'pending'];
}

function timelineType(status: PipelineStage['status']) {
  if (status === 'failed') return 'error';
  if (status === 'running') return 'info';
  if (status === 'pending' || status === 'warning' || status === 'missing') return 'warning';
  return 'success';
}

function statusIcon(status: PipelineStage['status']) {
  if (status === 'failed') return AlertCircle;
  if (status === 'running') return Loader2;
  if (status === 'pending') return Clock3;
  if (status === 'warning' || status === 'missing') return AlertCircle;
  return CheckCircle2;
}

onMounted(loadData);
</script>

<template>
  <div>
    <PageHeader title="数据链路监控" subtitle="展示 clean -> Flume -> HDFS -> Spark -> DataX -> MariaDB 的完整运行链路、数据路径与最近一次同步结果。">
      <template #actions>
        <n-button type="primary" :loading="loading" @click="loadData">
          <template #icon>
            <RefreshCw :size="16" />
          </template>
          刷新链路
        </n-button>
      </template>
    </PageHeader>

    <ErrorBanner :message="errorMessage" @retry="loadData" />

    <div class="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-4">
      <GlowBorderCard v-for="card in summaryCards" :key="card.label" tone="slate">
        <section class="glass-panel card-hover rounded-lg p-5">
          <p class="text-sm text-muted">{{ card.label }}</p>
          <p class="mt-3 truncate text-2xl font-semibold" :class="card.accent">{{ card.value }}</p>
        </section>
      </GlowBorderCard>
    </div>

    <section class="glass-panel mt-6 rounded-lg p-6">
      <div class="mb-6 flex items-center justify-between">
        <div>
          <h2 class="text-lg font-semibold text-primary">全链路运行路径</h2>
          <p class="mt-1 text-sm text-muted">课程要求中的大数据组件在这里形成可追踪闭环。</p>
        </div>
        <StatusPill :status="pipeline?.status || 'pending'" />
      </div>

      <FlowPulseLine v-if="pipeline?.stages?.length" class="mb-5" :stages="pipeline.stages" />

      <div v-if="pipelineWarnings.length" class="mb-5 rounded-lg border border-amber-400/25 bg-amber-400/10 p-4">
        <div v-for="warning in pipelineWarnings" :key="warning" class="flex items-start gap-2 text-sm leading-6 text-amber-100">
          <AlertCircle class="mt-0.5 shrink-0" :size="16" />
          <span>{{ warning }}</span>
        </div>
      </div>

      <div class="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-6">
        <div
          v-for="stage in pipeline?.stages || []"
          :key="stage.key"
          class="relative rounded-lg border border-[var(--line)] bg-[var(--panel-soft)] p-4"
        >
          <div class="mb-4 flex items-center justify-between">
            <div class="grid h-10 w-10 place-items-center rounded-lg bg-emerald-100/12 text-emerald-100 ring-1 ring-emerald-100/20">
              <component :is="iconFor(stage)" :size="20" />
            </div>
            <component :is="statusIcon(stage.status)" :size="18" :class="[statusAccent(stage.status), { 'animate-spin': stage.status === 'running' }]" />
          </div>
          <h3 class="text-sm font-semibold text-primary">{{ stage.name }}</h3>
          <div class="mt-2 flex min-h-[28px] items-center">
            <StatusPill
              :status="stage.status"
              :label="stage.inferred ? '推断' : stage.observed === false ? '缺日志' : statusLabel(stage.status)"
            />
          </div>
          <p class="mt-2 h-12 text-xs leading-5 text-muted">{{ stage.message }}</p>
          <p class="mt-4 text-xs text-muted">行数</p>
          <p class="mt-1 text-xl font-semibold text-primary">{{ stage.rowCount ?? '-' }}</p>
          <n-button class="mt-4 w-full" secondary size="small" @click="openStageCode(stage)">
            <template #icon>
              <Code2 :size="15" />
            </template>
            查看任务代码
          </n-button>
        </div>
      </div>
    </section>

    <section class="mt-6 grid grid-cols-1 gap-5 lg:grid-cols-3">
      <div class="glass-panel card-hover rounded-lg p-5">
        <div class="mb-3 flex items-center justify-between">
          <h3 class="text-base font-semibold text-primary">HDFS clean 路径</h3>
          <n-button quaternary circle size="small" @click="copyPath(pipeline?.hdfsPath)">
            <template #icon>
              <Copy :size="15" />
            </template>
          </n-button>
        </div>
        <p class="break-all rounded-lg bg-[var(--panel-soft)] p-3 text-sm leading-6 text-emerald-100">{{ pipeline?.hdfsPath }}</p>
      </div>
      <div class="glass-panel card-hover rounded-lg p-5">
        <div class="mb-3 flex items-center justify-between">
          <h3 class="text-base font-semibold text-primary">Spark 输出路径</h3>
          <n-button quaternary circle size="small" @click="copyPath(pipeline?.sparkOutputPath)">
            <template #icon>
              <Copy :size="15" />
            </template>
          </n-button>
        </div>
        <p class="break-all rounded-lg bg-[var(--panel-soft)] p-3 text-sm leading-6 text-slate-200">{{ pipeline?.sparkOutputPath }}</p>
      </div>
      <div class="glass-panel card-hover rounded-lg p-5">
        <div class="mb-3 flex items-center justify-between">
          <h3 class="text-base font-semibold text-primary">DataX 目标库</h3>
          <StatusPill :status="dataxStatus" />
        </div>
        <p class="break-all rounded-lg bg-[var(--panel-soft)] p-3 text-sm leading-6 text-emerald-200">{{ pipeline?.dataxTarget }}</p>
      </div>
    </section>

    <section class="glass-panel mt-6 rounded-lg p-6">
      <h2 class="mb-5 text-lg font-semibold text-primary">运行时间线</h2>
      <n-timeline>
        <n-timeline-item
          v-for="stage in pipeline?.stages || []"
          :key="stage.key"
          :type="timelineType(stage.status)"
          :title="stage.name"
          :content="`${stage.inputPath} -> ${stage.outputPath}`"
          :time="stage.finishedAt || stage.startedAt"
        />
      </n-timeline>
    </section>

    <n-drawer v-model:show="codeDrawerVisible" :width="680" placement="right">
      <n-drawer-content :title="selectedStageCode ? `${selectedStageCode.name} 主要任务代码` : '主要任务代码'">
        <div v-if="selectedStageCode" class="pipeline-code-drawer">
          <p class="text-sm leading-7 text-muted">{{ selectedStageCode.summary }}</p>

          <section>
            <div class="mb-3 flex items-center gap-2 text-sm font-semibold text-primary">
              <FileCode2 :size="16" />
              <span>主要文件</span>
            </div>
            <div class="pipeline-file-list">
              <span v-for="file in selectedStageCode.files" :key="file" class="pipeline-file-chip">{{ file }}</span>
            </div>
          </section>

          <section v-for="block in selectedStageCode.blocks" :key="`${block.file}-${block.title}`" class="pipeline-code-block">
            <div class="pipeline-code-header">
              <div class="min-w-0">
                <p class="truncate text-sm font-semibold text-primary">{{ block.title }}</p>
                <p class="mt-1 truncate text-xs text-muted">{{ block.file }} · {{ block.language }}</p>
              </div>
              <n-button quaternary circle size="small" @click="copyCodeBlock(block)">
                <template #icon>
                  <Copy :size="15" />
                </template>
              </n-button>
            </div>
            <pre class="pipeline-code-pre"><code>{{ block.code }}</code></pre>
          </section>
        </div>
      </n-drawer-content>
    </n-drawer>
  </div>
</template>

<style scoped>
.pipeline-code-drawer {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.pipeline-file-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.pipeline-file-chip {
  max-width: 100%;
  overflow-wrap: anywhere;
  padding: 6px 10px;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.4;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--panel-soft);
}

.pipeline-code-block {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--panel-soft);
}

.pipeline-code-header {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--line);
}

.pipeline-code-pre {
  max-height: 360px;
  margin: 0;
  overflow: auto;
  padding: 14px;
  color: #dbeafe;
  font-size: 12px;
  line-height: 1.65;
  background: rgba(2, 6, 23, 0.78);
}

:root[data-theme='light'] .pipeline-code-pre {
  color: #1e293b;
  background: rgba(226, 236, 248, 0.92);
}
</style>
