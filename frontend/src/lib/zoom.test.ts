import { describe, expect, it } from 'vitest'
import { indexAt, zoomRows } from './zoom'

const rows = ['2026-01-01', '2026-01-02', '2026-01-05', '2026-01-09'].map((d) => ({ d }))
const zoom = (from: string, to: string) => ({ from, to, first: rows[0].d, last: rows[3].d })

describe('zoomRows', () => {
  it('keeps the rows between the two dates, both included', () => {
    expect(zoomRows(rows, null)).toBe(rows)
    expect(zoomRows(rows, zoom('2026-01-02', '2026-01-05')).map((r) => r.d)).toEqual(['2026-01-02', '2026-01-05'])
  })
  it('shows everything rather than a chart with fewer than two points', () => {
    expect(zoomRows(rows, zoom('2026-01-06', '2026-01-09'))).toBe(rows)
  })
})

describe('indexAt', () => {
  it('gives the nearest point and stays inside the series', () => {
    expect([0, 0.3, 0.6, 1].map((x) => indexAt(x, 4))).toEqual([0, 1, 2, 3])
    expect([indexAt(-1, 4), indexAt(2, 4)]).toEqual([0, 3])
  })
})
