import { describe, expect, it } from 'vitest'
import { groupFlows, paymentsPerYear, readSims, yearFlows } from './projection'
import { valueOf } from '../pages/Projections'
import type { ProjectedFlowLine, ProjectionPoint } from '../api/types'

describe('groupFlows', () => {
  it('merges the yearly rent flows of a property into one line', () => {
    const rent = (next: string, until: string, amount: number): ProjectedFlowLine =>
      ({ positionId: 3, fromPositionId: null, amount, months: 1, next, until, source: 'RENT', label: 'Studio' })
    const flows: ProjectedFlowLine[] = [
      { positionId: 1, amount: 100, months: 1, next: '2027-01-05', source: 'RECURRING' },
      rent('2027-01-17', '2027-12-17', 448), rent('2028-01-17', '2028-12-17', 455), rent('2029-01-17', '2029-12-17', 461),
      { positionId: null, fromPositionId: 2, amount: 571, months: 1, next: '2027-01-14', until: '2044-06-14', source: 'LOAN', label: 'Prêt' },
    ]
    const g = groupFlows(flows)
    expect(g).toHaveLength(3)
    expect(g[1]).toMatchObject({ amount: 448, lastAmount: 461, next: '2027-01-17', until: '2029-12-17', count: 3 })
    expect(g[2].count).toBe(1)
  })
})

describe('valueOf', () => {
  const p: ProjectionPoint = { date: '2026-12-17', total: 500, contributions: 0, byClass: {}, realEstate: 300, debt: 120, net: 380, exRealEstate: 200 }
  it('reads the gross, net or ex real estate wealth', () => {
    expect(valueOf(p, 'GROSS')).toBe(500)
    expect(valueOf(p, 'NET')).toBe(380)
    expect(valueOf(p, 'EX_REAL_ESTATE')).toBe(200)
  })
})

describe('yearFlows', () => {
  const pt = (total: number, contributions: number, debt = 0): ProjectionPoint =>
    ({ date: '2026-12-22', total, contributions, byClass: {}, realEstate: 0, debt, net: total - debt, exRealEstate: total })
  it('gives the amount paid in each year, not the running total, and separates it from the gains', () => {
    // 16 000 spent the first year, 15 000 the third.
    const y = yearFlows([pt(100_000, 0), pt(88_000, -16_000), pt(92_000, -16_000), pt(80_000, -31_000)], false)
    expect(y).toEqual([
      null,
      { paidIn: -16_000, gains: 4_000, change: -12_000 },
      { paidIn: 0, gains: 4_000, change: 4_000 },
      { paidIn: -15_000, gains: 3_000, change: -12_000 },
    ])
  })
  it('follows the net wealth when there are loans', () => {
    expect(yearFlows([pt(100, 0, 50), pt(110, 5, 40)], true)[1]).toEqual({ paidIn: 5, gains: 15, change: 20 })
  })
})

describe('paymentsPerYear', () => {
  it('counts the payments of a year', () => {
    expect(paymentsPerYear('MONTHLY')).toBe(12)
    expect(paymentsPerYear('QUARTERLY')).toBe(4)
    expect(paymentsPerYear('SEMIANNUAL')).toBe(2)
    expect(paymentsPerYear('YEARLY')).toBe(1)
  })
})

describe('readSims', () => {
  it('keeps simulations with an amount per payment', () => {
    const sims = [{ target: 'CLASS', id: 3, amount: '200', frequency: 'MONTHLY' }]
    expect(readSims(JSON.stringify(sims))).toEqual(sims)
  })
  it('converts the former yearly totals to an amount per payment', () => {
    const raw = JSON.stringify([
      { target: 'CLASS', id: 3, yearlyAmount: '1200', frequency: 'MONTHLY' },
      { target: 'ASSET', id: 4, yearlyAmount: '1000', frequency: 'QUARTERLY' },
      { target: 'ASSET', id: 5, yearlyAmount: '100', frequency: 'MONTHLY' },
    ])
    expect(readSims(raw)).toEqual([
      { target: 'CLASS', id: 3, amount: '100', frequency: 'MONTHLY' },
      { target: 'ASSET', id: 4, amount: '250', frequency: 'QUARTERLY' },
      { target: 'ASSET', id: 5, amount: '8.33', frequency: 'MONTHLY' },
    ])
  })
  it('ignores what cannot be read', () => {
    expect(readSims(null)).toEqual([])
    expect(readSims('{oops')).toEqual([])
  })
})
