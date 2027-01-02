import { describe, expect, it } from 'vitest'
import { editLine, prorata, spreadLines, spreadTotal, type Holding, type Spread } from './spread'

// A life insurance contract: a euro fund and three units of account.
const holdings: Holding[] = [
  { positionId: 1, market: false, value: 69000, price: null },
  { positionId: 2, market: true, value: 4128, price: 163.38 },
  { positionId: 3, market: true, value: 20123, price: 110.84 },
  { positionId: 4, market: true, value: 5200, price: 435.33 },
]
const empty: Spread = { source: 'total', total: '', rate: '', edits: {} }

describe('prorata', () => {
  it('shares cents that add up to the total', () => {
    expect(prorata(100, [1, 1, 1])).toEqual([33.34, 33.33, 33.33])
    expect(prorata(55.22, [4128, 20123, 5200]).reduce((a, v) => a + v, 0)).toBeCloseTo(55.22, 10)
    expect(prorata(10, [0, 0])).toEqual([0, 0])
  })
})

describe('spreadLines', () => {
  it('computes a quarter of the yearly rate on the units of account only, and the units removed', () => {
    const lines = spreadLines(holdings, { ...empty, source: 'rate', rate: '0.75' })
    expect(lines.map((l) => [l.on, l.amount, l.quantity])).toEqual([
      [false, '', ''], [true, '7.74', '0.0474'], [true, '37.73', '0.3404'], [true, '9.75', '0.0224'],
    ])
    expect(spreadTotal(lines)).toBe(55.22)
  })

  it('shares a total in proportion to the values', () => {
    const lines = spreadLines(holdings, { ...empty, total: '55.22' })
    expect(lines.map((l) => l.amount)).toEqual(['', '7.74', '37.73', '9.75'])
    expect(spreadTotal(lines)).toBe(55.22)
  })

  it('takes the units typed from the statement, and an amount typed keeps the other lines', () => {
    let s: Spread = empty
    s = editLine(s, spreadLines(holdings, s), 2, 'quantity', '0.0474')
    expect(spreadLines(holdings, s)[1]).toMatchObject({ amount: '7.74', quantity: '0.0474' })
    s = editLine(s, spreadLines(holdings, s), 3, 'amount', '37.73')
    expect(spreadLines(holdings, s).map((l) => l.amount)).toEqual(['', '7.74', '37.73', ''])
    // Units then typed on a line whose amount was computed give the amount again.
    let t: Spread = { ...empty, total: '55.22' }
    t = editLine(t, spreadLines(holdings, t), 2, 'amount', '8')
    t = editLine(t, spreadLines(holdings, t), 4, 'quantity', '0.03')
    expect(spreadLines(holdings, t).map((l) => l.amount)).toEqual(['', '8', '37.73', '13.06'])
    // Amount and units both typed are both kept.
    t = editLine(t, spreadLines(holdings, t), 4, 'amount', '13.10')
    expect(spreadLines(holdings, t)[3]).toMatchObject({ amount: '13.10', quantity: '0.03' })
  })
})
