/** Compound interest simulation, independent of the accounts: nothing is read or saved on the server. */

export type ContributionFrequency = 'MONTHLY' | 'QUARTERLY' | 'SEMIANNUAL' | 'YEARLY'

/** Contributions per year for each frequency. */
export const PER_YEAR: Record<ContributionFrequency, number> = { MONTHLY: 12, QUARTERLY: 4, SEMIANNUAL: 2, YEARLY: 1 }
export const CONTRIBUTION_FREQUENCIES = Object.keys(PER_YEAR) as ContributionFrequency[]

export interface CompoundInput {
  /** Amount invested at the start. */
  initial: number
  /** Average yearly return, in percent (5 = 5 % a year). */
  ratePct: number
  years: number
  /** Amount paid in at the start of each period. */
  contribution: number
  frequency: ContributionFrequency
}

export interface CompoundPoint {
  year: number
  /** Initial amount plus every contribution paid so far. */
  paidIn: number
  /** Value minus paidIn: the interest earned so far, interest on interest included. */
  interest: number
  value: number
}

/**
 * Monthly steps at the monthly rate equivalent to the yearly rate, so that a year without contributions
 * earns exactly the yearly rate; contributions are paid at the start of their period
 * (each month, January/April/July/October, January/July, or each January).
 * Returns one point per year, year 0 being the start.
 */
export function simulateCompound({ initial, ratePct, years, contribution, frequency }: CompoundInput): CompoundPoint[] {
  const monthly = Math.pow(1 + ratePct / 100, 1 / 12) - 1
  const step = 12 / PER_YEAR[frequency]
  let value = initial
  let paidIn = initial
  const points: CompoundPoint[] = [{ year: 0, paidIn, interest: 0, value }]
  const months = Math.max(0, Math.round(years)) * 12
  for (let m = 0; m < months; m++) {
    if (m % step === 0 && contribution) { value += contribution; paidIn += contribution }
    value *= 1 + monthly
    if ((m + 1) % 12 === 0) points.push({ year: (m + 1) / 12, paidIn, interest: value - paidIn, value })
  }
  return points
}
