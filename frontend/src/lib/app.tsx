import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { api, setWorkspace } from '../api/client'
import type { ListValue, Me, Permissions, PeriodCode, Workspace } from '../api/types'
import { label as labelOf, makeFmt, type Fmt } from './format'

interface AppState {
  me: Me
  workspaceId: number | null
  selectWorkspace: (id: number) => void
  workspace?: Workspace
  permissions?: Permissions
  period: PeriodCode | 'custom'
  setPeriod: (p: PeriodCode | 'custom') => void
  customFrom: string
  setCustomFrom: (d: string) => void
  /** Date the dashboards stop at; empty = today. */
  endDate: string
  setEndDate: (d: string) => void
  hidden: boolean
  setHidden: (h: boolean) => void
  fmt: Fmt
  lang: string
  lists: Record<string, ListValue[]>
  label: (v: ListValue | number | undefined | null) => string
  byCode: (type: string, code: string) => ListValue | undefined
  canWrite: (accountId: number) => boolean
  refreshMe: () => void
}

const Ctx = createContext<AppState | null>(null)

export function useApp(): AppState {
  const c = useContext(Ctx)
  if (!c) throw new Error('useApp outside AppProvider')
  return c
}

function stored<T extends string>(key: string, fallback: T): T {
  return (localStorage.getItem(key) as T) ?? fallback
}

export function AppProvider({ me, children, onMeChange }: { me: Me; children: ReactNode; onMeChange: () => void }) {
  const { i18n } = useTranslation()
  const qc = useQueryClient()
  const first = me.workspaces[0]?.workspaceId ?? null
  const saved = Number(localStorage.getItem('of360.ws'))
  const [workspaceId, setWs] = useState<number | null>(me.workspaces.some((w) => w.workspaceId === saved) ? saved : first)
  setWorkspace(workspaceId)
  const [period, setPeriodState] = useState<PeriodCode | 'custom'>(stored('of360.period', 'YTD'))
  const [customFrom, setCustomFrom] = useState<string>(stored('of360.from', `${new Date().getFullYear()}-01-01`))
  const [endDate, setEndDateState] = useState<string>(stored('of360.to', ''))
  const [hidden, setHiddenState] = useState(localStorage.getItem('of360.hidden') === '1')

  useEffect(() => {
    if (me.locale && me.locale !== i18n.language) i18n.changeLanguage(me.locale)
  }, [me.locale, i18n])
  useEffect(() => {
    const theme = me.theme === 'system' ? (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light') : me.theme
    document.documentElement.dataset.theme = theme
  }, [me.theme])
  useEffect(() => {
    document.documentElement.lang = i18n.language
  }, [i18n.language])

  const workspace = useQuery({ queryKey: ['workspace', workspaceId], queryFn: () => api<Workspace>('GET', '/workspace'), enabled: workspaceId != null })
  const permissions = useQuery({ queryKey: ['permissions', workspaceId], queryFn: () => api<Permissions>('GET', '/me/permissions'), enabled: workspaceId != null })
  const lists = useQuery({ queryKey: ['lists', workspaceId], queryFn: () => api<Record<string, ListValue[]>>('GET', '/lists'), enabled: workspaceId != null })

  const value = useMemo<AppState>(() => {
    const lang = i18n.language
    const all = lists.data ?? {}
    const byId = new Map(Object.values(all).flat().map((v) => [v.listValueId, v]))
    return {
      me,
      workspaceId,
      selectWorkspace: (id) => {
        localStorage.setItem('of360.ws', String(id))
        setWorkspace(id)
        setWs(id)
        qc.clear()
      },
      workspace: workspace.data,
      permissions: permissions.data,
      period,
      setPeriod: (p) => {
        localStorage.setItem('of360.period', p)
        setPeriodState(p)
      },
      customFrom,
      setCustomFrom: (d) => {
        localStorage.setItem('of360.from', d)
        setCustomFrom(d)
      },
      endDate,
      setEndDate: (d) => {
        localStorage.setItem('of360.to', d)
        setEndDateState(d)
      },
      hidden,
      setHidden: (h) => {
        localStorage.setItem('of360.hidden', h ? '1' : '0')
        setHiddenState(h)
      },
      fmt: makeFmt(lang, workspace.data?.defaultCurrency ?? 'EUR', hidden),
      lang,
      lists: all,
      label: (v) => labelOf(typeof v === 'number' ? byId.get(v) : (v ?? undefined), lang),
      byCode: (type, code) => all[type]?.find((v) => v.code === code),
      canWrite: (accountId) => permissions.data?.accounts[accountId] === 'WRITE',
      refreshMe: onMeChange,
    }
  }, [me, workspaceId, workspace.data, permissions.data, period, customFrom, endDate, hidden, lists.data, i18n.language, qc, onMeChange])

  return <Ctx.Provider value={value}>{children}</Ctx.Provider>
}

/** Query string for dashboard endpoints from the global period and filters. */
export function scopeQuery(app: AppState, extra: Record<string, string | number[] | undefined> = {}): string {
  const p = new URLSearchParams()
  if (app.period === 'custom') {
    p.set('period', 'ALL')
    p.set('from', app.customFrom)
  } else p.set('period', app.period)
  if (app.endDate) p.set('to', app.endDate)
  for (const [k, v] of Object.entries(extra)) {
    if (v == null) continue
    if (Array.isArray(v)) {
      if (v.length) p.set(k, v.join(','))
    } else p.set(k, v)
  }
  return p.toString()
}
