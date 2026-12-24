import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { act, cleanup, render, screen } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { useGet, useWrite } from './hooks'

const api = vi.hoisted(() => vi.fn())
vi.mock('./client', () => ({ api, currentWorkspace: () => 1 }))

function Balance() {
  const q = useGet<number>('/balance')
  const save = useWrite(() => api('POST', '/operations'))
  return <button onClick={() => save.mutate(undefined)}>{q.data ?? '…'}</button>
}

beforeEach(() => { vi.useFakeTimers() })
afterEach(() => { cleanup(); vi.useRealTimers() })

it('reads the figures again once the background recompute is done', async () => {
  let pending = 0
  let balance = 100
  api.mockImplementation(async (method: string, path: string) => {
    if (method === 'POST') { pending = 1; return {} }
    return path === '/history/pending' ? { pending } : balance
  })
  render(<QueryClientProvider client={new QueryClient()}><Balance /></QueryClientProvider>)
  await act(() => vi.advanceTimersByTimeAsync(10))
  await act(async () => { screen.getByRole('button').click(); await vi.advanceTimersByTimeAsync(3_100) })
  expect(screen.getByRole('button')).toHaveTextContent('100')
  pending = 0
  balance = 60
  await act(() => vi.advanceTimersByTimeAsync(1_600))
  expect(screen.getByRole('button')).toHaveTextContent('60')
  // Then it stops asking.
  const calls = api.mock.calls.length
  await act(() => vi.advanceTimersByTimeAsync(10_000))
  expect(api.mock.calls.length).toBe(calls)
})
