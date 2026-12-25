import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import '../i18n'
import Login from './Login'

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

async function signIn(answer: () => Response, onLogin = vi.fn(async () => true)) {
  vi.stubGlobal('fetch', vi.fn(async (url: string) =>
    url.endsWith('/providers') ? Response.json({ providers: [], devLogin: true }) : answer()))
  render(<QueryClientProvider client={new QueryClient()}><Login onLogin={onLogin} /></QueryClientProvider>)
  await userEvent.type(await screen.findByRole('textbox'), 'me@example.com')
  await userEvent.click(screen.getByRole('button'))
  return onLogin
}

const problem = (code: string) => () => Response.json({ code }, { status: 403 })

it.each([
  ['an e-mail that is not invited', problem('not_invited'), /not been invited/],
  ['a deactivated account', problem('inactive'), /deactivated/],
  ['another address than PUBLIC_URL', () => new Response('Invalid CORS request', { status: 403 }), new RegExp(`from ${window.location.origin}\\. .*PUBLIC_URL`)],
  ['a missing CSRF cookie', () => new Response('', { status: 403 }), /cookie/],
  ['a backend that is down', () => new Response('<html>', { status: 502 }), /does not answer/],
  ['a network failure', () => { throw new TypeError('Failed to fetch') }, /does not answer/],
  ['any other error', () => new Response('', { status: 500 }), /Sign-in failed/],
])('explains why sign-in is refused: %s', async (_, answer, message) => {
  const onLogin = await signIn(answer)
  expect(await screen.findByRole('alert')).toHaveTextContent(message)
  expect(onLogin).not.toHaveBeenCalled()
})

it('opens the session when the server accepts, and says so when the browser did not keep it', async () => {
  const onLogin = await signIn(() => new Response(null, { status: 204 }), vi.fn(async () => false))
  expect(onLogin).toHaveBeenCalledOnce()
  expect(await screen.findByRole('alert')).toHaveTextContent(/cookie/)
})
