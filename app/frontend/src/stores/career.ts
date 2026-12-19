/**
 * 求职核心共享状态缓存（技能档案 / 当前学习路线 / 体检与黄金技术栈结果）。
 * 跨 cockpit / check / roadmap / jobs / lens 共享，减少重复请求并在档案/路线变更时同步失效派生缓存。
 */
import { defineStore } from 'pinia';
import { ref, shallowRef } from 'vue';
import {
  createPlan,
  diagnose,
  fetchGoldenStacks,
  getCurrentPlan,
  getProfile,
  promoteProfileSkill,
  saveProfile,
  togglePlanItem,
} from '@/api/career';
import { ApiError } from '@/api/http';
import type {
  DiagnoseReq,
  Diagnosis,
  GoldenStacksReq,
  GoldenStacksRes,
  LearningPlan,
  PlanReq,
  Profile,
  ProfileInput,
  ProfileSkill,
} from '@/api/types';

interface TimedEntry<T> {
  value: T;
  expiresAt: number;
}

const DERIVED_TTL_MS = 5 * 60_000;
const DERIVED_MAX_ENTRIES = 12;

function normalizeTheta(theta?: number): number {
  return Number((theta ?? 0.6).toFixed(4));
}

function normalizeSkills(skills?: ProfileSkill[]): string {
  if (!skills) return '@profile';
  return skills
    .map((s) => `${s.skillId}:${s.level}`)
    .sort()
    .join(',');
}

function setTimedLru<T>(cache: Map<string, TimedEntry<T>>, key: string, value: T): void {
  const now = Date.now();
  cache.delete(key);
  cache.set(key, { value, expiresAt: now + DERIVED_TTL_MS });
  if (cache.size > DERIVED_MAX_ENTRIES) {
    for (const [k, entry] of cache) {
      if (entry.expiresAt <= now) cache.delete(k);
    }
    while (cache.size > DERIVED_MAX_ENTRIES) {
      const oldest = cache.keys().next().value;
      if (oldest === undefined) break;
      cache.delete(oldest);
    }
  }
}

function runCachedMap<T>(
  cache: Map<string, TimedEntry<T>>,
  inflight: Map<string, Promise<T>>,
  key: string,
  fetcher: () => Promise<T>,
  force = false,
): Promise<T> {
  if (!force) {
    const cached = cache.get(key);
    if (cached) {
      if (cached.expiresAt > Date.now()) {
        cache.delete(key);
        cache.set(key, cached);
        return Promise.resolve(cached.value);
      }
      cache.delete(key);
    }
    const existing = inflight.get(key);
    if (existing) return existing;
  }

  const pending: Promise<T> = Promise.resolve()
    .then(() => fetcher())
    .then(
      (data) => {
        if (inflight.get(key) === pending) {
          inflight.delete(key);
          setTimedLru(cache, key, data);
        }
        return data;
      },
      (err) => {
        if (inflight.get(key) === pending) {
          inflight.delete(key);
        }
        throw err;
      },
    );

  inflight.set(key, pending);
  return pending;
}

