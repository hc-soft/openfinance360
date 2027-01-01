import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import '../i18n'
import BankConnections from '../pages/BankConnections'
import { ApiError } from '../api/client'
import type { BankConnection, ExternalAccount, MoneyAccountPlan } from '../api/types'

const api = vi.hoisted(() => vi.fn())
vi.mock('../api/client', async (original) => ({ ...(await original<object>()), api, currentWorkspace: () => 1 }))
vi.mock('../lib/app', () => ({ useApp: () => ({ fmt: { date: (d: string) => d, money: (v: string) => v }, lists: {}, label: () => '' }) }))
vi.mock('./Ui', async (original) => ({ ...(await original<object>()), Money: ({ v }: { v: string }) => <>{v}</> }))

const account = (syncedUntil: string | null): ExternalAccount => ({
  externalAccountId: 5, label: 'Savings (Money)', kind: 'SAVINGS', currency: 'EUR', ignored: false, accountId: 2, positionId: 3, lastBalance: '10', lastBalanceDate: null,
  syncedUntil, appBalance: '10', canReconcile: true, offerOpeningBalance: false, suggestedAccountType: 'SAVINGS', suggestedAssetClass: 'SAVINGS',
  identity: { iban: null, number: null, owner: null, ownership: null, openingDate: null },
})
let connections: BankConnection[]
const plan: MoneyAccountPlan = {
  externalAccountId: 5, label: 'Savings (Money)', currency: 'EUR', first: true, since: '2026-12-01', read: 9, matched: 6, leftOut: 2, changed: [],
  newLines: [{ date: '2026-12-20', amount: '50', label: 'Gift' }],
}
const linked = (syncedUntil: string | null): BankConnection[] => [{
  bankConnectionId: 1, name: 'Microsoft Money', connector: 'MONEY', module: 'money', status: 'OK', lastSyncAt: null, lastError: null, prompt: null,
  fields: { file: 'comptes.mny', excluded: '', source: 'FOLDER', keepFile: 'false', stored: 'false' }, accounts: [account(syncedUntil)],
}]
const calls = (method: string) => api.mock.calls.filter((c) => c[0] === method).map((c) => [c[1], c[2]])
const show = () => render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}><BankConnections /></QueryClientProvider>)

beforeEach(() => {
  HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) { this.open = true }
  HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) { this.open = false }
  connections = linked(null)
  api.mockImplementation(async (method: string, path: string) => {
    if (method === 'POST' && path.endsWith('/sync')) return { accounts: 1, read: 9, created: 1, linked: 6, errors: [], prompt: null, changed: 0 }
    if (path === '/bank-sync/status') return { woobConfigured: false }
    if (path === '/bank-sync/connections') return connections
    if (path === '/money-sync/files') return [{ name: 'comptes.mny', size: 1, modifiedAt: '2026-12-27T10:00:00Z' }]
    if (path.endsWith('/preview')) return [plan]
    return path === '/history/pending' ? { pending: 0 } : []
  })
})
afterEach(() => { cleanup(); vi.clearAllMocks() })

describe('Synchronisation from Money', () => {
  it('shows what the first sync adds before recording anything', async () => {
    show()
    await userEvent.click(await screen.findByRole('button', { name: 'Synchronise from Money' }))
    const dialog = await screen.findByRole('dialog', { name: 'First synchronisation from Money' })
    expect(await within(dialog).findByText('Gift')).toBeInTheDocument()
    expect(calls('POST')).toEqual([])
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add 1 operation(s)' }))
    expect(calls('POST')).toEqual([['/money-sync/connections/1/sync', undefined]])
    expect(await screen.findByText(/9 read in Money: 1 added, 6 matched/)).toBeInTheDocument()
  })

  it('syncs at once afterwards', async () => {
    connections = linked('2026-12-26')
    show()
    await userEvent.click(await screen.findByRole('button', { name: 'Synchronise from Money' }))
    await waitFor(() => expect(calls('POST')).toEqual([['/money-sync/connections/1/sync', undefined]]))
  })

  it('links the file and explains a wrong password in the user\'s language', async () => {
    connections = []
    const base = api.getMockImplementation()!
    api.mockImplementation(async (method: string, path: string, body?: unknown) => {
      if (method === 'POST') throw new ApiError(400, 'server text', 'money_password')
      return base(method, path, body)
    })
    show()
    await userEvent.click(await screen.findByRole('button', { name: 'Link Microsoft Money' }))
    await userEvent.type(await screen.findByLabelText(/Money password/), 'secret')
    await userEvent.type(screen.getByLabelText(/Accounts to leave out/), '#Kid')
    await userEvent.click(screen.getByRole('button', { name: 'List its accounts' }))
    expect(await screen.findByText('Wrong Money password.')).toBeInTheDocument()
    expect(calls('POST')).toEqual([['/money-sync/connections', { file: 'comptes.mny', password: 'secret', excluded: ['#Kid'], keepFile: false }]])
  })

  it('sends the file from the browser, deleted afterwards unless kept', async () => {
    connections = []
    show()
    await userEvent.click(await screen.findByRole('button', { name: 'Link Microsoft Money' }))
    await userEvent.selectOptions(await screen.findByLabelText('Where the file is read'), 'I send it from this device')
    expect(screen.getByLabelText('After the synchronisation')).toHaveDisplayValue('Delete the file from the server')
    expect(screen.getByRole('button', { name: 'List its accounts' })).toBeDisabled()
    await userEvent.upload(screen.getByLabelText('Money file (.mny)'), new File(['x'], 'comptes.mny'))
    await userEvent.selectOptions(screen.getByLabelText('After the synchronisation'), 'Keep it, encrypted, to synchronise again without sending it')
    await userEvent.click(screen.getByRole('button', { name: 'List its accounts' }))
    await waitFor(() => expect(calls('POST')).toHaveLength(1))
    const form = calls('POST')[0][1] as FormData
    expect((form.get('file') as File).name).toBe('comptes.mny')
    const settings = await new Promise((done) => { const r = new FileReader(); r.onload = () => done(JSON.parse(r.result as string)); r.readAsText(form.get('settings') as Blob) })
    expect(settings).toMatchObject({ file: null, keepFile: true })
  })

  it('asks for the file once it was deleted, then synchronises', async () => {
    connections = linked('2026-12-26')
    connections[0].fields = { file: 'comptes.mny', excluded: '', source: 'UPLOAD', keepFile: 'false', stored: 'false' }
    show()
    expect(await screen.findByText('No file on the server: the next synchronisation asks for it')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Synchronise from Money' }))
    expect(calls('POST')).toEqual([])
    await userEvent.upload(screen.getByLabelText('Money file (.mny)'), new File(['x'], 'comptes.mny'))
    await waitFor(() => expect(calls('POST')).toEqual([['/money-sync/connections/1/sync', undefined]]))
    expect(calls('PUT')[0][0]).toBe('/money-sync/connections/1/file')
  })
})
