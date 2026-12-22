import { describe, expect, it } from 'vitest'
import type { TrendMode } from '../api/types'
import { trendLine } from './trend'

const days = (n: number, from = '2026-01-01') => Array.from({ length: n }, (_, i) => new Date(Date.parse(from) + i * 86_400_000).toISOString().slice(0, 10))
/** How much a curve turns: the sum of its changes of slope. */
const bends = (v: number[]) => v.slice(2).reduce((s, x, i) => s + Math.abs(x - 2 * v[i + 1] + v[i]), 0)
const SMOOTH: TrendMode[] = ['SHORT', 'MEDIUM', 'LONG', 'LINEAR']

describe('trendLine', () => {
  it('keeps a straight line straight, up to both ends', () => {
    const d = days(1000)
    const v = d.map((_, i) => 100 + i)
    for (const mode of SMOOTH) trendLine(d, v, mode).forEach((m, i) => expect(m).toBeCloseTo(v[i], 4))
  })

  it('smooths out day-to-day swings', () => {
    const d = days(400)
    const v = d.map((_, i) => 1000 + (i % 2 ? 50 : -50))
    for (const mode of SMOOTH) trendLine(d, v, mode).forEach((m) => expect(Math.abs(m! - 1000)).toBeLessThan(10))
  })

  it('turns less and less from short to straight', () => {
    const d = days(730)
    const v = d.map((_, i) => 1000 + i + 120 * Math.sin(i / 20) + 60 * Math.sin(i / 7))
    const [short, medium, long, linear] = SMOOTH.map((m) => bends(trendLine(d, v, m) as number[]))
    expect(medium).toBeLessThan(short / 2)
    expect(long).toBeLessThan(medium / 2)
    expect(linear).toBeCloseTo(0, 4)
  })

  it('is defined everywhere on unevenly spaced series', () => {
    const d = [...days(365), '2027-03-01', '2027-06-01', '2027-09-01', '2031-01-01']
    const v = d.map((_, i) => (i < 365 ? 100 : 200))
    for (const mode of SMOOTH) trendLine(d, v, mode).forEach((m) => expect(Number.isFinite(m)).toBe(true))
  })

  it('draws nothing when off, or with fewer than three points', () => {
    expect(trendLine(days(5), [1, 2, 3, 4, 5], 'OFF')).toEqual([null, null, null, null, null])
    expect(trendLine(days(2), [1, 2], 'LONG')).toEqual([null, null])
  })
})
