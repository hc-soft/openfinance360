import type { Dec, ListValue } from '../api/types'

export const num = (v: Dec | null | undefined): number => (v == null ? 0 : typeof v === 'number' ? v : parseFloat(v))

const MASK = '•••'

/** Operations show the exact amount (cents) and the unit price as stored; other figures are rounded to the unit. */
export const OP_DIGITS = 2
export const UNIT_PRICE_DIGITS = 6

export interface Fmt {
  money: (v: Dec | null | undefined, currency?: string, digits?: number) => string
  signedMoney: (v: Dec | null | undefined, currency?: string, digits?: number, arrow?: boolean) => string
  pct: (v: Dec | null | undefined, signed?: boolean) => string
  number: (v: Dec | null | undefined, digits?: number) => string
  date: (iso: string | null | undefined, style?: 'short' | 'medium' | 'long') => string
  compact: (v: number) => string
}

/** Formatting with the user's locale; amounts are masked in privacy mode, percentages are not. */
export function makeFmt(locale: string, defaultCurrency: string, hidden: boolean): Fmt {
  const moneyFmt = (currency: string, digits: number) =>
    new Intl.NumberFormat(locale, { style: 'currency', currency, maximumFractionDigits: digits, minimumFractionDigits: digits })
  const money = (v: Dec | null | undefined, currency = defaultCurrency, digits = 0) =>
    v == null ? '—' : hidden ? MASK : moneyFmt(currency, digits).format(num(v))
  return {
    money,
    signedMoney: (v, currency = defaultCurrency, digits = 0, withArrow = true) => {
      if (v == null) return '—'
      const n = num(v)
      const arrow = !withArrow ? '' : n > 0 ? '▲ ' : n < 0 ? '▼ ' : ''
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
      v == null ? '—' : hidden ? MASK : new Intl.NumberFormat(locale, { maximumFractionDigits: digits }).format(num(v)),
    date: (iso, style = 'medium') => (iso ? new Intl.DateTimeFormat(locale, { dateStyle: style }).format(new Date(iso + 'T00:00:00')) : '—'),
    compact: (v) => (hidden ? MASK : new Intl.NumberFormat(locale, { notation: 'compact', maximumFractionDigits: 1 }).format(v)),
  }
}

export const tone = (v: Dec | null | undefined) => (num(v) > 0 ? 'gain' : num(v) < 0 ? 'loss' : '')

/** Label of a list value in the current language, falling back to English then the code. */
export function label(v: ListValue | undefined, lang: string): string {
  if (!v) return ''
  return v.labels[lang] ?? v.labels[lang.split('-')[0]] ?? v.labels.en ?? v.code
}

export const today = () => new Date().toISOString().slice(0, 10)
