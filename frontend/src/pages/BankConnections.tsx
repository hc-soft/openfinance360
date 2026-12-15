import { useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Aspsp, BankConnection, BankSyncSettings, BankSyncStatus, Position, SyncResult, SyncRun } from '../api/types'
import { Confirm, ErrorBox, Field, Loading, Modal, Money } from '../components/Ui'
import { useApp } from '../lib/app'

const statusTone: Record<string, string> = { OK: 'gain', TO_RENEW: 'loss', ERROR: 'loss', PENDING: 'muted', DISABLED: 'muted' }

/** Enable Banking connections: consent, account to position links, manual sync and the import log. */
export default function BankConnections() {
  const app = useApp()
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const status = useGet<BankSyncStatus>('/bank-sync/status')
  const connections = useGet<BankConnection[]>('/bank-sync/connections')
  const runs = useGet<SyncRun[]>('/bank-sync/runs?limit=20')
  const positions = useGet<Position[]>('/positions')
  const [adding, setAdding] = useState(false)
  const [removing, setRemoving] = useState<BankConnection | null>(null)
  const [result, setResult] = useState<SyncResult | null>(null)
  const start = useWrite((v: { aspsp: string; country?: string; connectionId?: number }) => api<{ url: string }>('POST', '/bank-sync/enable-banking/start', v),
    (r) => window.location.assign(r.url))
  const sync = useWrite((id: number) => api<SyncResult>('POST', `/bank-sync/connections/${id}/sync`), setResult)
  const link = useWrite((v: { id: number; positionId: number | null; ignored: boolean }) => api('PUT', `/bank-sync/accounts/${v.id}`, { positionId: v.positionId, ignored: v.ignored }))
  const remove = useWrite((id: number) => api('DELETE', `/bank-sync/connections/${id}`), () => setRemoving(null))
  const positionName = (id: number | null) => {
    const p = positions.data?.find((x) => x.positionId === id)
    return p ? `${p.accountName} › ${p.assetCode}` : ''
  }
  const openPositions = (positions.data ?? []).filter((p) => !p.closed)
  const connected = params.get('connected')
  const error = params.get('error')
  const clearParams = () => setParams({}, { replace: true })

  if (status.isLoading) return <Loading />
  return (
    <>
      <header className="page-head">
        <h1>{t('bank.title')}</h1>
        {status.data?.enableBankingConfigured && <button className="btn primary" onClick={() => setAdding(true)}>{t('bank.connect')}</button>}
      </header>
      <p className="muted">{t('bank.intro')}</p>
      {connected && <div className="alert" role="status" onClick={clearParams}>{t('bank.connected')}</div>}
      {error && <div className="alert warn" role="alert" onClick={clearParams}>{t('bank.error', { error })}</div>}
      {status.data && !status.data.enableBankingConfigured && <div className="alert warn">{t('bank.notConfigured')}</div>}
      {status.data && <SettingsCard redirectUrl={status.data.redirectUrl} />}
      <ErrorBox error={start.error ?? sync.error ?? link.error ?? remove.error ?? connections.error} />
      {result && (
        <div className={`alert${result.errors.length ? ' warn' : ''}`} role="status" onClick={() => setResult(null)}>
          {t('bank.syncResult', { created: result.created, linked: result.linked })}{result.errors.length > 0 && ` · ${result.errors.join(' · ')}`}
        </div>
      )}
      {connections.data?.length === 0 && status.data?.enableBankingConfigured && <p className="muted">{t('bank.none')}</p>}
      {connections.data?.map((c) => (
        <section key={c.bankConnectionId} className="card flush">
          <div className="card-head">
            <div>
              <h2>{c.name}</h2>
              <div className="small">
                <span className={statusTone[c.status]}>{t(`bank.status${c.status}`)}</span>
                {c.consentExpiresAt && <span className="muted"> · {t('bank.consentUntil', { date: app.fmt.date(c.consentExpiresAt, 'short') })}</span>}
                <span className="muted"> · {c.lastSyncAt ? t('bank.lastSync', { date: app.fmt.date(c.lastSyncAt.slice(0, 10), 'short') }) : t('bank.neverSynced')}</span>
              </div>
              {c.lastError && <div className="small loss">{c.lastError}</div>}
            </div>
            <div style={{ whiteSpace: 'nowrap' }}>
              {c.status !== 'PENDING' && <button className="btn small" disabled={sync.isPending} onClick={() => sync.mutate(c.bankConnectionId)}>{t('bank.syncNow')}</button>}
              <button className="btn small ghost" disabled={start.isPending} onClick={() => start.mutate({ aspsp: c.institution ?? c.name, connectionId: c.bankConnectionId })}>{t('bank.renew')}</button>
              <button className="btn small ghost danger" onClick={() => setRemoving(c)}>{t('bank.delete')}</button>
            </div>
          </div>
          {c.accounts.length > 0 && (
            <table className="data">
              <thead><tr><th className="left">{t('bank.account')}</th><th className="left">{t('bank.kind')}</th><th>{t('bank.bankBalance')}</th><th className="left">{t('bank.position')}</th><th>{t('bank.ignore')}</th></tr></thead>
              <tbody>
                {c.accounts.map((a) => (
                  <tr key={a.externalAccountId} style={{ opacity: a.ignored ? 0.55 : 1 }}>
                    <td className="name">{a.label}</td>
                    <td className="left muted">{a.kind}</td>
                    <td className="num">{a.lastBalance != null ? <Money v={a.lastBalance} currency={a.currency ?? undefined} /> : '—'}</td>
                    <td className="left">
                      <select aria-label={t('bank.position')} value={a.positionId ?? ''} disabled={a.ignored}
                        onChange={(e) => link.mutate({ id: a.externalAccountId, positionId: e.target.value ? Number(e.target.value) : null, ignored: a.ignored })}>
                        <option value="">{t('bank.notLinked')}</option>
                        {openPositions.map((p) => <option key={p.positionId} value={p.positionId}>{p.accountName} › {p.assetCode}</option>)}
                      </select>
                    </td>
                    <td><input type="checkbox" aria-label={t('bank.ignore')} checked={a.ignored} onChange={(e) => link.mutate({ id: a.externalAccountId, positionId: a.positionId, ignored: e.target.checked })} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      ))}
      {(runs.data?.length ?? 0) > 0 && (
        <section className="card flush">
          <div className="card-head"><h2>{t('bank.runs')}</h2></div>
          <table className="data num">
            <thead><tr><th>{t('app.date')}</th><th className="left">{t('bank.kind')}</th><th className="left">{t('bank.position')}</th><th>{t('bank.read')}</th><th>{t('bank.created')}</th><th>{t('bank.linked')}</th><th>{t('bank.skipped')}</th><th className="left" /></tr></thead>
            <tbody>
              {runs.data!.map((r) => (
                <tr key={r.syncRunId}>
                  <td>{app.fmt.date(r.startedAt.slice(0, 10), 'short')}</td>
                  <td className="left">{t(`bank.runKind${r.kind}`)}</td>
                  <td className="left">{positionName(r.positionId)}{r.fileName && <span className="sub muted">{r.fileName}</span>}</td>
                  <td>{r.readCount}</td><td>{r.createdCount}</td><td>{r.linkedCount}</td><td>{r.skippedCount}</td>
                  <td className={`left small ${r.success ? 'muted' : 'loss'}`}>{r.message}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
      <Modal title={t('bank.connect')} open={adding} onClose={() => setAdding(false)}>
        {adding && status.data && <ConnectForm defaultCountry={status.data.defaultCountry} pending={start.isPending} onStart={(aspsp, country) => start.mutate({ aspsp, country })} />}
      </Modal>
      {removing && <Confirm text={t('bank.confirmDelete', { name: removing.name })} onConfirm={() => remove.mutate(removing.bankConnectionId)} onClose={() => setRemoving(null)} />}
    </>
  )
}

/** The workspace's Enable Banking application: id, private key (.pem, stored encrypted) and default country. */
function SettingsCard({ redirectUrl }: { redirectUrl: string }) {
  const { t } = useTranslation()
  const settings = useGet<BankSyncSettings>('/bank-sync/settings')
  const [open, setOpen] = useState<boolean | null>(null)
  const [appId, setAppId] = useState<string | null>(null)
  const [country, setCountry] = useState<string | null>(null)
  const [key, setKey] = useState<{ name: string; pem: string } | null>(null)
  const [saved, setSaved] = useState(false)
  const save = useWrite((v: { appId: string; privateKey?: string | null; country: string }) => api<BankSyncSettings>('PUT', '/bank-sync/settings', v),
    () => { setKey(null); setAppId(null); setCountry(null); setSaved(true) })
  const s = settings.data
  if (!s) return <ErrorBox error={settings.error} />
  const expanded = open ?? s.source === 'NONE'
  const id = appId ?? s.appId ?? ''
  const ctry = country ?? s.country ?? ''
  const readKey = (f: File | undefined) => { if (f) f.text().then((pem) => setKey({ name: f.name, pem })) }
  return (
    <section className="card">
      <div className="card-head">
        <div>
          <h2>{t('bank.settings')}</h2>
          <div className="small muted">{t(`bank.source${s.source}`)}</div>
        </div>
        <button className="btn small ghost" onClick={() => setOpen(!expanded)}>{expanded ? t('bank.hide') : t('bank.edit')}</button>
      </div>
      {expanded && (
        <form className="form" onSubmit={(e) => { e.preventDefault(); setSaved(false); save.mutate({ appId: id, privateKey: key?.pem ?? null, country: ctry }) }}>
          <p className="small muted">{t('bank.settingsHint')}{s.serverConfigured && ` ${t('bank.serverFallback')}`}</p>
          <p className="small">{t('bank.redirectUrl')} : <code>{redirectUrl}</code></p>
          <ErrorBox error={save.error} />
          {saved && !save.isPending && <div className="alert" role="status">{t('bank.settingsSaved')}</div>}
          <div className="row">
            <Field label={t('bank.appId')}><input value={id} onChange={(e) => setAppId(e.target.value)} autoComplete="off" spellCheck={false} /></Field>
            <Field label={t('bank.defaultCountry')}><input value={ctry} maxLength={2} placeholder="FR" onChange={(e) => setCountry(e.target.value.toUpperCase())} /></Field>
          </div>
          <Field label={t('bank.privateKey')} hint={key ? t('bank.keySelected', { name: key.name }) : s.keySet ? t('bank.keyStored') : t('bank.keyMissing')}>
            <input type="file" accept=".pem,.key,text/plain" onChange={(e) => readKey(e.target.files?.[0])} />
          </Field>
          <div className="form-actions">
            {s.keySet && <button type="button" className="btn ghost danger" disabled={save.isPending}
              onClick={() => { setSaved(false); save.mutate({ appId: id, privateKey: '', country: ctry }) }}>{t('bank.removeKey')}</button>}
            <button className="btn primary" disabled={save.isPending}>{t('app.save')}</button>
          </div>
        </form>
      )}
    </section>
  )
}

function ConnectForm({ defaultCountry, pending, onStart }: { defaultCountry: string; pending: boolean; onStart: (aspsp: string, country: string) => void }) {
  const { t } = useTranslation()
  const [country, setCountry] = useState(defaultCountry)
  const [query, setQuery] = useState('')
  const [bank, setBank] = useState('')
  const aspsps = useGet<Aspsp[]>(country.length === 2 ? `/bank-sync/enable-banking/aspsps?country=${country}` : null)
  const shown = useMemo(() => (aspsps.data ?? []).filter((a) => a.name.toLowerCase().includes(query.toLowerCase())), [aspsps.data, query])
  return (
    <form className="form" onSubmit={(e) => { e.preventDefault(); if (bank) onStart(bank, country) }}>
      <ErrorBox error={aspsps.error} />
      <div className="row">
        <Field label={t('bank.country')}><input value={country} maxLength={2} onChange={(e) => setCountry(e.target.value.toUpperCase())} /></Field>
        <Field label={t('bank.search')}><input value={query} onChange={(e) => setQuery(e.target.value)} /></Field>
      </div>
      <Field label={t('bank.bank')}>
        <select size={8} value={bank} onChange={(e) => setBank(e.target.value)} required>
          {shown.map((a) => <option key={a.name} value={a.name}>{a.name}</option>)}
        </select>
      </Field>
      <div className="form-actions"><button className="btn primary" disabled={!bank || pending}>{t('bank.continue')}</button></div>
    </form>
  )
}
