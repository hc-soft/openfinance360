import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import i18n from '../i18n'
import type { OperationCategory, Position } from '../api/types'
import { makeFmt } from '../lib/format'
import { searchCategories } from './CategoryPicker'
import { OperationForm } from './Forms'

const cat = (categoryId: number, name: string, parent?: OperationCategory, kind = 'EXPENSE') =>
  ({ categoryId, name, kind, parentId: parent?.categoryId ?? null, path: parent ? `${parent.name}:${name}` : name, active: true }) as OperationCategory
const food = cat(1, 'Alimentation')
const home = cat(3, 'Maison')
const categories = [food, cat(2, 'Courses', food), home, cat(4, 'Électricité', home), cat(5, 'Salaire', undefined, 'INCOME')]

const api = vi.hoisted(() => vi.fn())
vi.mock('../api/client', async (original) => ({ ...(await original<object>()), api, currentWorkspace: () => 1 }))
vi.mock('../lib/app', () => {
  const types = [{ listValueId: 10, code: 'DEPOSIT', active: true }, { listValueId: 11, code: 'WITHDRAWAL', active: true }]
  return { useApp: () => ({ lists: { OPERATION_TYPE: types }, label: (v: { code: string }) => v.code, fmt: makeFmt('en', 'EUR', false) }) }
})

const position = { positionId: 7, accountName: 'Joint', assetCode: 'CASH', valuationMode: 'BALANCE', currency: 'EUR', categoriesEnabled: true } as Position
const posted = () => api.mock.calls.filter(([method]) => method === 'POST').map(([, , body]) => body)

function setup() {
  const onDone = vi.fn()
  render(<QueryClientProvider client={new QueryClient()}><OperationForm positions={[position]} positionId={7} onDone={onDone} /></QueryClientProvider>)
  return { onDone, user: userEvent.setup() }
}

afterEach(cleanup)
beforeEach(async () => {
  await i18n.changeLanguage('en')
  api.mockReset()
  api.mockImplementation(async (method: string) => (method === 'GET' ? categories : {}))
})

describe('searchCategories', () => {
  const names = (q: string) => searchCategories(categories, q).map((c) => c.name)
  it('matches the start of words of the category or subcategory, without accents, best first', () => {
    expect(names('cour')).toEqual(['Courses'])
    expect(names('elec')).toEqual(['Électricité'])
    expect(names('ali')).toEqual(['Alimentation', 'Courses'])
    expect(names('ali cou')).toEqual(['Courses'])
    expect(names('ourses')).toEqual([])
  })
})

describe('OperationForm by keyboard', () => {
  it('computes the amount, finds the category by typing, saves with Enter', async () => {
    const { onDone, user } = setup()
    await user.click(screen.getByLabelText('Amount'))
    await user.keyboard('-45.90-12*2')
    expect(screen.getByText('= -69.90')).toBeInTheDocument()
    await user.tab()
    expect(screen.getByLabelText(/^Amount/)).toHaveValue('69.90')
    expect(screen.getByRole('button', { name: /Out/ })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('combobox', { name: 'Category' })).toHaveFocus()
    await waitFor(() => expect(api).toHaveBeenCalledWith('GET', '/categories'))
    await user.keyboard('cour{Enter}')
    expect(screen.getByRole('combobox', { name: 'Category' })).toHaveValue('Alimentation › Courses')
    expect(posted()).toHaveLength(0)
    await user.keyboard('{Enter}')
    await waitFor(() => expect(onDone).toHaveBeenCalled())
    expect(posted()[0]).toMatchObject({ amount: -69.9, splits: [{ categoryId: 2, amount: null, memo: null }] })
  })

  it('Ctrl+Enter saves what is being typed and goes on with an empty form on the date', async () => {
    const { onDone, user } = setup()
    await user.selectOptions(screen.getByLabelText('Type'), 'WITHDRAWAL')
    await user.click(screen.getByLabelText('Amount'))
    await user.keyboard('10+5{Control>}{Enter}{/Control}')
    await waitFor(() => expect(screen.getByLabelText('Operation date')).toHaveFocus())
    expect(posted()).toHaveLength(1)
    expect(posted()[0]).toMatchObject({ amount: -15, operationTypeId: 11 })
    expect(screen.getByLabelText('Amount')).toHaveValue('')
    expect(screen.getByLabelText('Type')).toHaveValue('11')
    expect(onDone).not.toHaveBeenCalled()
  })

  it('does not save an incomplete calculation', async () => {
    const { user } = setup()
    await user.click(screen.getByLabelText('Amount'))
    await user.keyboard('10+{Control>}{Enter}{/Control}')
    await new Promise((r) => setTimeout(r, 30))
    expect(posted()).toHaveLength(0)
  })

  it('splits by keyboard: Enter puts what is left on the next line, then saves at zero', async () => {
    const { onDone, user } = setup()
    await user.click(screen.getByLabelText('Amount'))
    await user.keyboard('100{Tab}')
    await waitFor(() => expect(api).toHaveBeenCalledWith('GET', '/categories'))
    await user.keyboard('cour{Tab}{Enter}')
    expect(screen.getByLabelText('Amount 1')).toHaveFocus()
    await user.keyboard('30*2{Enter}')
    expect(screen.getByRole('combobox', { name: 'Category 2' })).toHaveFocus()
    expect(screen.getByLabelText('Amount 2')).toHaveValue('40')
    await user.keyboard('elec{Tab}{Tab}{Enter}')
    await waitFor(() => expect(onDone).toHaveBeenCalled())
    expect(posted()[0].splits).toEqual([{ categoryId: 2, amount: 60, memo: null }, { categoryId: 4, amount: 40, memo: null }])
  })
})

describe('units sold', () => {
  const shares = { positionId: 8, accountName: 'PEA', assetCode: 'TTE', valuationMode: 'MARKET_PRICE', currency: 'EUR', categoriesEnabled: false } as Position
  it('warns above the quantity held', async () => {
    api.mockImplementation(async (_: string, path: string) => (path === '/positions/8' ? { summary: { quantity: '244' } } : []))
    render(<QueryClientProvider client={new QueryClient()}><OperationForm positions={[shares]} positionId={8} onDone={vi.fn()} /></QueryClientProvider>)
    const user = userEvent.setup()
    await user.selectOptions(screen.getByLabelText('Type'), 'WITHDRAWAL')
    await user.type(screen.getByLabelText('Quantity'), '244')
    await waitFor(() => expect(api).toHaveBeenCalledWith('GET', '/positions/8'))
    expect(screen.queryByRole('alert')).toBeNull()
    await user.type(screen.getByLabelText('Quantity'), '0')
    expect(await screen.findByRole('alert')).toHaveTextContent('244 TTE')
    await user.click(screen.getByRole('button', { name: /In/ }))
    expect(screen.queryByRole('alert')).toBeNull()
  })
})
