import { describe, expect, it } from 'vitest'

import { DEFAULT_LOCALE, setLocale, t } from '@/i18n'
import { confidenceLabel, formatDateTime, lineRange, statusLabel } from '@/lib/format'
import {
  AVAILABILITY_STATUS_SETS,
  PATH_AVAILABILITY_MESSAGE_KEYS,
  PROJECTION_AVAILABILITY_MESSAGE_KEYS,
  pathAvailabilityMessageKey,
  projectionAvailabilityMessageKey,
} from '@/lib/projectionAvailability'

describe('localization', () => {
  it('uses Russian as the application default', () => {
    expect(DEFAULT_LOCALE).toBe('ru')
  })

  it('translates interface copy and formatting into Russian', () => {
    setLocale('ru', false)

    expect(t('services.title')).toBe('Сервисы')
    expect(t('settings.title')).toBe('Настройки модели')
    expect(statusLabel('COMPLETED')).toBe('Завершено')
    expect(lineRange(4, 8)).toBe('Строки 4–8')
    expect(confidenceLabel(0.96)).toBe('Уверенность: 96%')
    expect(formatDateTime('2026-07-21T09:30:00Z')).toMatch(/2026/)
    expect(document.documentElement.lang).toBe('ru')
  })

  it('switches the same copy back to English', () => {
    setLocale('en', false)

    expect(t('services.title')).toBe('Services')
    expect(t('settings.title')).toBe('Model settings')
    expect(statusLabel('COMPLETED')).toBe('Completed')
    expect(lineRange(4, 8)).toBe('Lines 4–8')
    expect(confidenceLabel(0.96)).toBe('96% confidence')
    expect(document.documentElement.lang).toBe('en')
  })

  it('maps every backend availability status to localized copy', () => {
    expect(Object.keys(PROJECTION_AVAILABILITY_MESSAGE_KEYS).sort()).toEqual(
      [...AVAILABILITY_STATUS_SETS.projection].sort(),
    )
    expect(Object.keys(PATH_AVAILABILITY_MESSAGE_KEYS).sort()).toEqual(
      [...AVAILABILITY_STATUS_SETS.path].sort(),
    )
    for (const key of Object.values({
      ...PROJECTION_AVAILABILITY_MESSAGE_KEYS,
      ...PATH_AVAILABILITY_MESSAGE_KEYS,
    })) {
      setLocale('ru', false)
      expect(t(key)).not.toBe(key)
      setLocale('en', false)
      expect(t(key)).not.toBe(key)
    }
  })

  it('says nothing about an availability that holds no facts back', () => {
    expect(projectionAvailabilityMessageKey('READY')).toBeNull()
    expect(projectionAvailabilityMessageKey(null)).toBeNull()
    expect(projectionAvailabilityMessageKey(undefined)).toBeNull()
    expect(pathAvailabilityMessageKey('READY')).toBeNull()
    expect(pathAvailabilityMessageKey(null)).toBeNull()
  })

  it('reads an unknown backend availability as not ready instead of failing', () => {
    setLocale('en', false)
    const projectionKey = projectionAvailabilityMessageKey('SUPERSEDED_BY_A_LATER_BACKEND')
    const pathKey = pathAvailabilityMessageKey('SUPERSEDED_BY_A_LATER_BACKEND')

    expect(projectionKey).toBe('projection.unknown')
    expect(pathKey).toBe('path.unknown')
    expect(t(projectionKey!)).toContain('does not recognize')
    expect(t(pathKey!)).toContain('does not recognize')
  })
})
