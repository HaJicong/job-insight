import { http, normalizePageResult, unwrap, withApiFallback } from '@/api/http';
import { categories as mockCategories, cities as mockCities, delay, education as mockEducation, paginate, skillCooccurrence, skills as mockSkills } from '@/mock/data';
import type { JobDetail, JobQuery, PageResult, SkillCooccurrence } from '@/types';
import { categoryLabel, normalizeSkills, toBooleanValue } from '@/utils/format';

type JobDetailRaw = Partial<JobDetail> & Record<string, unknown>;

function normalizeJob(row: JobDetailRaw): JobDetail {
  const jobCategory = String(row.jobCategory || 'other');
  return {
    jobId: String(row.jobId || row.sourceJobId || '-'),
    jobTitle: String(row.jobTitle || '-'),
    jobCategory,
    categoryLabel: row.categoryLabel ? String(row.categoryLabel) : categoryLabel(jobCategory),
    companyName: String(row.companyName || '-'),
    city: String(row.city || '-'),
    province: row.province ? String(row.province) : undefined,
    district: row.district ? String(row.district) : undefined,
    salaryMin: row.salaryMin === undefined ? undefined : Number(row.salaryMin),
    salaryMax: row.salaryMax === undefined ? undefined : Number(row.salaryMax),
    salaryAvg: row.salaryAvg === undefined ? undefined : Number(row.salaryAvg),
    salaryText: row.salaryText ? String(row.salaryText) : undefined,
    educationLevel: row.educationLevel ? String(row.educationLevel) : undefined,
    educationText: row.educationText ? String(row.educationText) : undefined,
    experienceText: row.experienceText ? String(row.experienceText) : undefined,
    skills: normalizeSkills(row.skills),
    isAiRelated: toBooleanValue(row.isAiRelated),
    isLlmRelated: toBooleanValue(row.isLlmRelated),
    isFreshGraduateFriendly: toBooleanValue(row.isFreshGraduateFriendly),
    source: row.source ? String(row.source) : undefined,
    industry: row.industry ? String(row.industry) : undefined,
    companySize: row.companySize ? String(row.companySize) : undefined,
    jobUrl: row.jobUrl ? String(row.jobUrl) : undefined,
    postedDate: row.postedDate ? String(row.postedDate) : undefined,
    descriptionCleaned: row.descriptionCleaned ? String(row.descriptionCleaned) : undefined,
    requirementText: row.requirementText ? String(row.requirementText) : undefined,
    responsibilityText: row.responsibilityText ? String(row.responsibilityText) : undefined,
  };
}

const titleByCategory: Record<string, string[]> = {
  llm_aigc: ['大模型应用工程师', 'AIGC 产品算法工程师', 'RAG 平台研发工程师'],
  data_engineer: ['数据开发工程师', '离线数仓工程师', 'Spark 数据工程师'],
  algorithm_ml: ['机器学习算法工程师', '推荐算法工程师', 'NLP 算法工程师'],
  backend: ['Java 后端工程师', 'Python 后端工程师', '平台研发工程师'],
  frontend: ['前端工程师', 'Vue 可视化工程师', '数据大屏前端工程师'],
  data_analysis: ['数据分析师', 'BI 分析师', '经营分析师'],
  hardware_chip_embedded: ['嵌入式软件工程师', 'AI 芯片验证工程师', '硬件测试工程师'],
};

const companyNames = ['星河智能科技', '云脉数据', '启明算法实验室', '海川软件', '智源平台', '南山数科', '青禾科技', '远见 AI'];

