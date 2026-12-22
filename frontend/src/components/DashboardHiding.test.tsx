import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import '../i18n'
import { PERIODS, type GlobalDashboard } from '../api/types'
import { makeFmt } from '../lib/format'
import { HidingPicker, HidingProvider, useDashboardBlocks, useDashboardHiding } from './DashboardHiding'
import { AllocationCard, GainsStrip, KeyFigures, PositionsGainCard } from './Widgets'

vi.mock('../lib/app', () => ({
  useApp: () => ({ fmt: makeFmt('en', 'EUR', false), lists: {}, label: () => '', byCode: () => undefined, period: 'YTD', customFrom: '' }),
}))

const gain = { gain: 10, pct: 0.1, twr: 0.1 }
const position = (positionId: number, assetName: string) => ({ positionId, assetName, accountName: 'PEA', totalGain: positionId, value: 1, netDeposits: 1 })
const d = {
  summary: { value: 100, currency: 'EUR', netDeposits: 90, periodGain: gain, totalGain: 10, totalGainPct: 0.1, estimatedInterest: 0, gainsByPeriod: Object.fromEntries(PERIODS.map((p) => [p, gain])) },
  series: [], gainByClass: [], allocationByClass: [], allocationByCategory: [],
  allocationByAccount: [{ key: 'Joint', value: 60, weight: 0.6 }, { key: 'Savings', value: 40, weight: 0.4 }],
  positions: [position(1, 'World ETF'), position(2, 'Euro fund')],
} as unknown as GlobalDashboard

function Harness({ workspace = 1, dashboard = null }: { workspace?: number; dashboard?: number | null }) {
  const hiding = useDashboardHiding(workspace, dashboard)
  const blocks = useDashboardBlocks(d, 'FINANCIAL', ['keyFigures', 'gainsTable', 'allocationAccount', 'positionsGain', 'realEstate'])
  const on = (id: string) => !hiding.hidden.has(id)
  return (
    <HidingProvider value={hiding}>
      <HidingPicker blocks={blocks} hiding={hiding} />
      <main>
        {on('keyFigures') && <KeyFigures d={d} />}
        {on('gainsTable') && <GainsStrip d={d} />}
        {on('allocationAccount') && <AllocationCard d={d} by="account" />}
        {on('positionsGain') && <PositionsGainCard d={d} />}
      </main>
    </HidingProvider>
  )
}
const page = () => within(screen.getByRole('main'))
const click = (name: string) => userEvent.click(screen.getByRole('button', { name }))

beforeEach(() => localStorage.clear())
afterEach(cleanup)

describe('hiding parts of the dashboard', () => {
  it('hides a row, remembers it, and shows it again from its block', async () => {
    const { unmount } = render(<Harness />)
    await click('Hide · Savings')
    expect(page().queryByText('Savings')).toBeNull()
    expect(page().getByText('Joint')).toBeInTheDocument()
    unmount()
    render(<Harness />)
    expect(page().queryByText('Savings')).toBeNull()
    expect(screen.getByRole('button', { name: 'Display (1 hidden)' })).toBeInTheDocument()
    await click('Show again')
    expect(page().getByText('Savings')).toBeInTheDocument()
    expect(localStorage.getItem('of360.dashHidden.1.default')).toBeNull()
  })

  it('hides a block and shows everything again from the Display dialog', async () => {
    render(<Harness />)
    await click('Hide · Allocation by account')
    await click('Hide · Total gain')
    expect(page().queryByText('Allocation by account')).toBeNull()
    expect(page().queryByText('Total gain')).toBeNull()
    await click('Display (2 hidden)')
    expect(screen.getByRole('checkbox', { name: 'Allocation by account' })).not.toBeChecked()
    await click('Show everything')
    expect(page().getByText('Allocation by account')).toBeInTheDocument()
    expect(page().getByText('Total gain')).toBeInTheDocument()
  })

  it('hides every row listed in the dialog', async () => {
    render(<Harness />)
    await click('Display')
    expect(screen.queryByRole('checkbox', { name: 'Real estate and loans' })).toBeNull()
    for (const toggle of screen.getAllByRole('button', { name: /^Rows of/ })) {
      await userEvent.click(toggle)
      const group = screen.getByRole('group', { name: toggle.getAttribute('aria-label')!.replace(/^Rows of (.*) \(.*$/, '$1') })
      for (const box of within(group).getAllByRole('checkbox')) await userEvent.click(box)
    }
    expect(page().queryAllByRole('button', { name: /^Hide · / }).map((b) => b.getAttribute('aria-label'))).toEqual(['Hide · Allocation by account', 'Hide · Positions · total gain'])
  })

  it('keeps each dashboard and workspace apart', async () => {
    const { rerender } = render(<Harness />)
    await click('Hide · Savings')
    rerender(<Harness dashboard={7} />)
    expect(page().getByText('Savings')).toBeInTheDocument()
    rerender(<Harness workspace={2} />)
    expect(page().getByText('Savings')).toBeInTheDocument()
    rerender(<Harness />)
    expect(page().queryByText('Savings')).toBeNull()
  })
})
