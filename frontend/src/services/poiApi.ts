import { apiClient } from './apiClient'
import type {
  AttractionImageResult,
  AttractionPhotoResponse,
  XhsComment,
  XhsCommentsResponse,
  XhsNote,
  XhsNoteDetail,
  XhsNoteDetailResponse,
  XhsNotesResponse,
} from '../types/api'

const emptyImageResult: AttractionImageResult = {
  imageUrl: '',
  provider: 'none',
  matchedName: '',
  matchedPoiId: '',
  confidence: 0,
  verified: false,
}

/** 会话级图片缓存：同一行程反复进出结果页时不再重复请求 /api/poi/photo */
const STORAGE_KEY = 'hj.poiImageCache.v1'
const MAX_PERSISTED = 120

const memoryCache = new Map<string, AttractionImageResult>()
const inflight = new Map<string, Promise<AttractionImageResult>>()
let hydrated = false

export function attractionImageCacheKey(city: string, attractionName: string): string {
  const normalize = (value: string) => value.trim().toLocaleLowerCase().replace(/[\p{P}\p{Z}\s]/gu, '')
  return `${normalize(city)}::${normalize(attractionName)}`
}

function hydrate(): void {
  if (hydrated) return
  hydrated = true
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return
    const parsed = JSON.parse(raw) as Record<string, AttractionImageResult>
    for (const [key, value] of Object.entries(parsed)) {
      if (value && typeof value.imageUrl === 'string') memoryCache.set(key, value)
    }
  } catch {
    // 隐私模式 / 配额不足：退化为纯内存缓存
  }
}

function persist(key: string, result: AttractionImageResult): void {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    const parsed = raw ? JSON.parse(raw) as Record<string, AttractionImageResult> : {}
    parsed[key] = result
    const keys = Object.keys(parsed)
    if (keys.length > MAX_PERSISTED) {
      for (const stale of keys.slice(0, keys.length - MAX_PERSISTED)) delete parsed[stale]
    }
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(parsed))
  } catch {
    // 缓存写失败不影响主流程
  }
}

export async function resolveAttractionImage(
  attractionName: string,
  city: string,
  poiId?: string,
): Promise<AttractionImageResult> {
  hydrate()
  const key = attractionImageCacheKey(city, attractionName)

  const cached = memoryCache.get(key)
  if (cached) return cached

  const pending = inflight.get(key)
  if (pending) return pending

  const task = (async () => {
    try {
      const res = await apiClient.get<AttractionPhotoResponse>('/api/poi/photo', {
        params: { name: attractionName, city, poiId },
      })
      const result = res.data?.data ?? emptyImageResult
      memoryCache.set(key, result)
      // 只持久化「确实有图」的结果，未命中留给服务端 10 分钟缓存
      if (result.verified && result.imageUrl) persist(key, result)
      return result
    } finally {
      inflight.delete(key)
    }
  })()

  inflight.set(key, task)
  return task
}

/** 小红书图片必须走服务端代理（直链带 Referer 校验，浏览器直接加载会 403） */
export function xhsImageProxyUrl(url: string): string {
  const value = (url ?? '').trim()
  if (!value) return ''
  if (value.startsWith('/api/')) return value
  return `/api/poi/xhs-image?url=${encodeURIComponent(value)}`
}

export interface XhsNotesPayload {
  ok: boolean
  message?: string
  code?: string
  notes: XhsNote[]
  /** 命中浏览器本地缓存时的写入时间（毫秒） */
  cachedAt?: number
}

/**
 * 景点攻略的持久化缓存。
 *
 * 小红书搜索接口对服务器有风控（HTTP 461），而旅行攻略本身变化很慢，
 * 所以策略是「一个景点只搜一次，成功后就长期复用」：
 *  - 浏览器 localStorage 7 天（关掉页面/重启浏览器也在）；
 *  - 后端磁盘快照 7 天内直接回放，根本不请求小红书；
 *  - 只有用户点「重新获取」才带 refresh=true 真正重搜。
 */
const NOTES_CACHE_STORAGE_KEY = 'hj.xhs.notes.v1'
const NOTES_CACHE_TTL = 7 * 24 * 60 * 60 * 1000
const NOTES_CACHE_MAX_ENTRIES = 80

const notesCache = new Map<string, { at: number; payload: XhsNotesPayload }>()
let persistedHydrated = false

function notesCacheKey(name: string, city: string): string {
  return `${city.trim()}|${name.trim()}`
}

function readPersistedCache(): Record<string, { at: number; notes: XhsNote[] }> {
  try {
    const raw = localStorage.getItem(NOTES_CACHE_STORAGE_KEY)
    if (!raw) return {}
    const parsed = JSON.parse(raw) as Record<string, { at?: number; notes?: XhsNote[] }>
    const out: Record<string, { at: number; notes: XhsNote[] }> = {}
    for (const [key, value] of Object.entries(parsed)) {
      if (!value || typeof value.at !== 'number' || !Array.isArray(value.notes)) continue
      if (Date.now() - value.at > NOTES_CACHE_TTL) continue
      out[key] = { at: value.at, notes: value.notes }
    }
    return out
  } catch {
    return {}
  }
}

