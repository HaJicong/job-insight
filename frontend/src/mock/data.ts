import type {
  AgentChatRequest,
  AgentChatResult,
  CategorySummary,
  CitySalarySummary,
  DimensionSummary,
  LoginLog,
  LoginPayload,
  LoginResult,
  ManagedUser,
  OperationLog,
  OverviewMetrics,
  PageResult,
  PipelineLatest,
  SkillFrequency,
  SkillCooccurrence,
  SourceSummary,
} from '@/types';

const syncedAt = '2026-06-26T18:20:00+08:00';

export const overview: OverviewMetrics = {
  totalRows: 550,
  distinctJobIds: 550,
  salaryRecordCount: 438,
  aiRelatedCount: 140,
  llmRelatedCount: 51,
  freshGraduateFriendlyCount: 112,
  syncedAt,
};

export const categories: CategorySummary[] = [
  { jobCategory: 'llm_aigc', displayName: '大模型/AIGC', jobCount: 51, salaryRecordCount: 39, salaryAvgMean: 31800, salaryAvgMedian: 30000, aiRelatedCount: 51, llmRelatedCount: 51, freshGraduateFriendlyCount: 8, syncedAt },
  { jobCategory: 'data_engineer', displayName: '数据开发', jobCount: 86, salaryRecordCount: 75, salaryAvgMean: 22400, salaryAvgMedian: 21000, aiRelatedCount: 18, llmRelatedCount: 0, freshGraduateFriendlyCount: 15, syncedAt },
  { jobCategory: 'algorithm_ml', displayName: '算法/机器学习', jobCount: 63, salaryRecordCount: 56, salaryAvgMean: 28600, salaryAvgMedian: 27000, aiRelatedCount: 50, llmRelatedCount: 7, freshGraduateFriendlyCount: 9, syncedAt },
  { jobCategory: 'backend', displayName: '后端开发', jobCount: 92, salaryRecordCount: 77, salaryAvgMean: 19600, salaryAvgMedian: 18000, aiRelatedCount: 12, llmRelatedCount: 0, freshGraduateFriendlyCount: 21, syncedAt },
  { jobCategory: 'frontend', displayName: '前端开发', jobCount: 58, salaryRecordCount: 48, salaryAvgMean: 17100, salaryAvgMedian: 16000, aiRelatedCount: 6, llmRelatedCount: 0, freshGraduateFriendlyCount: 18, syncedAt },
  { jobCategory: 'data_analysis', displayName: '数据分析', jobCount: 74, salaryRecordCount: 61, salaryAvgMean: 16500, salaryAvgMedian: 15000, aiRelatedCount: 17, llmRelatedCount: 0, freshGraduateFriendlyCount: 22, syncedAt },
  { jobCategory: 'hardware_chip_embedded', displayName: '硬件/芯片/嵌入式', jobCount: 126, salaryRecordCount: 82, salaryAvgMean: 18100, salaryAvgMedian: 17000, aiRelatedCount: 8, llmRelatedCount: 0, freshGraduateFriendlyCount: 19, syncedAt },
];

