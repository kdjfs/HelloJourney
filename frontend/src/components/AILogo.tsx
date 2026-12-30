/**
 * 通用 AI 助手图标。
 * 设计说明：站点是「纸感暖白 + 松绿 + 陶土橙」的旅行手账风，
 * 因此不再用任何模型厂商的 Logo，也不沿用早期与主题不搭的蓝色星芒，
 * 而是一套「星旅」母题的图形：罗盘 / 山语气泡 / 纸飞机 / 地图针 / 星群 / 折图。
 *
 * 默认取「星向罗盘」——闭合细环 + 四角星，28px 下轮廓最稳，罗盘=旅行、星芒=AI，
 * 也像一枚手账印章。想换风格时只改 AILogo 的默认 variant 即可，
 * 全部方案见 docs/design/ai-icon/gallery.html。
 *
 * 颜色使用 currentColor：放在松绿渐变圆钮上是白色，放在浅色标签上会跟随文字色。
 */
import type { ReactNode } from 'react'
import { useAiLogoVariant, type AiLogoVariant } from '../features/ai-logo/model/aiLogo'

export type AILogoVariant = AiLogoVariant

const SHAPES: Record<AILogoVariant, ReactNode> = {
  /** 01 星向罗盘：细环 + 四角星 */
  compass: (
    <>
      <circle cx="12" cy="12" r="8.6" stroke="currentColor" strokeWidth="1.5" />
      <path
        d="M12 4.75C12.45 8.55 15.45 11.55 19.25 12C15.45 12.45 12.45 15.45 12 19.25C11.55 15.45 8.55 12.45 4.75 12C8.55 11.55 11.55 8.55 12 4.75Z"
        fill="currentColor"
      />
    </>
  ),
  /** 02 山语气泡：对话气泡 + 负空间山脊 */
  chatPeak: (
    <path
      fill="currentColor"
      fillRule="evenodd"
      d="M7 3.5h10a4 4 0 0 1 4 4v5.6a4 4 0 0 1-4 4h-4.9L7.2 20.6V17.1H7a4 4 0 0 1-4-4V7.5a4 4 0 0 1 4-4ZM6.7 14.7l3.5-4.9 2.1 3.1 1.7-2.3 3.3 4.1Z"
    />
  ),
  /** 03 远行纸飞机 */
  plane: (
    <g stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
      <path d="M21.4 2.6 11.1 12.9" />
      <path d="M21.4 2.6 14.8 21.2 11.1 12.9 2.8 9.2 21.4 2.6Z" />
    </g>
  ),
  /** 04 星标地图针 */
  pinStar: (
    <path
      fill="currentColor"
      fillRule="evenodd"
      d="M12 2.4C7.6 2.4 4 6 4 10.4C4 16.2 10.7 21.4 11.4 21.9C11.7 22.1 12.3 22.1 12.6 21.9C13.3 21.4 20 16.2 20 10.4C20 6 16.4 2.4 12 2.4ZM12 6.4C12.45 8.15 13.65 9.35 15.4 9.8C13.65 10.25 12.45 11.45 12 13.2C11.55 11.45 10.35 10.25 8.6 9.8C10.35 9.35 11.55 8.15 12 6.4Z"
    />
  ),
  /** 05 星群向导 */
  starCluster: (
    <>
      <path
        fill="currentColor"
        d="M10.6 6.4C11.05 10.6 13.15 12.7 17.35 13.15C13.15 13.6 11.05 15.7 10.6 19.9C10.15 15.7 8.05 13.6 3.85 13.15C8.05 12.7 10.15 10.6 10.6 6.4Z"
      />
      <path
        fill="currentColor"
        d="M18.4 2.4C18.7 4.5 19.6 5.4 21.7 5.7C19.6 6 18.7 6.9 18.4 9C18.1 6.9 17.2 6 15.1 5.7C17.2 5.4 18.1 4.5 18.4 2.4Z"
      />
      <circle cx="20.4" cy="17" r="1.15" fill="currentColor" />
    </>
  ),
  /** 06 手账折图 */
  foldedMap: (
    <>
      <g stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
        <path d="M2.8 6.6 8.6 4.5l6.8 2.1 5.8-2.1v12.7l-5.8 2.1-6.8-2.1-5.8 2.1V6.6Z" />
        <path d="M8.6 4.5v12.7M15.4 6.6v12.7" />
      </g>
      <path
        fill="currentColor"
        d="M12 9.25C12.35 10.55 13.35 11.55 14.65 11.9C13.35 12.25 12.35 13.25 12 14.55C11.65 13.25 10.65 12.25 9.35 11.9C10.65 11.55 11.65 10.55 12 9.25Z"
      />
    </>
  ),
}

export function AILogo({
  size = 28,
  variant,
}: {
  size?: number
  /** 不传时跟随用户在设置页选中的皮肤（默认 05 星群向导） */
  variant?: AILogoVariant
}) {
  const preferred = useAiLogoVariant()
  const active = variant ?? preferred
  return (
    <svg
      role="img"
      aria-label="AI"
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
    >
      {SHAPES[active]}
    </svg>
  )
}

export default AILogo