export const useCareerStore = defineStore('career', () => {
  const profile = shallowRef<Profile | null>(null);
  const plan = shallowRef<LearningPlan | null>(null);
  const profileVersion = ref(0);

  let profileLoaded = false;
  let profilePending: Promise<Profile> | null = null;
  let profileEpoch = 0;

  let planLoaded = false;
  let planPending: Promise<LearningPlan | null> | null = null;
  let planEpoch = 0;

  const diagCache = new Map<string, TimedEntry<Diagnosis>>();
  const diagInflight = new Map<string, Promise<Diagnosis>>();
  const stacksCache = new Map<string, TimedEntry<GoldenStacksRes>>();
  const stacksInflight = new Map<string, Promise<GoldenStacksRes>>();

  function invalidateDiagnosis(): void {
    diagCache.clear();
    diagInflight.clear();
    stacksCache.clear();
    stacksInflight.clear();
  }

  /** 加载个人技能档案（带缓存与并发去重） */
  function loadProfile(force = false): Promise<Profile> {
    if (!force && profileLoaded && profile.value) {
      return Promise.resolve(profile.value);
    }
    if (!force && profilePending) {
      return profilePending;
    }
    const epoch = profileEpoch;
    const pending = getProfile()
      .then((data) => {
        if (epoch === profileEpoch) {
          profile.value = data;
          profileLoaded = true;
        }
        return data;
      })
      .finally(() => {
        if (profilePending === pending) {
          profilePending = null;
        }
      });
    profilePending = pending;
    return pending;
  }

  /** 保存技能档案并同步更新缓存与版本号，同时失效体检与黄金技术栈缓存 */
  async function saveProfileAndSync(req: ProfileInput): Promise<Profile> {
    const saved = await saveProfile(req);
    profileEpoch += 1;
    profilePending = null;
    profile.value = saved;
    profileLoaded = true;
    invalidateDiagnosis();
    profileVersion.value += 1;
    return saved;
  }

  /** 加载当前学习路线（404 视为 null，带缓存与并发去重） */
  function loadCurrentPlan(force = false): Promise<LearningPlan | null> {
    if (!force && planLoaded) {
      return Promise.resolve(plan.value);
    }
    if (!force && planPending) {
      return planPending;
    }
    const epoch = planEpoch;
    const pending = getCurrentPlan()
      .catch((e: unknown) => {
        if (e instanceof ApiError && e.status === 404) return null;
        throw e;
      })
      .then((data) => {
        if (epoch === planEpoch) {
          plan.value = data;
          planLoaded = true;
        }
        return data;
      })
      .finally(() => {
        if (planPending === pending) {
          planPending = null;
        }
      });
    planPending = pending;
    return pending;
  }

  /** 生成并保存学习路线，同时同步到 store */
  async function createPlanAndSync(req: PlanReq): Promise<LearningPlan> {
    const created = await createPlan(req);
    planEpoch += 1;
    planPending = null;
    plan.value = created;
    planLoaded = true;
    return created;
  }

  /** 切换路线项完成状态：更新当前路线，并失效档案、体检与黄金技术栈缓存 */
  async function togglePlanItemAndSync(itemId: number): Promise<LearningPlan> {
    const updated = await togglePlanItem(itemId);
    planEpoch += 1;
    planPending = null;
    plan.value = updated;
    planLoaded = true;
    profileEpoch += 1;
    profileLoaded = false;
    profilePending = null;
    invalidateDiagnosis();
    profileVersion.value += 1;
    return updated;
  }

  /** 带缓存与并发去重的技能体检（TTL 5 分钟，最多缓存 12 组参数签名） */
  function diagnoseCached(req: DiagnoseReq, force = false): Promise<Diagnosis> {
    const key = JSON.stringify([
      profileVersion.value,
      req.category,
      req.regionScope,
      req.educationLevel,
      normalizeTheta(req.theta),
      normalizeSkills(req.skills),
    ]);
    return runCachedMap(diagCache, diagInflight, key, () => diagnose(req), force);
  }

  /** 带缓存与并发去重的黄金技术栈推荐（TTL 5 分钟，最多缓存 12 组参数签名） */
  function fetchGoldenStacksCached(req: GoldenStacksReq = {}, force = false): Promise<GoldenStacksRes> {
    const key = JSON.stringify([
      profileVersion.value,
      req.category ?? '',
      req.regionScope ?? 'ALL',
      req.educationLevel ?? '',
      normalizeTheta(req.theta),
      normalizeSkills(req.skills),
    ]);
    return runCachedMap(stacksCache, stacksInflight, key, () => fetchGoldenStacks(req), force);
  }

  /** 将某项技能晋升为熟练掌握并同步档案与派生缓存 */
  async function promoteSkillAndSync(skillId: string): Promise<Profile> {
    const res = await promoteProfileSkill(skillId);
    profileEpoch += 1;
    profilePending = null;
    profile.value = res.profile;
    profileLoaded = true;
    // 同步当前路线条目中的 profileLevel 标记，避免额外刷新闪烁
    if (plan.value) {
      plan.value = {
        ...plan.value,
        stages: plan.value.stages.map((s) => ({
          ...s,
          items: s.items.map((it) => (it.skillId === res.skillId ? { ...it, profileLevel: 'proficient' } : it)),
        })),
      };
    }
    invalidateDiagnosis();
    profileVersion.value += 1;
    return res.profile;
  }

  /** 退出登录或切换账号时清空全部用户相关状态与缓存 */
  function reset(): void {
    profileEpoch += 1;
    planEpoch += 1;
    profile.value = null;
    plan.value = null;
    profileLoaded = false;
    planLoaded = false;
    profilePending = null;
    planPending = null;
    invalidateDiagnosis();
    profileVersion.value += 1;
  }

  return {
    profile,
    plan,
    profileVersion,
    loadProfile,
    saveProfileAndSync,
    loadCurrentPlan,
    createPlanAndSync,
    togglePlanItemAndSync,
    promoteSkillAndSync,
    diagnoseCached,
    fetchGoldenStacksCached,
    invalidateDiagnosis,
    reset,
  };
});
