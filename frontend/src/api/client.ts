// API client: short-lived access token kept in memory, refreshed with the HttpOnly cookie.
let accessToken: string | null = null
let expiresAt = 0
let refreshing: Promise<boolean> | null = null
let workspaceId: number | null = null

export class ApiError extends Error {
  status: number
  code?: string
  errors?: Record<string, string>
  constructor(status: number, message: string, code?: string, errors?: Record<string, string>) {
    super(message)
    this.status = status
    this.code = code
    this.errors = errors
  }
}

export function setWorkspace(id: number | null) {
  workspaceId = id
}
export function currentWorkspace() {
  return workspaceId
}

function xsrf(): string {
  const m = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]+)/)
  return m ? decodeURIComponent(m[1]) : ''
}

async function ensureXsrf() {
  if (!xsrf()) await fetch('/api/v1/auth/providers', { credentials: 'same-origin' })
}

/** Exchanges the refresh cookie for an access token. Returns false when not logged in. */
export async function refresh(): Promise<boolean> {
  if (refreshing) return refreshing
  refreshing = (async () => {
    try {
      await ensureXsrf()
      const res = await fetch('/api/v1/auth/token', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'X-XSRF-TOKEN': xsrf() },
      })
      if (!res.ok) {
        accessToken = null
        return false
      }
      const body = await res.json()
      accessToken = body.accessToken
      expiresAt = new Date(body.expiresAt).getTime()
      return true
    } catch {
      return false
    } finally {
      setTimeout(() => (refreshing = null), 0)
    }
  })()
  return refreshing
}

export async function authPost(path: string, body?: unknown) {
  await ensureXsrf()
  return fetch(path, {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'X-XSRF-TOKEN': xsrf(), 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
}

export async function logout() {
  await authPost('/api/v1/auth/logout')
  accessToken = null
}

export function isLoggedIn() {
  return accessToken != null
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'

export async function api<T = unknown>(method: Method, path: string, body?: unknown, retry = true): Promise<T> {
  if (!accessToken || Date.now() > expiresAt - 30_000) await refresh()
  const headers: Record<string, string> = {}
  if (accessToken) headers.Authorization = `Bearer ${accessToken}`
  if (workspaceId != null) headers['X-Workspace-Id'] = String(workspaceId)
  let payload: BodyInit | undefined
  if (body instanceof FormData) payload = body
  else if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }
  const res = await fetch(`/api/v1${path}`, { method, headers, body: payload, credentials: 'same-origin' })
  if (res.status === 401 && retry) {
    accessToken = null
    if (await refresh()) return api<T>(method, path, body, false)
  }
  if (!res.ok) {
    let detail = res.statusText
    let code: string | undefined
    let errors: Record<string, string> | undefined
    try {
      const p = await res.json()
      detail = p.detail ?? detail
      code = p.code
      errors = p.errors
    } catch {
      /* not JSON */
    }
    throw new ApiError(res.status, detail, code, errors)
  }
  if (res.status === 204) return undefined as T
  const type = res.headers.get('content-type') ?? ''
  return (type.includes('json') ? res.json() : res.text()) as Promise<T>
}

/** Downloads a file from the API (exports). */
export async function download(path: string, fileName: string) {
  const text = await api<string | object>('GET', path)
  const blob = new Blob([typeof text === 'string' ? text : JSON.stringify(text, null, 2)])
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = fileName
  a.click()
  URL.revokeObjectURL(a.href)
}