function hydrateNotesCache(): void {
  if (persistedHydrated) return
  persistedHydrated = true
  for (const [key, value] of Object.entries(readPersistedCache())) {
    if (!notesCache.has(key)) {
      notesCache.set(key, {
        at: value.at,
        payload: { ok: true, notes: value.notes, cachedAt: value.at },
      })
    }
  }
}

function writePersistedCache(key: string, notes: XhsNote[]): void {
  try {
    const all = readPersistedCache()
    all[key] = { at: Date.now(), notes }
    const keys = Object.keys(all)
    if (keys.length > NOTES_CACHE_MAX_ENTRIES) {
      for (const stale of keys.slice(0, keys.length - NOTES_CACHE_MAX_ENTRIES)) delete all[stale]
    }
    localStorage.setItem(NOTES_CACHE_STORAGE_KEY, JSON.stringify(all))
  } catch {
    // 隐私模式 / 配额不足：退化为内存缓存
  }
}

/** 清掉某个景点在本地的缓存（用户点「重新获取」时用） */
export function clearAttractionXhsCache(name: string, city: string): void {
  const key = notesCacheKey(name, city)
  notesCache.delete(key)
  try {
    const all = readPersistedCache()
    if (all[key]) {
      delete all[key]
      localStorage.setItem(NOTES_CACHE_STORAGE_KEY, JSON.stringify(all))
    }
  } catch {
    // 忽略
  }
}

export async function fetchAttractionXhsNotes(
  name: string,
  city: string,
  signal?: AbortSignal,
  refresh = false,
): Promise<XhsNotesPayload> {
  hydrateNotesCache()
  const key = notesCacheKey(name, city)

  if (refresh) {
    clearAttractionXhsCache(name, city)
  } else {
    const cached = notesCache.get(key)
    if (cached && Date.now() - cached.at < NOTES_CACHE_TTL) {
      return cached.payload
    }
  }

  const res = await apiClient.get<XhsNotesResponse>('/api/poi/xhs-notes', {
    params: { name, city, ...(refresh ? { refresh: true } : {}) },
    signal,
  })
  const body = res.data
  const payload: XhsNotesPayload = {
    ok: body?.success === true,
    message: body?.message,
    code: body?.code,
    notes: body?.data?.notes ?? [],
  }
  // 空结果不落盘：避免把一次风控返回的「空」缓存 7 天
  if (payload.ok && payload.notes.length > 0) {
    const at = Date.now()
    notesCache.set(key, { at, payload: { ...payload, cachedAt: at } })
    writePersistedCache(key, payload.notes)
  }
  return payload
}

const prefetchTimers = new Map<string, number>()
/** 预热是"锦上添花"，不能反过来把小红书搜索打出风控：一分钟最多预热 3 次 */
const PREFETCH_WINDOW_MS = 60 * 1000
const PREFETCH_LIMIT = 3
const prefetchHistory: number[] = []

function canPrefetch(): boolean {
  const now = Date.now()
  while (prefetchHistory.length > 0 && now - prefetchHistory[0] > PREFETCH_WINDOW_MS) {
    prefetchHistory.shift()
  }
  if (prefetchHistory.length >= PREFETCH_LIMIT) return false
  prefetchHistory.push(now)
  return true
}

/** 鼠标停在景点卡上时预热，点开抽屉就不用等首屏请求（400ms 防抖 + 每分钟配额，避免打出一串搜索） */
export function prefetchAttractionXhsNotes(name: string, city: string): void {
  const key = notesCacheKey(name, city)
  const cached = notesCache.get(key)
  if (cached && Date.now() - cached.at < NOTES_CACHE_TTL) return
  if (prefetchTimers.has(key)) return
  if (!canPrefetch()) return
  prefetchTimers.set(key, window.setTimeout(() => {
    prefetchTimers.delete(key)
    void fetchAttractionXhsNotes(name, city).catch(() => undefined)
  }, 400))
}

/** 单篇笔记正文与图片（点开某条笔记时再拉） */
export async function fetchXhsNoteDetail(
  id: string,
  token?: string,
  signal?: AbortSignal,
): Promise<{ ok: boolean; message?: string; detail?: XhsNoteDetail }> {
  const res = await apiClient.get<XhsNoteDetailResponse>('/api/poi/xhs-note', {
    params: { id, token: token ?? '' },
    signal,
  })
  const body = res.data
  return { ok: body?.success === true, message: body?.message, detail: body?.data }
}

/** 笔记热门评论（后端已按点赞排序取前 5 条） */
export async function fetchXhsNoteComments(
  id: string,
  token?: string,
  signal?: AbortSignal,
): Promise<XhsComment[]> {
  try {
    const res = await apiClient.get<XhsCommentsResponse>('/api/poi/xhs-comments', {
      params: { id, token: token ?? '' },
      signal,
    })
    return res.data?.data?.comments ?? []
  } catch {
    return []
  }
}
