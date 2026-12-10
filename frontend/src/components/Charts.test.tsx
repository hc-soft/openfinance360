import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import i18n from '../i18n'
import { ExpandChart } from './Charts'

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
