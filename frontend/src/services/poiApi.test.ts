import { beforeEach, describe, expect, it, vi } from 'vitest'
import { apiClient } from './apiClient'
import {
  attractionImageCacheKey,
  fetchAttractionXhsNotes,
  resolveAttractionImage,
  xhsImageProxyUrl,
} from './poiApi'

vi.mock('./apiClient', () => ({
  apiClient: { get: vi.fn() },
}))

describe('resolveAttractionImage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('sends city, attraction name, and POI identity to the resolver', async () => {
    vi.mocked(apiClient.get).mockResolvedValue({
      data: {
        success: true,
        message: '获取图片成功',
        data: {
          imageUrl: 'https://aos-cdn-image.amap.com/guangzhou-tower.jpg',
          provider: 'amap',
          matchedName: '广州塔',
          matchedPoiId: 'B00140TY2A',
          confidence: 1,
          verified: true,
        },
      },
    })

    const result = await resolveAttractionImage('广州塔', '广州', 'B00140TY2A')

    expect(apiClient.get).toHaveBeenCalledWith('/api/poi/photo', {
      params: { name: '广州塔', city: '广州', poiId: 'B00140TY2A' },
    })
    expect(result.verified).toBe(true)
    expect(result.matchedName).toBe('广州塔')
  })

  it('uses city and attraction name as a stable local lookup key', () => {
    expect(attractionImageCacheKey(' 广州 ', '广州 塔')).toBe('广州::广州塔')
  })
})

describe('xhs attraction guides', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  it('routes Xiaohongshu CDN images through the backend proxy', () => {
    const url = 'https://sns-webpic-qc.xhscdn.com/20261209/a.jpg?sign=1'
    expect(xhsImageProxyUrl(url)).toBe(`/api/poi/xhs-image?url=${encodeURIComponent(url)}`)
    expect(xhsImageProxyUrl('/api/poi/xhs-image?name=%E8%A5%BF%E6%B9%96')).toBe('/api/poi/xhs-image?name=%E8%A5%BF%E6%B9%96')
    expect(xhsImageProxyUrl('')).toBe('')
  })

  it('requests guide notes by attraction and city and unwraps the payload', async () => {
    vi.mocked(apiClient.get).mockResolvedValue({
      data: {
        success: true,
        message: 'ok',
        data: {
          attraction: '欢乐港湾',
          city: '深圳',
          notes: [
            {
              id: 'n1',
              title: '深圳欢乐港湾打卡攻略',
              desc: '摩天轮+落日',
              cover: 'https://sns-webpic-qc.xhscdn.com/a.jpg',
              author: '旅行小林',
              likes: '1234',
              note_url: 'https://www.xiaohongshu.com/explore/n1',
            },
          ],
        },
      },
    })

    const result = await fetchAttractionXhsNotes('欢乐港湾', '深圳')

    expect(apiClient.get).toHaveBeenCalledWith('/api/poi/xhs-notes', {
      params: { name: '欢乐港湾', city: '深圳' },
      signal: undefined,
    })
    expect(result.ok).toBe(true)
    expect(result.notes).toHaveLength(1)
    expect(result.notes[0].author).toBe('旅行小林')
  })

  it('surfaces a cookie-expired hint instead of throwing', async () => {
    vi.mocked(apiClient.get).mockResolvedValue({
      data: {
        success: false,
        code: 'XHS_COOKIE_EXPIRED',
        message: '小红书 Cookie 已失效',
        data: { attraction: '西湖', city: '杭州', notes: [] },
      },
    })

    const result = await fetchAttractionXhsNotes('西湖', '杭州')

    expect(result.ok).toBe(false)
    expect(result.code).toBe('XHS_COOKIE_EXPIRED')
    expect(result.notes).toEqual([])
  })

  it('serves a second open from the local cache without another request', async () => {
    vi.mocked(apiClient.get).mockResolvedValue({
      data: {
        success: true,
        message: 'ok',
        data: {
          attraction: '南锣鼓巷',
          city: '北京',
          notes: [{
            id: 'n2',
            title: '南锣鼓巷逛吃',
            desc: '胡同',
            cover: 'https://sns-webpic-qc.xhscdn.com/b.jpg',
            author: '小林',
            likes: '8',
            note_url: 'https://www.xiaohongshu.com/explore/n2',
          }],
        },
      },
    })

    const first = await fetchAttractionXhsNotes('南锣鼓巷', '北京')
    const second = await fetchAttractionXhsNotes('南锣鼓巷', '北京')

    expect(apiClient.get).toHaveBeenCalledTimes(1)
    expect(first.notes).toHaveLength(1)
    expect(second.notes).toHaveLength(1)
    expect(second.cachedAt).toBeGreaterThan(0)
    expect(localStorage.getItem('hj.xhs.notes.v1')).toContain('南锣鼓巷')
  })

  it('refresh=true bypasses the cache and asks the backend once more', async () => {
    vi.mocked(apiClient.get).mockResolvedValue({
      data: {
        success: true,
        message: 'ok',
        data: {
          attraction: '钟鼓楼',
          city: '北京',
          notes: [{
            id: 'n3',
            title: '钟鼓楼',
            desc: '',
            cover: 'https://sns-webpic-qc.xhscdn.com/c.jpg',
            author: '小林',
            likes: '1',
            note_url: 'https://www.xiaohongshu.com/explore/n3',
          }],
        },
      },
    })

    await fetchAttractionXhsNotes('钟鼓楼', '北京')
    await fetchAttractionXhsNotes('钟鼓楼', '北京', undefined, true)

    expect(apiClient.get).toHaveBeenCalledTimes(2)
    expect(apiClient.get).toHaveBeenLastCalledWith('/api/poi/xhs-notes', {
      params: { name: '钟鼓楼', city: '北京', refresh: true },
      signal: undefined,
    })
  })
})