export const cities: CitySalarySummary[] = [
  { province: '广东', city: '深圳', jobCount: 60, salaryRecordCount: 52, salaryAvgMean: 25200, salaryAvgMedian: 24000, salaryAvgMin: 7000, salaryAvgMax: 65000, syncedAt },
  { province: '北京', city: '北京', jobCount: 48, salaryRecordCount: 41, salaryAvgMean: 30200, salaryAvgMedian: 29000, salaryAvgMin: 9000, salaryAvgMax: 75000, syncedAt },
  { province: '上海', city: '上海', jobCount: 34, salaryRecordCount: 28, salaryAvgMean: 28400, salaryAvgMedian: 26000, salaryAvgMin: 8500, salaryAvgMax: 68000, syncedAt },
  { province: '四川', city: '成都', jobCount: 22, salaryRecordCount: 19, salaryAvgMean: 20500, salaryAvgMedian: 19000, salaryAvgMin: 6000, salaryAvgMax: 48000, syncedAt },
  { province: '江苏', city: '南京', jobCount: 20, salaryRecordCount: 16, salaryAvgMean: 19800, salaryAvgMedian: 18000, salaryAvgMin: 6000, salaryAvgMax: 42000, syncedAt },
  { province: '江苏', city: '苏州', jobCount: 19, salaryRecordCount: 15, salaryAvgMean: 18700, salaryAvgMedian: 17500, salaryAvgMin: 5500, salaryAvgMax: 39000, syncedAt },
  { province: '广东', city: '广州', jobCount: 19, salaryRecordCount: 16, salaryAvgMean: 20200, salaryAvgMedian: 19000, salaryAvgMin: 6500, salaryAvgMax: 42000, syncedAt },
  { province: '浙江', city: '杭州', jobCount: 18, salaryRecordCount: 15, salaryAvgMean: 26300, salaryAvgMedian: 24500, salaryAvgMin: 8000, salaryAvgMax: 56000, syncedAt },
  { province: '陕西', city: '西安', jobCount: 17, salaryRecordCount: 14, salaryAvgMean: 18400, salaryAvgMedian: 17000, salaryAvgMin: 5500, salaryAvgMax: 38000, syncedAt },
  { province: '山东', city: '济南', jobCount: 15, salaryRecordCount: 11, salaryAvgMean: 15800, salaryAvgMedian: 15000, salaryAvgMin: 5000, salaryAvgMax: 33000, syncedAt },
];

export const skills: SkillFrequency[] = [
  { skill: 'Python', skillCount: 96, syncedAt },
  { skill: 'SQL', skillCount: 82, syncedAt },
  { skill: 'Spark', skillCount: 55, syncedAt },
  { skill: 'Java', skillCount: 52, syncedAt },
  { skill: 'PyTorch', skillCount: 40, syncedAt },
  { skill: '机器学习', skillCount: 39, syncedAt },
  { skill: 'LLM', skillCount: 35, syncedAt },
  { skill: 'Hadoop', skillCount: 31, syncedAt },
  { skill: 'RAG', skillCount: 26, syncedAt },
  { skill: 'Vue', skillCount: 24, syncedAt },
  { skill: 'NLP', skillCount: 22, syncedAt },
  { skill: '数据分析', skillCount: 21, syncedAt },
];

export const skillCooccurrence: SkillCooccurrence[] = [
  { skillA: 'Python', skillB: 'SQL', pairCount: 46, syncedAt },
  { skillA: 'Python', skillB: 'PyTorch', pairCount: 31, syncedAt },
  { skillA: 'Python', skillB: '机器学习', pairCount: 29, syncedAt },
  { skillA: 'LLM', skillB: 'RAG', pairCount: 24, syncedAt },
  { skillA: 'LLM', skillB: 'NLP', pairCount: 20, syncedAt },
  { skillA: 'Spark', skillB: 'Hadoop', pairCount: 27, syncedAt },
  { skillA: 'Java', skillB: 'SQL', pairCount: 22, syncedAt },
  { skillA: '数据分析', skillB: 'SQL', pairCount: 19, syncedAt },
  { skillA: 'Vue', skillB: 'Java', pairCount: 11, syncedAt },
  { skillA: 'RAG', skillB: 'NLP', pairCount: 14, syncedAt },
];

export const education: DimensionSummary[] = [
  { key: 'bachelor', displayName: '本科', jobCount: 270, salaryRecordCount: 225, salaryAvgMean: 22100, salaryAvgMedian: 21000, syncedAt },
  { key: 'master', displayName: '硕士', jobCount: 86, salaryRecordCount: 74, salaryAvgMean: 30500, salaryAvgMedian: 29000, syncedAt },
  { key: 'college', displayName: '大专', jobCount: 77, salaryRecordCount: 61, salaryAvgMean: 14800, salaryAvgMedian: 14000, syncedAt },
  { key: 'phd', displayName: '博士', jobCount: 10, salaryRecordCount: 8, salaryAvgMean: 43000, salaryAvgMedian: 41000, syncedAt },
  { key: 'unknown', displayName: '不限/未知', jobCount: 107, salaryRecordCount: 70, salaryAvgMean: 17600, salaryAvgMedian: 16000, syncedAt },
];

