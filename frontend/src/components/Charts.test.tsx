import { afterEach, describe, expect, it } from 'vitest'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import i18n from '../i18n'
import { ExpandChart, signPart } from './Charts'

afterEach(cleanup)

describe('ExpandChart', () => {
  it('opens the chart in a large dialog, drawn taller than in the card, and closes it', async () => {
    await i18n.changeLanguage('en')
    render(<ExpandChart title="Value over time">{(h) => <p>chart {h}</p>}</ExpandChart>)
    expect(screen.queryByText(/^chart/)).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Enlarge chart' }))
    expect(screen.getByRole('heading', { name: 'Value over time' })).toBeInTheDocument()
    expect(Number(screen.getByText(/^chart/).textContent!.split(' ')[1])).toBeGreaterThanOrEqual(260)
    await userEvent.click(screen.getByRole('button', { name: 'Close' }))
    expect(screen.queryByText(/^chart/)).toBeNull()
  })
})

describe('YZeroToggle', () => {
  it('remembers the choice and shows it in the card and the enlarged chart', async () => {
    await i18n.changeLanguage('en')
    localStorage.removeItem('of360.yFromZero')
    render(<ExpandChart title="Value over time" zeroToggle>{() => <p>chart</p>}</ExpandChart>)
    const toggle = screen.getByRole('button', { name: 'Start the axis at zero' })
    expect(toggle).toHaveAttribute('aria-pressed', 'false')
    await userEvent.click(toggle)
    expect(toggle).toHaveAttribute('aria-pressed', 'true')
    expect(localStorage.getItem('of360.yFromZero')).toBe('1')
    await userEvent.click(screen.getByRole('button', { name: 'Enlarge chart' }))
    const toggles = screen.getAllByRole('button', { name: 'Start the axis at zero', hidden: true })
    expect(toggles).toHaveLength(2)
    toggles.forEach((b) => expect(b).toHaveAttribute('aria-pressed', 'true'))
    await userEvent.click(toggles[1])
    expect(localStorage.getItem('of360.yFromZero')).toBe('0')
  })
})

describe('TrendToggle', () => {
  it('is remembered and shared by the card and the enlarged chart', async () => {
    await i18n.changeLanguage('en')
    localStorage.removeItem('of360.trend')
    render(<ExpandChart title="Prices" trend="LONG">{() => <p>chart</p>}</ExpandChart>)
    const toggle = screen.getByRole('button', { name: 'Show the trend' })
    expect(toggle).toHaveAttribute('aria-pressed', 'false')
    await userEvent.click(toggle)
    expect(localStorage.getItem('of360.trend')).toBe('1')
    await userEvent.click(screen.getByRole('button', { name: 'Enlarge chart' }))
    screen.getAllByRole('button', { name: 'Show the trend', hidden: true }).forEach((b) => expect(b).toHaveAttribute('aria-pressed', 'true'))
  })

  it('is left out when the trend is off for the chart', async () => {
    await i18n.changeLanguage('en')
    render(<ExpandChart title="Prices" trend="OFF">{() => <p>chart</p>}</ExpandChart>)
    expect(screen.queryByRole('button', { name: 'Show the trend' })).toBeNull()
  })
})

describe('signPart', () => {
  it('keeps a value in one stack only, whole without signs', () => {
    expect([5, -5, 0].map((v) => signPart(v, 1))).toEqual([5, 0, 0])
    expect([5, -5, 0].map((v) => signPart(v, -1))).toEqual([0, -5, 0])
    expect(signPart(-5, 0)).toBe(-5)
  })
})
