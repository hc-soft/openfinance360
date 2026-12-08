import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { api } from '../api/client'
import { useGet, useWrite } from '../api/hooks'
import type { Workspace } from '../api/types'
import { Confirm, ErrorBox, Field, Modal } from '../components/Ui'
import { LANGUAGES } from '../i18n'
import { useApp } from '../lib/app'

const PROVIDERS = ['google', 'microsoft', 'facebook', 'linkedin', 'oidc']

export default function Server() {
  const app = useApp()
  const { t } = useTranslation()
  const ws = useGet<Workspace[]>('/admin/server/workspaces')
  const params = useGet<Record<string, string | null>>('/admin/server/parameters')
  const [p, setP] = useState<Record<string, string | null>>({})
  const [creating, setCreating] = useState<{ name: string; adminEmail: string; currency: string; locale: string } | null>(null)
  const [deleting, setDeleting] = useState<Workspace | null>(null)
  useEffect(() => { if (params.data) setP(params.data) }, [params.data])
  const save = useWrite(() => api('PUT', '/admin/server/parameters', p))
  const create = useWrite(() => api('POST', '/admin/server/workspaces', creating), () => { setCreating(null); app.refreshMe() })
  const del = useWrite((id: number) => api('DELETE', `/admin/server/workspaces/${id}`), () => app.refreshMe())
  const list = (k: string) => (p[k] ?? '').split(',').filter(Boolean)
  const toggle = (k: string, v: string, on: boolean) => setP({ ...p, [k]: (on ? [...list(k), v] : list(k).filter((x) => x !== v)).join(',') })
  if (!app.me.serverAdmin) return null
  return (
    <>
      <header className="page-head"><h1>{t('params.server')}</h1></header>
      <section className="card flush">
        <div className="card-head"><h2>{t('params.workspaces')}</h2><button className="btn small" onClick={() => setCreating({ name: '', adminEmail: '', currency: 'EUR', locale: 'fr' })}>+ {t('params.newWorkspace')}</button></div>
        <ErrorBox error={del.error} />
        <table className="data">
          <thead><tr><th>{t('app.name')}</th><th className="left">{t('params.defaultCurrency')}</th><th className="left">{t('params.defaultLocale')}</th><th /></tr></thead>
          <tbody>
            {(ws.data ?? []).map((w) => (
              <tr key={w.workspaceId}><td className="name">{w.name}</td><td className="left">{w.defaultCurrency}</td><td className="left">{w.defaultLocale}</td>
                <td><button className="btn ghost small danger" onClick={() => setDeleting(w)}>{t('app.delete')}</button></td></tr>
            ))}
          </tbody>
        </table>
      </section>
      <section className="card">
        <h2 style={{ marginBottom: 16 }}>{t('params.server')}</h2>
        <form className="form" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
          <ErrorBox error={save.error} />
          <fieldset style={{ border: 0, padding: 0, margin: 0 }}>
            <legend className="small muted">{t('params.providers')}</legend>
            <div className="toolbar">{PROVIDERS.map((x) => <label key={x} className="check"><input type="checkbox" checked={list('auth.providers.enabled').includes(x)} onChange={(e) => toggle('auth.providers.enabled', x, e.target.checked)} />{x}</label>)}</div>
          </fieldset>
          <fieldset style={{ border: 0, padding: 0, margin: 0 }}>
            <legend className="small muted">{t('params.languages')}</legend>
            <div className="toolbar">{LANGUAGES.map((x) => <label key={x} className="check"><input type="checkbox" checked={list('i18n.languages').includes(x)} onChange={(e) => toggle('i18n.languages', x, e.target.checked)} />{t(`lang.${x}`)}</label>)}</div>
          </fieldset>
          <label className="check"><input type="checkbox" checked={p['auth.self_registration'] === 'true'} onChange={(e) => setP({ ...p, 'auth.self_registration': String(e.target.checked) })} />{t('params.selfRegistration')}</label>
          <div className="row">
            <Field label={t('params.priceSchedule')} hint="0 30 18 * * MON-FRI"><input value={p['prices.schedule'] ?? ''} onChange={(e) => setP({ ...p, 'prices.schedule': e.target.value })} /></Field>
            <Field label={t('params.throttle')}><input type="number" value={p['prices.yahoo.throttle_ms'] ?? ''} onChange={(e) => setP({ ...p, 'prices.yahoo.throttle_ms': e.target.value })} /></Field>
          </div>
          <p className="small muted" style={{ margin: 0 }}>SMTP</p>
          <div className="row">
            <Field label={t('params.smtpHost')}><input value={p['smtp.host'] ?? ''} onChange={(e) => setP({ ...p, 'smtp.host': e.target.value })} /></Field>
            <Field label={t('params.smtpPort')}><input value={p['smtp.port'] ?? ''} onChange={(e) => setP({ ...p, 'smtp.port': e.target.value })} /></Field>
            <Field label={t('params.smtpFrom')}><input value={p['smtp.from'] ?? ''} onChange={(e) => setP({ ...p, 'smtp.from': e.target.value })} /></Field>
          </div>
          <div className="row">
            <Field label={t('params.smtpUser')}><input value={p['smtp.username'] ?? ''} onChange={(e) => setP({ ...p, 'smtp.username': e.target.value })} /></Field>
            <Field label={t('params.smtpPassword')}><input type="password" autoComplete="new-password" value={p['smtp.password'] ?? ''} onChange={(e) => setP({ ...p, 'smtp.password': e.target.value })} /></Field>
          </div>
          <div className="form-actions">{save.isSuccess && <span className="small muted">{t('app.saved')}</span>}<button className="btn primary">{t('app.save')}</button></div>
        </form>
      </section>
      <Modal title={t('params.newWorkspace')} open={creating != null} onClose={() => setCreating(null)}>
        {creating && (
          <form className="form" onSubmit={(e) => { e.preventDefault(); create.mutate(undefined) }}>
            <ErrorBox error={create.error} />
            <Field label={t('app.name')}><input required value={creating.name} onChange={(e) => setCreating({ ...creating, name: e.target.value })} /></Field>
            <Field label={t('params.adminEmail')}><input type="email" required value={creating.adminEmail} onChange={(e) => setCreating({ ...creating, adminEmail: e.target.value })} /></Field>
            <div className="row">
              <Field label={t('params.defaultCurrency')}><select value={creating.currency} onChange={(e) => setCreating({ ...creating, currency: e.target.value })}>{['EUR', 'GBP', 'USD'].map((c) => <option key={c}>{c}</option>)}</select></Field>
              <Field label={t('params.defaultLocale')}><select value={creating.locale} onChange={(e) => setCreating({ ...creating, locale: e.target.value })}>{LANGUAGES.map((l) => <option key={l} value={l}>{t(`lang.${l}`)}</option>)}</select></Field>
            </div>
            <div className="form-actions"><button type="button" className="btn" onClick={() => setCreating(null)}>{t('app.cancel')}</button><button className="btn primary">{t('app.save')}</button></div>
          </form>
        )}
      </Modal>
      {deleting && <Confirm text={t('app.confirmDelete', { name: deleting.name })} onClose={() => setDeleting(null)} onConfirm={() => del.mutate(deleting.workspaceId)} />}
    </>
  )
}
