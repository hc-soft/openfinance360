import type { TrendMode } from '../api/types'

/**
 * Trend line of a chart: a local linear regression (LOESS) over a time window that is a share of the period shown.
 *
 * On each date, a straight line is fitted to the points around it, the nearest ones weighing the most, and the trend is
 * the value of that line. Unlike a moving average, it does not flatten or lag near both ends: the window keeps its
 * width there and leans to the side that has data. LINEAR is a single straight line over the whole period.
 *
 * The window is counted in days, not in points, because series can be downsampled unevenly.
 */
export const TREND_MODES: TrendMode[] = ['SHORT', 'MEDIUM', 'LONG', 'LINEAR', 'OFF']

const SHARE = { SHORT: 0.1, MEDIUM: 0.25, LONG: 0.5 }
const MIN_WINDOW = 7 * 86_400_000
/** The curve is computed on about this many dates and joined by straight segments: enough for the eye, and fast. */
const MAX_FITS = 200

/** Trend of [values] (same length as [dates], sorted by date); null everywhere when there are too few points, or no trend. */
export function trendLine(dates: string[], values: number[], mode: TrendMode): (number | null)[] {
  const n = dates.length
  if (n < 3 || mode === 'OFF') return values.map(() => null)
  const t = dates.map((d) => Date.parse(d))
  if (mode === 'LINEAR') {
    const line = fit(t, values, 0, n - 1, () => 1)
    return t.map(line)
  }
  const span = t[n - 1] - t[0]
  const width = Math.min(span, Math.max(MIN_WINDOW, span * SHARE[mode]))
  const step = Math.max(1, Math.ceil(n / MAX_FITS))
  const out = new Array<number>(n)
  let previous = -1
  for (let k = 0; k < n + step - 1; k += step) {
    const i = Math.min(k, n - 1)
    out[i] = localFit(t, values, t[i], width)
    for (let j = previous + 1; previous >= 0 && j < i; j++) {
      out[j] = out[previous] + ((out[i] - out[previous]) * (t[j] - t[previous])) / (t[i] - t[previous])
    }
    previous = i
  }
  return out
}

/** Value at [x] of the line fitted to the points in the window of [width] around it, kept inside the series. */
function localFit(t: number[], values: number[], x: number, width: number): number {
  const start = Math.min(Math.max(x - width / 2, t[0]), t[t.length - 1] - width)
  const reach = Math.max(x - start, start + width - x)
  // Tricube weights: 1 on the date itself, 0 at the far edge of the window.
  return fit(t, values, firstAtOrAfter(t, start), firstAtOrAfter(t, start + width + 1) - 1, (ti) => (1 - (Math.abs(ti - x) / reach) ** 3) ** 3)(x)
}

/** Weighted least-squares line through the points [from]..[to]. */
function fit(t: number[], values: number[], from: number, to: number, weight: (ti: number) => number): (x: number) => number {
  let w = 0, wt = 0, wv = 0
  for (let i = from; i <= to; i++) {
    const k = weight(t[i])
    w += k; wt += k * t[i]; wv += k * values[i]
  }
  const meanT = wt / w, meanV = wv / w
  let cov = 0, variance = 0
  for (let i = from; i <= to; i++) {
    const k = weight(t[i])
    cov += k * (t[i] - meanT) * (values[i] - meanV)
    variance += k * (t[i] - meanT) ** 2
  }
  const slope = variance > 0 ? cov / variance : 0
  return (x) => meanV + slope * (x - meanT)
}

/** Index of the first date at or after [x] (the length when there is none). */
function firstAtOrAfter(t: number[], x: number): number {
  let lo = 0, hi = t.length
  while (lo < hi) {
    const mid = (lo + hi) >> 1
    if (t[mid] < x) lo = mid + 1
    else hi = mid
  }
  return lo
}
