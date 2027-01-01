import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { BankConnection, MoneyAccountPlan, MoneyFields, MoneyFileInfo } from '../api/types'
import { useApp } from '../lib/app'
import { Button } from './Button'
import { ErrorBox, Field, FormActions, Loading } from './Ui'

/** The Money file (sent from the browser or read in the server's folder), its password and the accounts to leave out: a new link, or changes to [connection]. */
export function MoneyForm({ connection, onDone }: { connection?: BankConnection; onDone: () => void }) {
  const app = useApp()
  const { t } = useTranslation()
  const files = useGet<MoneyFileInfo[]>('/money-sync/files')
  const fields = connection?.fields as unknown as MoneyFields | undefined
  const [source, setSource] = useState(fields?.source)
  const [upload, setUpload] = useState<File | null>(null)
  const [keepFile, setKeepFile] = useState(fields?.keepFile === 'true')
  const [chosen, setChosen] = useState(fields?.file ?? '')
  const [password, setPassword] = useState('')
  const [excluded, setExcluded] = useState(fields?.excluded ?? '')
  const inFolder = files.data ?? []
  const uploading = (source ?? (inFolder.length ? 'FOLDER' : 'UPLOAD')) === 'UPLOAD'
  const file = chosen || inFolder[0]?.name || ''
  const save = useWrite(() => {
    const body = { file: uploading ? null : file, password: password || null, excluded: excluded.split('\n'), keepFile }
    if (connection) return api('PUT', `/money-sync/connections/${connection.bankConnectionId}`, body)
    if (!uploading) return api('POST', '/money-sync/connections', body)
    const form = new FormData()
    form.append('settings', new Blob([JSON.stringify(body)], { type: 'application/json' }))
    form.append('file', upload!)
    return api('POST', '/money-sync/connections', form)
  }, onDone)
  if (files.isLoading) return <Loading />
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
      <ErrorBox error={save.error ?? files.error} />
      {!connection && (
        <Field label={t('money.source')}>
          <select value={uploading ? 'UPLOAD' : 'FOLDER'} onChange={(e) => setSource(e.target.value as MoneyFields['source'])}>
            <option value="UPLOAD">{t('money.sourceUpload')}</option>
            <option value="FOLDER">{t('money.sourceFolder')}</option>
          </select>
        </Field>
      )}
      {uploading && !connection && <Field label={t('money.choose')}><input type="file" accept=".mny" onChange={(e) => setUpload(e.target.files?.[0] ?? null)} /></Field>}
      {uploading && (
        <Field label={t('money.after')}>
          <select value={keepFile ? 'KEEP' : 'DELETE'} onChange={(e) => setKeepFile(e.target.value === 'KEEP')}>
            <option value="DELETE">{t('money.afterDelete')}</option>
            <option value="KEEP">{t('money.afterKeep')}</option>
          </select>
        </Field>
      )}
      {!uploading && (inFolder.length === 0 ? <p className="muted">{t('money.noFile')}</p> : (
        <Field label={t('money.file')}>
          <select value={file} onChange={(e) => setChosen(e.target.value)}>
            {!inFolder.some((f) => f.name === file) && <option value={file}>{file}</option>}
            {inFolder.map((f) => <option key={f.name} value={f.name}>{f.name} · {app.fmt.date(f.modifiedAt.slice(0, 10), 'short')}</option>)}
          </select>
        </Field>
      ))}
      <Field label={t('money.password')} hint={t(connection ? 'money.passwordKeep' : 'money.passwordHint')}>
        <input type="password" autoComplete="off" value={password} placeholder={connection ? t('bank.keepValue') : undefined} onChange={(e) => setPassword(e.target.value)} />
      </Field>
      <Field label={t('money.excluded')} hint={t('money.excludedHint')}>
        <textarea rows={2} value={excluded} onChange={(e) => setExcluded(e.target.value)} />
      </Field>
      <p className="small muted">{t('money.formHint')}</p>
      <FormActions busy={save.isPending} disabled={!connection && (uploading ? !upload : !file)} label={connection ? undefined : t('money.open')} />
    </form>
  )
}

/**
 * Buttons of the Money connection. Its file is asked for when the server has none; once sent, the
 * synchronisation goes on by itself ([onSync]).
 */
export function MoneyTools({ connection, busy, canSync, onSync, onError }: {
  connection: BankConnection; busy: boolean; canSync: boolean; onSync: () => void; onError: (e: unknown) => void
}) {
  const { t } = useTranslation()
  const picker = useRef<HTMLInputElement>(null)
  const { source, stored } = connection.fields as unknown as MoneyFields
  const path = `/money-sync/connections/${connection.bankConnectionId}/file`
  const send = useWrite((file: File) => {
    onError(null)
    const form = new FormData()
    form.append('file', file)
    return api('PUT', path, form)
  }, () => { if (canSync) onSync() })
  const remove = useWrite(() => api('DELETE', path))
  const { error: sendError } = send
  const { error: removeError } = remove
  useEffect(() => { onError(sendError ?? removeError) }, [sendError, removeError]) // eslint-disable-line react-hooks/exhaustive-deps
  const working = busy || send.isPending || remove.isPending
  const missing = source === 'UPLOAD' && stored !== 'true'
  return (
    <>
      <Button icon="refresh" small disabled={working || (!canSync && !missing)} onClick={() => (missing ? picker.current?.click() : onSync())}>
        {busy || send.isPending ? t('bank.syncing') : t('money.sync')}
      </Button>
      {source === 'UPLOAD' && (
        <input ref={picker} type="file" accept=".mny" hidden aria-label={t('money.choose')}
          onChange={(e) => { const f = e.target.files?.[0]; e.target.value = ''; if (f) send.mutate(f) }} />
      )}
      {source === 'UPLOAD' && !missing && (
        <>
          <Button icon="upload" small ghost disabled={working} onClick={() => picker.current?.click()}>{t('money.send')}</Button>
          <Button icon="trash" small ghost disabled={working} onClick={() => remove.mutate(undefined)}>{t('money.deleteFile')}</Button>
        </>
      )}
    </>
  )
}

/** Where the file of an uploaded Money connection stands. */
export function MoneyFileState({ connection }: { connection: BankConnection }) {
  const { t } = useTranslation()
  const { source, stored, keepFile, file } = connection.fields as unknown as MoneyFields
  if (source !== 'UPLOAD') return null
  return <div className="small muted">{stored !== 'true' ? t('money.gone') : t(keepFile === 'true' ? 'money.kept' : 'money.waiting', { file })}</div>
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
          <div className="table-scroll">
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
              <div className="table-scroll">
                <table className="data">
                  <tbody>
                    {/* The latest ones: they are what the user expects to see. */}
                    {p.newLines.slice(-MAX_LINES).reverse().map((l, i) => (
                      <tr key={i}><td className="left" style={{ width: '8rem' }}>{app.fmt.date(l.date, 'short')}</td><td className="left">{l.label}</td><td className="num" style={{ width: '9rem' }}>{app.fmt.money(l.amount, p.currency ?? undefined, 2)}</td></tr>
                    ))}
                  </tbody>
                </table>
              </div>
              {p.newLines.length > MAX_LINES && <p className="small muted">{t('money.more', { n: p.newLines.length - MAX_LINES })}</p>}
            </details>
          )}
        </section>
      ))}
      <FormActions busy={busy} disabled={plans.isFetching || readFrom.isPending || !plans.data?.length} label={t('money.confirm', { n: total })} />
    </form>
  )
}
