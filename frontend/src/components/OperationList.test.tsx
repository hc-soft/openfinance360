import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import i18n from '../i18n'
import type { Operation, Position } from '../api/types'
import { makeFmt } from '../lib/format'
import { OperationTable } from './OperationList'

vi.mock('../api/client', async (original) => ({ ...(await original<object>()), api: vi.fn(async () => []), currentWorkspace: () => 1 }))
vi.mock('../lib/app', () => ({
  useApp: () => ({ byCode: () => undefined, label: () => '', canWrite: () => true, fmt: makeFmt('en', 'EUR', false) }),
}))

const position = (categoriesEnabled: boolean) => ({ positionId: 7, categoriesEnabled }) as Position
const operation = (o: Partial<Operation>) => ({
  operationId: 1, positionId: 7, accountId: 1, operationTypeCode: 'WITHDRAWAL', operationDate: '2026-01-05', valueDate: '2026-01-05',
  amount: '-50', quantity: null, unitPrice: null, balance: null, transferId: null, payee: null, comment: null, source: 'MANUAL', splits: [], ...o,
}) as Operation
const show = (ops: Operation[], categoriesEnabled = true) =>
  render(<QueryClientProvider client={new QueryClient()}><OperationTable ops={ops} positions={[position(categoriesEnabled)]} showAccount={false} /></QueryClientProvider>)
const headers = () => screen.getAllByRole('columnheader').map((h) => h.textContent)

afterEach(cleanup)
beforeEach(async () => { await i18n.changeLanguage('en') })

describe('OperationTable', () => {
  it('has a payee and a comment column, then the amounts just before the actions', () => {
    show([operation({ payee: 'Baker', comment: 'Bread', balance: '20' })])
    expect(headers()).toEqual(['Date', 'Type', 'Payee', 'Category', 'Comment', 'Amount', 'Balance', 'Actions'])
    expect(screen.getByRole('cell', { name: 'Baker' })).toBeInTheDocument()
    expect(screen.getByRole('cell', { name: 'Bread' })).toBeInTheDocument()
  })
  it('leaves the payee out on accounts without payees', () => {
    show([operation({ comment: 'Order', quantity: '2' })], false)
    expect(headers()).toEqual(['Date', 'Type', 'Comment', 'Quantity', 'Amount', 'Actions'])
  })
  it('shows a negative balance in red, not a positive one', () => {
    show([operation({ balance: '-12.5' }), operation({ operationId: 2, balance: '37.5' })])
    expect(screen.getByRole('cell', { name: /12\.50/ })).toHaveClass('overdrawn')
    expect(screen.getByRole('cell', { name: /37\.50/ })).not.toHaveClass('overdrawn')
  })
})
