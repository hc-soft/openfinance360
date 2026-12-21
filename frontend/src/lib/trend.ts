/**
 * Trend line of a chart: a centred moving average over a time window proportional to the period shown,
 * so the day-to-day moves fade and the underlying evolution stays.
 *
 * The window is a tenth of the period, between 7 days and one year (1 month ≈ 7 days, 1 year ≈ 37 days,
 * 10 years = 1 year). It is counted in days, not in points, because series can be downsampled unevenly.
 * Near both ends the window is cut to the data available, so the curve still reaches the first and last dates.
 */
const DAY = 86_400_000

export function trendWindowDays(dates: string[]): number {
  if (dates.length < 2) return 0
  const span = (Date.parse(dates[dates.length - 1]) - Date.parse(dates[0])) / DAY
  return Math.min(365, Math.max(7, Math.round(span / 10)))
}

/** Moving average of [values] (same length as [dates], sorted by date); null where there are too few points. */
export function movingAverage(dates: string[], values: number[]): (number | null)[] {
  const n = dates.length
  if (n < 3) return values.map(() => null)
  const t = dates.map((d) => Date.parse(d))
  const half = (trendWindowDays(dates) * DAY) / 2
  // Sliding window [lo, hi] over sorted dates, with prefix sums: linear in the number of points.
  const prefix = [0]
  values.forEach((v, i) => prefix.push(prefix[i] + v))
  const out: (number | null)[] = []
  let lo = 0, hi = 0
  for (let i = 0; i < n; i++) {
    while (t[lo] < t[i] - half) lo++
    while (hi + 1 < n && t[hi + 1] <= t[i] + half) hi++
    out.push((prefix[hi + 1] - prefix[lo]) / (hi - lo + 1))
  }
  return out
}
