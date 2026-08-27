export type ThemeMode = 'dark' | 'light';

export interface ApiResponse<T> {
  code: number;
  message: string;
  data: T;
}

export interface UserProfile {
  userId: number;
  username: string;
  displayName: string;
  roles: string[];
  email?: string;
  status?: 'active' | 'disabled';
  lastLoginAt?: string;
  avatarUrl?: string | null;
}

export interface LoginPayload {
  username: string;
  password: string;
}

export interface RegisterPayload {
  username: string;
  password: string;
  displayName?: string;
  email?: string;
}

export interface ChangePasswordPayload {
  currentPassword: string;
  newPassword: string;
}

export interface ForgotPasswordPayload {
  identifier: string;
}

export interface ForgotPasswordResult {
  accepted: boolean;
  resetToken?: string | null;
  expiresAt?: string | null;
}

export interface ResetPasswordPayload {
  resetToken: string;
  newPassword: string;
}

export interface UpdateProfilePayload {
  username?: string;
  displayName?: string;
  email?: string;
}

export interface LoginResult {
  token: string;
  user: UserProfile;
}

export interface OverviewMetrics {
  totalRows: number;
  distinctJobIds: number;
  salaryRecordCount: number;
  aiRelatedCount: number;
  llmRelatedCount: number;
  freshGraduateFriendlyCount: number;
  syncedAt: string;
}

export interface CategorySummary {
  jobCategory: string;
  displayName: string;
  jobCount: number;
  salaryRecordCount: number;
  salaryAvgMean: number;
  salaryAvgMedian: number;
  aiRelatedCount: number;
  llmRelatedCount: number;
  freshGraduateFriendlyCount: number;
  syncedAt: string;
}

export interface CitySalarySummary {
  province: string;
  city: string;
  jobCount: number;
  salaryRecordCount: number;
  salaryAvgMean: number;
  salaryAvgMedian: number;
  salaryAvgMin: number;
  salaryAvgMax: number;
  syncedAt: string;
}

export interface SkillFrequency {
  skill: string;
  skillCount: number;
  syncedAt: string;
}

export interface DimensionSummary {
  key: string;
  displayName: string;
  jobCount: number;
  salaryRecordCount: number;
  salaryAvgMean: number;
  salaryAvgMedian: number;
  syncedAt: string;
}

export interface SourceSummary {
  source: string;
  displayName: string;
  jobCount: number;
  salaryRecordCount: number;
  salaryAvgMean: number;
  salaryAvgMedian: number;
  syncedAt: string;
}

export type PipelineStageStatus = 'success' | 'running' | 'failed' | 'pending' | 'warning' | 'missing';

export interface PipelineStage {
  key: string;
  name: string;
  status: PipelineStageStatus;
  inputPath: string;
  outputPath: string;
  rowCount: number | null;
  startedAt: string;
  finishedAt?: string;
  message: string;
  observed?: boolean;
  inferred?: boolean;
}

export interface PipelineLatest {
  runId: number;
  pipelineName: string;
  status: PipelineStageStatus;
  cleanPath: string;
  hdfsPath: string;
  sparkOutputPath: string;
  dataxTarget: string;
  rowCount: number | null;
  syncedAt: string;
  observedStageCount?: number;
  expectedStageCount?: number;
  warnings?: string[];
  stages: PipelineStage[];
}

export interface LoginLog {
  logId: number;
  username: string;
  displayName?: string | null;
  userDisplayName?: string | null;
  roles?: string[];
  roleLabels?: string[];
  success: boolean;
  ipAddress: string;
  failureReason?: string;
  createdAt: string;
}

export interface OperationLog {
  logId: number;
  username: string;
  displayName?: string | null;
  userDisplayName?: string | null;
  roles?: string[];
  roleLabels?: string[];
  moduleName: string;
  actionName: string;
  httpMethod: string;
  requestPath: string;
  responseStatus: number;
  latencyMs: number;
  createdAt: string;
}