export const experience: DimensionSummary[] = [
  { key: 'fresh', displayName: '应届/实习', jobCount: 112, salaryRecordCount: 84, salaryAvgMean: 12800, salaryAvgMedian: 12000, syncedAt },
  { key: '1-3', displayName: '1-3 年', jobCount: 158, salaryRecordCount: 132, salaryAvgMean: 18600, salaryAvgMedian: 17500, syncedAt },
  { key: '3-5', displayName: '3-5 年', jobCount: 139, salaryRecordCount: 121, salaryAvgMean: 24800, salaryAvgMedian: 23500, syncedAt },
  { key: '5+', displayName: '5 年以上', jobCount: 57, salaryRecordCount: 49, salaryAvgMean: 33600, salaryAvgMedian: 32000, syncedAt },
  { key: 'unknown', displayName: '不限/未知', jobCount: 84, salaryRecordCount: 52, salaryAvgMean: 17200, salaryAvgMedian: 16000, syncedAt },
];

export const sources: SourceSummary[] = [
  { source: 'zhilian', displayName: '智联招聘样例', jobCount: 502, salaryRecordCount: 401, salaryAvgMean: 20500, salaryAvgMedian: 19000, syncedAt },
  { source: 'tencent', displayName: '腾讯招聘样例', jobCount: 48, salaryRecordCount: 37, salaryAvgMean: 28600, salaryAvgMedian: 27000, syncedAt },
];

export const pipelineLatest: PipelineLatest = {
  runId: 2026062601,
  pipelineName: 'full_chain',
  status: 'success',
  cleanPath: 'G:/Projection/BigData/大二下实训/job-insight/data/clean/clean_jobs_sample_balanced_600.jsonl',
  hdfsPath: 'hdfs:///job-insight/clean/v1/jobs_jsonl',
  sparkOutputPath: 'hdfs:///job-insight/analysis/v1',
  dataxTarget: 'MariaDB job_insight on master',
  rowCount: 550,
  syncedAt,
  stages: [
    { key: 'clean', name: 'Clean JSONL', status: 'success', inputPath: 'data/sample/jobs_sample_balanced_600.jsonl', outputPath: 'data/clean/clean_jobs_sample_balanced_600.jsonl', rowCount: 550, startedAt: '2026-06-26T17:42:00+08:00', finishedAt: '2026-06-26T17:43:20+08:00', message: '字段标准化完成，skills 保留数组结构' },
    { key: 'flume', name: 'Flume Spooldir', status: 'success', inputPath: '/opt/job-insight/spool/clean', outputPath: 'hdfs:///job-insight/clean/v1/jobs_jsonl', rowCount: 550, startedAt: '2026-06-26T17:44:00+08:00', finishedAt: '2026-06-26T17:45:08+08:00', message: 'spooldir 采集完成' },
    { key: 'hdfs', name: 'HDFS', status: 'success', inputPath: 'local clean JSONL', outputPath: 'hdfs:///job-insight/clean/v1/jobs_jsonl', rowCount: 550, startedAt: '2026-06-26T17:45:10+08:00', finishedAt: '2026-06-26T17:45:22+08:00', message: 'HDFS 行数校验通过' },
    { key: 'spark', name: 'Spark Analysis', status: 'success', inputPath: 'hdfs:///job-insight/clean/v1/jobs_jsonl', outputPath: 'hdfs:///job-insight/analysis/v1', rowCount: 550, startedAt: '2026-06-26T17:46:00+08:00', finishedAt: '2026-06-26T17:48:41+08:00', message: '7 张指标表生成完成' },
    { key: 'datax', name: 'DataX Sync', status: 'success', inputPath: 'hdfs:///job-insight/analysis_tabular/v1', outputPath: 'MariaDB job_insight', rowCount: 550, startedAt: '2026-06-26T17:50:00+08:00', finishedAt: '2026-06-26T17:51:33+08:00', message: '指标同步到 master MariaDB' },
    { key: 'mariadb', name: 'MariaDB', status: 'success', inputPath: 'DataX writer', outputPath: 'analysis_* tables', rowCount: 550, startedAt: '2026-06-26T17:52:00+08:00', finishedAt: '2026-06-26T17:52:12+08:00', message: '后端可读取指标层' },
  ],
};

