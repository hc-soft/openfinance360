import { createContext, useContext, useEffect, useRef, useState, type MouseEvent as ReactMouseEvent, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useApp } from '../lib/app'
import { indexAt, zoomRows, type ZoomRange } from '../lib/zoom'
import { Icon } from './Icons'

/** Width of the Y axis and right margin of the time charts: what is left is the plot, where the selection is made. */
export const Y_AXIS_WIDTH = 56
export const RIGHT_MARGIN = 8
/** A shorter move (in pixels) is a click, not a selection. */
const MIN_DRAG = 6

type ZoomState = [ZoomRange | null, (z: ZoomRange | null) => void]
const Ctx = createContext<ZoomState | null>(null)

/** Shares one zoom between the charts inside it: the card's chart and its enlarged version. */
export function ChartZoom({ children }: { children: ReactNode }) {
  const state = useState<ZoomRange | null>(null)
  return <Ctx.Provider value={state}>{children}</Ctx.Provider>
}

export interface ChartZoomHandle<R> { rows: R[]; range: ZoomRange | null; setRange: (z: ZoomRange | null) => void }

/** Rows to draw for the current zoom. The zoom is dropped when the period of [all] changes. */
export function useChartZoom<R extends { d: string }>(all: R[]): ChartZoomHandle<R> {
  const own = useState<ZoomRange | null>(null)
  const [range, setZoom] = useContext(Ctx) ?? own
  const first = all[0]?.d, last = all[all.length - 1]?.d
  const stale = range != null && (range.first !== first || range.last !== last)
  useEffect(() => { if (stale) setZoom(null) }, [stale, setZoom])
  const active = stale ? null : range
  return { rows: zoomRows(all, active), range: active, setRange: setZoom }
}

/**
 * Wraps a time chart: dragging the mouse across it selects dates and zooms on them (again to zoom further);
 * the button with the dates shown, or a double click, goes back to the whole period.
 * Touch is left alone: a finger on the chart reads the values or scrolls the page.
 */
export function ZoomArea<R extends { d: string }>({ zoom, children }: { zoom: ChartZoomHandle<R>; children: ReactNode }) {
  const { t } = useTranslation()
  const { fmt } = useApp()
  const { rows, range, setRange } = zoom
  const ref = useRef<HTMLDivElement>(null)
  const [drag, setDrag] = useState<{ from: number; to: number } | null>(null)
  const stop = useRef<(() => void) | null>(null)
  useEffect(() => () => stop.current?.(), [])

  const start = (e: ReactMouseEvent) => {
    if (e.button !== 0 || rows.length < 3 || (e.target as Element).closest('button')) return
    const box = ref.current!.getBoundingClientRect()
    const plot = box.width - Y_AXIS_WIDTH - RIGHT_MARGIN
    const at = (clientX: number) => clientX - box.left - Y_AXIS_WIDTH
    const clamp = (x: number) => Math.min(plot, Math.max(0, x))
    const from = at(e.clientX)
    if (plot <= 0 || from < 0 || from > plot) return
    e.preventDefault() // no text selection while dragging
    // Followed on the window, so that the mouse can leave the chart: the selection then stops at its edge.
    const move = (ev: MouseEvent) => setDrag({ from, to: clamp(at(ev.clientX)) })
    const up = (ev: MouseEvent) => {
      stop.current?.()
      const to = clamp(at(ev.clientX))
      if (Math.abs(to - from) < MIN_DRAG) return
      const a = indexAt(Math.min(from, to) / plot, rows.length), b = indexAt(Math.max(from, to) / plot, rows.length)
      if (b > a) setRange({ from: rows[a].d, to: rows[b].d, first: range?.first ?? rows[0].d, last: range?.last ?? rows[rows.length - 1].d })
    }
    stop.current = () => {
      window.removeEventListener('mousemove', move)
      window.removeEventListener('mouseup', up)
      stop.current = null
      setDrag(null)
    }
    window.addEventListener('mousemove', move)
    window.addEventListener('mouseup', up)
  }

  return (
    <div ref={ref} className="chart-zoom" onMouseDown={start} onDoubleClick={() => { if (range) setRange(null) }}>
      {children}
      {drag && <span className="zoom-selection" aria-hidden="true" style={{ left: Y_AXIS_WIDTH + Math.min(drag.from, drag.to), width: Math.abs(drag.to - drag.from) }} />}
      {range && (
        <button type="button" className="zoom-reset num" style={{ left: Y_AXIS_WIDTH + 8 }} onClick={() => setRange(null)} aria-label={t('app.resetZoom')} title={t('app.resetZoom')}>
          {fmt.date(range.from)} – {fmt.date(range.to)} <Icon.close />
        </button>)}
    </div>
  )
}
