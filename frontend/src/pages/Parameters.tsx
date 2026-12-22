import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { EmailSettings, Member, Workspace } from '../api/types'
import { CurrencySelect, TrendSelect } from '../components/Forms'
import { ErrorBox, Field } from '../components/Ui'
import { LANGUAGES } from '../i18n'
import { useApp } from '../lib/app'
import { num } from '../lib/format'
import { Button } from '../components/Button'

export default function Parameters() {
  const { t } = useTranslation()
  return (
    <>
      <header className="page-head"><h1>{t('params.title')}</h1></header>
      <WorkspaceSettings />
      <EmailSettingsCard />
      <Jobs />
    </>
  )
}

function WorkspaceSettings() {
  const app = useApp()
  const { t } = useTranslation()
  const ws = useGet<Workspace>('/workspace')
  const [f, setF] = useState<Workspace | null>(null)
  useEffect(() => { if (ws.data) setF(ws.data) }, [ws.data])
  const save = useWrite(() => api('PUT', '/workspace', { ...f, socialChargesRate: num(f!.socialChargesRate), closedPositionThreshold: num(f!.closedPositionThreshold) }), () => app.refreshMe())
  if (!f) return null
  return (
    <section className="card">
      <h2 style={{ marginBottom: 16 }}>{t('params.workspace')}</h2>
      <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
        <ErrorBox error={save.error} />
        <div className="row">
          <Field label={t('params.name')}><input required value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field>
          <CurrencySelect value={f.defaultCurrency} onChange={(defaultCurrency) => setF({ ...f, defaultCurrency })} />
          <Field label={t('params.defaultLocale')}><select value={f.defaultLocale} onChange={(e) => setF({ ...f, defaultLocale: e.target.value })}>{LANGUAGES.map((l) => <option key={l} value={l}>{t(`lang.${l}`)}</option>)}</select></Field>
        </div>
        <div className="row">
          <Field label={t('params.timezone')}><input value={f.timezone} onChange={(e) => setF({ ...f, timezone: e.target.value })} /></Field>
          <Field label={t('params.socialCharges')} hint={t('params.socialChargesHint')}><input type="number" step="any" value={+(num(f.socialChargesRate) * 100).toFixed(4)} onChange={(e) => setF({ ...f, socialChargesRate: Number(e.target.value) / 100 })} /></Field>
          <Field label={t('params.threshold')}><input type="number" step="any" value={f.closedPositionThreshold} onChange={(e) => setF({ ...f, closedPositionThreshold: e.target.value })} /></Field>
        </div>
        <TrendSelect value={f.trendMode} onChange={(m) => setF({ ...f, trendMode: m ?? f.trendMode })} hint={t('trend.workspaceHint')} />
        <label className="check"><input type="checkbox" checked={f.enabledPriceConnectors.includes('YAHOO')} onChange={(e) => setF({ ...f, enabledPriceConnectors: e.target.checked ? ['YAHOO'] : [] })} />{t('params.connectors')}: Yahoo Finance</label>
        <div className="form-actions">{save.isSuccess && <span className="small muted">{t('app.saved')}</span>}<Button icon="check" primary>{t('app.save')}</Button></div>
      </form>
    </section>
  )
}

