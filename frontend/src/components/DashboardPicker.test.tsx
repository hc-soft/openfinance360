import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import '../i18n'
import type { CustomDashboard } from '../api/types'
import { DashboardPicker, useDashboardChoice } from './DashboardPicker'

let boards: CustomDashboard[]
const api = vi.hoisted(() => vi.fn())
vi.mock('../api/client', async (original) => ({ ...(await original<object>()), api, currentWorkspace: () => 1 }))

function Harness() {
  const { dashboards, current, select } = useDashboardChoice()
  return <><DashboardPicker dashboards={dashboards} current={current} onSelect={select} /><p data-testid="shown">{current?.name ?? 'default'}</p></>
}
const show = () => render(<QueryClientProvider client={new QueryClient()}><Harness /></QueryClientProvider>)
const picker = () => screen.getByRole('combobox', { name: 'Dashboard shown' })

beforeEach(() => {
  localStorage.clear()
  boards = [{ customDashboardId: 7, name: 'Monthly', layout: [{ type: 'keyFigures' }, { type: 'gainsTable' }], sortOrder: 3 }]
  api.mockImplementation(async (method: string, path: string, body?: Omit<CustomDashboard, 'customDashboardId'>) => {
    const id = Number(path.split('/')[3])
    if (method === 'GET') return boards
    if (method === 'DELETE') { boards = boards.filter((b) => b.customDashboardId !== id); return undefined }
    const saved = { customDashboardId: id || 8, ...body! }
    boards = [...boards.filter((b) => b.customDashboardId !== id), saved]
    return saved
  })
})
afterEach(() => { cleanup(); vi.clearAllMocks() })

describe('DashboardPicker', () => {
  it('shows the default dashboard first and remembers the one chosen', async () => {
    const { unmount } = show()
    await screen.findByRole('option', { name: 'Monthly' })
    expect(screen.getByTestId('shown')).toHaveTextContent('default')
    await userEvent.selectOptions(picker(), 'Monthly')
    expect(screen.getByTestId('shown')).toHaveTextContent('Monthly')
    unmount()
    show()
    await waitFor(() => expect(screen.getByTestId('shown')).toHaveTextContent('Monthly'))
    await userEvent.selectOptions(picker(), 'Default dashboard')
    expect(screen.getByTestId('shown')).toHaveTextContent('default')
  })

  it('falls back to the default dashboard when the remembered one is gone', async () => {
    localStorage.setItem('of360.dashboard', '99')
    show()
    await screen.findByRole('option', { name: 'Monthly' })
    expect(picker()).toHaveDisplayValue('Default dashboard')
  })

  it('adds a dashboard with its widgets and shows it', async () => {
    show()
    await userEvent.click(screen.getByRole('button', { name: 'Manage · My dashboards' }))
    await userEvent.click(screen.getByRole('button', { name: 'New dashboard' }))
    await userEvent.type(screen.getByLabelText('Name'), 'Mine')
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Add a widget' }), 'Positions · gain')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(screen.getByTestId('shown')).toHaveTextContent('Mine'))
    expect(api).toHaveBeenCalledWith('POST', '/dashboard/custom', { name: 'Mine', layout: [{ type: 'keyFigures' }, { type: 'valueChart' }, { type: 'positionsGain' }], sortOrder: 0 })
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('edits the name and the order of the widgets, and keeps the sort order', async () => {
    show()
    await screen.findByRole('option', { name: 'Monthly' })
    await userEvent.click(screen.getByRole('button', { name: 'Manage · My dashboards' }))
    await userEvent.click(screen.getByRole('button', { name: 'Edit · Monthly' }))
    await userEvent.type(screen.getByLabelText('Name'), ' 2')
    await userEvent.click(screen.getByRole('button', { name: 'Move down · Key figures' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(api).toHaveBeenCalledWith('PUT', '/dashboard/custom/7', { name: 'Monthly 2', layout: [{ type: 'gainsTable' }, { type: 'keyFigures' }], sortOrder: 3 }))
  })

  it('goes back to the default dashboard once the one shown is deleted', async () => {
    localStorage.setItem('of360.dashboard', '7')
    show()
    await waitFor(() => expect(screen.getByTestId('shown')).toHaveTextContent('Monthly'))
    await userEvent.click(screen.getByRole('button', { name: 'Manage · My dashboards' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete · Monthly' }))
    await userEvent.click(within(screen.getByRole('dialog', { name: 'Delete' })).getByRole('button', { name: 'Delete' }))
    await waitFor(() => expect(screen.getByTestId('shown')).toHaveTextContent('default'))
    expect(localStorage.getItem('of360.dashboard')).toBeNull()
    expect(screen.getByText(/No dashboard of your own yet/)).toBeInTheDocument()
  })
})
