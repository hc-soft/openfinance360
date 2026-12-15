import { describe, expect, it } from 'vitest'
import { defaultImportAction } from './OperationTools'
import type { PreviewRow } from '../api/types'

const row = (p: Partial<PreviewRow>): PreviewRow => ({
  date: '2026-01-15', amount: '100', quantity: null, operationTypeId: 1, operationTypeCode: 'DEPOSIT', comment: null, duplicate: false, ...p,
})

describe('defaultImportAction', () => {
  it('imports new lines', () => expect(defaultImportAction(row({}))).toBe('IMPORT'))
  it('skips lines already imported', () => {
    expect(defaultImportAction(row({ match: 'EXTERNAL_ID', duplicate: true }))).toBe('SKIP')
    expect(defaultImportAction(row({ match: 'HASH', duplicate: true }))).toBe('SKIP')
  })
  it('matches lines recorded by hand or a few days apart', () => {
    expect(defaultImportAction(row({ match: 'SAME_DAY', duplicate: true, matchedOperationId: 4 }))).toBe('LINK')
    expect(defaultImportAction(row({ match: 'NEAR_DATE', matchedOperationId: 4 }))).toBe('LINK')
  })
})
