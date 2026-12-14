import { describe, expect, it } from 'vitest'
import { simulateCompound } from './compound'

describe('simulateCompound', () => {
  it('compounds the initial amount at the yearly rate', () => {
    const pts = simulateCompound({ initial: 10_000, ratePct: 5, years: 10, contribution: 0, frequency: 'MONTHLY' })
    expect(pts).toHaveLength(11)
    expect(pts[1].value).toBeCloseTo(10_500, 6)
    expect(pts[10].value).toBeCloseTo(10_000 * 1.05 ** 10, 6)
    expect(pts[10].paidIn).toBe(10_000)
    expect(pts[10].interest).toBeCloseTo(pts[10].value - 10_000, 6)
  })

  it('pays yearly contributions at the start of each year', () => {
    const pts = simulateCompound({ initial: 0, ratePct: 10, years: 2, contribution: 1000, frequency: 'YEARLY' })
    expect(pts[1].value).toBeCloseTo(1100, 6)
    expect(pts[2].value).toBeCloseTo(2310, 6)
    expect(pts[2].paidIn).toBe(2000)
  })

  it('counts every contribution of each frequency', () => {
    for (const [frequency, n] of [['MONTHLY', 12], ['QUARTERLY', 4], ['SEMIANNUAL', 2], ['YEARLY', 1]] as const) {
      const pts = simulateCompound({ initial: 500, ratePct: 0, years: 3, contribution: 100, frequency })
      expect(pts[3].paidIn).toBe(500 + 3 * n * 100)
      expect(pts[3].value).toBeCloseTo(pts[3].paidIn, 6)
      expect(pts[3].interest).toBeCloseTo(0, 6)
    }
  })

  it('earns more when the same yearly amount is paid earlier', () => {
    const yearly = simulateCompound({ initial: 0, ratePct: 6, years: 20, contribution: 1200, frequency: 'YEARLY' })
    const monthly = simulateCompound({ initial: 0, ratePct: 6, years: 20, contribution: 100, frequency: 'MONTHLY' })
    expect(yearly[20].paidIn).toBe(monthly[20].paidIn)
    expect(yearly[20].value).toBeGreaterThan(monthly[20].value)
  })

  it('handles a zero duration and negative rates', () => {
    expect(simulateCompound({ initial: 100, ratePct: 5, years: 0, contribution: 10, frequency: 'MONTHLY' })).toEqual([{ year: 0, paidIn: 100, interest: 0, value: 100 }])
    const pts = simulateCompound({ initial: 1000, ratePct: -10, years: 1, contribution: 0, frequency: 'MONTHLY' })
    expect(pts[1].value).toBeCloseTo(900, 6)
    expect(pts[1].interest).toBeCloseTo(-100, 6)
  })
})
