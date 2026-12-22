import { describe, expect, it } from 'vitest'
import { forecastBalance, gainPct, historyFrom, isPlainBalance, makeFmt, num, OP_DIGITS, periodStart, pointsSince, solePosition, tone, UNIT_PRICE_DIGITS } from './format'

describe('gainPct', () => {
  it('is the total gain over the net deposits', () => {
    expect(gainPct('150', '1000')).toBeCloseTo(0.15)
    expect(gainPct(-50, 1000)).toBeCloseTo(-0.05)
  })

  it('has no value without positive net deposits', () => {
    expect(gainPct(150, 0)).toBeNull()
    expect(gainPct(150, -200)).toBeNull()
    expect(gainPct(undefined, undefined)).toBeNull()
  })
})

describe('makeFmt', () => {
  const en = makeFmt('en', 'EUR', false)
  const fr = makeFmt('fr', 'EUR', false)

  it('formats money in the user locale', () => {
    expect(en.money(1234.5)).toBe('€1,235')
    expect(fr.money('1234.5').replace(/\s/g, ' ')).toBe('1 235 €')
  })

  it('signs gains with an arrow and a sign, never colour alone', () => {
    expect(en.signedMoney(30)).toBe('▲ +€30')
    expect(en.signedMoney(-30)).toBe('▼ −€30')
    expect(en.signedMoney(0)).toBe('€0')
    expect(en.signedMoney(-30, 'EUR', 0, false)).toBe('−€30')
  })

  it('keeps the cents for operation amounts', () => {
    expect(en.signedMoney('-1234.5600', 'EUR', OP_DIGITS)).toBe('▼ −€1,234.56')
    expect(en.money('0.0700', 'EUR', OP_DIGITS)).toBe('€0.07')
    expect(en.number('12.345678', UNIT_PRICE_DIGITS)).toBe('12.345678')
  })

  it('formats percentages with two decimals', () => {
    expect(en.pct(0.0165)).toBe('+1.65%')
    expect(en.pct(-0.0034)).toBe('−0.34%')
    expect(en.pct(null)).toBe('—')
  })

  it('masks amounts but not percentages in privacy mode', () => {
    const hidden = makeFmt('en', 'EUR', true)
    expect(hidden.money(1000)).toBe('•••')
    expect(hidden.signedMoney(5)).toBe('▲ •••')
    expect(hidden.pct(0.1)).toBe('+10.00%')
  })
})

describe('helpers', () => {
  it('parses decimals sent as strings', () => {
    expect(num('12.50')).toBe(12.5)
    expect(num(null)).toBe(0)
  })
  it('gives a tone from the sign', () => {
    expect(tone(1)).toBe('gain')
    expect(tone(-1)).toBe('loss')
  })
})

describe('current accounts', () => {
  it('knows a balance position without interest', () => {
    expect(isPlainBalance({ valuationMode: 'BALANCE', interestMethod: 'NONE' })).toBe(true)
    expect(isPlainBalance({ valuationMode: 'BALANCE', interestMethod: 'FORTNIGHT' })).toBe(false)
    expect(isPlainBalance({ valuationMode: 'MARKET_PRICE', interestMethod: 'NONE' })).toBe(false)
  })
  it('adds the operations planned after today', () => {
    const ops = [
      { operationDate: '2026-12-20', operationTypeCode: 'WITHDRAWAL', amount: '-300' },
      { operationDate: '2026-12-16', operationTypeCode: 'DEPOSIT', amount: '50' },
      { operationDate: '2026-12-31', operationTypeCode: 'DEPOSIT', amount: '1000.5' },
    ]
    expect(forecastBalance('812.50', ops, '2026-12-16')).toEqual({ value: 1513, count: 2 })
    expect(forecastBalance('812.50', [], '2026-12-16')).toEqual({ value: 812.5, count: 0 })
    // A future statement resets the balance.
    expect(forecastBalance('10', [...ops, { operationDate: '2026-12-25', operationTypeCode: 'VALUATION', amount: '200' }], '2026-12-16').value).toBe(1200.5)
  })
})

describe('history to import from the bank', () => {
  const now = new Date(2026, 11, 16)
  it('counts months back, or takes everything, or a date', () => {
    expect(historyFrom('3', '', now)).toBe('2026-09-16')
    expect(historyFrom('12', '', now)).toBe('2025-12-16')
    expect(historyFrom('ALL', '', now)).toBe('1900-01-01')
    expect(historyFrom('DATE', '2024-01-01', now)).toBe('2024-01-01')
    expect(historyFrom('DATE', '', now)).toBeNull()
  })
})

describe('periodStart', () => {
  it('matches the server baselines', () => {
    expect(periodStart('1D', '', '2026-03-01')).toBe('2026-02-28')
    expect(periodStart('1W', '', '2026-12-21')).toBe('2026-12-14')
    expect(periodStart('1M', '', '2026-03-31')).toBe('2026-02-28')
    expect(periodStart('3M', '', '2026-01-15')).toBe('2025-10-15')
    expect(periodStart('YTD', '', '2026-12-21')).toBe('2025-12-31')
    expect(periodStart('1Y', '', '2024-02-29')).toBe('2023-02-28')
    expect(periodStart('10Y', '', '2026-12-21')).toBe('2016-12-21')
    expect(periodStart('ALL', '', '2026-12-21')).toBeNull()
  })
  it('starts a custom period on its chosen day', () => {
    expect(periodStart('custom', '2026-01-01', '2026-12-21')).toBe('2025-12-31')
  })
})

describe('pointsSince', () => {
  const pts = [{ d: '2026-01-05' }, { d: '2026-02-02' }, { d: '2026-03-02' }]
  it('keeps the last point before the start as the baseline', () => {
    expect(pointsSince(pts, '2026-02-10').map((p) => p.d)).toEqual(['2026-02-02', '2026-03-02'])
    expect(pointsSince(pts, '2026-02-02').map((p) => p.d)).toEqual(['2026-02-02', '2026-03-02'])
  })
  it('keeps everything when the period is longer than the history', () => {
    expect(pointsSince(pts, '2020-01-01')).toEqual(pts)
    expect(pointsSince(pts, null)).toEqual(pts)
  })
  it('keeps the last known point when nothing is newer', () => {
    expect(pointsSince(pts, '2026-06-01').map((p) => p.d)).toEqual(['2026-03-02'])
  })
})

describe('solePosition', () => {
  const open = { id: 1, closed: false }, open2 = { id: 2, closed: false }, closed = { id: 3, closed: true }, closed2 = { id: 4, closed: true }
  it('is the only open position, closed ones aside', () => {
    expect(solePosition([open])).toBe(open)
    expect(solePosition([closed, open, closed2])).toBe(open)
  })
  it('is the only position of an account whose line is closed', () => {
    expect(solePosition([closed])).toBe(closed)
  })
  it('is null with several candidates or none', () => {
    expect(solePosition([])).toBeNull()
    expect(solePosition([open, open2])).toBeNull()
    expect(solePosition([closed, closed2])).toBeNull()
  })
})
