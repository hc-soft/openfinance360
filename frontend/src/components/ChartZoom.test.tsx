import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import i18n from '../i18n'
import { ChartZoom, ZoomArea, useChartZoom } from './ChartZoom'

vi.mock('../lib/app', () => ({ useApp: () => ({ fmt: { date: (d: string) => d } }) }))

const days = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => ({ d: `2026-01-${String(from + i).padStart(2, '0')}` }))

function Chart({ rows, id }: { rows: { d: string }[]; id: string }) {
  const zoom = useChartZoom(rows)
  return <ZoomArea zoom={zoom}><p data-testid={id}>{zoom.rows[0].d} {zoom.rows[zoom.rows.length - 1].d}</p></ZoomArea>
}
const text = (id = 'card') => screen.getByTestId(id).textContent
/** Drags between two positions of the plot, in pixels: 100 px wide, 10 px between two points. */
const drag = (from: number, to: number) => {
  fireEvent.mouseDown(screen.getByTestId('card'), { button: 0, clientX: 56 + from })
  fireEvent.mouseMove(window, { clientX: 56 + to })
  fireEvent.mouseUp(window, { clientX: 56 + to })
}

beforeEach(async () => {
  await i18n.changeLanguage('en')
  vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue({ left: 0, width: 164 } as DOMRect)
})
afterEach(() => { cleanup(); vi.restoreAllMocks() })

describe('ChartZoom', () => {
  it('zooms on the dates selected, further on a second selection, and resets', () => {
    render(<Chart rows={days(1, 11)} id="card" />)
    drag(80, 20) // right to left works too
    expect(text()).toBe('2026-01-03 2026-01-09')
    drag(50, 500) // released outside the chart: up to its last date
    expect(text()).toBe('2026-01-06 2026-01-09')
    fireEvent.click(screen.getByRole('button', { name: 'Reset zoom' }))
    expect(text()).toBe('2026-01-01 2026-01-11')
    expect(screen.queryByRole('button', { name: 'Reset zoom' })).toBeNull()
  })

  it('ignores a click and resets on a double click', () => {
    render(<Chart rows={days(1, 11)} id="card" />)
    drag(50, 52)
    expect(text()).toBe('2026-01-01 2026-01-11')
    drag(20, 80)
    fireEvent.doubleClick(screen.getByTestId('card'))
    expect(text()).toBe('2026-01-01 2026-01-11')
  })

  it('is shared by the charts of a card and dropped when the period changes', () => {
    const page = (rows: { d: string }[]) => <ChartZoom><Chart rows={rows} id="card" /><Chart rows={rows} id="enlarged" /></ChartZoom>
    const { rerender } = render(page(days(1, 11)))
    drag(20, 80)
    expect(text('enlarged')).toBe('2026-01-03 2026-01-09')
    rerender(page(days(1, 21)))
    expect(text()).toBe('2026-01-01 2026-01-21')
    rerender(page(days(1, 11)))
    expect(text()).toBe('2026-01-01 2026-01-11')
  })
})