const loginUsers = ['admin', 'analyst', 'viewer', 'teacher'];
const ipPool = ['127.0.0.1', '192.168.56.1', '192.168.1.100', '10.0.2.15'];

export const loginLogs: LoginLog[] = Array.from({ length: 32 }, (_, index) => {
  const success = index % 7 !== 2;
  return {
    logId: 1032 - index,
    username: loginUsers[index % loginUsers.length],
    success,
    ipAddress: ipPool[index % ipPool.length],
    failureReason: success ? undefined : ['密码错误', '账号已停用', '验证码过期'][index % 3],
    createdAt: new Date(Date.parse('2026-06-26T18:18:20+08:00') - index * 9 * 60 * 1000).toISOString(),
  };
});

const operationTemplates = [
  { moduleName: 'pipeline', actionName: '查看链路运行概览', httpMethod: 'GET', requestPath: '/api/pipeline/latest' },
  { moduleName: 'dashboard', actionName: '刷新工作台指标', httpMethod: 'GET', requestPath: '/api/overview' },
  { moduleName: 'analysis', actionName: '查询城市薪资分析', httpMethod: 'GET', requestPath: '/api/jobs/city?limit=20' },
  { moduleName: 'agent', actionName: '智能问答', httpMethod: 'POST', requestPath: '/api/agent/chat' },
  { moduleName: 'user', actionName: '调整演示用户状态', httpMethod: 'PATCH', requestPath: '/api/users/3/status' },
  { moduleName: 'jobs', actionName: '筛选岗位明细', httpMethod: 'GET', requestPath: '/api/jobs/details' },
  { moduleName: 'quality', actionName: '查看数据质量', httpMethod: 'GET', requestPath: '/api/quality/summary' },
];

export const operationLogs: OperationLog[] = Array.from({ length: 42 }, (_, index) => {
  const template = operationTemplates[index % operationTemplates.length];
  const responseStatus = index % 19 === 5 ? 500 : index % 13 === 4 ? 404 : 200;
  return {
    logId: 2142 - index,
    username: loginUsers[index % 3],
    ...template,
    responseStatus,
    latencyMs: responseStatus >= 500 ? 620 + index * 3 : 42 + (index % 11) * 17,
    createdAt: new Date(Date.parse('2026-06-26T18:20:03+08:00') - index * 7 * 60 * 1000).toISOString(),
  };
});

export const users: ManagedUser[] = [
  { userId: 1, username: 'admin', displayName: '系统管理员', roles: ['admin'], roleLabels: ['管理员'], email: 'admin@example.local', status: 'active', lastLoginAt: '2026-06-26T18:18:20+08:00', createdAt: '2026-06-20T10:00:00+08:00' },
  { userId: 2, username: 'analyst', displayName: '数据分析师', roles: ['analyst'], roleLabels: ['分析师'], email: 'analyst@example.local', status: 'active', lastLoginAt: '2026-06-26T18:09:11+08:00', createdAt: '2026-06-21T09:30:00+08:00' },
  { userId: 3, username: 'viewer', displayName: '演示用户', roles: ['viewer'], roleLabels: ['查看者'], email: 'viewer@example.local', status: 'disabled', lastLoginAt: '2026-06-25T19:12:00+08:00', createdAt: '2026-06-22T14:10:00+08:00' },
];

