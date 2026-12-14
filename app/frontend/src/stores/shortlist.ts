/** 学生意向岗位备选池与横向对比池（Pinia setup store；compareIds 持久化在 sessionStorage）。 */
import { defineStore } from 'pinia';
import { computed, ref, shallowRef, watch } from 'vue';
import { deleteBookmark, listBookmarks, saveBookmark, updateBookmark } from '@/api/career';
import { ApiError } from '@/api/http';
import type {
  BookmarkCounts,
  BookmarkItem,
  BookmarkStatus,
  DeleteBookmarkRes,
  UpdateBookmarkRes,
} from '@/api/types';
import { useAuthStore } from './auth';

const COMPARE_STORAGE_KEY = 'jc.compareIds';
const MAX_COMPARE_ITEMS = 4;

const TABLE_UNREADY_MSG = '备选池数据表暂未初始化或服务尚未升级';
const LIMIT_REACHED_MSG = '备选池已达 100 条上限，请先清理后再收藏';

function emptyCounts(): BookmarkCounts {
  return { all: 0, saved: 0, applied: 0, interview: 0, offer: 0 };
}

function normalizeCompareIds(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const item of raw) {
    if (typeof item !== 'string') continue;
    const id = item.trim();
    if (!id || seen.has(id)) continue;
    seen.add(id);
    out.push(id);
    if (out.length >= MAX_COMPARE_ITEMS) break;
  }
  return out;
}

function readCompareIds(): string[] {
  if (typeof window === 'undefined') return [];
  try {
    const raw = window.sessionStorage.getItem(COMPARE_STORAGE_KEY);
    if (!raw) return [];
    return normalizeCompareIds(JSON.parse(raw));
  } catch {
    return [];
  }
}

function writeCompareIds(ids: string[]): void {
  if (typeof window === 'undefined') return;
  try {
    window.sessionStorage.setItem(COMPARE_STORAGE_KEY, JSON.stringify(ids));
  } catch {
    /* 隐私模式或存储受限时忽略 */
  }
}

