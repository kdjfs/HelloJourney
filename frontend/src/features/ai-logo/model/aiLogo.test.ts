import { beforeEach, describe, expect, it } from 'vitest'
import {
  AI_LOGO_STORAGE_KEY,
  DEFAULT_AI_LOGO_VARIANT,
  readStoredAiLogoVariant,
  writeAiLogoVariant,
} from './aiLogo'

describe('ai logo preference', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('defaults to the star cluster skin', () => {
    expect(DEFAULT_AI_LOGO_VARIANT).toBe('starCluster')
    expect(readStoredAiLogoVariant()).toBe('starCluster')
  })

  it('persists the chosen skin', () => {
    writeAiLogoVariant('compass')
    expect(localStorage.getItem(AI_LOGO_STORAGE_KEY)).toBe('compass')
    expect(readStoredAiLogoVariant()).toBe('compass')
  })

  it('falls back to the default for unknown values', () => {
    localStorage.setItem(AI_LOGO_STORAGE_KEY, 'not-a-variant')
    expect(readStoredAiLogoVariant()).toBe('starCluster')
  })
})