export async function delay<T>(data: T, ms = 380): Promise<T> {
  await new Promise((resolve) => window.setTimeout(resolve, ms));
  return structuredClone(data);
}

export function mockLogin(payload: LoginPayload): Promise<LoginResult> {
  const user = payload.username === 'analyst' ? users[1] : users[0];
  return delay({
    token: `mock-token-${payload.username}-${Date.now()}`,
    user: {
      userId: user.userId,
      username: payload.username || user.username,
      displayName: payload.username === 'analyst' ? '数据分析师' : '系统管理员',
      roles: payload.username === 'analyst' ? ['analyst'] : ['admin'],
      email: user.email,
      status: 'active',
      lastLoginAt: syncedAt,
    },
  });
}

export function paginate<T>(records: T[], page = 1, pageSize = 10): PageResult<T> {
  const start = (page - 1) * pageSize;
  return {
    records: records.slice(start, start + pageSize),
    page,
    pageSize,
    total: records.length,
  };
}

export function mockAgentChat(payload: AgentChatRequest): Promise<AgentChatResult> {
  const question = payload.question;
  const lower = question.toLowerCase();
  const city = cities[0];
  const llm = categories[0];
  let answer = `根据当前 ${overview.totalRows} 条岗位样例，AI 岗位呈现“核心城市集中、薪资中位数更高、技能栈更偏 Python/LLM/Spark”的特征。建议先看数据分析中心的城市薪资和技能画像图表。`;
  let intent = 'summary';
  let chartSuggestion = '数据分析中心 -> 总览分析';

  if (question.includes('城市') || question.includes('最多')) {
    intent = 'city_opportunity';
    answer = `${city.city} 当前样例岗位数最高，共 ${city.jobCount} 个岗位，平均薪资约 ${(city.salaryAvgMean / 1000).toFixed(1)}K/月；北京和上海的薪资均值更高，适合重点关注 AI 与算法方向。`;
    chartSuggestion = '数据分析中心 -> 城市薪资分析';
  } else if (lower.includes('llm') || question.includes('大模型') || question.includes('技能')) {
    intent = 'llm_skills';
    answer = `大模型岗位最常见的技能信号集中在 Python、PyTorch、LLM、RAG、NLP 和数据工程能力。当前大模型/AIGC 样例岗位 ${llm.jobCount} 个，薪资均值约 ${(llm.salaryAvgMean / 1000).toFixed(1)}K/月。`;
    chartSuggestion = '数据分析中心 -> 技能画像分析';
  } else if (question.includes('应届') || question.includes('毕业')) {
    intent = 'fresh_graduate';
    answer = `当前应届友好岗位 ${overview.freshGraduateFriendlyCount} 个，占总样例约 ${Math.round((overview.freshGraduateFriendlyCount / overview.totalRows) * 100)}%。更建议从数据分析、前端、后端和数据开发入手，再逐步补齐 AI 工程能力。`;
    chartSuggestion = '工作台 -> 应届友好岗位摘要';
  } else if (question.includes('本科') || question.includes('硕士')) {
    intent = 'education_salary';
    answer = `本科岗位覆盖面更广，硕士岗位平均薪资更高。样例中本科岗位均薪约 ${(education[0].salaryAvgMean / 1000).toFixed(1)}K/月，硕士岗位均薪约 ${(education[1].salaryAvgMean / 1000).toFixed(1)}K/月，差异较明显。`;
    chartSuggestion = '数据分析中心 -> 学历经验分析';
  }

  return delay({
    sessionId: payload.sessionId ?? 8601,
    answer,
    intent,
    dataAvailable: true,
    chartSuggestion,
    citedMetrics: [
      { label: '总岗位数', value: `${overview.totalRows}`, source: 'analysis_run_summary' },
      { label: 'AI 岗位数', value: `${overview.aiRelatedCount}`, source: 'analysis_run_summary' },
      { label: '薪资有效记录', value: `${overview.salaryRecordCount}`, source: 'analysis_run_summary' },
    ],
  }, 760);
}
