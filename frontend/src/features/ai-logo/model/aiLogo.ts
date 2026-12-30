import { useSyncExternalStore } from 'react'

/**
 * AI 助手图标皮肤：每个浏览器用户自己选，存在 localStorage，切换立即生效。
 *
 * 默认是 05「星群向导」（starCluster）：星群最像"灵感/AI"，又不抢页面主色；
 * 其余 5 款（罗盘/山语气泡/纸飞机/地图针/手账折图）在设置页可随时换。
 * 全部方案见 docs/design/ai-icon/gallery.html。
 */
export const AI_LOGO_VARIANTS = [
  'compass',
  'chatPeak',
  'plane',
  'pinStar',
  'starCluster',
  'foldedMap',
] as const

export type AiLogoVariant = typeof AI_LOGO_VARIANTS[number]

export const AI_LOGO_STORAGE_KEY = 'hj.ai.logo.variant'
export const DEFAULT_AI_LOGO_VARIANT: AiLogoVariant = 'starCluster'

export function normalizeAiLogoVariant(value?: string | null): AiLogoVariant {
  return AI_LOGO_VARIANTS.includes(value as AiLogoVariant)
    ? value as AiLogoVariant
    : DEFAULT_AI_LOGO_VARIANT
}

export function readStoredAiLogoVariant(): AiLogoVariant {
  try {
    return normalizeAiLogoVariant(localStorage.getItem(AI_LOGO_STORAGE_KEY))
  } catch {
    return DEFAULT_AI_LOGO_VARIANT
  }
}

const listeners = new Set<() => void>()

function notify(): void {
  listeners.forEach((listener) => listener())
}

export function writeAiLogoVariant(variant: AiLogoVariant): void {
  const next = normalizeAiLogoVariant(variant)
  try {
    localStorage.setItem(AI_LOGO_STORAGE_KEY, next)
  } catch {
    // 隐私模式 / 配额不足：本次切换不落盘，下次打开回到默认值
  }
  notify()
}

export function subscribeAiLogoVariant(listener: () => void): () => void {
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
  }
}

// 同一浏览器的另一个标签页改了选择，这里也要跟着变
if (typeof window !== 'undefined') {
  window.addEventListener('storage', (event) => {
    if (event.key === null || event.key === AI_LOGO_STORAGE_KEY) notify()
  })
}

/** 订阅当前的图标皮肤；设置页切换后，悬浮按钮/面板 logo 立即更新。 */
export function useAiLogoVariant(): AiLogoVariant {
  return useSyncExternalStore(subscribeAiLogoVariant, readStoredAiLogoVariant, () => DEFAULT_AI_LOGO_VARIANT)
}