export const useShortlistStore = defineStore('shortlist', () => {
  const auth = useAuthStore();

  const items = shallowRef<BookmarkItem[]>([]);
  const counts = ref<BookmarkCounts>(emptyCounts());
  const tableReady = ref(true);
  const loaded = ref(false);
  const loading = ref(false);
  const loadError = ref('');
  const compareIds = ref<string[]>(readCompareIds());

  let fullSynced = false;
  let lastStatus: BookmarkStatus | undefined;
  let lastLoadedAt = 0;
  let reloadSeq = 0;

  const bookmarkedMap = computed<Record<string, BookmarkItem>>(() => {
    const map: Record<string, BookmarkItem> = {};
    for (const item of items.value) {
      map[item.jobId] = item;
    }
    return map;
  });

  const compareCount = computed(() => compareIds.value.length);

  function isBookmarked(jobId: string): boolean {
    return Boolean(jobId && bookmarkedMap.value[jobId]);
  }

  function isCompared(jobId: string): boolean {
    return Boolean(jobId && compareIds.value.includes(jobId));
  }

  async function reload(status?: BookmarkStatus): Promise<void> {
    if (!auth.isAuthenticated) return;
    const mySeq = ++reloadSeq;
    loading.value = true;
    loadError.value = '';
    lastStatus = status;
    try {
      const res = await listBookmarks(status);
      if (mySeq !== reloadSeq || !auth.isAuthenticated) return;
      const ready = res.tableReady !== false;
      tableReady.value = ready;
      items.value = ready && Array.isArray(res.items) ? res.items : [];
      counts.value = res.counts ?? emptyCounts();
      loaded.value = true;
      fullSynced = status === undefined || !ready;
      if (fullSynced) {
        lastLoadedAt = Date.now();
      }
      if (!ready) {
        loadError.value = TABLE_UNREADY_MSG;
      }
    } catch (e: unknown) {
      if (mySeq !== reloadSeq || !auth.isAuthenticated) return;
      if (e instanceof ApiError && (e.status === 404 || e.status === 503)) {
        tableReady.value = false;
        items.value = [];
        counts.value = emptyCounts();
        loaded.value = true;
        fullSynced = true;
        lastLoadedAt = Date.now();
        loadError.value = TABLE_UNREADY_MSG;
        return;
      }
      loadError.value = e instanceof Error ? e.message : '加载备选池失败，请稍后重试';
    } finally {
      if (mySeq === reloadSeq) {
        loading.value = false;
      }
    }
  }

  async function ensureLoaded(maxAgeMs = 60_000): Promise<void> {
    if (!auth.isAuthenticated) return;
    if (loading.value) return;
    if (loaded.value && fullSynced && Date.now() - lastLoadedAt < maxAgeMs) return;
    await reload();
  }

  async function toggleBookmark(jobId: string): Promise<{ ok: boolean; bookmarked?: boolean; message?: string }> {
    const id = jobId.trim();
    if (!id) return { ok: false, message: '无效的岗位编号' };
    const currentlyBookmarked = isBookmarked(id);
    try {
      if (currentlyBookmarked) {
        await deleteBookmark(id);
        reloadSeq += 1;
        loading.value = false;
        const existing = items.value.find((it) => it.jobId === id);
        if (existing) {
          items.value = items.value.filter((it) => it.jobId !== id);
          counts.value = {
            ...counts.value,
            all: Math.max(0, counts.value.all - 1),
            [existing.status]: Math.max(0, counts.value[existing.status] - 1),
          };
        }
        return { ok: true, bookmarked: false, message: '已移出意向备选池' };
      }
      const saved = await saveBookmark({ jobId: id });
      const status: BookmarkStatus = saved?.status ?? 'saved';
      const nowIso = new Date().toISOString();
      if (!items.value.some((it) => it.jobId === id)) {
        const optimistic: BookmarkItem = {
          jobId: id,
          status,
          note: saved?.note ?? null,
          createdAt: nowIso,
          updatedAt: nowIso,
          available: true,
          matchScore: null,
          salaryPct: null,
          eduOk: null,
        };
        items.value = [optimistic, ...items.value];
        counts.value = {
          ...counts.value,
          all: counts.value.all + 1,
          [status]: counts.value[status] + 1,
        };
      }
      lastLoadedAt = 0;
      void reload();
      return { ok: true, bookmarked: true, message: '已加入意向备选池' };
    } catch (e: unknown) {
      if (e instanceof ApiError) {
        if (e.status === 409) {
          return { ok: false, bookmarked: currentlyBookmarked, message: LIMIT_REACHED_MSG };
        }
        if (e.status === 503 || e.status === 404) {
          if (e.status === 404 && e.message.includes('岗位不存在')) {
            return { ok: false, bookmarked: currentlyBookmarked, message: e.message };
          }
          tableReady.value = false;
          return { ok: false, bookmarked: currentlyBookmarked, message: TABLE_UNREADY_MSG };
        }
        return { ok: false, bookmarked: currentlyBookmarked, message: e.message || '操作失败，请稍后重试' };
      }
      return {
        ok: false,
        bookmarked: currentlyBookmarked,
        message: e instanceof Error ? e.message : '操作失败，请稍后重试',
      };
    }
  }

  async function updateBookmarkItem(
    jobId: string,
    patch: { status?: BookmarkStatus; note?: string },
  ): Promise<UpdateBookmarkRes> {
    const res = await updateBookmark({ jobId, ...patch });
    const idx = items.value.findIndex((it) => it.jobId === jobId);
    if (idx < 0) {
      await reload(lastStatus);
      return res;
    }

    const prev = items.value[idx];
    if (prev.status !== res.status) {
      counts.value = {
        ...counts.value,
        [prev.status]: Math.max(0, counts.value[prev.status] - 1),
        [res.status]: counts.value[res.status] + 1,
      };
    }

    if (lastStatus && res.status !== lastStatus) {
      items.value = items.value.filter((it) => it.jobId !== jobId);
    } else {
      const updated: BookmarkItem = {
        ...prev,
        status: res.status,
        note: res.note,
        updatedAt: new Date().toISOString(),
      };
      items.value = [...items.value.slice(0, idx), updated, ...items.value.slice(idx + 1)];
    }

    return res;
  }

  async function removeBookmark(jobId: string): Promise<DeleteBookmarkRes> {
    const res = await deleteBookmark(jobId);
    const existing = items.value.find((it) => it.jobId === jobId);
    if (existing) {
      reloadSeq += 1;
      loading.value = false;
      items.value = items.value.filter((it) => it.jobId !== jobId);
      counts.value = {
        ...counts.value,
        all: Math.max(0, counts.value.all - 1),
        [existing.status]: Math.max(0, counts.value[existing.status] - 1),
      };
    } else if (res.deleted) {
      await reload(lastStatus);
    }
    return res;
  }

  function toggleCompare(jobId: string): { added: boolean; full?: boolean } {
    const id = jobId.trim();
    if (!id) return { added: false };
    if (compareIds.value.includes(id)) {
      compareIds.value = compareIds.value.filter((x) => x !== id);
      writeCompareIds(compareIds.value);
      return { added: false };
    }
    if (compareIds.value.length >= MAX_COMPARE_ITEMS) {
      return { added: false, full: true };
    }
    compareIds.value = [...compareIds.value, id];
    writeCompareIds(compareIds.value);
    return { added: true };
  }

  function clearCompare(): void {
    compareIds.value = [];
    writeCompareIds([]);
  }

  function setCompareIds(ids: string[]): void {
    const next = normalizeCompareIds(ids);
    compareIds.value = next;
    writeCompareIds(next);
  }

  function reset(): void {
    reloadSeq += 1;
    items.value = [];
    counts.value = emptyCounts();
    loaded.value = false;
    loading.value = false;
    loadError.value = '';
    tableReady.value = true;
    fullSynced = false;
    lastStatus = undefined;
    lastLoadedAt = 0;
    clearCompare();
  }

  watch(
    () => [auth.isAuthenticated, auth.user?.id ?? null] as const,
    ([authed, userId], prev) => {
      if (!authed || (prev && prev[1] != null && prev[1] !== userId)) {
        reset();
      }
    },
  );

  return {
    items,
    counts,
    tableReady,
    loaded,
    loading,
    loadError,
    compareIds,
    bookmarkedMap,
    compareCount,
    isBookmarked,
    isCompared,
    reload,
    ensureLoaded,
    toggleBookmark,
    updateBookmarkItem,
    removeBookmark,
    toggleCompare,
    clearCompare,
    setCompareIds,
    reset,
  };
});
