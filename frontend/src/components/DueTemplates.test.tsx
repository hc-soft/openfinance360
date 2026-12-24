import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import i18n from '../i18n'
import { makeFmt } from '../lib/format'
import { DueTemplates } from './OperationTools'

const api = vi.hoisted(() => vi.fn())
vi.mock('../api/client', async (original) => ({ ...(await original<object>()), api, currentWorkspace: () => 1 }))
vi.mock('../lib/app', () => ({ useApp: () => ({ label: () => 'Deposit', fmt: makeFmt('en', 'EUR', false) }) }))

const due = { recurringTemplateId: 3, positionId: 7, operationTypeId: 10, operationTypeCode: 'DEPOSIT', destinationPositionId: null, amount: '90', nextDate: '2026-12-05', active: true }
const confirms = () => api.mock.calls.filter(([method]) => method === 'POST')

afterEach(cleanup)
beforeEach(async () => { await i18n.changeLanguage('en'); api.mockReset() })

function setup(confirm: () => Promise<unknown>) {
  api.mockImplementation(async (method: string, path: string) => {
    if (method === 'POST') return confirm()
    if (path === '/recurring/due') return [due]
    if (path === '/history/pending') return { pending: 0 }
    return [{ positionId: 7, accountName: 'AV', assetCode: 'FE', valuationMode: 'BALANCE' }]
  })
  render(<QueryClientProvider client={new QueryClient()}><DueTemplates /></QueryClientProvider>)
}

it('records an occurrence once on a double click, even before the list is refreshed', async () => {
  setup(async () => ({}))
  await userEvent.dblClick(await screen.findByRole('button', { name: 'Confirm' }))
  await waitFor(() => expect(confirms()).toHaveLength(1))
  await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm' })).toBeDisabled())
  expect(confirms()[0][2]).toEqual({ occurrence: '2026-12-05' })
})

it('can be confirmed again after an error', async () => {
  setup(async () => { throw new Error('offline') })
  await userEvent.click(await screen.findByRole('button', { name: 'Confirm' }))
  await screen.findByRole('alert')
  await waitFor(() => expect(screen.getByRole('button', { name: 'Confirm' })).toBeEnabled())
  await userEvent.click(screen.getByRole('button', { name: 'Confirm' }))
  await waitFor(() => expect(confirms()).toHaveLength(2))
})