function buildMockJobs(): JobDetail[] {
  return Array.from({ length: 64 }, (_, index) => {
    const category = mockCategories[index % mockCategories.length];
    const city = mockCities[index % mockCities.length];
    const education = mockEducation[index % mockEducation.length];
    const titlePool = titleByCategory[category.jobCategory] || ['技术岗位'];
    const salaryFactor = 0.82 + ((index % 7) * 0.06);
    const salaryAvg = Math.round(category.salaryAvgMean * salaryFactor);
    const skillStart = index % Math.max(mockSkills.length - 4, 1);
    const skillList = mockSkills.slice(skillStart, skillStart + 5).map((item) => item.skill);
    const isAiRelated = category.aiRelatedCount > 0 || skillList.some((skill) => ['LLM', 'RAG', 'PyTorch', '机器学习', 'NLP'].includes(skill));
    const isLlmRelated = category.jobCategory === 'llm_aigc' || skillList.includes('LLM') || skillList.includes('RAG');
    const isFreshGraduateFriendly = index % 5 === 0 || education.key === 'college';

    return {
      jobId: `mock-job-${String(index + 1).padStart(3, '0')}`,
      jobTitle: `${titlePool[index % titlePool.length]} ${index % 3 === 0 ? '校招' : '社招'}`,
      jobCategory: category.jobCategory,
      categoryLabel: category.displayName || categoryLabel(category.jobCategory),
      companyName: companyNames[index % companyNames.length],
      province: city.province,
      city: city.city,
      district: index % 2 === 0 ? '核心区' : undefined,
      salaryMin: Math.round(salaryAvg * 0.75),
      salaryMax: Math.round(salaryAvg * 1.28),
      salaryAvg,
      salaryText: `${Math.round(salaryAvg * 0.75 / 1000)}-${Math.round(salaryAvg * 1.28 / 1000)}K`,
      educationLevel: education.key,
      educationText: education.displayName,
      experienceText: isFreshGraduateFriendly ? '应届/1年以内' : ['1-3 年', '3-5 年', '5 年以上'][index % 3],
      skills: skillList,
      isAiRelated,
      isLlmRelated,
      isFreshGraduateFriendly,
      source: index % 6 === 0 ? 'tencent' : 'zhilian',
      industry: isAiRelated ? '人工智能/大数据' : '软件和信息技术服务',
      companySize: ['50-150人', '150-500人', '500-1000人', '1000人以上'][index % 4],
      jobUrl: 'https://example.local/jobs/mock',
      postedDate: `2026-06-${String(10 + (index % 18)).padStart(2, '0')}`,
      descriptionCleaned: '负责岗位数据分析、业务需求拆解、指标建设与系统化落地，配合团队完成可视化和智能问答能力建设。',
      requirementText: `熟悉 ${skillList.slice(0, 3).join('、')}，具备数据处理、工程协作和问题定位能力。`,
      responsibilityText: '参与数据链路、分析指标、接口联调和前端展示闭环建设。',
    };
  });
}

const mockJobDetails = buildMockJobs();

function mockGetJobDetails(query: JobQuery): Promise<PageResult<JobDetail>> {
  const keyword = (query.keyword || '').trim().toLowerCase();
  const filtered = mockJobDetails.filter((job) => {
    const keywordMatched =
      !keyword ||
      [job.jobTitle, job.companyName, job.city, job.categoryLabel, ...job.skills].some((value) => value.toLowerCase().includes(keyword));
    const cityMatched = !query.city || job.city === query.city;
    const categoryMatched = !query.jobCategory || job.jobCategory === query.jobCategory;
    const educationMatched = !query.educationLevel || job.educationLevel === query.educationLevel;
    const salaryMinMatched = query.salaryMin == null || Number(job.salaryAvg ?? 0) >= query.salaryMin;
    const salaryMaxMatched = query.salaryMax == null || Number(job.salaryAvg ?? 0) <= query.salaryMax;
    const aiMatched = query.aiRelated == null || job.isAiRelated === query.aiRelated;
    const llmMatched = query.llmRelated == null || job.isLlmRelated === query.llmRelated;
    const freshMatched = query.freshGraduateFriendly == null || job.isFreshGraduateFriendly === query.freshGraduateFriendly;
    return keywordMatched && cityMatched && categoryMatched && educationMatched && salaryMinMatched && salaryMaxMatched && aiMatched && llmMatched && freshMatched;
  });
  const page = paginate(filtered, query.page, query.pageSize);
  return delay({ ...page, items: page.records }, 260);
}

export async function getJobDetails(query: JobQuery): Promise<PageResult<JobDetail>> {
  const params = {
    ...query,
    city: query.city || undefined,
    jobCategory: query.jobCategory || undefined,
    educationLevel: query.educationLevel || undefined,
    salaryMin: query.salaryMin ?? undefined,
    salaryMax: query.salaryMax ?? undefined,
    aiRelated: query.aiRelated ?? undefined,
    llmRelated: query.llmRelated ?? undefined,
    freshGraduateFriendly: query.freshGraduateFriendly ?? undefined,
  };
  const data = await withApiFallback(
    () => unwrap<PageResult<JobDetailRaw>>(http.get('/api/jobs/details', { params })),
    () => mockGetJobDetails(query).then((page) => page as unknown as PageResult<JobDetailRaw>),
    { key: 'job-details', label: '岗位明细数据' },
  );
  const page = normalizePageResult(data);
  const records = page.records.map(normalizeJob);
  return {
    ...page,
    records,
    items: records,
  };
}

export function getSkillCooccurrence(limit = 30): Promise<SkillCooccurrence[]> {
  return withApiFallback(
    () => unwrap<SkillCooccurrence[]>(http.get('/api/jobs/skill-cooccurrence', { params: { limit } })),
    () => delay(skillCooccurrence.slice(0, limit)),
    { key: 'skill-cooccurrence', label: '技能共现分析' },
  );
}
