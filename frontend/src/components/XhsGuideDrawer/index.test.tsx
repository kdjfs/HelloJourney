import { render, screen, waitFor } from '@testing-library/react'
import XhsGuideDrawer from './index'
import { fetchAttractionXhsNotes, fetchXhsNoteComments, fetchXhsNoteDetail } from '../../services/poiApi'

vi.mock('../../services/poiApi', () => ({
  fetchAttractionXhsNotes: vi.fn(),
  fetchXhsNoteDetail: vi.fn(),
  fetchXhsNoteComments: vi.fn(),
  xhsImageProxyUrl: (url: string) => `/proxy?url=${encodeURIComponent(url)}`,
}))

const attraction = { name: '欢乐港湾', city: '深圳' }

describe('XhsGuideDrawer', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(fetchXhsNoteComments).mockResolvedValue([])
  })

  it('shows Xiaohongshu notes for the opened attraction', async () => {
    vi.mocked(fetchAttractionXhsNotes).mockResolvedValue({
      ok: true,
      notes: [
        {
          id: 'n1',
          title: '深圳欢乐港湾丨打卡攻略',
          desc: '摩天轮 + 落日 + 滨海步道',
          cover: 'https://sns-webpic-qc.xhscdn.com/a.jpg',
          author: '玟妍生活日志',
          likes: '425',
          note_url: 'https://www.xiaohongshu.com/explore/n1',
        },
      ],
    })

    render(<XhsGuideDrawer open attraction={attraction} onClose={() => {}} />)

    expect(await screen.findByText('深圳欢乐港湾丨打卡攻略')).toBeInTheDocument()
    expect(screen.getByText('玟妍生活日志')).toBeInTheDocument()
    expect(fetchAttractionXhsNotes).toHaveBeenCalledWith('欢乐港湾', '深圳', expect.anything(), false)
  })

  it('surfaces the cookie-expired hint instead of a blank panel', async () => {
    vi.mocked(fetchAttractionXhsNotes).mockResolvedValue({
      ok: false,
      code: 'XHS_COOKIE_EXPIRED',
      message: '小红书 Cookie 已失效，请到「设置 → 小红书 Cookie 管理」更新后重试',
      notes: [],
    })

    render(<XhsGuideDrawer open attraction={attraction} onClose={() => {}} />)

    expect(await screen.findByText(/Cookie 已失效/)).toBeInTheDocument()
    expect(screen.getByText(/可能已失效/)).toBeInTheDocument()
  })

  it('shows the rate-limit hint when Xiaohongshu blocks search', async () => {
    vi.mocked(fetchAttractionXhsNotes).mockResolvedValue({
      ok: false,
      code: 'XHS_SEARCH_LIMITED',
      message: '小红书搜索被临时限制（风控），等几分钟再点「重新获取」',
      notes: [],
    })

    render(<XhsGuideDrawer open attraction={attraction} onClose={() => {}} />)

    expect(await screen.findByText(/临时限制/)).toBeInTheDocument()
    expect(screen.getByText(/10~30 分钟/)).toBeInTheDocument()
  })

  it('shows an empty state with the attraction name when no note is found', async () => {
    vi.mocked(fetchAttractionXhsNotes).mockResolvedValue({ ok: true, notes: [] })

    render(<XhsGuideDrawer open attraction={attraction} onClose={() => {}} />)

    await waitFor(() => {
      expect(screen.getByText(/暂时没抓到「欢乐港湾」的小红书笔记/)).toBeInTheDocument()
    })
  })

  it('opens a note detail with proxied images', async () => {
    vi.mocked(fetchAttractionXhsNotes).mockResolvedValue({
      ok: true,
      notes: [
        {
          id: 'n1',
          title: '打卡攻略',
          desc: '摘要',
          cover: 'https://sns-webpic-qc.xhscdn.com/a.jpg',
          author: '小林',
          likes: '12',
          note_url: 'https://www.xiaohongshu.com/explore/n1',
        },
      ],
    })
    vi.mocked(fetchXhsNoteDetail).mockResolvedValue({
      ok: true,
      detail: {
        id: 'n1',
        title: '打卡攻略',
        desc: '完整正文：建议 15:30 到，等日落。',
        author: '小林',
        likes: '12',
        images: ['https://sns-webpic-qc.xhscdn.com/a.jpg'],
        note_url: 'https://www.xiaohongshu.com/explore/n1',
      },
    })

    render(<XhsGuideDrawer open attraction={attraction} onClose={() => {}} />)

    const card = await screen.findByRole('button', { name: '打卡攻略' })
    card.click()

    expect(await screen.findByText(/完整正文/)).toBeInTheDocument()
    const image = screen.getByAltText('打卡攻略 1') as HTMLImageElement
    expect(image.src).toContain('/proxy?url=')
  })

  it('renders rich note body and top comments', async () => {
    vi.mocked(fetchAttractionXhsNotes).mockResolvedValue({
      ok: true,
      notes: [
        {
          id: 'n1',
          title: '欢乐港湾夜游',
          desc: '摘要',
          cover: 'https://sns-webpic-qc.xhscdn.com/a.jpg',
          author: '夜游人',
          likes: '88',
          note_url: 'https://www.xiaohongshu.com/explore/n1',
        },
      ],
    })
    vi.mocked(fetchXhsNoteDetail).mockResolvedValue({
      ok: true,
      detail: {
        id: 'n1',
        title: '欢乐港湾夜游',
        desc: '📸 打卡亮点\n▪ 湾区之光摩天轮：傍晚场次最好\n📍 地址：宝安区海天路\n#深圳旅游[话题]# #周末[话题]#',
        author: '夜游人',
        likes: '88',
        images: ['https://sns-webpic-qc.xhscdn.com/a.jpg'],
        note_url: 'https://www.xiaohongshu.com/explore/n1',
      },
    })
    vi.mocked(fetchXhsNoteComments).mockResolvedValue([
      { id: 'c1', content: '视角好棒，拍得真好看', author: '番茄炒醋', likes: '42' },
    ])

    render(<XhsGuideDrawer open attraction={attraction} onClose={() => {}} />)
    ;(await screen.findByRole('button', { name: '欢乐港湾夜游' })).click()

    expect(await screen.findByText(/打卡亮点/)).toBeInTheDocument()
    expect(screen.getByText(/湾区之光摩天轮/)).toBeInTheDocument()
    expect(screen.getByText(/宝安区海天路/)).toBeInTheDocument()
    expect(screen.getByText('热门评论')).toBeInTheDocument()
    expect(screen.getByText('视角好棒，拍得真好看')).toBeInTheDocument()
    expect(screen.getByText('番茄炒醋')).toBeInTheDocument()
  })
})
