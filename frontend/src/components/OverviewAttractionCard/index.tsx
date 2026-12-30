import AttractionImage from '../AttractionImage'
import { useTranslation } from 'react-i18next'
import { Tooltip } from 'antd'
import './index.css'

interface OverviewAttractionItem {
  name: string
  city: string
  address: string
  visit_duration: number
  description: string
  dayArrayIndex: number
  attractionArrayIndex: number
  rating?: number
  ticket_price?: number
  category?: string
  reservation_required?: boolean
  reservation_tips?: string
}

interface OverviewAttractionCardProps {
  item: OverviewAttractionItem
  imageUrl?: string
  /** 图片来源（amap / xhs / …），用于在小红书图片上打出「实拍」标识 */
  imageSource?: string
  active: boolean
  onHover?: () => void
  onSelect?: () => void
  /** 点开卡片：展示该景点的小红书攻略 */
  onOpenGuide?: () => void
}

/**
 * 概览页的景点卡。
 * 所有卡片共用同一条尺寸规则（媒体区固定 4:3 + 正文固定行高），
 * 这样无论图片原始比例如何，网格里都不会再出现「高矮参差」。
 *
 * 交互：点卡片 = 打开小红书攻略；「地图定位」小按钮 = 在地图上选中该景点（stopPropagation）。
 */
function OverviewAttractionCard({
  item,
  imageUrl,
  imageSource,
  active,
  onHover,
  onSelect,
  onOpenGuide,
}: OverviewAttractionCardProps) {
  const { t } = useTranslation()
  const hasDuration = Number.isFinite(item.visit_duration) && item.visit_duration > 0
  const hasPrice = typeof item.ticket_price === 'number' && Number.isFinite(item.ticket_price)
  const hasRating = typeof item.rating === 'number' && Number.isFinite(item.rating) && item.rating > 0
  const fromXhs = Boolean(imageUrl) && (imageSource ?? '').toLowerCase().includes('xhs')
  const primaryAction = onOpenGuide ?? onSelect

  return (
    <article
      className={`overview-card${active ? ' is-active' : ''}`}
      onMouseEnter={onHover}
      onClick={primaryAction}
      onKeyDown={(event) => {
        if ((event.key === 'Enter' || event.key === ' ') && primaryAction) {
          event.preventDefault()
          primaryAction()
        }
      }}
      role="button"
      tabIndex={0}
      aria-label={
        onOpenGuide
          ? t('overviewCard.openGuide', { name: item.name })
          : t('overviewCard.locate', { name: item.name })
      }
      aria-pressed={active}
    >
      <div className="overview-card-media">
        <AttractionImage
          attractionName={item.name}
          city={item.city}
          imageUrl={imageUrl}
          previewable={false}
        />
        <span className="overview-card-day">
          {t('common.dayIndex', { day: item.dayArrayIndex + 1 })}
        </span>
        {fromXhs && (
          <span className="overview-card-source" title={t('overviewCard.xhsPhotoHint')}>
            {t('overviewCard.xhsPhoto')}
          </span>
        )}
        {onOpenGuide && (
          <span className="overview-card-guide" aria-hidden="true">
            {t('overviewCard.guideBadge')}
          </span>
        )}
        {item.reservation_required && (
          <Tooltip
            title={item.reservation_tips || t('overviewCard.reservationFallback')}
            trigger={['hover', 'focus']}
            mouseEnterDelay={0}
          >
            <span
              className="overview-reservation-badge"
              role="note"
              tabIndex={0}
              onKeyDown={(event) => event.stopPropagation()}
            >
              🔔 {t('overviewCard.reservation')}
            </span>
          </Tooltip>
        )}
      </div>

      <div className="overview-card-body">
        <h3 className="overview-card-title">{item.name}</h3>
        <p className="overview-card-desc">
          {item.description || item.address || t('overviewCard.noDescription')}
        </p>
        <div className="overview-card-meta">
          {hasDuration && <span>{t('common.minutes', { count: item.visit_duration })}</span>}
          {hasPrice && <span>¥{item.ticket_price}</span>}
          {hasRating && <span>★ {item.rating}</span>}
          {onSelect && onOpenGuide && (
            <button
              type="button"
              className="overview-card-locate"
              onClick={(event) => {
                event.stopPropagation()
                onSelect()
              }}
            >
              {t('overviewCard.locateAction')}
            </button>
          )}
        </div>
      </div>
    </article>
  )
}

export type { OverviewAttractionItem }
export default OverviewAttractionCard
