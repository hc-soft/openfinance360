import type { Dec, ListValue } from '../api/types'

export const num = (v: Dec | null | undefined): number => (v == null ? 0 : typeof v === 'number' ? v : parseFloat(v))

const MASK = '•••'

/** Intl writes negative numbers with a hyphen in most languages: use the minus sign, as signed amounts do. */
const minus = (s: string) => s.replace('-', '−')

/** Operations show the exact amount (cents) and the unit price as stored; other figures are rounded to the unit. */
export const OP_DIGITS = 2
export const UNIT_PRICE_DIGITS = 6

export interface Fmt {
  money: (v: Dec | null | undefined, currency?: string, digits?: number) => string
  signedMoney: (v: Dec | null | undefined, currency?: string, digits?: number, arrow?: boolean) => string
  pct: (v: Dec | null | undefined, signed?: boolean) => string
  number: (v: Dec | null | undefined, digits?: number) => string
  /** Price of an asset: 2 to 4 decimals. */
  price: (v: Dec | null | undefined) => string
  date: (iso: string | null | undefined, style?: 'short' | 'medium' | 'long') => string
  compact: (v: number) => string
}

/** Formatting with the user's locale; amounts are masked in privacy mode, percentages are not. */
export function makeFmt(locale: string, defaultCurrency: string, hidden: boolean): Fmt {
  const moneyFmt = (currency: string, digits: number) =>
    new Intl.NumberFormat(locale, { style: 'currency', currency, maximumFractionDigits: digits, minimumFractionDigits: digits })
  const money = (v: Dec | null | undefined, currency = defaultCurrency, digits = 0) =>
    v == null ? '—' : hidden ? MASK : minus(moneyFmt(currency, digits).format(num(v)))
  return {
    money,
    signedMoney: (v, currency = defaultCurrency, digits = 0, withArrow = true) => {
      if (v == null) return '—'
      const n = num(v)
      const arrow = !withArrow ? '' : n > 0 ? '▲\u00a0' : n < 0 ? '▼\u00a0' : ''
      if (hidden) return arrow + MASK
      const s = moneyFmt(currency, digits).format(Math.abs(n))
      return `${arrow}${n > 0 ? '+' : n < 0 ? '−' : ''}${s}`
    },
    pct: (v, signed = true) => {
      if (v == null) return '—'
      const n = num(v)
      const s = new Intl.NumberFormat(locale, { style: 'percent', minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Math.abs(n))
      return signed ? `${n > 0 ? '+' : n < 0 ? '−' : ''}${s}` : s
    },
    number: (v, digits = 4) =>
      v == null ? '—' : hidden ? MASK : minus(new Intl.NumberFormat(locale, { maximumFractionDigits: digits }).format(num(v))),
    price: (v) => (v == null ? '—' : hidden ? MASK : new Intl.NumberFormat(locale, { minimumFractionDigits: 2, maximumFractionDigits: 4 }).format(num(v))),
    date: (iso, style = 'medium') => (iso ? new Intl.DateTimeFormat(locale, { dateStyle: style }).format(new Date(iso + 'T00:00:00')) : '—'),
    compact: (v) => (hidden ? MASK : minus(new Intl.NumberFormat(locale, { notation: 'compact', maximumFractionDigits: 1 }).format(v))),
  }
}

export const tone = (v: Dec | null | undefined) => (num(v) > 0 ? 'gain' : num(v) < 0 ? 'loss' : '')

/** Label of a list value in the current language, falling back to English then the code. */
export function label(v: ListValue | undefined, lang: string): string {
  if (!v) return ''
  return v.labels[lang] ?? v.labels[lang.split('-')[0]] ?? v.labels.en ?? v.code
}

/** A balance position without interest (current account): its value is its balance, there is no gain to show. */
export const isPlainBalance = (p: { valuationMode: string; interestMethod: string }) => p.valuationMode === 'BALANCE' && p.interestMethod === 'NONE'

/**
 * The position an account comes down to: its only open one, or the only one it ever had once closed. Its account's
 * page then shows everything about it, without a list of one line. Null when there are several, or none.
 */
export function solePosition<T extends { closed: boolean }>(positions: T[]): T | null {
  const open = positions.filter((p) => !p.closed)
  if (open.length === 1) return open[0]
  return open.length === 0 && positions.length === 1 ? positions[0] : null
}

/**
 * Balance once the operations dated after [day] are booked: [current] (the balance today) plus those operations;
 * a future statement (valuation) resets it. [ops] are in any order.
 */
export function forecastBalance(current: Dec, ops: { operationDate: string; operationTypeCode: string; amount: Dec }[], day: string): { value: number; count: number } {
  const future = ops.filter((o) => o.operationDate > day).sort((a, b) => a.operationDate.localeCompare(b.operationDate))
  let value = num(current)
  for (const o of future) value = o.operationTypeCode === 'VALUATION' ? num(o.amount) : value + num(o.amount)
  return { value, count: future.length }
}

export const today = () => new Date().toISOString().slice(0, 10)

/** First day of history to read: a number of months back, everything the bank gives, or a chosen date. */
export function historyFrom(choice: string, date: string, now = new Date()): string | null {
  if (choice === 'DATE') return date || null
  if (choice === 'ALL') return '1900-01-01'
  const d = new Date(Date.UTC(now.getFullYear(), now.getMonth() - Number(choice), now.getDate()))
  return d.toISOString().slice(0, 10)
}

/** [iso] (yyyy-mm-dd) moved by whole years, months and days; the day is clamped to the month's end, as java.time does. */
function shiftDate(iso: string, years: number, months: number, days = 0): string {
  const [y, m, d] = iso.split('-').map(Number)
  const total = y * 12 + (m - 1) + years * 12 + months
  const ny = Math.floor(total / 12), nm = total % 12
  const last = new Date(Date.UTC(ny, nm + 1, 0)).getUTCDate()
  return new Date(Date.UTC(ny, nm, Math.min(d, last) + days)).toISOString().slice(0, 10)
}

/**
 * Baseline date of a display period, as the server computes it: the period covers the days after it.
 * Null = since the beginning. A custom period starts on [customFrom], so its baseline is the day before.
 */
export function periodStart(period: string, customFrom: string, day = today()): string | null {
  switch (period) {
    case 'custom': return customFrom ? shiftDate(customFrom, 0, 0, -1) : null
    case '1D': return shiftDate(day, 0, 0, -1)
    case '1W': return shiftDate(day, 0, 0, -7)
    case '1M': return shiftDate(day, 0, -1)
    case '3M': return shiftDate(day, 0, -3)
    case '6M': return shiftDate(day, 0, -6)
    case 'YTD': return `${Number(day.slice(0, 4)) - 1}-12-31`
    case '1Y': return shiftDate(day, -1, 0)
    case '3Y': return shiftDate(day, -3, 0)
    case '5Y': return shiftDate(day, -5, 0)
    case '10Y': return shiftDate(day, -10, 0)
    default: return null
  }
}

/**
 * Dated points (oldest first) shown for a period starting after [start]: the last point on or before
 * [start] is kept as the baseline, so the line begins at the period's opening value.
 */
export function pointsSince<T extends { d: string }>(points: T[], start: string | null): T[] {
  if (start == null) return points
  const first = points.findIndex((p) => p.d > start)
  if (first < 0) return points.length ? [points[points.length - 1]] : []
  return points.slice(Math.max(0, first - 1))
}