export interface PageResult<T> {
  records: T[];
  items?: T[];
  page: number;
  pageSize: number;
  total: number;
}

export interface LogQuery {
  page?: number;
  pageSize?: number;
  username?: string;
  status?: string;
  success?: boolean;
  moduleName?: string;
  responseStatus?: number;
  responseStatusClass?: number;
  requestPath?: string;
  startTime?: string;
  endTime?: string;
}

export interface ManagedUser extends UserProfile {
  roleLabels: string[];
  createdAt: string;
}

export interface UserUpsertPayload {
  username: string;
  password?: string;
  displayName: string;
  email?: string;
  role: string;
  status: 'active' | 'disabled';
}

export interface AgentChatRequest {
  question: string;
  sessionId?: number | null;
  filters?: Record<string, unknown>;
}

export interface CitedMetric {
  label: string;
  value: string;
  source: string;
}

export interface AgentChartTarget {
  route: '/dashboard' | '/analysis' | '/quality' | '/jobs' | '/compare' | '/agent' | string;
  tab?: string | null;
  label?: string;
  filters?: Record<string, unknown> | null;
}

export interface AgentChatResult {
  sessionId: number;
  answer: string;
  intent: string;
  dataAvailable: boolean;
  citedMetrics: CitedMetric[];
  chartSuggestion: string;
  chartTarget?: AgentChartTarget | null;
}

export interface ChatMessage {
  id: number;
  role: 'user' | 'assistant';
  content: string;
  createdAt: string;
  citedMetrics?: CitedMetric[];
  chartSuggestion?: string;
  chartTarget?: AgentChartTarget | null;
  intent?: string;
  dataAvailable?: boolean;
}

export interface DataQualityMetric {
  totalRows: number;
  distinctJobIds: number;
  duplicateCount: number;
  salaryParseRate: number;
  cityMissingCount: number;
  educationMissingCount: number;
  experienceMissingCount: number;
  skillsEmptyCount: number;
  aiRelatedCount: number;
  llmRelatedCount: number;
  qualityScore: number;
  status: 'excellent' | 'good' | 'warning' | 'risk';
  syncedAt: string;
}

export interface QualityIssue {
  key: string;
  label: string;
  count: number;
  severity: 'low' | 'medium' | 'high';
  suggestion: string;
}

export interface JobDetail {
  jobId: string;
  jobTitle: string;
  jobCategory: string;
  categoryLabel: string;
  companyName: string;
  city: string;
  province?: string;
  district?: string;
  salaryMin?: number;
  salaryMax?: number;
  salaryAvg?: number;
  salaryText?: string;
  educationLevel?: string;
  educationText?: string;
  experienceText?: string;
  skills: string[];
  isAiRelated: boolean;
  isLlmRelated: boolean;
  isFreshGraduateFriendly: boolean;
  source?: string;
  industry?: string;
  companySize?: string;
  jobUrl?: string;
  postedDate?: string;
  descriptionCleaned?: string;
  requirementText?: string;
  responsibilityText?: string;
}

export interface JobQuery {
  page?: number;
  pageSize?: number;
  keyword?: string;
  city?: string | null;
  jobCategory?: string | null;
  educationLevel?: string | null;
  salaryMin?: number | null;
  salaryMax?: number | null;
  aiRelated?: boolean | null;
  llmRelated?: boolean | null;
  freshGraduateFriendly?: boolean | null;
}

export type CompareDimension = 'city' | 'jobCategory' | 'educationLevel' | 'experienceBucket';

export interface CompareItem {
  key: string;
  label: string;
  jobCount: number;
  salaryRecordCount: number;
  salaryAvgMean: number;
  salaryAvgMedian: number;
  aiRelatedCount: number;
  llmRelatedCount: number;
  freshGraduateFriendlyCount: number;
  topSkills?: string[];
}

export interface SkillCooccurrence {
  skillA: string;
  skillB: string;
  pairCount: number;
  syncedAt?: string;
}
