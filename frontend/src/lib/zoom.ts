/** Dates zoomed on in a chart, with the first and last dates of the whole series the selection was made on. */
export interface ZoomRange { from: string; to: string; first: string; last: string }

/** Rows inside the zoom (sorted by date `d`); all of them without a zoom, or when fewer than 2 would be left. */
export function zoomRows<R extends { d: string }>(rows: R[], zoom: ZoomRange | null): R[] {
  if (!zoom) return rows
  const inside = rows.filter((r) => r.d >= zoom.from && r.d <= zoom.to)
  return inside.length < 2 ? rows : inside
}

/** Index of the point nearest to a position across the plot (0 = left edge, 1 = right edge); points are evenly spaced. */
export function indexAt(ratio: number, count: number): number {
  return Math.min(count - 1, Math.max(0, Math.round(ratio * (count - 1))))
}
