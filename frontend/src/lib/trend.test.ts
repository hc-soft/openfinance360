import { describe, expect, it } from 'vitest'
import { movingAverage, trendWindowDays } from './trend'

const days = (n: number, from = '2026-01-01') => Array.from({ length: n }, (_, i) => new Date(Date.parse(from) + i * 86_400_000).toISOString().slice(0, 10))

describe('trendWindowDays', () => {
  it('is a tenth of the period, between a week and a year', () => {
    expect(trendWindowDays(days(31))).toBe(7)
    expect(trendWindowDays(days(366))).toBe(37)
    expect(trendWindowDays(days(3650))).toBe(365)
    expect(trendWindowDays(days(1))).toBe(0)
  })
})

describe('movingAverage', () => {
  it('keeps a straight line straight', () => {
    const d = days(100)
    const v = d.map((_, i) => 100 + i)
    const avg = movingAverage(d, v)
    // Inside the series the window is symmetric: the average of a line is the line.
    for (let i = 10; i < 90; i++) expect(avg[i]).toBeCloseTo(v[i])
  })

  it('smooths out day-to-day swings', () => {
    const d = days(200)
    const v = d.map((_, i) => 1000 + (i % 2 ? 50 : -50))
    const avg = movingAverage(d, v)
    for (let i = 20; i < 180; i++) expect(Math.abs((avg[i] as number) - 1000)).toBeLessThan(5)
  })

  it('counts the window in days, not in points, on unevenly spaced series', () => {
    // One point a day for a year, then one a month: the sparse points are not averaged with distant ones.
    const d = [...days(365), '2027-03-01', '2027-06-01', '2027-09-01']
    const v = d.map((_, i) => (i < 365 ? 100 : 200))
    const avg = movingAverage(d, v)
    expect(avg[avg.length - 1]).toBe(200)
  })

  it('needs at least three points', () => {
    expect(movingAverage(days(2), [1, 2])).toEqual([null, null])
  })
})