function EmailSettingsCard() {
  const app = useApp()
  const { t } = useTranslation()
  const q = useGet<EmailSettings>('/workspace/email')
  const members = useGet<Member[]>('/workspace/members')
  const [f, setF] = useState<(EmailSettings & { smtpPassword?: string }) | null>(null)
  useEffect(() => { if (q.data) setF(q.data) }, [q.data])
  const save = useWrite(() => api('PUT', '/workspace/email', { ...f, smtpPassword: f!.smtpPassword || null }))
  const send = useWrite(() => api<{ sent: number }>('POST', '/admin/email/send'))
  if (!f) return null
  return (
    <section className="card">
      <h2 style={{ marginBottom: 16 }}>{t('params.email')}</h2>
      <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
        <ErrorBox error={save.error ?? send.error} />
        <label className="check"><input type="checkbox" checked={f.enabled} onChange={(e) => setF({ ...f, enabled: e.target.checked })} />{t('params.emailEnabled')}</label>
        <div className="row">
          <Field label={t('params.frequency')}><select value={f.frequency} onChange={(e) => setF({ ...f, frequency: e.target.value })}><option value="WEEKLY">{t('params.WEEKLY')}</option><option value="MONTHLY">{t('params.MONTHLY')}</option></select></Field>
          {f.frequency === 'WEEKLY' ? (
            <Field label={t('params.dayOfWeek')}><select value={f.dayOfWeek} onChange={(e) => setF({ ...f, dayOfWeek: Number(e.target.value) })}>{[1, 2, 3, 4, 5, 6, 7].map((d) => <option key={d} value={d}>{t(`params.days.${d}`)}</option>)}</select></Field>
          ) : (
            <Field label={t('params.dayOfMonth')}><input type="number" min="1" max="28" value={f.dayOfMonth} onChange={(e) => setF({ ...f, dayOfMonth: Number(e.target.value) })} /></Field>
          )}
        </div>
        <fieldset style={{ border: 0, padding: 0, margin: 0 }}>
          <legend className="small muted" style={{ marginBottom: 6 }}>{t('params.recipients')}</legend>
          {(members.data ?? []).filter((m) => m.active).map((m) => (
            <label key={m.userId} className="check"><input type="checkbox" checked={f.recipientUserIds.includes(m.userId)}
              onChange={(e) => setF({ ...f, recipientUserIds: e.target.checked ? [...f.recipientUserIds, m.userId] : f.recipientUserIds.filter((x) => x !== m.userId) })} />{m.name} <span className="muted small">{m.email}</span></label>
          ))}
        </fieldset>
        <p className="small muted" style={{ margin: 0 }}>{t('params.smtp')}</p>
        <div className="row">
          <Field label={t('params.smtpHost')}><input value={f.smtpHost ?? ''} onChange={(e) => setF({ ...f, smtpHost: e.target.value })} /></Field>
          <Field label={t('params.smtpPort')}><input type="number" value={f.smtpPort ?? ''} onChange={(e) => setF({ ...f, smtpPort: e.target.value ? Number(e.target.value) : null })} /></Field>
          <Field label={t('params.smtpFrom')}><input value={f.smtpFrom ?? ''} onChange={(e) => setF({ ...f, smtpFrom: e.target.value })} /></Field>
        </div>
        <div className="row">
          <Field label={t('params.smtpUser')}><input autoComplete="off" value={f.smtpUsername ?? ''} onChange={(e) => setF({ ...f, smtpUsername: e.target.value })} /></Field>
          <Field label={t('params.smtpPassword')} hint={f.smtpPasswordSet ? t('params.smtpPasswordSet') : undefined}><input type="password" autoComplete="new-password" value={f.smtpPassword ?? ''} onChange={(e) => setF({ ...f, smtpPassword: e.target.value })} /></Field>
          <label className="check" style={{ alignSelf: 'end', minHeight: 40 }}><input type="checkbox" checked={f.smtpStarttls} onChange={(e) => setF({ ...f, smtpStarttls: e.target.checked })} />{t('params.starttls')}</label>
        </div>
        <div className="form-actions">
          {f.lastSentOn && <span className="small muted">{t('params.lastSent', { date: app.fmt.date(f.lastSentOn) })}</span>}
          {send.data && <span className="small muted">{t('params.sent', { count: send.data.sent })}</span>}
          <Button icon="send" type="button" disabled={send.isPending} onClick={() => send.mutate(undefined)}>{t('params.sendNow')}</Button>
          <Button icon="check" primary>{t('app.save')}</Button>
        </div>
      </form>
    </section>
  )
}

function Jobs() {
  const { t } = useTranslation()
  const [from, setFrom] = useState('')
  const run = useWrite(() => api<{ positions: number }>('POST', '/admin/history/recompute', { from: from || null }))
  return (
    <section className="card">
      <h2 style={{ marginBottom: 16 }}>{t('params.jobs')}</h2>
      <ErrorBox error={run.error} />
      <div className="row" style={{ alignItems: 'end' }}>
        <Field label={t('app.from')}><input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /></Field>
        <Button icon="refresh" style={{ flex: '0 0 auto' }} disabled={run.isPending} onClick={() => run.mutate(undefined)}>{t('params.recompute')}</Button>
      </div>
      {run.data && <p className="small muted">{t('params.recomputed', { count: run.data.positions })}</p>}
    </section>
  )
}
