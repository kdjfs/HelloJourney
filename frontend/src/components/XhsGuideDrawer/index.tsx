import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Drawer, Empty, Image, Skeleton } from 'antd'
import { useTranslation } from 'react-i18next'
import {
  fetchAttractionXhsNotes,
  fetchXhsNoteComments,
  fetchXhsNoteDetail,
  xhsImageProxyUrl,
} from '../../services/poiApi'
import type { XhsComment, XhsNote, XhsNoteDetail } from '../../types/api'
import XhsNoteRichText from './XhsNoteRichText'
import './index.css'

interface XhsGuideDrawerProps {
  open: boolean
  attraction: { name: string; city: string } | null
  onClose: () => void
}

/**
 * 景点小红书攻略抽屉。
 *
 * 结果页点开任意景点卡片 → 这里实时展示小红书上该景点的真实笔记
 * （封面 / 标题 / 正文摘要 / 作者），再点一条笔记可以看正文大图与热门评论。
 * 图片全部走 /api/poi/xhs-image 代理，避免小红书 CDN 的 Referer 403；
 * 列表请求在鼠标悬停卡片时就已预热（见 poiApi.prefetchAttractionXhsNotes）。
 */
function XhsGuideDrawer({ open, attraction, onClose }: XhsGuideDrawerProps) {
  const { t } = useTranslation()
  const [loading, setLoading] = useState(false)
  const [notes, setNotes] = useState<XhsNote[]>([])
  const [error, setError] = useState<{ message: string; code?: string } | null>(null)
  const [detail, setDetail] = useState<XhsNoteDetail | null>(null)
  const [detailLoading, setDetailLoading] = useState(false)
  const [comments, setComments] = useState<XhsComment[]>([])
  const [cachedAt, setCachedAt] = useState<number | undefined>(undefined)
  const requestRef = useRef<AbortController | null>(null)

  const loadNotes = useCallback((refresh = false) => {
    if (!attraction) return
    requestRef.current?.abort()
    const controller = new AbortController()
    requestRef.current = controller

    setLoading(true)
    setError(null)
    setDetail(null)
    setComments([])
    fetchAttractionXhsNotes(attraction.name, attraction.city, controller.signal, refresh)
      .then((payload) => {
        if (controller.signal.aborted) return
        setNotes(payload.notes)
        setCachedAt(payload.cachedAt)
        if (!payload.ok) {
          setError({ message: payload.message || t('xhsGuide.loadFailed'), code: payload.code })
        }
      })
      .catch((err: unknown) => {
        if (controller.signal.aborted || (err as { code?: string })?.code === 'ERR_CANCELED') return
        setNotes([])
        setError({ message: t('xhsGuide.loadFailed') })
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false)
      })
  }, [attraction, t])

  useEffect(() => {
    if (!open || !attraction) return
    // 放到微任务里再触发，避免在 effect 提交阶段同步 setState 造成级联渲染
    queueMicrotask(loadNotes)
    return () => {
      requestRef.current?.abort()
    }
  }, [open, attraction, loadNotes])

  const openNote = (note: XhsNote) => {
    setDetailLoading(true)
    setComments([])
    fetchXhsNoteDetail(note.id, note.xsec_token)
      .then((res) => {
        if (res.ok && res.detail) {
          setDetail(res.detail)
        } else {
          setDetail({
            id: note.id,
            title: note.title,
            desc: note.desc,
            author: note.author,
            likes: note.likes,
            images: [note.cover],
            note_url: note.note_url,
          })
        }
      })
      .catch(() => {
        setDetail({
          id: note.id,
          title: note.title,
          desc: note.desc,
          author: note.author,
          likes: note.likes,
          images: [note.cover],
          note_url: note.note_url,
        })
      })
      .finally(() => setDetailLoading(false))

    void fetchXhsNoteComments(note.id, note.xsec_token).then(setComments)
  }

  const xhsSearchUrl = `https://www.xiaohongshu.com/search_result?keyword=${encodeURIComponent(
    `${attraction?.city ?? ''} ${attraction?.name ?? ''}`.trim(),
  )}`

  const title = detail ? (
    <button type="button" className="xhs-drawer-back" onClick={() => setDetail(null)}>
      {t('xhsGuide.backToList')}
    </button>
  ) : (
    <div className="xhs-drawer-title">
      <span className="xhs-drawer-brand">小红书</span>
      <span className="xhs-drawer-attraction">{attraction?.name}</span>
      {attraction?.city && <span className="xhs-drawer-city">{attraction.city}</span>}
    </div>
  )

  return (
    <Drawer
      className="xhs-drawer"
      open={open}
      onClose={onClose}
      size={560}
      title={title}
      destroyOnHidden
      styles={{ body: { padding: '18px 20px 28px' } }}
    >
      {detail ? (
        <article className="xhs-note-detail">
          {detailLoading && <Skeleton active paragraph={{ rows: 2 }} />}

          {detail.images.length > 0 && (
            <Image.PreviewGroup>
              <div className="xhs-detail-gallery" aria-label={t('xhsGuide.imagesTitle')}>
                {detail.images.map((image, index) => (
                  <Image
                    key={`${image}-${index}`}
                    className="xhs-detail-image"
                    src={xhsImageProxyUrl(image)}
                    alt={`${detail.title || attraction?.name || ''} ${index + 1}`}
                    height={240}
                    loading="lazy"
                    preview={{ mask: t('xhsGuide.previewImage') }}
                  />
                ))}
              </div>
            </Image.PreviewGroup>
          )}

          <h3 className="xhs-detail-title">{detail.title}</h3>
          <div className="xhs-detail-meta">
            {detail.author && <span>{detail.author}</span>}
            {detail.likes && <span>♥ {detail.likes}</span>}
          </div>

          <XhsNoteRichText text={detail.desc} />

          {comments.length > 0 && (
            <section className="xhs-comments" aria-label={t('xhsGuide.commentsTitle')}>
              <h4 className="xhs-comments-title">
                {t('xhsGuide.commentsTitle')}
                <span>{t('xhsGuide.commentsCount', { count: comments.length })}</span>
              </h4>
              <ul className="xhs-comments-list">
                {comments.map((comment) => (
                  <li key={comment.id} className="xhs-comment">
                    <div className="xhs-comment-head">
                      <span className="xhs-comment-author">{comment.author || t('xhsGuide.anonymous')}</span>
                      {comment.likes && <span className="xhs-comment-likes">♥ {comment.likes}</span>}
                    </div>
                    <p className="xhs-comment-content">{comment.content}</p>
                  </li>
                ))}
              </ul>
            </section>
          )}

          <a
            className="xhs-detail-link"
            href={detail.note_url}
            target="_blank"
            rel="noopener noreferrer"
          >
            {t('xhsGuide.openOnXhs')} ↗
          </a>
        </article>
      ) : (
        <>
          <p className="xhs-drawer-lead">
            {t('xhsGuide.lead')}
            {!loading && notes.length > 0 && (
              <>
                <span className="xhs-drawer-count">{t('xhsGuide.notesCount', { count: notes.length })}</span>
                {cachedAt && (
                  <span className="xhs-drawer-count">
                    {t('xhsGuide.cachedAt', { date: new Date(cachedAt).toLocaleDateString() })}
                  </span>
                )}
                <button
                  type="button"
                  className="xhs-drawer-refresh"
                  onClick={() => loadNotes(true)}
                  title={t('xhsGuide.refreshHint')}
                >
                  ↻ {t('xhsGuide.refresh')}
                </button>
              </>
            )}
          </p>

          {loading && (
            <div className="xhs-note-grid">
              {[0, 1, 2, 3].map((index) => (
                <div className="xhs-note-card is-skeleton" key={`xhs-skeleton-${index}`}>
                  <Skeleton.Image active className="xhs-skeleton-image" />
                  <Skeleton active paragraph={{ rows: 2 }} title={false} />
                </div>
              ))}
            </div>
          )}

          {!loading && error && (
            <div className="xhs-drawer-state" role="alert">
              <span className="xhs-drawer-state-icon" aria-hidden="true">⚠️</span>
              <p>{error.message}</p>
              {error.code === 'XHS_COOKIE_EXPIRED' && (
                <p className="xhs-drawer-state-hint">{t('xhsGuide.cookieHint')}</p>
              )}
              {error.code === 'XHS_SEARCH_LIMITED' && (
                <p className="xhs-drawer-state-hint">{t('xhsGuide.limitedHint')}</p>
              )}
              <div className="xhs-empty-actions">
                <Button size="small" onClick={() => loadNotes(true)}>{t('xhsGuide.refresh')}</Button>
                <a
                  className="xhs-empty-link"
                  href={xhsSearchUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {t('xhsGuide.openSearch')} ↗
                </a>
              </div>
            </div>
          )}

          {!loading && !error && notes.length === 0 && (
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={t('xhsGuide.empty', { name: attraction?.name ?? '' })}
            >
              <div className="xhs-empty-actions">
                <Button size="small" onClick={() => loadNotes(true)}>{t('xhsGuide.refresh')}</Button>
                <a
                  className="xhs-empty-link"
                  href={xhsSearchUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {t('xhsGuide.openSearch')} ↗
                </a>
              </div>
              <p className="xhs-empty-hint">{t('xhsGuide.emptyHint')}</p>
            </Empty>
          )}

          {!loading && !error && notes.length > 0 && (
            <div className="xhs-note-grid">
              {notes.map((note) => (
                <button
                  type="button"
                  key={note.id}
                  className="xhs-note-card"
                  onClick={() => openNote(note)}
                  aria-label={note.title || t('xhsGuide.openNote')}
                >
                  <span className="xhs-note-cover">
                    <img
                      src={xhsImageProxyUrl(note.cover)}
                      alt=""
                      loading="lazy"
                      decoding="async"
                      onError={(event) => {
                        event.currentTarget.style.visibility = 'hidden'
                      }}
                    />
                  </span>
                  <span className="xhs-note-title">{note.title || t('xhsGuide.untitled')}</span>
                  {note.desc && <span className="xhs-note-desc">{note.desc}</span>}
                  <span className="xhs-note-meta">
                    {note.author && <span>{note.author}</span>}
                    {note.likes && <span>♥ {note.likes}</span>}
                  </span>
                </button>
              ))}
            </div>
          )}

          <p className="xhs-drawer-footnote">{t('xhsGuide.footnote')}</p>
        </>
      )}
    </Drawer>
  )
}

export default XhsGuideDrawer
