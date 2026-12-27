import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { BankConnection, MoneyAccountPlan, MoneyFileInfo } from '../api/types'
import { useApp } from '../lib/app'
import { ErrorBox, Field, FormActions, Loading } from './Ui'

/** The Money file, its password and the accounts to leave out: a new link, or changes to [connection]. */
export function MoneyForm({ connection, onDone }: { connection?: BankConnection; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const files = useGet<MoneyFileInfo[]>('/money-sync/files')
  const [chosen, setChosen] = useState(connection?.fields.file ?? '')
  const [password, setPassword] = useState('')
  const [excluded, setExcluded] = useState(connection?.fields.excluded ?? '')
  const file = chosen || files.data?.[0]?.name || ''
  const save = useWrite(() => {
    const body = { file, password: password || null, excluded: excluded.split('\n') }
    return connection ? api('PUT', `/money-sync/connections/${connection.bankConnectionId}`, body) : api('POST', '/money-sync/connections', body)
  }, onDone)
  if (files.isLoading) return <Loading />
  if (!files.data?.length) return <><ErrorBox error={files.error} /><p className="muted">{t('money.noFile')}</p></>
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error} />
      <Field label={t('money.file')}>
        <select value={file} onChange={(e) => setChosen(e.target.value)}>
          {!files.data.some((f) => f.name === file) && <option value={file}>{file}</option>}
          {files.data.map((f) => <option key={f.name} value={f.name}>{f.name} · {app.fmt.date(f.modifiedAt.slice(0, 10), 'short')}</option>)}
        </select>
      </Field>
      <Field label={t('money.password')} hint={t(connection ? 'money.passwordKeep' : 'money.passwordHint')}>
        <input type="password" autoComplete="off" value={password} placeholder={connection ? t('bank.keepValue') : undefined} onChange={(e) => setPassword(e.target.value)} />
      </Field>
      <Field label={t('money.excluded')} hint={t('money.excludedHint')}>
        <textarea rows={2} value={excluded} onChange={(e) => setExcluded(e.target.value)} />
      </Field>
      <p className="small muted">{t('money.formHint')}</p>
      <FormActions busy={save.isPending} label={connection ? undefined : t('money.open')} />
    </form>
  )
}

const MAX_LINES = 100

/** The first day asked for "the whole history" shows as no date. */
const startOf = (p: MoneyAccountPlan) => (p.since && p.since > '1900-01-01' ? p.since : '')

/** Before the first sync of an account: what will be added, from which date, and what is recognised or left out. */
export function MoneyPreview({ connection, busy, error, onConfirm }: { connection: BankConnection; busy: boolean; error: unknown; onConfirm: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const plans = useGet<MoneyAccountPlan[]>(`/money-sync/connections/${connection.bankConnectionId}/preview`)
  const readFrom = useWrite((v: { id: number; date: string }) => api('PUT', `/money-sync/accounts/${v.id}/read-from`, { date: v.date || null }))
  const total = (plans.data ?? []).reduce((n, p) => n + p.newLines.length, 0)
  if (plans.isLoading) return <Loading />
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); onConfirm() }}>
      <ErrorBox error={error ?? plans.error ?? readFrom.error} />
      <p className="small muted" style={{ margin: 0 }}>{t('money.previewHint')}</p>
      {plans.data?.length === 0 && <p>{t('money.nothing')}</p>}
      {plans.data?.map((p) => (
        <section key={p.externalAccountId}>
          <div style={{ overflowX: 'auto' }}>
            <table className="data">
              <thead><tr><th className="left">{t('bank.account')}</th><th className="left">{t('money.readFrom')}</th><th>{t('money.matched')}</th><th>{t('money.leftOut')}</th><th>{t('money.toAdd')}</th></tr></thead>
              <tbody>
                <tr>
                  <td className="name">{p.label}</td>
                  <td className="left">
                    {p.first && <input type="date" aria-label={`${t('money.readFrom')} · ${p.label}`} key={startOf(p)} defaultValue={startOf(p)} disabled={readFrom.isPending}
                      onBlur={(e) => { if (e.target.value !== startOf(p)) readFrom.mutate({ id: p.externalAccountId, date: e.target.value }) }} />}
                  </td>
                  <td className="num">{p.matched}</td><td className="num">{p.leftOut}</td><td className="num"><strong>{p.newLines.length}</strong></td>
                </tr>
              </tbody>
            </table>
          </div>
          {p.newLines.length > 0 && (
            <details open={p.newLines.length <= 15}>
              <summary>{t('money.showLines')}</summary>
              <table className="data">
                <tbody>
                  {/* The latest ones: they are what the user expects to see. */}
                  {p.newLines.slice(-MAX_LINES).reverse().map((l, i) => (
                    <tr key={i}><td className="left" style={{ width: '8rem' }}>{app.fmt.date(l.date, 'short')}</td><td className="left">{l.label}</td><td className="num" style={{ width: '9rem' }}>{app.fmt.money(l.amount, p.currency ?? undefined, 2)}</td></tr>
                  ))}
                </tbody>
              </table>
              {p.newLines.length > MAX_LINES && <p className="small muted">{t('money.more', { n: p.newLines.length - MAX_LINES })}</p>}
            </details>
          )}
        </section>
      ))}
      <FormActions busy={busy} disabled={plans.isFetching || readFrom.isPending || !plans.data?.length} label={t('money.confirm', { n: total })} />
    </form>
  )
}
