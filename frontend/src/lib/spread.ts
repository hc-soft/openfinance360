/** A fee or tax of a contract, spread over the holdings of an account. */

export interface Holding {
  positionId: number
  /** Priced in units (ETF, unit of account): the operation removes units. */
  market: boolean
  value: number
  price: number | null
}

/** What was typed on a line; anything left out is computed. */
export interface LineEdit {
  on?: boolean; amount?: string; quantity?: string; price?: string
  /** The amount was only kept as shown when another line was typed. */
  kept?: boolean
}

export interface Spread {
  /** Where the amounts come from: a total shared by value, a yearly rate applied to one quarter, or typed line by line. */
  source: 'total' | 'rate' | 'manual'
  total: string
  /** Yearly rate in percent, as typed (0.75). */
  rate: string
  edits: Record<number, LineEdit>
}

export interface SpreadLine { positionId: number; on: boolean; amount: string; quantity: string; price: string }

const round = (v: number, digits: number) => Math.round((v + Number.EPSILON) * 10 ** digits) / 10 ** digits
const parse = (v: string | undefined) => (v ? Number(v) : NaN)

/** Shares a total in proportion to the values, in cents; the shares add up to the total. */
export function prorata(total: number, values: number[]): number[] {
  const sum = values.reduce((a, v) => a + Math.max(v, 0), 0)
  if (!(total > 0) || !(sum > 0)) return values.map(() => 0)
  const cents = Math.round(total * 100)
  const exact = values.map((v) => (cents * Math.max(v, 0)) / sum)
  const shares = exact.map(Math.floor)
  // The cents left over go to the largest remainders.
  const order = exact.map((_, i) => i).sort((a, b) => exact[b] - shares[b] - (exact[a] - shares[a]))
  for (let k = cents - shares.reduce((a, v) => a + v, 0), i = 0; k > 0; k--, i++) shares[order[i]]++
  return shares.map((c) => c / 100)
}

/** Holdings are all taken, except balances (a euro fund, whose rate is net of fees) when there are units. */
export const defaultOn = (holdings: Holding[], h: Holding) => h.value > 0 && (h.market || !holdings.some((x) => x.market && x.value > 0))

export function spreadLines(holdings: Holding[], s: Spread): SpreadLine[] {
  const on = holdings.map((h) => s.edits[h.positionId]?.on ?? defaultOn(holdings, h))
  const shares = prorata(parse(s.total), holdings.map((h, i) => (on[i] ? h.value : 0)))
  return holdings.map((h, i) => {
    const e = s.edits[h.positionId] ?? {}
    const price = e.price ?? (h.market && h.price ? String(round(h.price, 6)) : '')
    const computed = !on[i] ? 0 : s.source === 'total' ? shares[i] : s.source === 'rate' ? round((Math.max(h.value, 0) * parse(s.rate)) / 400, 2) : 0
    // Units typed with no amount give the amount; otherwise the amount gives the units.
    const amount = e.amount ?? (e.quantity && parse(price) ? String(round(parse(e.quantity) * parse(price), 2)) : computed > 0 ? String(computed) : '')
    const units = parse(amount) / parse(price)
    const quantity = !h.market ? '' : e.quantity ?? (units > 0 && Number.isFinite(units) ? String(round(units, 4)) : '')
    return { positionId: h.positionId, on: on[i], amount, quantity, price }
  })
}

export const spreadTotal = (lines: SpreadLine[]) => round(lines.reduce((a, l) => a + (l.on ? parse(l.amount) || 0 : 0), 0), 2)

/**
 * A line typed by hand: the other lines keep what they show, and the total becomes their sum. The amount and the
 * units follow each other at the line's price; typing both keeps both, as on the insurer's statement.
 */
export function editLine(s: Spread, lines: SpreadLine[], positionId: number, field: 'amount' | 'quantity' | 'price', value: string): Spread {
  const edits: Record<number, LineEdit> = {}
  for (const l of lines) {
    const before = s.edits[l.positionId] ?? {}
    // An amount that comes from typed units stays linked to them.
    const linked = !l.on || (before.quantity !== undefined && before.amount === undefined)
    edits[l.positionId] = linked || before.amount !== undefined ? { ...before, on: l.on } : { ...before, on: l.on, amount: l.amount, kept: true }
  }
  const e = edits[positionId]
  // Units typed give the amount, unless it was typed too.
  if (field === 'quantity' && e.kept) { delete e.amount; delete e.kept }
  if (field === 'amount') delete e.kept
  e[field] = value
  return { ...s, source: 'manual', edits }
}
